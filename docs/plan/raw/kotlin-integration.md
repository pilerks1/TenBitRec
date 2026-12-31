# RAW Mode: Kotlin Integration

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

Where RAW mode's Kotlin code goes and how it drives the native engine: packages, the frame loop's split between Kotlin and native code, the engine wrapper, background completion and the capture controller. The overall design is in [design.md](design.md); the JNI rules for the Kotlin side are in [native-code.md](native-code.md#kotlin-side).

## Code layout

### Kotlin

| Package | Contents |
| --- | --- |
| `camera/camera2/` | Unchanged role. Gains the capture-result packer that writes the fields the engine needs, because it is pure Camera2 metadata reading. |
| `camera/control/` (new) | `CameraControlCoordinator`, `ExposureHandoff`, `RegionalMeteringPolicy`, the request-backend interfaces (see [../existing-code.md](../existing-code.md#one-backend-interface)), and `CameraSessionManager`, the interface both pipelines' session managers implement ([camera-session.md](camera-session.md#camera-ownership)). Later also `AppAutoExposure` and `AppAutoWhiteBalance` ([../app-ae-wb.md](../app-ae-wb.md)). |
| `camera/camerax/` | The CameraX video mode only. |
| `camera/direct/` (new) | The app-owned Camera2 pipeline for RAW mode: `Camera2RawSessionManager` (device, session, outputs), `Camera2RequestBackend` (the only code that builds and submits RAW-mode requests: preview, photo and recording). The RAW reader itself is native (see Frame loop). |
| `camera/processing/` (exists, [../../engine-android.md](../../engine-android.md#kotlin-side)) | The native engine bridge. `RawProcessingEngine` gains the engine handle and frame-loop control. New: `RawProcessingService` (foreground service), `FrameContractCodec` (packs the frame contract, capture sets and capture results into direct buffers), `RawModeSupport` (the gate), `ProcessingTierSelector` (input and encoder tiers from the probe results). No Compose or ViewModel imports; knows nothing about encoders. |
| `camera/encoding/` (new) | The hand-off consumers. Photos: `StillHeifEncoder` (drives `MediaCodec` and `MediaMuxer`), `StillDngWriter` (drives `DngCreator`), `StillExifBuilder`. Video: `RawVideoEncoder` (video encoder input and muxing) and `RawAudioRecorder` (audio capture and encoding). `RawEncoderCapabilities` describes every encoder RAW mode can use. Future encoders are siblings named by format. |
| `camera/model/` | `RawSettings.kt` exists. New: `RawCaptureConfiguration` holds what a RAW session is built from: the RAW format, RAW size and preview dynamic range. Only changing one of them rebinds. `CaptureConfiguration` stays as it is, for the CameraX video mode only. |
| `camera/encoding/`, continued | `RawOutputCoordinator`: the process-scoped owner of unfinished photos and recordings (see below). |
| `data/storage/` | `MediaStorageManager` (renamed from `RecordingStorageManager`) creates, publishes and deletes the files for photos and RAW recordings ([encoding.md](encoding.md#storage)). |
| `data/calibration/` (new) | Sensor calibration results and their `Codec` ([calibration.md](calibration.md#code)). |
| `ui/camera/state/` | New `RawCaptureController` joins the existing four controllers. |

Renames of existing files that come with this work are listed in [../existing-code.md](../existing-code.md#renames-that-come-with-the-raw-mode-work). They happen in the Camera2 RAW session milestone, when the second pipeline appears.

Only `camera/camerax/` and `camera/direct/` submit requests to a camera, each through its own `CameraRequestBackend`, and only while its mode is active.

### Frame loop

The RAW frame loop runs in native code for photos and video; what it does is in [engine.md](engine.md#capture-input). Kotlin's part is small: it starts and stops the loop, sends each frame's packed capture result in one small call, and receives coarse events. For video the loop writes each developed frame into an encoder buffer Kotlin lent it, because the encoder input APIs (`ImageWriter`, the block model) are Java-only ([encoding.md](encoding.md#video-encoder-audio-and-muxing)). Images and pixels never pass through Kotlin.

The native engine's own layout is in [engine.md](engine.md).

## Kotlin integration

### `RawProcessingEngine`

- Exists for the compatibility report, process-wide and with the one thread for JNI calls. It gains the native handle; the rules are in [native-code.md](native-code.md#kotlin-side).
- **Process-scoped**, not ViewModel-scoped, so a photo keeps processing after the camera screen is gone. The native engine is created on first entry to RAW mode. The ViewModel uses it but never closes it.
- When the engine is idle and the app is in the background (`onTrimMemory(UI_HIDDEN)`), it releases its Vulkan device and pools; it rebuilds them on the next RAW-mode entry. **Idle** means no recording, no queued or running GPU work, no camera image held, *and* no pool buffer lent to Kotlin: a hand-off image still being copied into the encoder, or a RAW buffer still being written by `StillDngWriter`. Kotlin returns each lent buffer with an explicit release call when it's done; the engine counts lent buffers, and teardown waits until the count is zero. Freeing a buffer Kotlin is still reading would crash the app in native code.
- Native → Kotlin callbacks are coarse only: photo finished (id, status, message, hand-off image), queue-state changes, recording events (started, stopped, error, frames dropped), and later one small statistics buffer per measured frame ([../app-ae-wb.md](../app-ae-wb.md#raw-mode)). The photo-finished callback fires only after the native worker has waited on the job's Vulkan fence, so the image is complete when Kotlin reads it.

### Background completion

- **Owner.** `RawOutputCoordinator` is process-scoped, held next to the engine in `TenBitRecApplication`, with its own coroutine scope. It registers every accepted photo, receives the engine's photo-finished events, runs encoding, DNG writing and storage, keeps the count below, and finalizes a recording that is stopping. `RawCaptureController` hands work to it and only observes, so clearing the ViewModel cancels nothing.
- **Photos.** `RawProcessingService` is a foreground service, driven by a Kotlin count of photos in flight from capture to saved file, not by the engine's GPU queue: encoding and DNG writing happen in Kotlin after the engine is done. The count goes up when a photo is registered and down only after the HEIC's `complete()` (and the DNG's, if saved) or the photo's failure. The service starts when the count leaves zero (always while the app is in the foreground, which Android allows) and stops when it returns to zero. Its notification shows how many photos are processing.
- Service type: `mediaProcessing` on API 35+, `dataSync` on API 34 and lower, passed to `startForeground` as the one type for that API level.
- **Time limit (API 35+).** Android limits how long this service type may run and then calls `Service.onTimeout`. The service stops itself at once and reports it. Photos still in flight keep processing while the process lives, and new photos are refused until the queue is empty.
- Manifest: the service declares both types, and the app declares `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROCESSING` and `FOREGROUND_SERVICE_DATA_SYNC`. A missing type permission makes `startForeground` throw a `SecurityException` on API 34+. `POST_NOTIFICATIONS` (API 33+) only controls whether the notification is visible; the service runs either way.
- Pressing Home or leaving the camera screen: queued photos finish. Swiping the app away from Recents: Android or the manufacturer may kill the process, and queued photos are lost.
- **Recording.** Leaving the foreground stops the recording and finalizes the file, as in the CameraX video mode. The service doesn't keep a recording running.

### Aspect and resolution controls

RAW mode uses the same camera screen and `ResolutionControlPanel`. In RAW mode, two of its buttons change from cycling through values to opening a dropdown, built from the same `ChoiceDropdown` as settings:

- **Aspect ratio:** the aspects RAW mode supports. First version: 4:3.
- **Resolution:** the actual output sizes for that aspect, after the encoder's alignment ([frame-contract.md](frame-contract.md#crop-geometry)), such as "4080 × 3060", in place of FHD, QHD and UHD. First version: one entry, the full binned RAW size.

Both lists come from the same code that sets the output size, built from the RAW sizes Android reports for camera 0, so no size is hardcoded for a phone. Aspects that aren't built yet aren't listed. The choices are stored in `RawSettings` and, like the current buttons, can't change while recording. The CameraX video mode's buttons stay as they are.

### Frame rate slider

RAW mode has no frame rate button and no variable range: one slider sets one rate, with the single thumb the CameraX video mode shows in full manual.

- **Highest value:** what the RAW stream can deliver at the chosen format and size, 1 ÷ the slower of its own and the preview's minimum frame duration (`RawStreamCapabilities`).
- **Lowest value:** 1 ÷ the slowest shutter time, or 1 ÷ the longest frame where that is higher (`SENSOR_INFO_EXPOSURE_TIME_RANGE`, `SENSOR_INFO_MAX_FRAME_DURATION`).
- **Full manual exposure:** any value between them, with detents at 24, 30, 48 and 60 where they are in range.
- **The camera's AE, and the priority modes:** only the fixed rates the camera lists (`CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES`) within the same limits, because Android accepts no others there. Leaving full manual moves the slider to the nearest one.
- **The resolution sets the limit, never the other way around.** Choosing another resolution or RAW format moves the slider's top. A rate above the new top drops to it, and choosing a rate never changes the resolution.
- **Locked while recording.** The slider can't be moved, and the shutter slider ends at one frame's length, such as 1/30 s at 30 fps, so a recording has a constant frame rate.

How the rate reaches the camera is in [capture.md](capture.md#request-handler).

### Settings page

The pages exist ([../../app-structure.md](../../app-structure.md#raw-mode-ui)). Their grayed rows light up as the code behind them lands: the output sections with their encoders, the preview's dynamic range with the session check, and each algorithm with its shader.

**Wait For Exposure**, to be added to the video settings, is a switch only RAW mode has, on by default: "Starts the recording once auto exposure fits the frame rate, up to 1 second later". What it does is in [capture.md](capture.md#recording-capture).

### `RawCaptureController`

Joins the existing four controllers, sharing the `CameraViewModel` state flow and `viewModelScope`. It handles photo capture and recording start and stop, builds the capture set and the develop request from `CameraUiState`, submits photos and recordings to `RawOutputCoordinator`, which asks `data/storage` for the files, and exposes its queue and recording state. Sensor controls keep going through `ManualControlsController` and the coordinator, as in the CameraX video mode.

