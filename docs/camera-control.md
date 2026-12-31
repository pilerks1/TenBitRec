# Camera Control and the CameraX Pipeline

Status: current. Planned changes for RAW mode are in [plan/existing-code.md](plan/existing-code.md).

Rules for describing the hardware, compiling requests, submitting them, and reading results. The sections up to Results apply to every pipeline; the CameraX video pipeline section at the end holds what only CameraX does, and [raw-mode.md](raw-mode.md) what only RAW mode does. App-wide rules are in [app-structure.md](app-structure.md).

## Layer boundary

`camera/camera2` depends only on Android Camera2 and `camera/model`. It must not import CameraX, Compose, or ViewModels. `camera/control` holds the control rules every pipeline shares and has the same limits. It reaches the camera only through `CameraRequestBackend`, and through `ZoomAndBoostBackend` for zoom and low-light boost. Only `camera/camerax` and `camera/direct` ([raw-mode.md](raw-mode.md)) implement them and submit requests, each while its mode is active.

`data/storage` is independent of CameraX. `MediaStorageManager` picks the save location and returns a `MediaTarget`: an open document descriptor or a MediaStore entry. `CameraXRecordingManager` turns that target into CameraX output options, so another encoder could reuse the same storage code.

The only `data` code that uses CameraX is `CompatibilityScanner`, by design: its `VideoCapture`/`SessionConfig` support queries are CameraX questions.

## Three sources of truth

- **Hardware description.** `CameraCatalog` reads `CameraCharacteristics` without opening a camera. It caches only successful reads, so a failed read is retried on the next call, and invalidates the cache when the CAMERA permission changes. `CameraCapabilitiesReader` projects these descriptors into `CameraCapabilities`. CameraX separately reports low-light availability. `CameraXProvider` resolves CameraX's default back camera, and `CameraZoomInventory.kt` builds the zoom inventory from catalog metadata.
- **Requested values.** `CameraRequestOverrides` holds only the values this app requests. It holds no measurements and no complete request. Removing a key releases the app's override for it.
- **Observed results.** `CameraFrameMetadata` reads a completed capture's request and result from the logical `TotalCaptureResult`. Reported values may differ from requested ones.

A key's presence in the characteristics does not prove that every combination of controls, streams, encoders, and dynamic ranges works.

Sensor timestamps and local receipt timestamps use different clocks unless the device guarantees otherwise. Frame numbers are meaningful only within one capture session generation.

## Request compilation and submission

`CameraRequestCompiler` implements the current control policies: exposure, focus, white balance, FPS, the `Camera2Control` mode overrides (aberration, distortion, sharpening, hot pixel, noise reduction, shading), and tonemapping (`TonemapCurves`). Contrast curves are scene-referred BT.709, HLG, PQ, or Apple Log built from `GammaSettings`: the AE grey point (defaulting per curve to the value that maps sensor clip to the curve's peak) anchors 18% grey, HLG follows BT.2408 levels, and PQ uses the BT.2100 PQ reference OOTF anchored to BT.2408 grey (`PqReferenceOotf` in `camera/model/`, shared with the PQ default grey and the settings detent) plus a peak limit (BT.2390 EETF from sensor clip, or hard clip) at max brightness. Each curve uses the device's `TONEMAP_MAX_CURVE_POINTS` (64 if unreported, capped at 1024), spaced evenly in input or in output, and a single-entry cache reuses the instance until the settings change. Override storage and submission accept any typed `CaptureRequest.Key<T>`.

The coordinator compiles one complete desired state. There is no owner/contribution registry. Override values are immutable Camera2 parameters: scalars, `Range`, and cached `TonemapCurve` instances. Mutable arrays, `Rect`, or `Location` values would need an explicit copying policy before they could be added.

`CameraControlCoordinator` serializes override writes, metering and low-light operations. Zoom also goes through it, but is sent immediately without waiting for the writer; a newer zoom request supersedes the older one. For override writes:

- It keeps the desired state while a submission is in flight.
- It coalesces drag updates at a 33 ms cadence and always flushes the final value.

The request backend replaces the whole app-owned key set on every submission (see [Request backend](#request-backend) for how). A snapshot equal to the last successful one causes no submission.

Submitting a request does not mean the camera applied it. A failed or canceled submission invalidates the submission cache. The next explicit operation then reconciles the full desired set. There is no unbounded retry loop. Generation checks keep late completions and results from updating a new attachment. `detach` takes the backend being detached and ignores any that isn't the attached one.

**Metering.** `RegionalMeteringPolicy.kt` decides which 3A routines a tap applies to (`MeteringFlags`) and when a temporary tap ends: once 3A has settled, or had 1 second to do so, the next lasting search ends it. The preview turns a tap into a `MeteringTarget`, a point from 0 to 1 in the preview buffer's own orientation, and the backend turns that into its camera's metering regions.

## Exposure handoffs

`performExposureHandoff` runs inside `CameraControlCoordinator`, under the writer lock with a 2-second timeout. The coordinator owns the writer for the whole handoff. `ExposureHandoff.kt` provides result matching and the exposure and FPS calculations.

Entering manual or priority exposure withdraws low-light boost first. With the Wait To Lock AE setting on (the default):

1. From automatic or priority AE, request an AE lock without changing EV.
2. Wait for a newer result from the same generation that shows the lock request and a locked AE state. Use that result's exposure values, not a previously displayed sample.
3. Copy the held values into the new request. Full manual takes sensitivity, exposure time, frame duration, and any post-RAW boost, disabling AE and releasing the temporary lock in the same submission. Priority handoffs keep AE enabled in the matching priority mode.
4. Wait for a result that shows the new request and mode. Only then apply a different user target and confirm the transition.

Returning to Auto releases the manual and priority overrides and waits for automatic, unlocked operation. Never request an AE lock while AE is OFF.

Steps 1 and 2 are replaced by the latest exposure result from the same generation when the previous mode was full manual, the device does not advertise AE lock, or Wait To Lock AE is off. This does not guarantee locked continuity. With the setting off, there is also no intermediate handoff (steps 3 and 4): the target is submitted directly and confirmed by a result, and controls that were already manual keep their values.

The transition fails if required exposure metadata is missing. On failure, the coordinator tries to restore Auto and reports whether a camera result confirmed the restore. A completed submission future alone does not count as confirmation.

Focus and CCT/tint keep their own policies and do not use the AE sequence. A future gains-based white-balance handoff must use Android's AWB-lock and result-copy sequence. Gains must not be reinterpreted as CCT/tint.

## Results, telemetry, and lifecycle

`CameraResultReader` keeps only the latest frame for the active generation and drops out-of-order frames. Camera results and other telemetry are consumed at different rates:

| Consumer | Rate |
| --- | --- |
| Exposure handoffs, temporary-metering monitor | Every result (unthrottled), only while active |
| Capture-cadence FPS estimate | Every accepted result while recording (`TelemetryCoordinator`) |
| Slider telemetry | Every 250 ms (`TelemetryCoordinator`) |
| Statistics | Every 500 ms (`TelemetryCoordinator`) |
| Power sampling | Every 500 ms (`StatsManager`) |
| Thermal forecasts | About every 10 s (`StatsManager`) |
| Free storage space | On destination change and around recording, and every 2 min while idle; not polled during recording (`StatsManager`) |

Camera timestamps estimate capture cadence. They do not count encoded frames or confirm encoder drops.

Stopping the lifecycle or rebinding ends the current generation and clears live results. Starting again binds a fresh generation.

## CameraX video pipeline

CameraX owns the camera, preview and recording, and the app's manual controls reach the camera through Camera2 interop.

### Session flow

`CameraXSessionManager` binds the use cases that `CameraXSessionFactory` builds, with preview and recorder configuration from `CameraXPreviewConfiguration` and `CameraXRecordingConfiguration`. `CameraXRecordingManager` records to destinations that `MediaStorageManager` resolves. A repeating-capture callback hands each frame to `TelemetryCoordinator`, which passes it to `CameraResultReader` and latches accepted frames for presentation. `CameraControlCoordinator` observes the same reader.

CameraX owns its `CameraDevice`, session, surfaces, templates, and repeating requests. Callbacks must never close those objects or submit requests to them directly.

### Request backend

`CameraXRequestBackend` replaces the whole app-owned key set in one `applyCamera2Interop` block: it clears all capture request options, then sets every current override, because CameraX may reuse a `CameraControl` across binds. A snapshot equal to the last successful one causes no interop call.

Zoom (`setZoomRatio`), metering (`startFocusAndMetering`, with a point made from the `MeteringTarget`), and low-light boost (`enableLowLightBoostAsync`) are CameraX-native `CameraControl` operations. `CameraControlCoordinator` serializes them with override writes (see Request compilation and submission). In the exposure handoff, a completed interop future alone does not count as confirmation.

### Settings policy (CameraX-specific)

- The Stabilization switch controls digital stabilization only. `CameraXSessionFactory` picks the mode for both the bind and the compatibility scan, taking the first one CameraX accepts for the session:

  | Mode | Phone support needed | `setPreviewStabilizationEnabled` | `setVideoStabilizationEnabled` |
  | --- | --- | --- | --- |
  | Preview + video | Preview (Android 13+) | `true` | `true` |
  | Video | Video | Not called | `true` |
  | Off | None, or the switch is off | `false` | `false` |

  CameraX treats an explicit preview `false` as off for both streams, so it is never sent with video `true`. If CameraX accepts neither mode, the phone's best one is still requested and the bind reports the failure. This is the one exception to "tried as-is".
- The app never sets optical stabilization; the phone decides.
- AE FPS ranges with an upper value of 0 are dropped. With none left, the manual FPS slider is disabled.
- When the user changes codec, bit depth, or encoding, automatic selection keeps the setting they just changed and adjusts the others, preserving the most recently changed ones first. The video codec list is every codec `Recorder.getSupportedVideoMimeTypes()` reports for the device; codecs, bit depths, and encodings are grayed per camera from `getVideoCapabilities(cameraInfo, mime)`, never hidden. Offered color modes come from the reported supported combinations, plus Unspecified at each reported depth. The `video/dolby-vision` codec offers only Dolby Vision, because CameraX would otherwise resolve Unspecified to another range and give that encoder no profile. With the compatibility filter off, a combination the device does not advertise may appear grayed out but stays selectable, and a codec with no reported combination on the camera keeps the current bit depth and encoding and is tried as-is. The filter's rules are in [app-structure.md](app-structure.md#settings-and-compatibility-policy).
- The compatibility report's Camera2 section lists the camera's `DynamicRangeProfiles`, including SMPTE 2094-50 variants that CameraX 1.7 keeps library-internal and the app therefore cannot record.

### Device checks

Check these on the Samsung S24 / Android 17:

- Camera inventory and reported telemetry.
- Auto, manual, and priority exposure handoffs, and restoring Auto.
- Focus and CCT.
- EV, metering, and low light.
- Processing controls and rapid slider changes.
- Recording, rotation, and background/resume.
- Changing settings during a rebind.

Also confirm that unchanged requests cause no interop writes, and that late results never repopulate an inactive generation.
