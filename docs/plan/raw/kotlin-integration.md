# RAW Mode: Kotlin Integration

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

Where RAW mode's Kotlin code goes and how it drives the native engine: packages, the frame loop's split between Kotlin and native code, the engine wrapper, background completion and the capture controller. The overall design is in [design.md](design.md); the JNI rules for the Kotlin side are in [native-code.md](native-code.md#kotlin-side).

## Code layout

### Kotlin

| Package | Contents |
| --- | --- |
| `camera/camera2/` | Unchanged role. `TonemapCurves` calls the native curve functions. Gains `RawCameraSelector` and the capture-result packer that writes the fields the engine needs, because both are pure Camera2 metadata reading. |
| `camera/control/` (new) | `CameraControlCoordinator`, `ExposureHandoff`, `RegionalMeteringPolicy`, and the `CameraRequestBackend` interface (see [../existing-code.md](../existing-code.md#one-backend-interface)). |
| `camera/camerax/` | The CameraX video mode only. |
| `camera/direct/` (new) | The app-owned Camera2 pipeline for RAW mode: `Camera2RawSessionManager` (device, session, outputs), `Camera2RequestBackend`, `Camera2RawCapture` (the photo capture and the recording start and stop request sequences). The RAW reader itself is native (see Frame loop). |
| `camera/processing/` (new) | The native engine bridge: `NativeEngineLibrary` (loading), `ToneCurveFunctions` (curve JNI, used by both pipelines), `RawProcessingEngine` (engine wrapper and frame-loop control), `RawProcessingService` (foreground service), `FrameContractCodec` (packs the frame contract and capture results into direct buffers), `RawModeSupport` (the gate), `ProcessingTierSelector` (input and encoder tiers from the probe results). No Compose or ViewModel imports; knows nothing about encoders. |
| `camera/encoding/` (new) | The hand-off consumers. Photos: `StillHeifEncoder` (drives `MediaCodec` and `MediaMuxer`), `StillDngWriter` (drives `DngCreator`), `StillExifBuilder`. Video: `RawVideoEncoder` (video encoder input and muxing) and `RawAudioRecorder` (audio capture and encoding). `RawEncoderCapabilities` describes every encoder RAW mode can use. Future encoders are siblings named by format. |
| `camera/model/` | Gains `RawSettings.kt`, beside `RecordingSettings.kt`. `CaptureConfiguration` gains the capture mode (CameraX video or RAW). |
| `data/storage/` | `MediaStorageManager` (renamed from `RecordingStorageManager`) creates output entries and file descriptors for photos and recordings with the same `createOutput`/`complete`/`abort` flow. |
| `ui/camera/state/` | New `RawCaptureController` joins the existing four controllers. |

Renames of existing files that come with this work are listed in [../existing-code.md](../existing-code.md#renames-that-come-with-the-raw-mode-work). They happen in the Camera2 RAW session milestone, when the second pipeline appears.

Only `camera/camerax/` and `camera/direct/` submit requests to a camera, each through its own `CameraRequestBackend`.

### Frame loop

The RAW frame loop runs in native code for photos and video ([engine.md](engine.md#capture-input)): a native `AImageReader` receives RAW images, Kotlin sends each frame's packed capture result in one small call, and native code pairs them and runs the engine. For video it writes each developed frame into an encoder buffer Kotlin lent it, because the encoder input APIs (`ImageWriter`, the block model) are Java-only ([encoding.md](encoding.md#video-encoder-audio-and-muxing)). Kotlin starts and stops it and receives coarse events. Images and pixels never pass through Kotlin.

The native engine's own layout is in [engine.md](engine.md).

## Kotlin integration

### `RawProcessingEngine`

- Wraps the native handle, implements `AutoCloseable`, and makes every JNI call on its own single-thread dispatcher, never on main. The handle is zeroed after close.
- **Process-scoped**, not ViewModel-scoped, so a photo keeps processing after the camera screen is gone. It is created lazily on first entry to RAW mode and held next to `StorageManager` and `ErrorReporter` in `TenBitRecApplication`. The ViewModel uses it but never closes it.
- When the engine is idle and the app is in the background (`onTrimMemory(UI_HIDDEN)`), it releases its Vulkan device and pools; it rebuilds them on the next RAW-mode entry. **Idle** means no recording, no queued or running GPU work, no camera image held, *and* no pool buffer lent to Kotlin: a hand-off image still being copied into the encoder, or a RAW buffer still being written by `StillDngWriter`. Kotlin returns each lent buffer with an explicit release call when it's done; the engine counts lent buffers, and teardown waits until the count is zero. Freeing a buffer Kotlin is still reading would crash the app in native code.
- Native → Kotlin callbacks are coarse only: photo finished (id, status, message, hand-off image), queue-state changes, and recording events (started, stopped, error, frames dropped). The photo-finished callback fires only after the native worker has waited on the job's Vulkan fence, so the image is complete when Kotlin reads it.

### Background completion

- **Photos.** `RawProcessingService` is a foreground service, driven by a Kotlin count of photos in flight from capture to saved file, not by the engine's GPU queue: encoding and DNG writing happen in Kotlin after the engine is done. The count goes up on capture and down only after the HEIC's `complete()` (and the DNG's, if saved) or the photo's failure. The service starts when the count leaves zero (always while the app is in the foreground, which Android allows) and stops when it returns to zero. Its notification shows how many photos are processing.
- Service type: `mediaProcessing` on API 35+, `dataSync` on API 34 and lower.
- Manifest: the service declares both types, and the app declares `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROCESSING` and `FOREGROUND_SERVICE_DATA_SYNC`. A missing type permission makes `startForeground` throw a `SecurityException` on API 34+. `POST_NOTIFICATIONS` (API 33+) only controls whether the notification is visible; the service runs either way.
- Pressing Home or leaving the camera screen: queued photos finish. Swiping the app away from Recents: Android or the manufacturer may kill the process, and queued photos are lost.
- **Recording.** Leaving the foreground stops the recording and finalizes the file, as in the CameraX video mode. The service doesn't keep a recording running.

### `RawCaptureController`

Joins the existing four controllers, sharing the `CameraViewModel` state flow and `viewModelScope`. It handles photo capture and recording start and stop, builds the develop request from `CameraUiState`, asks `data/storage` for output descriptors, submits photos and recordings, and exposes queue and recording state. Sensor controls keep going through `ManualControlsController` and the coordinator, as in the CameraX video mode.

