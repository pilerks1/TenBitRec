# Compatibility Report: Camera Probe

Status: planned, not implemented. Later work: nothing in the first versions of the report or of RAW mode depends on it. What the app does until it exists is in [compatibility-report.md](compatibility-report.md#kinds-of-entries).

Every compatibility check that needs live frames, so the report has to take the camera for itself. Everything that can be answered without opening the camera is in [compatibility-report.md](compatibility-report.md) and the docs it lists.

## Taking the camera

- **When:** the user starts it from the compatibility screen, and it runs again only on request. It never runs at launch.
- **Release first:** the active pipeline gives the camera up through `CameraSessionManager.deactivate()` ([raw/camera-session.md](raw/camera-session.md#camera-ownership)), and the probe opens it only once the close is confirmed. Today the CameraX session can stay bound while the compatibility screen is open, so this step is new. Going back to the camera screen binds again through the normal path.
- **Interruption:** leaving the screen, backgrounding the app or another app taking the camera cancels the probe, releases everything it opened, and keeps the finished results, marked incomplete.
- **Results** are saved with the report's tests, under the GPU key ([compatibility-report.md](compatibility-report.md#cache-keys)), because the zero-copy results depend on the GPU driver.
- **Code:** `data/compatibility/`: `CameraProbe.kt` (ownership, order, cancellation), `RawCaptureProbe.kt` (through the real `camera/direct/` code), `CameraXProbe.kt` (through the real CameraX session code).

## RAW capture

Opens the RAW session, takes one photo with default settings, writes a DNG to app-private storage, and closes.

| Entry | What is recorded | Call |
| --- | --- | --- |
| Session | Preview + RAW accepted and created for each preview dynamic range, time taken; then preview only, a preview + RAW photo, and repeating preview + RAW each work in it | `CameraDevice.isSessionConfigurationSupported` (works from API 29, so it fills the entry that is Not Reported below API 35), `createCaptureSession` |
| Templates | Still capture, record and manual requests can be created | `CameraDevice.createCaptureRequest` |
| RAW image | Format, size, planes, pixel stride, row stride and padding | `AImage_getPlaneRowStride`, `AImage_getPlanePixelStride` |
| Pairing | Image and result timestamps match; failed captures, lost buffers, captures left without a partner | `AImage_getTimestamp`, `SENSOR_TIMESTAMP`, `onCaptureFailed`, `onCaptureBufferLost` |
| Latency | Shutter to result and shutter to image | `SystemClock.elapsedRealtimeNanos` around the callbacks |
| Lens | The active physical camera, which should be the default lens | `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID` |
| Frame descriptor values | One sample of every field in [Capture result keys](raw/compatibility-tab.md#capture-result-keys) | `TotalCaptureResult.get` |
| White balance consistency | `SENSOR_NEUTRAL_COLOR_POINT` against 1 ÷ `COLOR_CORRECTION_GAINS`, and the two greens against each other | Same result |
| Black level | Dynamic level against the static pattern and the optical black regions | Same result, and the RAW plane |
| DNG | Written, size, time | `DngCreator.writeByteBuffer` |

## Zero-copy input on real camera buffers

The final answer for input tiers 1 and 2 ([raw/engine.md](raw/engine.md#input-tiers)). It repeats the import and checksum steps of the [synthetic test](raw/compatibility-gpu.md#zero-copy-input) on a live image, for each RAW format, because the camera may allocate its buffers with a different layout or in a different kind of memory.

| Entry | Call |
| --- | --- |
| The reader is created with GPU read usage and the camera accepts it | `AImageReader_newWithUsage` |
| Tier 1: the image's hardware buffer imports, and the shader reads its raw values | `AImage_getHardwareBuffer`, then the synthetic test's steps |
| Tier 2: the plane address is aligned and imports | `AImage_getPlaneData`, then the synthetic test's steps |
| GPU and CPU see the same values, over several frames | Checksum on both sides |
| Input tier chosen | `ProcessingTierSelector` |

## Sustained RAW stream

Preview + RAW repeating requests at 30 and 60 fps, for each format at its largest size whose minimum frame duration allows the rate, for a few seconds each: delivered frame rate, dropped frames, lost buffers, and thermal status before and after. A 10-minute run stays a device check ([raw/camera-session.md](raw/camera-session.md#device-checks)).

## Throughput

Develops the RAW frames the probe captured, with the real kernels. GPU times come from timestamp queries (`vkCmdWriteTimestamp`, `vkGetQueryPoolResults`), or from the CPU clock around the fence where timestamps aren't supported.

| Entry | How |
| --- | --- |
| Time per dispatch and in total; megapixels per second | Median after a short warm-up |
| Estimated video frame rate, without the encoder | 1 ÷ total time |
| Slowdown under load, and thermal status | The last second of a 5-second run against the first; `PowerManager.getCurrentThermalStatus` |
| Longest submission, against the driver's timeout; peak engine memory | Largest single batch ([raw/engine.md](raw/engine.md#structure)); `vmaCalculateStatistics` |
| Copy-in time per RAW format (input tier 3) | `memcpy` from the camera's plane into an engine pool buffer |
| Math speed, 32-bit and 16-bit float | Small kernel: long multiply-add chains |
| Memory and shared memory (LDS) speed | Small kernels: storage buffer read, write and copy; workgroup reads and writes |

## CameraX

| Entry | Call |
| --- | --- |
| Recording resolution CameraX really picks for each option at 16:9 and 4:3, per codec and dynamic range | Bind preview and video through the real session code, then `VideoCapture.resolutionInfo` |
| Preview resolution beside each one | `Preview.resolutionInfo` |
| Highest bitrate really reached per codec, and whether the request was capped | `Recorder.Builder.setTargetVideoEncodingBitRate`, a short temporary recording, then `MediaMetadataRetriever.extractMetadata(METADATA_KEY_BITRATE)` |

The measured maximum feeds the bitrate rules in `camera/model/`, so the bitrate field can gray values above it, following the app's grayed-not-hidden policy.
