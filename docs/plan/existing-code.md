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
| `data/storage/RecordingStorageManager.kt`: `RecordingStorageManager`, `RecordingDestination`, `RecordingTarget`, `RecordingOutput` | `MediaStorageManager.kt`: `MediaStorageManager`, `MediaDestination`, `MediaTarget`, `MediaOutput` | Saves photos too ([raw/encoding.md](raw/encoding.md#storage)). Persisted values (`toStorageUri` strings, preference keys) don't change |

Names that stay: `camera/camera2/` (the Camera2 vocabulary both pipelines use: catalog, capabilities, compiler, overrides, results), `CameraBindingController` and the other controllers (they serve both modes), `RecordingSettings.kt` and `RecordingSettingsSections.kt` (video only).


## One backend interface

These are already backend-neutral and will serve both pipelines unchanged: `CameraCatalog`, `CameraCapabilitiesReader`, `CameraCapabilities`, `CameraRequestCompiler`, `CameraRequestOverrides`, `CameraFrameMetadata`, `CameraResultReader`, `TelemetryCoordinator`, `StatsManager`, `ThermalManager`, `ExposureHandoff`, and the coalescing and serialization in `CameraControlCoordinator`.

`CameraControlCoordinator` currently holds a concrete `CameraXRequestBackend` and CameraX `MeteringPoint`s. It moves with `ExposureHandoff` to `camera/control/` and talks to an interface instead:

```kotlin
interface CameraRequestBackend {
    val generation: Long
    suspend fun apply(overrides: CameraRequestOverrides)   // replace the whole app-owned key set
    suspend fun applyMetering(target: MeteringTarget, flags: Int)
    suspend fun cancelMetering()
    fun detach()
}

/** CameraX video mode only: RAW mode has no zoom yet and no low-light boost. */
interface ZoomAndBoostBackend {
    fun setZoomRatio(ratio: Float): ListenableFuture<Void>  // immediate, newest wins; failure restores the last zoom
    suspend fun setLowLightBoost(enabled: Boolean)
}
```

What RAW mode reuses, and what is new (all Kotlin):

| Part | RAW mode |
| --- | --- |
| Turning controls into request keys (`CameraRequestCompiler`, `CameraRequestOverrides`) | Reused unchanged |
| Ordering, coalescing, failure handling, exposure handoffs (`CameraControlCoordinator`, `ExposureHandoff`) | Reused through the interface |
| Reading results and telemetry (`CameraFrameMetadata`, `CameraResultReader`, `TelemetryCoordinator`) | Reused unchanged |
| Tap to meter: gestures, marker, state, modes, `meteringFlags`, `TemporaryMeteringMonitor` | Reused |
| Tap to meter: position mapping and regions | New ([raw/capture.md](raw/capture.md#tap-to-meter)) |
| Building and submitting requests (`Camera2RequestBackend`) | New: the one request handler ([raw/capture.md](raw/capture.md#request-handler)). `CameraXRequestBackend` can't be reused, because it writes through CameraX's `CameraControl` |

- `MeteringTarget` is a backend-neutral point, normalized 0–1 in the preview buffer's own orientation. Each preview maps its taps to it. The CameraX backend turns it into a `MeteringPoint` with `SurfaceOrientedMeteringPointFactory(1f, 1f)`, which gives the same point as today's factory sized to the surface.
- `CameraXRequestBackend` implements both interfaces as it works today.
- `Camera2RequestBackend` rebuilds the whole request from its state every time, so the whole key set is replaced by construction and a released override returns to RAW mode's base value.
- `CameraControlCoordinator.detach` takes the backend being detached and ignores any other than the attached one. Which pipeline may attach is decided by [raw/camera-session.md](raw/camera-session.md#camera-ownership).
- In RAW mode the capabilities given to the coordinator, compiler and UI report no low-light boost and no post-RAW sensitivity boost. The existing checks on those capabilities then keep both out of every request, including on entering full manual, and hide their controls as on a phone without them.
- The coordinator gains an optional recording frame rate, used only by RAW mode, and applies it as a maximum when it builds overrides ([raw/capture.md](raw/capture.md#request-handler)). `manualFps` in `ExposureHandoff.kt` takes that maximum: today it picks the rate from the shutter alone, so a fast shutter could raise a 30 fps recording to 60. With no recording rate set, it works as today, so the CameraX video mode doesn't change.
- The submission, failure, generation and handoff rules in [../camera-control.md](../camera-control.md) apply to both backends unchanged.

## Tone curves move to C++

- The curve math in `TonemapCurves` (BT.709, HLG, PQ with the BT.2100 reference OOTF (`PqReferenceOotf`) and BT.2390 EETF or hard clip, Apple Log, AE grey point anchoring) is ported to the native engine's `core/`. It is stateless and needs no GPU.
- Kotlin calls it through a JNI function in `camera/processing/` that takes the packed `GammaSettings` and point count and returns the point array. `TonemapCurves` keeps its single-entry cache, so for video this runs only when the curve settings or the point count change, never per frame.
- The RAW engine evaluates the same curve formulas analytically in `fp32` inside its Slang shaders (no lookup table; see [raw/color.md](raw/color.md#direction)), and the desktop harness can call the C++ functions directly to verify parity.
- `camera/camera2` may call the `camera/processing` curve bridge; it still must not import CameraX, Compose or ViewModels.
- Consequence: the CameraX video mode now needs the native library. `CameraViewModel` starts loading it off the main thread next to the CameraX warm-up, only with the real camera runtime, so the UI testbed never loads it. The first camera bind waits for the load. If loading fails, it's reported, RAW mode is unavailable, and the CameraX video mode works without custom tone curves: `CONTRAST_CURVE` is left out of `CameraCapabilities.gammaModes`, so the settings don't list it and `CameraRequestCompiler` sends no `TONEMAP_*` keys for it, as on a phone that doesn't support it.
