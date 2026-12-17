# Changes to Existing Code (RAW mode)

Status: planned, not implemented. Nothing in this doc exists in code yet; the current structure and control rules are in [../app-structure.md](../app-structure.md) and [../camera-control.md](../camera-control.md). When each change lands, rewrite the current doc to describe it and remove it here.

How today's code changes when RAW mode arrives: new packages, renamed files, one request-backend interface for both pipelines, and tone curves moving to C++. The RAW-mode design itself is in [raw/design.md](raw/design.md).

## New packages

These packages and the `engine/` folder do not exist yet.

| Future work | Package |
| --- | --- |
| Direct Camera2 device, session, and output ownership | `camera/direct/` |
| Backend-neutral control coordination | `camera/control/` |
| Native engine bridge: library loading, tone curves, frame-contract packing, engine and frame-loop control, tier selection, foreground service | `camera/processing/` |
| Encoding and file output hand-off: photos (HEIC, DNG, EXIF) and video (video encoder, audio, muxing) | `camera/encoding/` |
| The C++/Vulkan engine and the native frame loop | `engine/` (repository root) |

## Renames that come with the RAW mode work

Today's names fit today's app. These stop fitting once a second pipeline exists, so they change in the milestone that adds it (see [raw/design.md](raw/design.md)), not before:

| Today | After | Why |
| --- | --- | --- |
| `camera/camerax/CameraControlCoordinator.kt`, `ExposureHandoff.kt` | `camera/control/` | Serve both pipelines; `ExposureHandoff` already has no CameraX imports |
| `camera/camerax/CameraXRegionalMetering.kt` | `camera/control/RegionalMeteringPolicy.kt` | `meteringFlags` and `TemporaryMeteringMonitor` are shared policy; only the CameraX flag constants stay in `CameraXRequestBackend` |
| `camera/camerax/DefaultBackCameraRepository.kt` | Split: `camera/camera2/CameraZoomInventory.kt` (zoom shortcuts from catalog metadata, by camera id) and `camera/camerax/CameraXProvider.kt` (provider config, warm-up, `CameraInfo`) | The zoom inventory is pure Camera2 metadata that RAW mode also needs |
| `InteropSettings` (in `CameraRequestCompiler.kt`) | `IspRequestSettings` | Holds the ISP controls (tone curve, Camera2 mode overrides); "interop" is a CameraX term |
| `data/storage/RecordingStorageManager.kt`: `RecordingStorageManager`, `RecordingDestination`, `RecordingTarget`, `RecordingOutput` | `MediaStorageManager.kt`: `MediaStorageManager`, `MediaDestination`, `MediaTarget`, `MediaOutput` | Saves photos too. Persisted values (`toStorageUri` strings, preference keys) don't change |

Names that stay: `camera/camera2/` (the Camera2 vocabulary both pipelines use: catalog, capabilities, compiler, overrides, results), `CameraBindingController` and the other controllers (they serve both modes), `RecordingSettings.kt` and `RecordingSettingsSections.kt` (video only).


## One backend interface

These are already backend-neutral and will serve both pipelines unchanged: `CameraCatalog`, `CameraCapabilitiesReader`, `CameraCapabilities`, `CameraRequestCompiler`, `CameraRequestOverrides`, `CameraFrameMetadata`, `CameraResultReader`, `TelemetryCoordinator`, `StatsManager`, `ThermalManager`, `ExposureHandoff`, and the coalescing and serialization in `CameraControlCoordinator`.

`CameraControlCoordinator` currently holds a concrete `CameraXRequestBackend` and CameraX `MeteringPoint`s. It moves with `ExposureHandoff` to `camera/control/` and talks to an interface instead:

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
- `Camera2RequestBackend` (in `camera/direct/`) owns the repeating request. Every change rebuilds it from the template, the current overrides, `CONTROL_ZOOM_RATIO`, and the 3A regions, then calls `setRepeatingRequest`. Because it is rebuilt from scratch every time, the whole key set is replaced by construction, and a released override returns to the template's value.
- Metering in Camera2: the regions go into the repeating request, and a one-shot capture fires `CONTROL_AF_TRIGGER` and `CONTROL_AE_PRECAPTURE_TRIGGER` (the work CameraX's `startFocusAndMetering` does today). This is the largest piece of new control code.
- Low-light boost in Camera2 is the AE mode `ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY` (API 35+), where the device lists it.
- The submission, failure, generation and handoff rules in [../camera-control.md](../camera-control.md) apply to both backends unchanged.

## Tone curves move to C++

- The curve math in `TonemapCurves` (BT.709, HLG, PQ with the BT.2100 reference OOTF (`PqReferenceOotf`) and BT.2390 EETF or hard clip, Apple Log, AE grey point anchoring) is ported to the native engine's `core/`. It is stateless and needs no GPU.
- Kotlin calls it through a JNI function in `camera/processing/` that takes the packed `GammaSettings` and point count and returns the point array. `TonemapCurves` keeps its single-entry cache, so for video this runs only when the curve settings or the point count change, never per frame.
- The RAW engine uses the same functions to build its curve lookup table, and the desktop harness can call them directly.
- `camera/camera2` may call the `camera/processing` curve bridge; it still must not import CameraX, Compose or ViewModels.
- Consequence: video mode now needs the native library. It is loaded off the main thread during startup, next to the preferences preload, so it does not lengthen launch.
