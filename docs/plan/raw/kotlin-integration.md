# RAW Mode: Kotlin Integration

Status: planned, not implemented. The frame loop, `FrameContractCodec`, `StillDngWriter`, `RawOutputCoordinator` and `RawCaptureController` exist for single photos ([../../raw-mode.md](../../raw-mode.md#photos)). The rest of this doc doesn't exist in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

Where RAW mode's Kotlin code goes and how it drives the native engine: packages, the frame loop's split between Kotlin and native code, the engine wrapper, background completion and the capture controller. The overall design is in [design.md](design.md); the JNI rules for the Kotlin side are in [native-code.md](native-code.md#kotlin-side).

## Code layout

### Kotlin

| Package | Contents |
| --- | --- |
| `camera/camera2/` | Unchanged role. Gains the capture-result packer that writes the fields the engine needs, because it is pure Camera2 metadata reading. |
| `camera/control/` (exists) | Later also `AppAutoExposure` and `AppAutoWhiteBalance` ([../app-ae-wb.md](../app-ae-wb.md)). |
| `camera/camerax/` | The CameraX video mode only. |
| `camera/direct/` (exists) | Gains recording requests. |
| `camera/processing/` (exists, [../../engine-android.md](../../engine-android.md#kotlin-side)) | The native engine bridge. New: the engine and encoder checks in `RawModeSupport` (the gate, which exists), `ProcessingTierSelector` (input and encoder tiers from the probe results). No Compose or ViewModel imports; knows nothing about encoders. |
| `camera/encoding/` (exists) | The hand-off consumers. Photos: `StillDngWriter` (exists), `StillHeifEncoder` (drives `MediaCodec` and `MediaMuxer`), `StillExifBuilder`. Video: `RawVideoEncoder` (video encoder input and muxing) and `RawAudioRecorder` (audio capture and encoding). `RawEncoderCapabilities` describes every encoder RAW mode can use. Future encoders are siblings named by format. |
| `camera/model/` | `RawSettings.kt` exists. New: `RawCaptureConfiguration` holds what a RAW session is built from: the RAW format, RAW size and preview dynamic range. Only changing one of them rebinds. `CaptureConfiguration` stays as it is, for the CameraX video mode only. |
| `camera/encoding/`, continued | `RawOutputCoordinator` (exists for photos): the process-scoped owner of unfinished photos and recordings (see below). |
| `data/storage/` | `MediaStorageManager` gains the files of RAW recordings ([encoding.md](encoding.md#storage)). |
| `data/calibration/` (new) | Sensor calibration results and their `Codec` ([calibration.md](../../calibration.md#code)). |
| `ui/camera/state/` | `RawCaptureController` (exists for photos) gains recording. |

Only `camera/camerax/` and `camera/direct/` submit requests to a camera, each through its own `CameraRequestBackend`, and only while its mode is active.

### Frame loop

The RAW frame loop runs in native code for photos and video; what it does is in [engine.md](engine.md#capture-input). Kotlin's part is small: it starts and stops the loop, sends each frame's packed capture result in one small call, and receives coarse events. For video the loop writes each developed frame into an encoder buffer Kotlin lent it, because the encoder input APIs (`ImageWriter`, the block model) are Java-only ([encoding.md](encoding.md#video-encoder-audio-and-muxing)). Images and pixels never pass through Kotlin.

The native engine's own layout is in [engine.md](engine.md).

## Kotlin integration

### `RawProcessingEngine`

- Exists, process-wide, with the engine's handle and the one thread for JNI calls ([../../engine-android.md](../../engine-android.md#kotlin-side)).
- **Process-scoped**, not ViewModel-scoped, so a photo keeps processing after the camera screen is gone. The native engine is created on first entry to RAW mode. The ViewModel uses it but never closes it.
- The engine frees its Vulkan device and pools when the app is out of sight and nothing uses them ([../../engine-android.md](../../engine-android.md#kotlin-side)). A recording must count as a user too, until its last frame is encoded.
- Native → Kotlin callbacks are coarse only: photo finished (id, status, message, hand-off image), queue-state changes, recording events (started, stopped, error, frames dropped), and later one small statistics buffer per measured frame ([../app-ae-wb.md](../app-ae-wb.md#raw-mode)). The photo-finished callback fires only after the native worker has waited on the job's Vulkan fence, so the image is complete when Kotlin reads it.

### Background completion

- **Owner.** `RawOutputCoordinator` is process-scoped, held next to the engine in `TenBitRecApplication`, with its own coroutine scope. It registers every accepted photo, receives the engine's photo-finished events, runs encoding, DNG writing and storage, keeps the count below, and finalizes a recording that is stopping. `RawCaptureController` hands work to it and only observes, so clearing the ViewModel cancels nothing.
- **Photos** exist: the queue and its foreground service are in [../../raw-mode.md](../../raw-mode.md#photo-queue).
- **Recording.** Leaving the foreground stops the recording and finalizes the file, as in the CameraX video mode. The service doesn't keep a recording running.

### Aspect and resolution controls

The two menus exist with one choice each. The size one will list the actual output sizes for the aspect, after the encoder's alignment ([frame-contract.md](frame-contract.md#crop-geometry)).

Both lists come from the same code that sets the output size, built from the RAW sizes Android reports for camera 0, so no size is hardcoded for a phone. Aspects that aren't built yet aren't listed. The choices are stored in `RawSettings` and, like the current buttons, can't change while recording. The CameraX video mode's buttons stay as they are.

### Frame rate slider

The slider exists ([../../raw-mode.md](../../raw-mode.md#controls)). While recording it is locked, and the shutter slider ends at one frame's length, such as 1/30 s at 30 fps, so a recording has a constant frame rate. Choosing another resolution or RAW format, once there are several, moves the slider's top: a rate above it drops to it, and choosing a rate never changes the resolution.

**Preview frame rates follow the resolution too.** A RAW size with a faster stream unlocks the faster preview ranges. There is no "last choice wins": as with stabilization in the CameraX video mode, neither setting ever changes the other. A size that can't run the chosen preview rate is grayed until the rate is lowered or set to Auto.

How the rate reaches the camera is in [capture.md](capture.md#request-handler).

### Settings page

The pages exist ([../../app-structure.md](../../raw-mode.md#buttons-and-settings)). Their grayed rows light up as the code behind them lands: the output sections with their encoders, and each algorithm with its shader.

**Wait For Exposure**, to be added to the video settings, is a switch only RAW mode has, on by default: "Starts the recording once auto exposure fits the frame rate, up to 1 second later". What it does is in [capture.md](capture.md#recording-capture).

### `RawCaptureController`

Joins the existing four controllers, sharing the `CameraViewModel` state flow and `viewModelScope`. It handles photo capture and recording start and stop, builds the capture set and the develop request from `CameraUiState`, submits photos and recordings to `RawOutputCoordinator`, which asks `data/storage` for the files, and exposes its queue and recording state. Sensor controls keep going through `ManualControlsController` and the coordinator, as in the CameraX video mode.

