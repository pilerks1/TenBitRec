# RAW Mode: Requests and Capture

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

How RAW mode builds and submits every camera request, and what happens from a press to a finished set of frames: the one request handler, tap to meter, photo capture and recording capture. The session those requests run in, and who owns the camera, are in [camera-session.md](camera-session.md).

## Request handler

`Camera2RequestBackend` (`camera/direct/`, Kotlin) is the only code that submits requests in RAW mode: preview, photo, and recording. It runs on the session's handler thread, so submissions can't overlap.

It holds one state: the current overrides, the metering regions, and whether a recording is running. Every request is built from that whole state:

1. The template: preview, still capture, or record.
2. **RAW mode's own base values,** for everything CameraX would otherwise choose: `CONTROL_MODE_AUTO`, `CONTROL_AE_MODE_ON`, continuous AF (`CONTINUOUS_PICTURE`, or `CONTINUOUS_VIDEO` while recording, where listed), automatic white balance, and `CONTROL_ZOOM_RATIO` 1.0.
3. The overrides from `CameraRequestCompiler`. The compiler sends no AE mode in automatic exposure and no AF mode without a choice; step 2 covers both, and a released override returns to it.
4. The metering regions.
5. The targets, with `STATISTICS_LENS_SHADING_MAP_MODE_ON` and `STATISTICS_HOT_PIXEL_MAP_MODE = true` (a `Boolean` key, gated on `STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES`) on every request that includes RAW, and `CONTROL_CAPTURE_INTENT`.

**Frame rate has one owner: the overrides.** The request handler never adds or changes a frame rate.

- **While recording, the chosen rate is a maximum.** A manual shutter slower than its frame interval lowers the rate to the highest listed fixed rate that fits the shutter, and a faster shutter brings the chosen rate back. The rate never goes above the chosen one. The comparison allows a small tolerance, so a shutter reported as 33.34 ms still counts as 1/30. If no listed rate is slow enough, the chosen rate is kept and the camera stretches the frames to fit the shutter.
- `CameraControlCoordinator` holds the recording's rate apart from the user's controls and applies this rule whenever it builds overrides: slider changes, exposure handoffs and recovery alike. `CameraRequestCompiler` then sends the result as it does today: `SENSOR_FRAME_DURATION` in full manual, `CONTROL_AE_TARGET_FPS_RANGE` otherwise. If the camera doesn't list that rate as a fixed range, the listed range ending at that rate with the highest lower bound is used; if there is none, no range is sent and the camera's default applies.
- Starting or stopping a recording doesn't touch the manual frame rate setting or `CaptureConfiguration`, so it never triggers a rebind.
- An exposure handoff sends a temporary frame duration and waits for a result that carries exactly that value. It reaches the camera unchanged, during a recording too, so a few frames may be spaced differently while it runs.

A control change rebuilds the repeating request from this state, so a change during a recording keeps the RAW target. A photo request is built the same way and doesn't replace the repeating one.

**Before a photo or a recording start,** the coordinator sends any control change it is still holding (it normally spaces changes out by about 33 ms), and the capture is submitted only after the request handler has it. So a photo always uses the settings on screen. The shutter and record buttons are disabled during an exposure handoff, like the other controls.

What is reused and what is new is in [../existing-code.md](../existing-code.md#one-backend-interface). This stays in Kotlin: the existing compiler, coordinator and result reading are Kotlin, and so are the session and `TotalCaptureResult`. Moving it to C++ would mean rewriting them for no gain, since only small settings objects are involved, never pixels.

## Tap to meter

RAW mode has its own metering, with no CameraX and no locking:

- **Applying.** The regions for the supported 3A routines (`CONTROL_AE_REGIONS`, `CONTROL_AF_REGIONS`, `CONTROL_AWB_REGIONS`) go into the request handler's state and so into the repeating request. No AF trigger and no AE precapture trigger is sent: continuous AF, AE and AWB keep running and move to the new regions.
- **Canceling** removes the regions.
- **Position.** The tap is turned back from the screen into the camera buffer's orientation ([preview.md](preview.md#preview-surface)), then mapped onto the centered 4:3 area of the active array, as a square region 15% of its shorter side, clamped to the array. The pre-correction active array is used when `DISTORTION_CORRECTION_MODE` is off, as Camera2 requires; otherwise the active array, which matches the corrected preview. Zoom is always 1×, so there is no crop to account for.
- **Reused as is:** the tap and hold gestures (`PreviewGestures`), the on-screen marker, `RegionalMeteringState`, temporary and persistent modes, `meteringFlags` (which routines apply), and `TemporaryMeteringMonitor` (when a temporary tap ends).

## Photo capture

A photo is a capture set ([frame-contract.md](frame-contract.md#captureset-per-photo-or-recording)). In the first version it always has one frame.

1. Room for the whole set is reserved in the engine, then the set's requests are submitted together. Each request has the preview and RAW targets and `CONTROL_CAPTURE_INTENT_STILL_CAPTURE`, built by the request handler from the same state as the repeating request. In manual exposure the capture uses exactly the preview's values. In auto it uses the exposure AE has at that moment.
2. The RAW image arrives in the native `AImageReader`; the `TotalCaptureResult` arrives in Kotlin on the session's handler thread, which packs it and sends it to the native frame loop, which pairs them ([engine.md](engine.md#capture-input)).
3. When every frame in the set has been paired or has failed, the set becomes one photo job: the frame loop builds the descriptors and hands images and descriptors to the engine (see [engine.md](engine.md)).
4. Failures: Kotlin forwards `onCaptureFailed` and `onCaptureBufferLost` to the frame loop. How it drops the other half, and sweeps entries no callback reports, is in [engine.md](engine.md#capture-input).

**Every accepted photo ends exactly once,** as saved or failed. It is registered by capture set id when its room is reserved, before the request is submitted, because `CameraDevice.close()` discards pending requests without any callback and the pairing map may never hold an entry for them. When a session closes, every registered photo of that session that doesn't have both halves fails and is reported, its room is freed, and the background count goes down. Photos that already have both halves keep processing.

**The shutter doesn't wait for auto exposure to settle.** A photo is taken at once, whatever the AE state (searching, converged, flash required or not reported). No precapture sequence and no flash are used.

The frame comes from one pipeline depth after the press (typically one to a few frames). Outside a recording there is no continuous RAW stream (future custom App AE/WB before pressing the shutter will need periodic RAW metering frames, continuous RAW, or processed preview stats; see [color-long-term.md](color-long-term.md#app-ae)).

A photo during a recording is a later opportunistic feature ([design.md](design.md#photo-and-video)).

## Recording capture

1. Starting a recording switches the request handler to its recording state, so the repeating request targets the preview and the RAW stream at the chosen frame rate. Exposure follows the user's settings, as in the CameraX video mode.
2. Every frame's image and packed result are paired in the native frame loop exactly as for a photo, at depth 3–4 with frame slots ([engine.md](engine.md#structure)).
3. When every frame slot is in use, the frame loop drops and counts the newest frame, so the camera never stalls ([engine.md](engine.md#capture-input)).
4. Each frame reaches the encoder with its sensor timestamp ([encoding.md](encoding.md#video-encoder-audio-and-muxing)).
5. Stopping returns the repeating request to the preview only, which fixes the recording's **last frame**. Every control change during a recording starts a new request sequence, so the handler tracks all of the recording's sequences until each one ends: `onCaptureSequenceCompleted` gives its last frame number, and `onCaptureSequenceAborted` means it produced no frame. The last frame is the highest one reported by any of them. If the session closes instead (app stopped, surface or camera lost), it is the last frame that has both halves by then. Frames up to it finish, within a time limit, and then the file is finalized ([encoding.md](encoding.md#video-encoder-audio-and-muxing)).
6. A recording that ends with no encoded frame is aborted: its file is deleted and the user is told nothing was recorded.

A recording is one capture set from start to stop. Its id is carried in its requests as a tag, and its frames are numbered in order. A frame with any other id is dropped, so a late frame can never enter the next recording.

Pairing failures are handled as for photos. A recording whose results stop arriving for longer than a timeout stops with an error and keeps what was recorded.

Later option, zero shutter lag (ZSL): the camera keeps writing RAW frames into a small ring of the last few frames, overwriting the oldest, and the shutter picks the frame closest to the press. This costs constant memory, bandwidth and heat, so it would be a user setting.

Device checks are in [camera-session.md](camera-session.md#device-checks).
