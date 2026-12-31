# RAW Mode: Requests and Capture

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

How RAW mode builds and submits every camera request, and what happens from a press to a finished set of frames: the one request handler, ISO and digital gain, tap to meter, photo capture and recording capture. The session those requests run in, and who owns the camera, are in [camera-session.md](camera-session.md).

## Request handler

`Camera2RequestBackend` (`camera/direct/`, Kotlin) is the only code that submits requests in RAW mode: preview, photo, and recording. It runs on the session's handler thread, so submissions can't overlap.

It holds one state: the current overrides, the metering regions, and whether a recording is running. Every request is built from that whole state:

1. The template: preview, still capture, or record.
2. **RAW mode's own base values,** for everything CameraX would otherwise choose: `CONTROL_MODE_AUTO`, `CONTROL_AE_MODE_ON`, continuous AF (`CONTINUOUS_PICTURE`, or `CONTINUOUS_VIDEO` while recording, where listed), automatic white balance, and `CONTROL_ZOOM_RATIO` 1.0.
3. The overrides from `CameraRequestCompiler`. The compiler sends no AE mode in automatic exposure and no AF mode without a choice; step 2 covers both, and a released override returns to it.
4. The metering regions.
5. The targets, with `STATISTICS_LENS_SHADING_MAP_MODE_ON` and `STATISTICS_HOT_PIXEL_MAP_MODE = true` (a `Boolean` key, gated on `STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES`) on every request that includes RAW, and `CONTROL_CAPTURE_INTENT`.

**Frame rate is one value, and only the overrides carry it.** The request handler never adds or changes a frame rate. The slider is described in [kotlin-integration.md](kotlin-integration.md#frame-rate-slider).

- **While framing, the rate is a maximum.** In full manual, `SENSOR_FRAME_DURATION` is the longer of 1 ÷ the rate and the shutter time. Otherwise `CONTROL_AE_TARGET_FPS_RANGE` is the listed range that ends at the rate and starts lowest, such as 15–30, so the preview and photos can use a longer shutter in dim light.
- **While recording, the rate is fixed and locked.** In full manual, `SENSOR_FRAME_DURATION` is 1 ÷ the rate. Otherwise the range is that rate alone, such as 30–30: the camera's AE keeps the shutter within one frame and raises ISO instead.
- **No shutter is longer than one frame while recording.** The shutter slider ends at 1 ÷ the rate. A longer manual shutter moves to that value when recording starts and stays there afterward.
- **Changing the rate never rebinds, and starting a recording must not pause the preview.** The app rebuilds nothing. Some phones list `CONTROL_AE_TARGET_FPS_RANGE` among their session keys, where Android may reconfigure the camera when the value changes, so the session is created with the framing range as a session parameter. On a phone where the preview still pauses ([device check](camera-session.md#device-checks)), framing uses the fixed range too, and nothing changes when recording starts.
- An exposure handoff sends a temporary frame duration and waits for a result that carries exactly that value. It reaches the camera unchanged, during a recording too, so a few frames may be spaced differently while it runs.

A control change rebuilds the repeating request from this state, so a change during a recording keeps the RAW target. A photo request is built the same way and doesn't replace the repeating one.

**Before a photo or a recording start,** the coordinator sends any control change it is still holding (it normally spaces changes out by about 33 ms), and the capture is submitted only after the request handler has it. So a photo always uses the settings on screen. The shutter and record buttons are disabled during an exposure handoff, like the other controls.

What is reused and what is new is in [../existing-code.md](../existing-code.md#one-backend-interface). This stays in Kotlin: the existing compiler, coordinator and result reading are Kotlin, and so are the session and `TotalCaptureResult`. Moving it to C++ would mean rewriting them for no gain, since only small settings objects are involved, never pixels.

## ISO and digital gain

RAW mode reuses the ISO panel's two sliders. Together they set the total ISO:

```
total ISO    = ISO slider × digital gain slider
digital gain = total ISO ÷ rawIso(requested ISO)
```

`rawIso` is the gain really in the RAW ([calibration.md](calibration.md#missing-gain)). Dividing by it means gain the phone reports but leaves out is added exactly once.

| Slider | In the CameraX video mode | In RAW mode |
| --- | --- | --- |
| Bottom | Sensor ISO, full range | Analog ISO: from the lowest ISO to `SENSOR_MAX_ANALOG_SENSITIVITY`, or lower where calibration finds the RAW stops following ISO sooner. The full range where no limit is known |
| Top | Post-RAW boost, where the camera supports it | Digital gain: 1× to 8×, applied by the engine in stage `3.1`. Always present, because it needs no camera support |

- **Full manual:** both sliders are manual, as today.
- **The camera's AE:** AE picks one total for the preview, its ISO × its post-RAW boost ÷ 100. The sliders show that total split: analog ISO up to the limit, and the rest as digital gain, which can be above 8×. At a total of 1600 and a limit of 400, they show 400 and 4×.
- **Entering manual:** the sliders start from that same split, so brightness doesn't jump. A digital gain above 8× is held until the user moves that slider.
- **The ISP has no say in the digital gain.** `CameraRequestCompiler` sends no post-RAW boost key in RAW mode, so the gain is limited only by its slider. An exposure handoff waits only for the ISO the compiler sent.
- **Separate from the CameraX video mode:** its ISO and boost never carry over to RAW mode, or back ([design.md](design.md#raw-settings)).
- **Every frame carries its own gain.** The digital gain travels as a tag on the capture request and is read back with that frame's result, so in a recording a change lands on the right frame.
- **EXIF ISO** in the HEIC is the total ISO.

**The preview** is made by the ISP, so the engine's gain doesn't reach it. A request has one ISO for the preview and the RAW stream together, and Android makes all of it analog up to the limit. That decides how manual exposure and App AE show the digital gain:

- **ISO slider at the limit:** the compiler requests the total ISO, analog × digital, up to the camera's highest ISO. The ISP shows the full brightness. The RAW stays at the analog limit, and the engine adds the digital gain. On a phone whose RAW does include the extra gain, `rawIso` says so and the engine adds only what is missing.
- **ISO slider below the limit:** the compiler requests the slider's ISO, because a higher one would raise the RAW's analog gain and clip highlights the user chose to keep.
- **Gain the ISO doesn't carry** goes to `CONTROL_POST_RAW_SENSITIVITY_BOOST` where the camera has a range for it. Android applies that key only to processed outputs, never to RAW. What is left makes the preview darker than the photo, until the GPU preview exists ([preview.md](preview.md#gpu-preview-later)).

## Processing controls

RAW mode sends two of its settings as the user chose them: the autofocus override and optical stabilization (`LENS_OPTICAL_STABILIZATION_MODE`). There is no digital stabilization of the preview or the video. The CameraX video mode's other Camera2 overrides aren't offered, because sharpening and noise reduction would change only the preview. Shading correction is never turned off: Android would then report a shading map of all ones. The Lens Shading setting turns the engine's correction off instead.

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

The frame comes from one pipeline depth after the press (typically one to a few frames). Outside a recording there is no continuous RAW stream (App AE and App WB later add periodic RAW metering frames; see [../app-ae-wb.md](../app-ae-wb.md#raw-mode)).

A photo during a recording is a later opportunistic feature ([design.md](design.md#photo-and-video)).

## Recording capture

1. Starting a recording switches the request handler to its recording state, so the repeating request targets the preview and the RAW stream at the fixed frame rate ([Request handler](#request-handler)). Exposure otherwise follows the user's settings, as in the CameraX video mode. With Wait For Exposure on ([setting](kotlin-integration.md#settings-page)), the file begins with the first frame whose result shows the recording's request and an exposure no longer than one frame, so AE's move from a longer shutter isn't recorded. If none arrives within 1 second, the file begins anyway. With it off, the file begins with the first frame of the recording's request. The preview runs on in both cases.
2. Every frame's image and packed result are paired in the native frame loop exactly as for a photo, at depth 3–4 with frame slots ([engine.md](engine.md#structure)).
3. When every frame slot is in use, the frame loop drops and counts the newest frame, so the camera never stalls ([engine.md](engine.md#capture-input)).
4. Each frame reaches the encoder with its sensor timestamp ([encoding.md](encoding.md#video-encoder-audio-and-muxing)).
5. Stopping returns the repeating request to the preview only, which fixes the recording's **last frame**. Every control change during a recording starts a new request sequence, so the handler tracks all of the recording's sequences until each one ends: `onCaptureSequenceCompleted` gives its last frame number, and `onCaptureSequenceAborted` means it produced no frame. The last frame is the highest one reported by any of them. If the session closes instead (app stopped, surface or camera lost), it is the last frame that has both halves by then. Frames up to it finish, within a time limit, and then the file is finalized ([encoding.md](encoding.md#video-encoder-audio-and-muxing)).
6. A recording that ends with no encoded frame is aborted: its file is deleted and the user is told nothing was recorded.

A recording is one capture set from start to stop. Its id is carried in its requests as a tag, and its frames are numbered in order. A frame with any other id is dropped, so a late frame can never enter the next recording.

Pairing failures are handled as for photos. A recording whose results stop arriving for longer than a timeout stops with an error and keeps what was recorded.

Later option, zero shutter lag (ZSL): the camera keeps writing RAW frames into a small ring of the last few frames, overwriting the oldest, and the shutter picks the frame closest to the press. This costs constant memory, bandwidth and heat, so it would be a user setting.

Device checks are in [camera-session.md](camera-session.md#device-checks).
