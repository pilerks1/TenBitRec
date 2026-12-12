# RAW Still Pipeline (GPU ISP) — Architecture Plan

Status: planned, not implemented. Updated 2026-12-12.

This document is the target architecture for RAW still capture. [architecture.md](architecture.md) describes the code as it exists. As each part of this plan lands, move its rules into `architecture.md` and delete them here. When this file is empty, remove it.

## Goal

Add a RAW still mode to TenBitRec:

1. Camera2 captures a RAW frame of what the preview shows when the shutter is pressed.
2. A C++ engine develops it on the GPU (Vulkan compute) using the user's curve and output settings.
3. The engine encodes it with the phone's hardware encoder, writes the container, and saves the file.

The still mode has **no grading sliders**. Its only controls are the existing sensor controls: zoom, resolution, shutter, ISO, focus, white balance, and so on. The look comes from the same curve settings (`GammaSettings`) that video uses. Software encoding and RAW video are future work, and the engine is designed so it can host both.

## Decisions at a glance

| Area | Decision |
| --- | --- |
| App, UI, camera control, storage location | Kotlin |
| Develop, encode, container writing, file writing | C++20 engine (NDK) |
| GPU | Vulkan compute |
| Shaders | Slang, compiled to SPIR-V at build time |
| Camera API in still mode | Camera2 only. No CameraX in the still path |
| Camera API in video mode | CameraX (unchanged) |
| Request, result and telemetry code | Shared by both modes through one backend interface |
| Curve math | Moves to C++. Kotlin calls it for video when settings change |
| Live preview | Camera ISP preview with the same curve and dynamic range as the output (best-effort WYSIWYG) |
| RAW input | Copy path by default; zero-copy import is a later opportunistic goal |
| Encoder output | Buffer input (GPU converts to YUV, CPU copies); surface input is a later optimization |
| Output formats | Whatever the device's encoders report: HEIC, 8- or 10-bit, SDR, HLG or PQ |
| Engine lifetime | Process-scoped, lazily created, kept alive by a foreground service while work is queued |
| Desktop | Standalone harness for debugging on a PC. Not part of the APK |
| ABI | `arm64-v8a` |

## Code layout

### Native (`engine/`, a top-level CMake project)

The engine is its own CMake project at the repository root, so the Android build and the desktop build use the same source tree. Gradle points `externalNativeBuild` at `engine/CMakeLists.txt`.

```
engine/
  CMakeLists.txt
  core/        portable C++: Vulkan device, memory, pass graph, tiling, job queue,
               frame contract, curves, DNG read/write, EXIF/TIFF, HEIF container writer
  shaders/     Slang sources, compiled to SPIR-V by CMake for both targets
  android/     JNI bridge, AImageReader capture input, AMediaCodec encode,
               file descriptor output, Android logging
  desktop/     harness executable (DNG in, PNG/EXR out)
```

`core/` must not include Android or JNI headers. `android/` and `desktop/` are thin platform layers around it.

### Kotlin

| Package | Contents |
| --- | --- |
| `camera/camera2/` | Unchanged role: metadata, request compilation, frame metadata, result reading. `TonemapCurves` now calls the native curve functions. Gains the frame-descriptor builder, because that is pure Camera2 metadata reading. |
| `camera/control/` (new) | Backend-neutral control: `CameraControlCoordinator` and `ExposureHandoff` (moved from `camerax/`), and the `CameraRequestBackend` interface. |
| `camera/camerax/` | CameraX session, recording, and `CameraXRequestBackend`. Video mode only. |
| `camera/rawstill/` (new) | Camera2 still session manager, `Camera2RequestBackend`, shutter capture sequence. Still mode only. |
| `engine/` (new package root) | JNI declarations, `StillProcessingEngine` (Kotlin wrapper), `StillProcessingService` (foreground service), native curve bridge. No camera, Compose or ViewModel imports. |
| `data/storage/` | Creates output entries and file descriptors for stills, using the same `createOutput`/`complete`/`abort` flow as recordings. |
| `ui/camera/state/` | New `StillCaptureController` joins the existing four controllers. |

Layer rules:

- `camera/camera2/` may call the `engine/` curve bridge. It still must not import CameraX, Compose or ViewModels.
- Only `camera/camerax/` and `camera/rawstill/` submit requests to a camera, each through its own `CameraRequestBackend`.
- `engine/` knows nothing about Camera2 objects. It receives packed descriptors and Surfaces/descriptors only.

## Camera2 still mode and code reuse

### What is reused

These are already backend-neutral and are used by both modes unchanged:

- `CameraCatalog`, `CameraCapabilitiesReader`, `CameraCapabilities`
- `CameraRequestCompiler` and `CameraRequestOverrides` (manual exposure, focus, WB, FPS, mode overrides, tonemap)
- `CameraFrameMetadata` and `CameraResultReader` (they wrap a Camera2 `TotalCaptureResult`, with generations)
- `TelemetryCoordinator`, `StatsManager`, `ThermalManager` (fed `CameraFrameMetadata`)
- `ExposureHandoff` result matching and the exposure/FPS calculations
- The 33 ms drag coalescing and serialization in `CameraControlCoordinator`

### What changes

`CameraControlCoordinator` currently holds a concrete `CameraXRequestBackend` and CameraX `MeteringPoint`s. It moves to `camera/control/` and talks to an interface instead:

```kotlin
interface CameraRequestBackend {
    val generation: Long
    suspend fun apply(overrides: CameraRequestOverrides)   // replace the whole app-owned key set
    fun setZoomRatio(ratio: Float)                          // immediate, newest wins
    suspend fun applyMetering(target: MeteringTarget, flags: Int)
    suspend fun cancelMetering()
    suspend fun setLowLightBoost(enabled: Boolean)
    fun detach()
}
```

- `MeteringTarget` is a backend-neutral point in normalized, sensor-oriented coordinates. The preview already creates points with `SurfaceOrientedMeteringPointFactory`, so the CameraX backend converts back to a `MeteringPoint` with no behavior change.
- `CameraXRequestBackend` implements the interface as it works today.
- `Camera2RequestBackend` owns the repeating request. Every change rebuilds it from the template, the current overrides, `CONTROL_ZOOM_RATIO`, and the 3A regions, then calls `setRepeatingRequest`. Because it is rebuilt from scratch every time, "replace the whole key set" holds by construction.
- Metering in Camera2: the regions go into the repeating request, and a one-shot capture fires `CONTROL_AF_TRIGGER` and `CONTROL_AE_PRECAPTURE_TRIGGER` (the work CameraX's `startFocusAndMetering` does today). This is the largest piece of new control code.
- Low-light boost in Camera2 is the AE mode `ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY` (API 35+), where the device lists it.
- The submission policy rules in `architecture.md` (cache invalidation on failure, no unbounded retry, generation checks, exposure handoffs) apply to both backends unchanged.

### Session and lifecycle

- `CameraBindingController` gains a capture mode (video or still) in the session configuration. A mode change is a session change: the CameraX use cases are unbound and **the device is confirmed closed** (`CameraInfo.cameraState` reaches `CLOSED`) before Camera2 opens it, and the reverse. Opening before close completes would fail with camera-in-use.
- The rebind rule is the same as today: rebind only when the session configuration differs. In still mode that means RAW size, preview dynamic range, or camera.
- Mode switches take a camera close and reopen (roughly half a second to a second). The UI covers the preview during the switch.
- `Camera2RawSessionManager` opens the `CameraDevice`, creates the session (preview output + RAW output), and runs Camera2 callbacks on its own handler thread, never on main. Each capture result is wrapped in `CameraFrameMetadata` and given to `CameraResultReader` and `TelemetryCoordinator`, exactly as the CameraX repeating-capture callback does now.
- Lifecycle stop closes the Camera2 session and ends the generation, as CameraX does. Queued photos keep processing (see Background completion).

### Rotation

Rotation must stay as smooth as it is now, and it does, for the same reasons:

- `MainActivity` handles orientation config changes itself, so the Activity and ViewModel survive and nothing rebinds.
- The still-mode preview uses the `Viewfinder` composable from `camera-viewfinder-compose`, the Camera2-facing sibling of the `CameraXViewfinder` the app uses now (the app already uses its `MutableCoordinateTransformer`). It applies the preview transform without touching the camera session.
- Rotation only updates the orientation recorded for the next shutter press. The engine never renders to the screen, so it has no swapchain to rebuild.

### Shutter

1. The shutter submits one capture with the preview and RAW targets, built from the same overrides as the repeating request plus `CONTROL_CAPTURE_INTENT_STILL_CAPTURE`. In manual exposure the capture uses exactly the preview's values; in auto it uses the converged AE.
2. The RAW image arrives in the engine's `AImageReader` (see Capture input). The `TotalCaptureResult` arrives in Kotlin, which builds the frame descriptor and submits it with the develop request.
3. The engine pairs image and descriptor by sensor timestamp. If either side fails (`onCaptureFailed`, buffer lost), the other is dropped and the failure is reported.

The default is capture-on-press, so the frame comes from one pipeline depth after the press. See Open questions about zero shutter lag.

## Live preview (best-effort WYSIWYG)

The preview is the camera ISP's preview stream. It is not rendered by the engine. It is configured to match the output as closely as the hardware allows:

| Still output setting | Preview stream |
| --- | --- |
| SDR (8- or 10-bit) | SDR profile, BT.709 curve from the same `GammaSettings` |
| 10-bit HLG | HLG10 profile, HLG curve |
| 10-bit PQ (e.g. 1000 or 2000 nit peak) | HDR10 profile, PQ curve with the same peak limit |

- The curve sent as `TONEMAP_CURVE` is computed by the same C++ curve code the engine uses, so tone matches. HDR headroom uses the existing `HdrBrightnessManagement`.
- Where the device lacks the matching preview profile, the existing video-mode preview rules apply (nothing silently replaced; unsupported options shown grayed).
- What will not match: the ISP's demosaic, color matrix, noise reduction and sharpening differ from the engine's. This is the "best effort" part.
- A later option: when the device offers a RAW stream small enough to run at preview rate, the engine could render a true GPU preview into a `SurfaceView`. That is not in the first version, and would bring back swapchain handling.

## Curves move to C++

- The curve math in `TonemapCurves` (BT.709, HLG, PQ with BT.2390 EETF or hard clip, Apple Log, AE grey point anchoring) is ported to `engine/core/`. It is stateless and needs no Vulkan device.
- Kotlin calls it through a JNI function that takes the packed `GammaSettings` and point count and returns the point array. `TonemapCurves` keeps its single-entry cache, so for video this runs only when the curve settings or the point count change, never per frame.
- The engine uses the same functions to build its curve LUT, and the desktop harness can call them directly.
- Consequence: video mode now needs the native library. It is loaded off the main thread during startup, next to the preferences preload, so it does not lengthen launch.
- The curve's input domain is the same as today: scene-linear, 1.0 at sensor clip. The engine has to feed the curve that domain. The exact color pipeline is a later spec.

## Frame contract

The engine has one input contract, used the same way on the phone and on the desktop. It has two parts: what the sensor delivered, and what to do with it. Together, the sensor parts are exactly what a DNG holds. The engine's DNG writer and DNG reader share one tag table, so a DNG saved on the phone and loaded on the desktop gives the same descriptor.

### `SensorProfile` (static, sent once per camera session)

From `CameraCharacteristics`:

- Camera id, sensor orientation, facing
- Pixel array, active array (normal and maximum-resolution), pre-correction active array
- CFA arrangement (RGGB, GRBG, GBRG, BGGR, mono), and quad-Bayer/maximum-resolution capability
- Static black level pattern, white level
- Reference illuminants 1 and 2; color matrices 1/2; forward matrices 1/2; calibration transforms 1/2
- Whether lens shading is already applied to RAW (`SENSOR_INFO_LENS_SHADING_APPLIED`)
- Lens intrinsics and distortion, where reported
- Device make and model, for EXIF

### `FrameDescriptor` (per capture)

From the RAW image and its `TotalCaptureResult`:

- Descriptor version, capture id, camera session generation, sensor timestamp
- Image layout: width, height, row stride, pixel format (RAW16, RAW10, RAW12, unpacked to 16-bit by the copy path), sensor pixel mode (default or maximum resolution)
- Crop: `SCALER_RAW_CROP_REGION` where available (API 34+), else the zoom ratio and crop region, so the output matches the preview's field of view
- Levels: dynamic black level per CFA channel, dynamic white level (falling back to the static values)
- Lens shading map: size and 4-channel gains (requires `STATISTICS_LENS_SHADING_MAP_MODE_ON` in the still request)
- White balance: as-shot neutral, color correction gains and transform, the requested WB mode and CCT/tint
- Noise profile (scale and offset per CFA channel)
- Exposure: sensitivity, post-RAW sensitivity boost, exposure time, frame duration, aperture, focal length, focus distance
- Hot pixel map, where reported
- Output orientation (sensor orientation combined with device rotation at the shutter press)
- Wall-clock capture time and time zone offset, for EXIF

### `DevelopRequest` (per capture)

The user's intent at the shutter press:

- Curve settings (packed `GammaSettings`)
- Output: encoder name, container, bit depth, transfer (SDR/HLG/PQ), primaries, quality
- Save DNG: yes or no
- Location: optional, later
- File descriptors for the output (and DNG, if saved), created by Kotlin

### How it crosses JNI

Kotlin packs the profile, descriptor and request into one direct `ByteBuffer` with a version and a fixed header, then offsets to the variable-size parts (shading map, hot pixel map). C++ parses it into its structs. There is one call per capture; no per-key calls.

## Capture input (copy path)

- The engine owns the RAW `AImageReader` and gives Kotlin its Surface (`ANativeWindow_toSurface`) for the session's output configuration. Pixels never pass through Kotlin.
- On each image (on an engine thread), the engine copies the plane into a buffer from its own pool and releases the image immediately, so the camera's buffer queue never stalls on processing.
- The pool buffers are host-visible Vulkan buffers. On a phone's unified memory, the GPU reads them directly, so this one copy is the only copy.
- Zero-copy import (`VK_ANDROID_external_memory_android_hardware_buffer`) is a later goal. RAW buffers usually come in an implementation-defined format that Vulkan can't read as raw data, so it may never apply on some devices.

## Engine

### Structure

- A graph of Vulkan compute passes. Each pass declares its inputs, outputs and **halo** (how many neighboring pixels it reads), so the scheduler can cut the image into tiles with enough overlap.
- Global operations (histograms, statistics, pyramid-based tone mapping) run on a downscaled copy first; full-resolution tiles then read those results.
- Spatial parameters are in units relative to image size, not pixels, so a downscaled run matches the full-size run.
- Full-resolution intermediates are never held whole. The only full-size buffers are the RAW input and the final YUV output for the encoder.
- A persistent `VkPipelineCache` on disk keeps device re-creation fast.

### Job queue and backpressure

- One job per shutter press: RAW + descriptor + request → develop → encode → write → done.
- Jobs run in order on one GPU queue. The develop for the next job can overlap the encode of the previous one.
- The queue has a **byte budget**, not a count, because a 50 MP RAW is about 4× a 12 MP one. The budget covers queued RAW buffers plus the engine's working memory.
- Kotlin sets the budget at session start: the smaller of the user's choice (later, in Settings) and a default fraction of total RAM, tuned on device. The engine refuses new captures past the budget instead of growing.
- On `onTrimMemory` (`RUNNING_LOW` or worse), the budget shrinks to the jobs already queued.
- When the queue is full, the shutter shows a busy state. The UI reads a small queue-state flow (jobs queued, bytes used, full or not), updated when jobs enter or leave, not per frame.
- Later option: spill queued RAWs to app-private storage when memory is full, to allow longer bursts.

### Output and encode

- Kotlin lists the available encoders with `MediaCodecList` (Java-only on most supported API levels): HEIC image encoders (`image/vnd.android.heic`) and HEVC encoders usable for tiles. Their profiles give the supported bit depths (Main = 8-bit, Main10 = 10-bit). The chosen codec name and settings go in the develop request, and C++ creates it with `AMediaCodec_createCodecByName`.
- Options the device doesn't report are shown grayed, like the video codec options. The app doesn't limit what the hardware offers.
- 8-bit can only be SDR. 10-bit can be SDR, HLG or PQ.
- The GPU's last pass converts to YUV (NV12 for 8-bit, P010 for 10-bit) with the matrix and range the engine chooses, written straight into a host-visible buffer. The CPU then copies tiles into the codec's input buffers. Doing the RGB→YUV step on the GPU means the encoder never converts color, so it can't do it differently. Feeding the encoder through its input surface is a later optimization.
- HEIC stores large images as a grid of tiles (usually 512×512). The HEIC encoder produces the tiles itself; with a plain HEVC encoder the engine feeds the tiles as frames.

### Container, EXIF and DNG writing (C++)

The hardware encoder only produces a compressed HEVC stream. It does not write the HEIF file, EXIF or color tags. The engine writes them:

- **HEIF writer** (`core/`): ISOBMFF boxes for the tile grid, `hvcC`, image size, rotation (`irot`), the color box (`colr` nclx: primaries, transfer, matrix, range), the EXIF item, and a thumbnail.
- **EXIF writer**: exposure, ISO, aperture, focal length, make/model, date/time, orientation, and later GPS. It shares TIFF code with the DNG writer.
- **DNG writer**: an uncompressed Bayer DNG built from `SensorProfile` + `FrameDescriptor` + RAW. It is written before developing when DNG save is on.
- The engine writes to file descriptors from Kotlin (`createOutput` in `data/storage/`). Kotlin picks the location, handles permissions and file naming, and finalizes or deletes the entry when the engine reports completion.

### How 10-bit and HDR stills work

A 10-bit image tagged SDR looks the same as an 8-bit one, with finer steps (less banding). What makes an image display as HDR is its transfer function and primaries in the `colr` box: HLG or PQ with BT.2020 tell the viewer to show values brighter than SDR white. Whether a given gallery app shows an HLG/PQ HEIC as HDR varies by app and Android version, so check it on device. Gain maps (an SDR image plus a map that brightens it on HDR screens) are a future feature.

### Vulkan device loss

- `VK_ERROR_DEVICE_LOST` ends the device. The engine destroys it and creates a new one, keeping the queued RAW buffers (they are host memory).
- The job that was running is retried once. If it fails again, it fails.
- Every device loss and every failed job is reported through `ErrorReporter` under new issue codes (`STILL_PROCESSING` for failed jobs; `GPU_DEVICE_LOST` for device loss).
- Fallback (recommended): when a job fails and DNG save was off, the engine writes the DNG anyway, so the shot is not lost. The report says this happened.

## Kotlin integration

### `StillProcessingEngine`

- Wraps the native handle, implements `AutoCloseable`, and makes every JNI call on its own single-thread dispatcher, never on main. The handle is zeroed after close.
- **Process-scoped**, not ViewModel-scoped, so a photo keeps processing after the camera screen is gone. It is created lazily on first entry to still mode and held next to `StorageManager` and `ErrorReporter` in `TenBitRecApplication`. The ViewModel uses it but never closes it.
- When the queue is empty and the app is in the background (`onTrimMemory(UI_HIDDEN)`), the engine releases its Vulkan device and pools; it rebuilds them on the next still-mode entry.
- Native → Kotlin callbacks are coarse only: job finished (id, status, message), and queue-state changes.

### Background completion

- `StillProcessingService` is a foreground service. It starts when the first job is queued (always while the app is in the foreground, which Android allows) and stops when the queue empties. Its notification shows how many photos are processing.
- Service type: `mediaProcessing` on API 35+, `dataSync` on API 34 and lower.
- Pressing Home or leaving the camera screen: queued photos finish. Swiping the app away from Recents: Android or the manufacturer may kill the process, and queued photos are lost.

### `StillCaptureController`

Joins the existing four controllers, sharing the `CameraViewModel` state flow and `viewModelScope`. It handles the shutter, builds the develop request from `CameraUiState`, asks `data/storage` for output descriptors, submits jobs, and exposes queue state to the UI. Sensor controls keep going through `ManualControlsController` and the coordinator, as in video mode.

### Settings and presets

New still-output settings (encoder, bit depth, transfer, DNG save) are new preset keys, added the same way as recording options, following the existing `PresetCodec` rules (new keys only, never reuse a key).

## Device support

Still mode is offered only where all of these hold:

- The camera lists the RAW capability.
- The engine creates a Vulkan device with the features it needs. Baseline: Vulkan 1.1 plus 16-bit storage and float16 arithmetic. The exact list is pinned in `engine/core`.
- At least one HEIC or HEVC encoder is reported.

The compatibility report gets a section listing these results. Where a check fails, still mode is shown as unavailable with the reason, never left to crash.

## Build

- NDK, CMake and Slang versions are pinned in `gradle/libs.versions.toml` and read by `app/build.gradle.kts`.
- Shaders are compiled by CMake with `slangc` from the pinned Vulkan SDK, for both Android and desktop builds. Generated SPIR-V is embedded in the library, so nothing is compiled at runtime.
- ABI: `arm64-v8a` only. Native libraries use 16 KB page alignment (the NDK default from r28).
- ARMv9: Android has no separate ARMv9 ABI. ARMv9 phones run `arm64-v8a` code, so one build covers them. Newer CPU features (such as SVE2, which some ARMv9 phones don't expose) can be used later through runtime detection (`getauxval`) in specific functions, which matters mainly for a future software encoder. The GPU does the pipeline's heavy work.
- Release builds archive native debug symbols next to the R8 mapping (extend `archiveReleaseMapping`).
- Native crashes bypass the Kotlin crash handler. On the next launch, `ApplicationExitInfo` is read and a native crash is reported as `CRASH`.

## Desktop harness

A separate executable built from `engine/` on a PC. It is **not** part of the app or the APK and shares nothing with the phone at runtime except the source code and the DNG files you copy over.

What it's for:

- **Fast iteration**: edit a shader, rebuild in seconds, rerun on the same DNG. No Gradle build, install, or capture.
- **Debugging tools**: Vulkan validation layers, RenderDoc captures, a native debugger, intermediate buffers dumped to files.
- **Repeatability**: the same input gives the same output, and a folder of DNGs can be processed in one run.

What it isn't for: it doesn't prove phone performance, memory limits, or Adreno/Xclipse driver behavior (precision, subgroup size, driver bugs). The phones remain the authority for those.

Input is uncompressed Bayer DNGs, as written by the engine's DNG writer or by `DngCreator`-based camera apps. Linear (already demosaiced) DNGs such as Expert RAW's are out of scope. Output is 16-bit PNG or EXR, since there is no hardware encoder on the desktop.

Per `AGENTS.md`, there are no automated tests. The harness can compare its output against a saved reference image and print the difference, but only when run by hand.

## UI testbed

The debug testbed simulates still mode's layout: shutter, busy state, queue count. It doesn't create the engine. Simulation stays out of main and release, as today.

## Milestones

1. **Desktop slice.** Harness: Bayer DNG → black level, white balance, bilinear demosaic, color matrix, one curve (the ported C++ curve) → 16-bit PNG. Proves the frame contract, curve port and pass graph.
2. **Curve port in the app.** Video's `TonemapCurves` calls the C++ curves. Check on device that video output is unchanged.
3. **Camera2 still session.** `camera/control/` extraction, `Camera2RequestBackend`, still-mode preview with the matching curve and profile, telemetry fed by Camera2, smooth rotation, mode switching.
4. **Phone slice.** Shutter → RAW copy → the milestone-1 graph → P010/NV12 → HEIC encoder → C++ HEIF writer → saved file. DNG save option. Foreground service and queue budget.
5. Then: better demosaic, denoise, the full color spec, zero-copy input, surface encoder input, gain maps, location.

## Open questions

1. **Zero shutter lag.** Capture-on-press records the frame one pipeline depth after the press (typically one to a few frames). True ZSL keeps a ring of recent RAW frames streaming all the time, which costs memory, bandwidth and heat, and isn't possible in maximum-resolution mode. Is capture-on-press acceptable for the first version?
2. **50 MP mode.** Maximum-resolution capture may deliver an un-remosaiced quad-Bayer pattern, depending on the device. Is it in scope for the first phone slice, or does the slice use the default (binned) RAW size first?
3. **Failure fallback.** Is the automatic DNG write on a failed job (above) what you want?
