# Compatibility Report: Planned Changes

Status: planned, not implemented. Nothing in this doc exists in code yet; what the report shows today is in [../app-structure.md](../app-structure.md#compatibility-report). Additions to the existing tabs are planned too; headings marked (existing) name tables that exist today and stay as they are.

Everything the compatibility screen will report and where each new item goes. It covers both pipelines: CameraX video, and RAW mode (photos and video) end to end, from RAW ingest through the GPU engine to the encoded file. It also measures the input and encoder input tiers, which pick each device's most efficient zero-copy path. The policy for how the report is used (settings filter, grayed options, outdated reports) is in [../app-structure.md](../app-structure.md#settings-and-compatibility-policy); the RAW-mode gate is in [raw/design.md](raw/design.md#device-support).

When a planned pipeline doc adds a device requirement or device check, add its report entry here in the same change.

## Structure

Three tabs:

| Tab | Holds |
| --- | --- |
| **CameraX** | CameraX-only results: the recording combination grid and CameraX capabilities. Gains the "Preview" table, moved from the Camera2 tab because it comes from CameraX queries. |
| **Camera2** | What both pipelines share: the device, the display, the camera hardware, physical lenses, exposure and processing controls, and the request and result keys the app uses in both modes. Gains the Environment table, moved from the CameraX tab because it applies to both. |
| **RAW** (new) | RAW mode from end to end, photos and video, in pipeline order: the support summary, camera selection, RAW formats and streams, sensor data, color calibration, noise, lens, capture keys, the capture probe, the GPU engine, memory, the HEIC encoder, the encode probe, later formats, the input and encoder input tiers, and video capture. |

The Camera2 and RAW tabs get a camera selector at the top: the logical camera and each of its physical cameras. Every RAW table reads the selected camera. The default selection is camera 0, the only one RAW mode uses; the others are for information.

### Kinds of entries

Each entry is one of three kinds. The kind decides when it runs.

| Kind | Meaning | Runs |
| --- | --- | --- |
| **Static** | A capability query: camera characteristics, `MediaCodecList`, the Vulkan device description, display, memory. Nothing is opened. | Every scan, as today. |
| **Probe** (later phase) | Uses hardware: opens the camera, binds or captures, records a short clip, or encodes a small synthetic image. Writes only to app-private temporary files, deleted afterward. | Automatically the first time the compatibility screen opens with no saved probe for this environment, and again on refresh. See The probe. |
| **Manual** | Needs a human or a PC tool (`exiftool`, `dumpsys`, a gallery app). Can't be done in-app. | By hand, listed under Manual checks. |

Statuses use the existing `CompatibilityStatus` symbols. A probe that hasn't run shows Unknown.

### The probe (later phase)

All Probe entries are deferred: they are a separate, larger piece of work folded in after the milestones below, not part of them. Until then the report is Static only, as today.

- **When it runs:** the **required output validation** below (encoder-only synthetic buffers, no camera opened) runs during the existing **first-launch required scan** alongside the static scan (`RequiredScanDialog`, per [../app-structure.md](../app-structure.md#settings-and-compatibility-policy)). The heavier camera and zero-copy **optional optimization probes** run automatically the first time Settings › Compatibility check opens with no completed probe saved for the current probe key (see Where the code goes); afterwards only on refresh, showing their own progress.
- **Releasing the camera first:** the camera and tier probes need the camera to itself. Before they start, the app releases the camera from whichever pipeline is active, through `CameraSessionManager.deactivate()` ([raw/camera-session.md](raw/camera-session.md#camera-ownership)): CameraX unbinds its use cases, or the Camera2 RAW session closes its session and device. Today the CameraX session can stay bound while the compatibility screen is open, so this release step is new. When the user goes back to the camera screen, the owning pipeline binds again through its normal path, as after a background/resume.
- **Interrupted probes:** leaving the screen, backgrounding the app, or another app taking the camera cancels the probe, releases everything it opened, and keeps the results gathered so far, marked incomplete. The next open resumes it.
- **Results:** saved in the report's probe section with their own timestamp; a new probe key marks them stale.
- **What it covers:** the CameraX probe (in the CameraX tab) and every Probe entry in the RAW tab: the capture probe, the engine probe, the encoder input layout and grid, the encode probe, the input and encoder tier probes with their round trip, and the sustained RAW stream probe.
- **Required output validation vs. optional optimization probes:**
  - **Required output validation** (runs on first launch with the static scan, no camera needed) verifies actual encoded bit depth, `colr`/VUI color tags, range, effective chroma location, and input acceptance **before** enabling that output combination (for example, 10-bit HDR HEIC). An unvalidated combination is not assumed valid just because `MediaCodecList` advertises it.
  - **Optional optimization probes** (run when Compatibility check opens) test the zero-copy input and encoder tiers once per probe key. The chosen tiers are saved with the probe results; the engine and encoders read them from there and never probe during capture. A device with no saved optimization result safely uses the copy tiers (transport fallback only — copy tiers do not bypass required output validation).

### Where the code goes

The report only formats results. Each decision it shows is computed by the same code the app uses, so the report and the app can't disagree.

| Responsibility | Code | Used by |
| --- | --- | --- |
| Whether camera 0 lists RAW, and at which sizes | `CameraCatalog` (exists) | `Camera2RawSessionManager`, RAW-mode gate, report |
| HEIC and other encoder capabilities (bit depths, profiles, sizes, alignment, quality range) | `camera/encoding/RawEncoderCapabilities.kt` (new) | `StillHeifEncoder`, `RawVideoEncoder`, `RawSettings` (graying), gate, report |
| Vulkan device, features, limits, memory, formats, CPU features | One coarse engine call, exposed as `RawProcessingEngine.describeDevice()`, returning a packed description | Gate, report |
| The RAW-mode gate (available, or the reason it isn't) | `camera/processing/RawModeSupport.kt` (new), combining the three above | `CameraViewModel` (RAW mode offered or unavailable), report summary |
| Report tables | `data/compatibility/`: `RawReportCollector`, `EngineReportCollector`, `EncoderReportCollector`, `DeviceReportCollector` (new); `Camera2ReportCollector` gains the shared tables | `CompatibilityScanner` |
| Which input tier and which encoder tier per encoder to use, from the saved probe results | `camera/processing/ProcessingTierSelector.kt` (new) | `RawProcessingEngine` (frame loop), `StillHeifEncoder`, `RawVideoEncoder`, report |
| Probes (later phase) | `data/compatibility/`: `CompatibilityProbe.kt` (runs the probe and releases the camera through `CameraSessionManager` first), `CameraXProbe.kt` (binds the real CameraX session code), `RawCaptureProbe.kt` (captures through the real `camera/direct/` session code, including the input tier probes and the sustained RAW stream probe), `StillEncoderProbe.kt` (encodes through the real `StillHeifEncoder`), `EncoderTierProbe.kt` (encoder tier probes and the test-pattern round trip, through the real encoder input code) | Compatibility screen, automatically on first open |
| Screen | `CompatibilityScreen` keeps the scaffold and tab row; each tab moves to its own file: `CompatibilityCameraXTab.kt`, `CompatibilityCamera2Tab.kt`, `CompatibilityRawTab.kt` (the screen is already over the 250-line target) | |

Report model: `CompatibilityReport` gains `raw: List<CompatibilityTable>`, a per-camera map for the Camera2 and RAW tables, and a `probe` section with its own timestamp. `CompatibilityReportCodec` adds keys only, as `PresetCodec` does. The probe section also holds the chosen tiers. 
The RAW tab and probe section use **two separate cache keys** so a GPU driver update doesn't invalidate encoder validation unnecessarily:
- **Required encoder validation cache key:** existing environment key + codec identity + resolved output configuration + validation rules version (checked at first launch without loading the engine or reading GPU driver version).
- **Optional GPU optimization probe key:** required encoder key + engine library version + GPU driver version (`VkPhysicalDeviceProperties.driverVersion`). A new engine or updated GPU driver reruns only the GPU/tier probes, never the CameraX/Camera2 tables or the required encoder validation. The driver version is read when the engine starts for RAW mode or the RAW tab is opened, never at app launch.

## Camera2 tab (shared by both pipelines)

### Device (new; absorbs Environment)

| Entry | Source | Kind | Used for |
| --- | --- | --- | --- |
| Device, Android version and API level | `Build` (existing) | Static | Everything |
| Security patch level | `Build.VERSION.SECURITY_PATCH` | Static | Correlating driver and HAL behavior |
| SoC manufacturer and model | `Build.SOC_MANUFACTURER`, `Build.SOC_MODEL` (API 31+) | Static | Telling the two S24 variants apart |
| Supported ABIs | `Build.SUPPORTED_ABIS` | Static | `arm64-v8a` requirement |
| Memory page size | `Os.sysconf(OsConstants._SC_PAGESIZE)` | Static | 16 KB page devices |
| App and CameraX versions | `BuildConfig` | Static | Environment key |
| Engine version | Engine version call | Static | Probe key |

### Display (new)

The preview and the photos are judged on this screen.

| Entry | Source | Kind | Used for |
| --- | --- | --- | --- |
| HDR types supported | `Display.getMode().getSupportedHdrTypes()` (API 34+); Unknown below API 34, where only a deprecated API reports them | Static | HLG preview, HDR photo viewing |
| Max luminance, max average, min | `HdrCapabilities.desiredMaxLuminance`, `desiredMaxAverageLuminance`, `desiredMinLuminance` | Static | PQ peak choice |
| HDR/SDR ratio now, and whether it's available | `Display.isHdrSdrRatioAvailable`, `getHdrSdrRatio` (API 34+) | Static | `HdrBrightnessManagement` |
| Wide color gamut, preferred wide-gamut color space | `Display.isWideColorGamut`, `getPreferredWideGamutColorSpace` | Static | P3/BT.2020 viewing |
| Refresh rates | `Display.supportedModes` | Static | Preview smoothness |

### Hardware (existing), additions

| Entry | Source | Kind | Used for |
| --- | --- | --- | --- |
| Sensor orientation | `SENSOR_ORIENTATION` | Static | Rotation in both modes, HEIF `irot` |
| Timestamp source | `SENSOR_INFO_TIMESTAMP_SOURCE` | Static | A/V sync in RAW recording, telemetry |

### Physical cameras (new)

One row per physical camera behind the logical camera.

| Entry | Source | Kind | Used for |
| --- | --- | --- | --- |
| Physical ID, and whether it's in the public camera list | `physicalCameraIds`, `CameraManager.cameraIdList` | Static | Lens shortcuts |
| Focal length and zoom ratio relative to the logical camera | `LENS_INFO_AVAILABLE_FOCAL_LENGTHS`, `CameraCatalog.lensZoomRatio` | Static | Zoom shortcuts |
| Lists RAW | Its own `REQUEST_AVAILABLE_CAPABILITIES` | Static | Other lenses in RAW mode (later) |
| Sync type | `LOGICAL_MULTI_CAMERA_SENSOR_SYNC_TYPE` | Static | Lens switching behavior |

### Exposure, Ranges, Processing, Dynamic Range Profiles, Metering (existing)

Unchanged. They feed both modes through the shared request compiler.

### Request and result pipeline (new)

| Entry | Source | Kind | Used for |
| --- | --- | --- | --- |
| Partial result count | `REQUEST_PARTIAL_RESULT_COUNT` | Static | Telemetry, waiting for complete results |
| Pipeline depth | `REQUEST_PIPELINE_MAX_DEPTH` | Static | Shutter latency in RAW mode |
| Sync latency | `SYNC_MAX_LATENCY` | Static | When a manual change takes effect |
| Max output streams (RAW, processed, stalling) | `REQUEST_MAX_NUM_OUTPUT_STREAMS_RAW`, `_PROC`, `_PROC_STALLING` | Static | Preview + RAW session |
| Session configuration query version, and whether sessions can be checked without opening the camera | `INFO_SESSION_CONFIGURATION_QUERY_VERSION`, `CameraDeviceSetup` (API 35+) | Static | Checking preview + RAW sessions statically |
| Stream use cases | `SCALER_AVAILABLE_STREAM_USE_CASES` (API 33+) | Static | Preview, `CROPPED_RAW` |
| Color space profiles | `REQUEST_AVAILABLE_COLOR_SPACE_PROFILES` (API 34+) | Static | Preview color space |
| Settings overrides | `CONTROL_AVAILABLE_SETTINGS_OVERRIDES` (API 34+) | Static | Zoom response |
| Distortion correction modes | `DISTORTION_CORRECTION_AVAILABLE_MODES` | Static | The preview is corrected; RAW is not (field-of-view match) |
| Each request key the app sends in either mode: present or not | `availableCaptureRequestKeys`, checked against the keys `CameraRequestCompiler` can emit | Static | Graying, interop writes |
| Each result key telemetry reads: present or not | `availableCaptureResultKeys` | Static | Telemetry fields |

## CameraX tab

It gains "Preview" from the Camera2 tab and loses Environment to it. The recording grid and capability tables stay. The probe adds two tables.

### Resolution mapping (probe, later phase)

What each resolution option actually becomes in CameraX, per aspect ratio (16:9 and 4:3), per codec, and per dynamic range the codec reports:

| Entry | Source | Kind |
| --- | --- | --- |
| The encoder profile behind each quality (FHD, QHD, UHD, MAX): width, height, codec, profile, default bitrate, frame rate | `Recorder.getVideoCapabilities(cameraInfo).getProfiles(quality, dynamicRange)` | Static |
| The recording resolution CameraX actually selects for each option at 16:9 and at 4:3 | Bind `Preview` + `VideoCapture` with the app's `QualitySelector` and aspect ratio through the real session code, then read `VideoCapture.resolutionInfo` | Probe |
| The preview resolution chosen alongside each one | `Preview.resolutionInfo` | Probe |
| Which MAX resolution this device means | The highest supported quality per aspect ratio | Probe |

### Bitrate (probe, later phase)

| Entry | Source | Kind |
| --- | --- | --- |
| Bitrate range each video encoder accepts, per codec | `MediaCodecInfo.VideoCapabilities.bitrateRange` | Static |
| Default bitrate per quality and dynamic range | The encoder profiles above | Static |
| Maximum bitrate actually achieved: a short temporary recording per codec at the app's highest allowed bitrate, read back | `Recorder.Builder.setTargetVideoEncodingBitRate`, then `MediaMetadataRetriever` (`METADATA_KEY_BITRATE`) on the temporary file | Probe |
| Whether the requested bitrate was capped, and to what | Requested vs measured | Probe |

The measured maximum feeds the bitrate rules in `camera/model/` so the bitrate field can gray values above it, following the app's grayed-not-hidden policy.

## RAW tab (new)

Tables in pipeline order, from the support summary to video capture, in [raw/compatibility-tab.md](raw/compatibility-tab.md) (tables 1–10) and [raw/compatibility-encoders.md](raw/compatibility-encoders.md) (tables 11–17). Every Camera2 entry reads the selected camera.

## Manual checks

These stay by hand and aren't shown in the report. The pipeline docs list them as device checks.

| Check | How | Owner |
| --- | --- | --- |
| Preview buffer dataspace matches the chosen profile | `adb shell dumpsys SurfaceFlinger` | [raw/preview.md](raw/preview.md#device-checks) |
| HLG preview looks like HDR | By eye | [raw/preview.md](raw/preview.md#device-checks) |
| EXIF block valid to spec | `exiftool -validate -warning -a` on the PC | [raw/photo-output.md](raw/photo-output.md#device-checks) |
| Orientation correct in Samsung Gallery, Google Photos and on a PC | By eye | [raw/photo-output.md](raw/photo-output.md#device-checks) |
| Which frame-contract fields `DngCreator` writes | `exiftool` on a DNG | [raw/photo-output.md](raw/photo-output.md#device-checks) |
| Desktop harness matches the phone within tolerance | Harness comparison | [raw/engine.md](raw/engine.md#desktop-harness) |
| CameraX handoffs, focus, CCT, metering, recording behavior | On device | [camera-control.md](../camera-control.md#device-checks) |

## Order of work

Each static part lands with the milestone that first needs it ([raw/design.md](raw/design.md#milestones)):

1. **M2 (device feasibility spike):** split the screen into tab files; add the minimum static encoder and RAW-stream checks needed for the S24 check (HEIC table 13 static entries, RAW format/bit-depth/frame-duration entries of table 3, hardware buffer allocation entries of table 16, static entries of table 17). None needs the engine.
2. **M3 (curve port):** the engine library is in the app, so add `describeDevice()` and the GPU engine table (11, static entries), Vulkan format entries of table 16, CPU features, and Memory table (12). Engine and GPU driver versions belong only in the optional GPU optimization probe key, never the required encoder validation key.
3. **M4 (Camera2 RAW session):** RAW static tables (1–9), Physical cameras, Request/result pipeline tables, and moving "Preview" and Environment.
4. **M5 (photo slice):** summary gate wired to RAW mode, and **required output validation** (Table 14 at the actual resolved output size, bounded runtime/progress/saved results) running in the first-launch required scan.
5. **M6 (video slice & recording):** video capture summary row (1) wired to recording in RAW mode.
6. **Later (separate, optional work):** releasing the camera through `CameraSessionManager`, table 15 later-format encoders, CameraX resolution and bitrate probes, RAW capture probe (10), engine probe, input/encoder tier probes with round trips and `ProcessingTierSelector` (16), and sustained RAW stream probe (17). Until then, every device uses the copy tiers for pixel transport (required output validation still gates enabled outputs).
