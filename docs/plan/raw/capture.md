# RAW Mode: Requests and Capture

Status: planned, not implemented. The preview and photo requests, single-frame photos saved as DNG, the ISO and digital gain sliders, the framing frame rate and tap to meter exist and are described in [../../raw-mode.md](../../raw-mode.md).

How RAW mode builds and submits every camera request, and what happens from a press to a finished set of frames: the request handler, digital gain, photo capture and recording capture. The session those requests run in, and who owns the camera, are in [camera-session.md](camera-session.md).

## Request handler

`Camera2RequestBackend` (`camera/direct/`) exists and builds every preview and photo request from its whole state. Recording requests are built the same way, with these additions:

- The record template, with its `CONTROL_CAPTURE_INTENT`. While recording, AF is `CONTINUOUS_VIDEO` where listed.
- `STATISTICS_LENS_SHADING_MAP_MODE_ON` and `STATISTICS_HOT_PIXEL_MAP_MODE = true` (a `Boolean` key, gated on `STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES`) on every request that includes RAW.

**Frame rate is one value, and only the overrides carry it.** The request handler never adds or changes a frame rate. The slider is described in [kotlin-integration.md](kotlin-integration.md#frame-rate-slider).

- **While framing, the rate is a maximum,** as it is today.
- **While recording, the rate is fixed and locked.** In full manual, `SENSOR_FRAME_DURATION` is 1 ÷ the rate. Otherwise the range is that rate alone, such as 30–30: the camera's AE keeps the shutter within one frame and raises ISO instead.
- **No shutter is longer than one frame while recording.** The shutter slider ends at 1 ÷ the rate. A longer manual shutter moves to that value when recording starts and stays there afterward.
- **Changing the rate never rebinds, and starting a recording must not pause the preview.** The app rebuilds nothing. Some phones list `CONTROL_AE_TARGET_FPS_RANGE` among their session keys, where Android may reconfigure the camera when the value changes, so the session is created with the framing range as a session parameter. On a phone where the preview still pauses ([device check](camera-session.md#device-checks)), framing uses the fixed range too, and nothing changes when recording starts.
- An exposure handoff sends a temporary frame duration and waits for a result that carries exactly that value. It reaches the camera unchanged, during a recording too, so a few frames may be spaced differently while it runs.

A control change rebuilds the repeating request from this state, so a change during a recording keeps the RAW target.

**Before a recording start,** as before a photo today, the coordinator sends any control change it is still holding, and the capture is submitted only after the request handler has it. The record button is disabled during an exposure handoff, like the other controls.

## ISO and digital gain

The sliders, the split and what the preview requests exist ([../../raw-mode.md](../../raw-mode.md#controls)). What the engine applies:

```
total ISO    = ISO slider × digital gain slider
digital gain = total ISO ÷ rawIso(requested ISO)
```

`rawIso` is the gain really in the RAW ([calibration.md](calibration.md#missing-gain)). Dividing by it means gain the phone reports but leaves out is added exactly once. Where calibration finds the RAW stops following ISO sooner than the analog limit, the ISO slider ends there instead.

- **Every frame carries its own gain,** as photos already do. The digital gain travels as a tag on the capture request and is read back with that frame's result, so in a recording a change lands on the right frame.
- **EXIF ISO** in the HEIC is the total ISO.

On a phone whose RAW does include gain above the limit, `rawIso` says so and the engine adds only what is missing.

**What each request sends in manual exposure.** While framing, only the preview runs, and it gets the total ISO. A request that includes RAW must keep the RAW's analog gain as the user set it:

- **Recording:** the preview and the RAW come from the same frames, so one ISO serves both. With the ISO slider at the limit and gain of 1× or more, that is still the total, because the RAW stays at the limit. With a lower ISO or gain below 1×, it is the analog ISO, and the preview's brightness changes when recording starts, until the GPU preview exists ([preview.md](preview.md#gpu-preview-later)).

## Photo capture

Exists for one frame and a DNG, from the press to the saved file ([../../raw-mode.md](../../raw-mode.md#photos)). A photo is a capture set ([frame-contract.md](frame-contract.md#captureset-per-photo-or-recording)); in the first version it always has one frame. What developing it adds:

- Room for the whole set is reserved in the engine, not only in the frame loop, and a set's requests are submitted together.
- When every frame in the set has been paired or has failed, the set becomes one photo job: the frame loop builds the descriptors and hands images and descriptors to the engine ([engine.md](engine.md)).
- The number of photos in progress is limited by the engine's queue budget, instead of two.
- When a session closes, photos that already have both halves keep processing, and the background count goes down for the rest.

Outside a recording there is no continuous RAW stream (App AE and App WB later add periodic RAW metering frames; see [../app-ae-wb.md](../app-ae-wb.md#raw-mode)). A photo during a recording is a later opportunistic feature ([design.md](design.md#photo-and-video)).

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
