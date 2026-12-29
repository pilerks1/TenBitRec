# Changes to Existing Code (RAW mode)

Status: planned, not implemented. Nothing in this doc exists in code yet except the engine and the desktop app ([../engine.md](../engine.md)); the current structure and control rules are in [../app-structure.md](../app-structure.md) and [../camera-control.md](../camera-control.md). When each change lands, rewrite the current doc to describe it and remove it here.

How today's code changes when RAW mode arrives: new packages, renamed files, and one request-backend interface for both pipelines. The RAW-mode design itself is in [raw/design.md](raw/design.md).

## New packages

These packages do not exist yet. `app/src/main/cpp/engine/` exists, but Gradle doesn't build it, and the `android/` folder beside it is still to come.

| Future work | Package |
| --- | --- |
| Direct Camera2 device, session, and output ownership | `camera/direct/` |
| Backend-neutral control coordination, and the app's own AE and WB ([app-ae-wb.md](app-ae-wb.md)) | `camera/control/` |
| Native engine bridge: library loading, frame-contract packing, engine and frame-loop control, tier selection, foreground service | `camera/processing/` |
| Encoding and file output hand-off: photos (HEIC, DNG, EXIF) and video (video encoder, audio, muxing) | `camera/encoding/` |
| JNI bridge and native frame loop | `app/src/main/cpp/android/` |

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
    suspend fun apply(overrides: CameraRequestOverrides, digitalGain: Float?)   // replace the whole app-owned key set; the gain is RAW mode only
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
| Turning controls into request keys (`CameraRequestCompiler`, `CameraRequestOverrides`) | Reused, without the post-RAW boost key |
| Ordering, coalescing, failure handling, exposure handoffs (`CameraControlCoordinator`, `ExposureHandoff`) | Reused through the interface |
| Reading results and telemetry (`CameraFrameMetadata`, `CameraResultReader`, `TelemetryCoordinator`) | Reused. The ISO and gain shown are split ([raw/capture.md](raw/capture.md#iso-and-digital-gain)) |
| Tap to meter: gestures, marker, state, modes, `meteringFlags`, `TemporaryMeteringMonitor` | Reused |
| Tap to meter: position mapping and regions | New ([raw/capture.md](raw/capture.md#tap-to-meter)) |
| Building and submitting requests (`Camera2RequestBackend`) | New: the one request handler ([raw/capture.md](raw/capture.md#request-handler)). `CameraXRequestBackend` can't be reused, because it writes through CameraX's `CameraControl` |

- `MeteringTarget` is a backend-neutral point, normalized 0–1 in the preview buffer's own orientation. Each preview maps its taps to it. The CameraX backend turns it into a `MeteringPoint` with `SurfaceOrientedMeteringPointFactory(1f, 1f)`, which gives the same point as today's factory sized to the surface.
- `CameraXRequestBackend` implements both interfaces as it works today.
- `Camera2RequestBackend` rebuilds the whole request from its state every time, so the whole key set is replaced by construction and a released override returns to RAW mode's base value.
- `CameraControlCoordinator.detach` takes the backend being detached and ignores any other than the attached one. Which pipeline may attach is decided by [raw/camera-session.md](raw/camera-session.md#camera-ownership).
- In RAW mode the capabilities given to the coordinator, compiler and UI report no low-light boost, so the existing checks keep it out of every request and hide its control as on a phone without it. They report an ISO range that ends at the analog limit, and the digital gain range in place of the post-RAW boost range. The ISO panel, its sliders and `postRawSensitivityBoost` (100 = 1×) are reused as they are, with the top slider's description changed to Digital Gain. One function splits a total into analog ISO and digital gain, for the sliders in auto exposure and for the handoff into manual. The compiler combines the two again into the ISO it sends and leaves the boost key out; the coordinator passes the digital gain to `apply` beside the overrides ([raw/capture.md](raw/capture.md#iso-and-digital-gain)).
- In RAW mode the frame rate always comes from its own slider, a maximum while framing and fixed while recording ([raw/capture.md](raw/capture.md#request-handler)). The coordinator is told when a recording runs and applies this whenever it builds overrides: slider changes, exposure handoffs and recovery alike. `manualFps` in `ExposureHandoff.kt`, which picks the rate from the shutter, is used only by the CameraX video mode, which doesn't change.
- `CameraUiState` holds RAW mode's manual controls and settings apart from the CameraX video mode's, and `ManualControlsController` works on the active mode's ([raw/design.md](raw/design.md#raw-settings)).
- The submission, failure, generation and handoff rules in [../camera-control.md](../camera-control.md) apply to both backends unchanged.
