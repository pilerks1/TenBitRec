# Compatibility Report: Planned Changes

Status: planned, not implemented. Nothing in this doc exists in code yet; what the report shows today is in [../app-structure.md](../app-structure.md#compatibility-report). Headings marked (existing) name tables that exist today and stay as they are.

What the compatibility report will collect, the call each value comes from, and when it is collected. It covers both pipelines, from the sensor to the encoded file. How the screen lays it out isn't planned here. How the app uses the report (settings filter, grayed options, outdated reports) is in [../app-structure.md](../app-structure.md#settings-and-compatibility-policy); the RAW-mode gate is in [raw/design.md](raw/design.md#device-support).

When a planned pipeline doc adds a device requirement or device check, add its report entry in the same change.

| Doc | Entries |
| --- | --- |
| This doc | Device, display, audio, motion; the shared camera tables; CameraX; every reported key |
| [raw/compatibility-tab.md](raw/compatibility-tab.md) | RAW mode support, RAW formats and sessions, sensor, color, noise, lens, capture keys |
| [raw/compatibility-gpu.md](raw/compatibility-gpu.md) | Memory per photo, pipeline cache, zero-copy input |
| [raw/compatibility-encoders.md](raw/compatibility-encoders.md) | Encoders, output validation, zero-copy output, video capture |
| [compatibility-camera-probe.md](compatibility-camera-probe.md) | Later work: everything that has to open the camera |

## Kinds of entries

| Kind | Meaning | Camera | Runs |
| --- | --- | --- | --- |
| **Query** | Asks Android, the codec list or the Vulkan driver what is supported | Never opened | Every scan, as today |
| **Test** | Does real work on made-up data: encodes a pattern, imports a buffer | Never opened | See When tests run |
| **Camera probe** | Needs live frames, so the report takes the camera for itself | Opened by the report | Later work, all of it in [compatibility-camera-probe.md](compatibility-camera-probe.md) |
| **Manual** | Needs a person or a PC tool | | By hand, see Manual checks |

**Nothing the app needs early is a camera probe.** The results that only live frames can settle each have a safe answer until then:

| Unknown without live frames | Until the camera probe exists |
| --- | --- |
| Whether zero-copy input works on real camera buffers | The copy tier, which always works. A test on synthetic RAW buffers shows whether it is likely ([raw/compatibility-gpu.md](raw/compatibility-gpu.md#zero-copy-input)) |
| Whether a preview + RAW session is accepted, below API 35 and on newer phones that can't answer without an open camera | Not Reported. RAW mode doesn't depend on the entry: it asks the camera itself when it opens its session ([raw/preview.md](raw/preview.md#first-version-the-isp-handles-the-preview)) |
| The frame rate a RAW stream really sustains | The limit computed from the reported minimum frame durations. A recording counts its own dropped frames |
| How fast the engine develops | Left out of the report |

### Statuses

The existing `CompatibilityStatus` values. A key the phone doesn't list, or an API newer than its Android version, is Not Reported. A test that hasn't run, failed to run or was interrupted is Unknown, never Unsupported. Each query is caught on its own, as `Camera2ReportCollector.read` does today, so one failure never ends the scan.

### When tests run

- **Output validation** ([raw/compatibility-encoders.md](raw/compatibility-encoders.md#output-validation)) decides which RAW-mode output formats may be offered. Once RAW mode ships photos, it runs in the first-launch required scan (`RequiredScanDialog`), with a time limit and progress.
- **GPU tests** run when the RAW tab is first opened in a process, and on refresh there, like the existing shader test. Their results aren't saved, so a GPU driver problem can't affect the other tabs or a later launch.
- **All other tests** run when the compatibility screen opens without saved results for the current test key, and on refresh.
- Leaving the screen or the app cancels a running test, releases its codecs, buffers and GPU work, and keeps the finished results. The next open continues with the rest.
- Files go to app-private temporary storage and are deleted afterward.

### Cache keys

A new key reruns only its own part.

| Part | Key |
| --- | --- |
| Queries, except the GPU tables, which aren't saved | Today's environment key (`CompatibilityScanner.environment`) |
| Output validation | Environment key + codec name + output configuration + validation rules version. Never loads the engine |

## Where the code goes

The report only formats results. Each decision it shows is computed by the code the app itself uses, so the two can't disagree.

| Responsibility | Code | Also used by |
| --- | --- | --- |
| Reading camera characteristics | `CameraCatalog` and `CameraMetadata` (exist). `CameraMetadata` gains the result, session and full key lists | Everything that reads capabilities |
| RAW formats, sizes, frame durations | `camera/camera2/RawStreamCapabilities.kt` (exists, for the default stream) | `Camera2RawSessionManager`, `RawSettings`, gate |
| Encoder capabilities | `camera/encoding/RawEncoderCapabilities.kt` (new) | `StillHeifEncoder`, `RawVideoEncoder`, `RawSettings`, gate |
| GPU description | `RawProcessingEngine.describeDevice()` (exists) | Gate |
| RAW-mode gate | `camera/processing/RawModeSupport.kt` (exists, for the camera), combining the three above | `CameraViewModel` |
| Input and encoder tier choice | `camera/processing/ProcessingTierSelector.kt` (new) | `RawProcessingEngine`, both encoders |
| Report tables | `data/compatibility/`: `DeviceReportCollector`, `RawReportCollector`, `EncoderReportCollector` (new), beside `Camera2ReportCollector` and `EngineReportCollector` | |
| Tests | `data/compatibility/`: `CompatibilityTests.kt` (order, cancellation, saved results), `OutputValidationTest.kt`, `EncoderTierTest.kt`, `RawImportTest.kt`, all through the real encoder and engine code | |

- `CompatibilityReport` gains `raw: List<CompatibilityTable>`, camera tables per camera id, and a `tests` section holding each result with its key, time and the chosen tiers. `CompatibilityReportCodec` adds keys only.
- **Every camera is read:** camera 0, its physical cameras (`CameraCharacteristics.getPhysicalCameraIds`), and every other id in `CameraManager.getCameraIdList`. RAW mode uses camera 0; the rest are information.

## Camera2 tab (shared by both pipelines)

All entries are queries. Unless another class is named, a key in capitals is read with `CameraCharacteristics.get`. A number in parentheses is the Android API level a call needs when it is above the app's minimum, 30.

### Device (new; absorbs Environment)

| Entry | Call |
| --- | --- |
| Model, Android version, API level, build fingerprint, security patch | `Build`, `Build.VERSION.SECURITY_PATCH` |
| Chip maker and model, which tells the two S24 variants apart | `Build.SOC_MANUFACTURER`, `SOC_MODEL` (31) |
| Media performance class | `Build.VERSION.MEDIA_PERFORMANCE_CLASS` (31) |
| Processor types supported (`arm64-v8a` required) | `Build.SUPPORTED_ABIS` |
| CPU cores; FP16, dot product, I8MM, BF16, SVE, SVE2 | `Runtime.availableProcessors`; native `getauxval(AT_HWCAP)`, `AT_HWCAP2` |
| Memory page size (16 KB phones) | `Os.sysconf(OsConstants._SC_PAGESIZE)` |
| Free storage for recordings | `StorageManager.getAllocatableBytes` |
| Thermal status, headroom and thresholds | `PowerManager.getCurrentThermalStatus`, `getThermalHeadroom`, `getThermalHeadroomThresholds` (35) |
| GPU headroom | `SystemHealthManager.getGpuHeadroom` (36) |
| App, CameraX and engine versions | `BuildConfig`, engine version call |

### Display (new)

From the `Display` the activity is on.

| Entry | Call |
| --- | --- |
| HDR types | `Display.getMode().getSupportedHdrTypes` (34). Not Reported below that, where only a deprecated call exists |
| Maximum, average and minimum luminance | `Display.getHdrCapabilities`: `getDesiredMaxLuminance`, `getDesiredMaxAverageLuminance`, `getDesiredMinLuminance` |
| HDR/SDR ratio: available, now, highest | `isHdrSdrRatioAvailable`, `getHdrSdrRatio` (34), `getHighestHdrSdrRatio` (36) |
| Wide color, preferred color space | `isWideColorGamut`, `getPreferredWideGamutColorSpace` |
| Resolutions and refresh rates | `getSupportedModes` |

### Audio and motion (new)

| Entry | Call | Used for |
| --- | --- | --- |
| Microphones: type, sample rates, channel counts, encodings | `AudioManager.getDevices(GET_DEVICES_INPUTS)`, `AudioDeviceInfo` | RAW recording |
| Unprocessed audio source | `AudioManager.getProperty(PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)` | RAW recording |
| Audio encoders: sample rates, channels, bitrates | `MediaCodecList`, `AudioCapabilities` | RAW recording |
| Gyroscope: name, fastest rate, resolution | `SensorManager.getDefaultSensor(TYPE_GYROSCOPE)`, `Sensor.getMinDelay` | Later frame alignment |

### Hardware (existing), additions

| Entry | Call |
| --- | --- |
| Sensor orientation | `SENSOR_ORIENTATION` |
| Camera software version | `INFO_VERSION` |
| Timestamp source (audio and gyroscope sync) | `SENSOR_INFO_TIMESTAMP_SOURCE` |
| Readout timestamp | `SENSOR_READOUT_TIMESTAMP` (34) |
| Flash and its strength levels | `FLASH_INFO_AVAILABLE`, `FLASH_TORCH_STRENGTH_MAX_LEVEL` (35) |

### Physical cameras (new)

One row per physical camera behind camera 0.

| Entry | Call |
| --- | --- |
| Id, and whether apps can open it directly | `getPhysicalCameraIds`, `CameraManager.getCameraIdList` |
| Focal length, and zoom relative to camera 0 | `LENS_INFO_AVAILABLE_FOCAL_LENGTHS`, `CameraCatalog.lensZoomRatio` |
| Lists RAW | Its own `REQUEST_AVAILABLE_CAPABILITIES` |
| How the sensors are synchronized | `LOGICAL_MULTI_CAMERA_SENSOR_SYNC_TYPE` |
| Keys that can be set per physical camera | `getAvailablePhysicalCameraRequestKeys` |

### Exposure, Ranges, Processing, Dynamic Range Profiles, Metering (existing)

Additions:

| Table | Entry | Call |
| --- | --- | --- |
| Ranges | Maximum analog ISO, and the gain above it that the phone calls ISO (highest ISO ÷ analog limit) | `SENSOR_MAX_ANALOG_SENSITIVITY`, `SENSOR_INFO_SENSITIVITY_RANGE` |
| Ranges | Every fixed frame rate listed, and whether 24, 30, 48 and 60 fps are among them (the rates RAW mode can use with the camera's AE) | `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES` |
| Processing | Antibanding, AE lock, AWB lock | `CONTROL_AE_AVAILABLE_ANTIBANDING_MODES`, `CONTROL_AE_LOCK_AVAILABLE`, `CONTROL_AWB_LOCK_AVAILABLE` |
| Processing | Distortion correction (it corrects the preview, never RAW) | `DISTORTION_CORRECTION_AVAILABLE_MODES` |
| Dynamic Range Profiles | Recommended 10-bit profile, profiles usable in one request, extra latency | `REQUEST_RECOMMENDED_TEN_BIT_DYNAMIC_RANGE_PROFILE` (33), `DynamicRangeProfiles.getProfileCaptureRequestConstraints`, `isExtraLatencyPresent` (33) |

### Requests, results and sessions (new)

| Entry | Call |
| --- | --- |
| Partial results, pipeline depth, frames until a change applies | `REQUEST_PARTIAL_RESULT_COUNT`, `REQUEST_PIPELINE_MAX_DEPTH`, `SYNC_MAX_LATENCY` |
| Most output streams at once: RAW, processed, stalling | `REQUEST_MAX_NUM_OUTPUT_RAW`, `REQUEST_MAX_NUM_OUTPUT_PROC`, `REQUEST_MAX_NUM_OUTPUT_PROC_STALLING` |
| Sessions can be checked without opening the camera, and by which rules version | `CameraManager.isCameraDeviceSetupSupported` (35), `INFO_SESSION_CONFIGURATION_QUERY_VERSION` (35) |
| Stream use cases | `SCALER_AVAILABLE_STREAM_USE_CASES` (33) |
| Color space profiles | `REQUEST_AVAILABLE_COLOR_SPACE_PROFILES` (34) |
| Settings overrides (faster zoom) | `CONTROL_AVAILABLE_SETTINGS_OVERRIDES` (34) |
| Each request key the app can send: listed or not | `getAvailableCaptureRequestKeys`, against the keys `CameraRequestCompiler` can emit |
| Each result key the app reads: listed or not. App AE and App WB need three of them ([app-ae-wb.md](app-ae-wb.md#availability)) | `getAvailableCaptureResultKeys` |
| Keys that rebuild the session when changed | `getAvailableSessionKeys` |

### Output formats (new)

One row per format and size for every format the camera lists, not only the ones the app uses, for the default and maximum-resolution modes.

| Entry | Call |
| --- | --- |
| Formats | `StreamConfigurationMap.getOutputFormats`, from `SCALER_STREAM_CONFIGURATION_MAP` and `SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION` (31) |
| Sizes, including slow high-resolution ones | `getOutputSizes(format)`, `getHighResolutionOutputSizes(format)` |
| Fastest frame rate, and the pause a capture causes | `getOutputMinFrameDuration`, `getOutputStallDuration` |

### Every reported key (new)

The catch-all, so nothing the phone reports is missing because no one thought to list it:

- **Characteristics:** each key in `CameraCharacteristics.getKeys` with its name and value. Arrays longer than 64 values show their length and first 64.
- **Request, result and session keys:** names only, from the calls above.
- Keys whose names don't start with `android.` belong to the manufacturer and are marked as such. They are shown, and the app never acts on them.

## CameraX tab

Gains "Preview" from the Camera2 tab and gives Environment to it. The recording grid and capability tables stay. All additions are queries.

| Entry | Call |
| --- | --- |
| Encoder profiles the phone defines for each quality, per codec and dynamic range: size, codec, profile, default bitrate, frame rate | `CamcorderProfile.getAll(cameraId, quality)` (31), which CameraX builds its qualities from: `EncoderProfiles.getVideoProfiles`. CameraX doesn't expose its own list |
| Bitrate range each video encoder accepts | `MediaCodecInfo.VideoCapabilities.getBitrateRange` |
| `ImageAnalysis` accepted beside preview and video, for each recording option ([app-ae-wb.md](app-ae-wb.md#availability)) | `CameraInfo.isSessionConfigSupported`, on the session from `CameraXSessionFactory` |

The resolution and bitrate CameraX really delivers need a bound camera, so they are in the [camera probe](compatibility-camera-probe.md#camerax).

## Manual checks

Not in the report. The pipeline docs list them as device checks.

| Check | How | Owner |
| --- | --- | --- |
| Everything the GPU driver reports, to compare with the app | `adb shell cmd gpu vkjson` | [raw/compatibility-gpu.md](raw/compatibility-gpu.md) |
| Preview buffer dataspace matches the chosen profile | `adb shell dumpsys SurfaceFlinger` | [raw/preview.md](raw/preview.md#device-checks) |
| HLG preview looks like HDR | By eye | [raw/preview.md](raw/preview.md#device-checks) |
| EXIF block valid to spec | `exiftool -validate -warning -a` on the PC | [raw/photo-output.md](raw/photo-output.md#device-checks) |
| Orientation correct in Samsung Gallery, Google Photos and on a PC | By eye | [raw/photo-output.md](raw/photo-output.md#device-checks) |
| Which frame-contract fields `DngCreator` writes | `exiftool` on a DNG | [raw/photo-output.md](raw/photo-output.md#device-checks) |
| Desktop harness matches the phone within tolerance | Harness comparison | [raw/engine.md](raw/engine.md#desktop-harness) |
| CameraX handoffs, focus, CCT, metering, recording behavior | On device | [../camera-control.md](../camera-control.md#device-checks) |

## Order of work

Milestones are in [raw/design.md](raw/design.md#milestones). Raise `SCAN_RULES_VERSION` with each step that changes the scan.

1. **Now, before any RAW work:** every query that needs no engine. That is all of this doc except the engine version and CPU features, all of [raw/compatibility-tab.md](raw/compatibility-tab.md) except results that depend on the engine or a calibration, and the encoder, video capture and buffer allocation queries in [raw/compatibility-encoders.md](raw/compatibility-encoders.md).
2. **M4 (Camera2 RAW session):** the CPU features in the Device table.
3. **M5 (photos):** `RawModeSupport` gates RAW mode, output validation is built on the real `StillHeifEncoder` and joins the first-launch required scan, and the memory and cache entries of [raw/compatibility-gpu.md](raw/compatibility-gpu.md#memory-and-cache) arrive.
4. **M6 (video):** output validation covers `RawVideoEncoder`, and the video capture result gates recording. If M6 uses encoder tier 2, that tier's round trip lands here.
5. **Later:** the zero-copy import tests, the other encoder tiers' round trips and the [camera probe](compatibility-camera-probe.md).
