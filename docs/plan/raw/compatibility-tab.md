# RAW Mode: Compatibility Report, Camera

Status: planned, not implemented. Nothing in this doc exists in code yet; what the report shows today is in [../../app-structure.md](../../app-structure.md#compatibility-report).

The camera side of the compatibility report's RAW tab: whether RAW mode is available, and everything the phone says about its RAW frames. The report's overall plan is in [../compatibility-report.md](../compatibility-report.md). The rest of the RAW tab is in [compatibility-gpu.md](compatibility-gpu.md) and [compatibility-encoders.md](compatibility-encoders.md).

Every entry here is a query, and none opens the camera. A key in capitals is read with `CameraCharacteristics.get`, once per camera. A number in parentheses is the API level needed above 30. What the app does with a value, or without it, is in the doc that owns that area, mainly [color.md](color.md).

## RAW mode support (summary)

The same result the app uses to offer RAW mode, from `RawModeSupport`: Available, or the first failing reason.

| Entry | Source |
| --- | --- |
| Camera 0 faces back, lists the RAW capability, and has a RAW size | `LENS_FACING`, `REQUEST_AVAILABLE_CAPABILITIES`, `SCALER_STREAM_CONFIGURATION_MAP` |
| The GPU meets the engine's baseline | The RAW tab's Engine Support table ([../../app-structure.md](../../app-structure.md#compatibility-report)) |
| A hardware HEIC encoder accepts the output size | [Encoders](compatibility-encoders.md#encoders) |
| 10-bit photos: Android 13, 10-bit input, and output validation passed | [Output validation](compatibility-encoders.md#output-validation) |
| Zero copy in, per RAW format: tier 1, tier 2, or copy only | [Zero-copy input](compatibility-gpu.md#zero-copy-input) |
| Zero copy out, per encoder: tier 1, 2, 3, or copy only | [Zero-copy output](compatibility-encoders.md#zero-copy-output) |
| Recording, with its highest frame rate by the reported limits. Photos don't depend on it | [Video capture](compatibility-encoders.md#video-capture) |

Zero copy never affects whether RAW mode is available, because the copy tiers always work.

## RAW formats and streams

One row per format and size, in both the default and the maximum-resolution mode.

| Entry | Call |
| --- | --- |
| Formats: `RAW_SENSOR` (16-bit), `RAW10`, `RAW12`, `RAW14` (37), and `RAW_PRIVATE` (the manufacturer's own layout, never used) | `StreamConfigurationMap.getOutputFormats` |
| Sizes | `getOutputSizes(format)`, `getHighResolutionOutputSizes(format)` |
| Size suits a DNG: it equals the pixel array or the pre-correction active array, the only two `DngCreator` accepts | Compared with the sensor sizes below |
| Fastest frame rate in a RAW session: the slower of the preview's and the RAW stream's minimum frame duration, and whether it reaches 24, 30, 48 and 60 fps. This is the top of the frame rate slider at that format and size ([kotlin-integration.md](kotlin-integration.md#frame-rate-slider)), from the same code | `getOutputMinFrameDuration`, for the RAW size and for the preview size of `SurfaceHolder.class` |
| Frame rates usable with the camera's AE: the listed fixed rates up to that limit | `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES` |
| Slowest frame rate, with manual exposure | `SENSOR_INFO_EXPOSURE_TIME_RANGE`, `SENSOR_INFO_MAX_FRAME_DURATION` |
| Pause added when RAW is captured | `getOutputStallDuration` |
| Bytes per frame, and GB/s at 30 and 60 fps | Size × 2 (`RAW_SENSOR`), 1.25 (`RAW10`), 1.5 (`RAW12`) or 1.75 (`RAW14`) |
| Real bit depth, and the smallest listed format that holds it | `SENSOR_INFO_WHITE_LEVEL` (1023 → 10-bit, 4095 → 12-bit, 16383 → 14-bit) |
| Non-binned RAW: sizes, and pixels combined in the default mode | `SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION` (31), `SENSOR_INFO_BINNING_FACTOR` (31) |
| Full-resolution capabilities | `REQUEST_AVAILABLE_CAPABILITIES`: `ULTRA_HIGH_RESOLUTION_SENSOR`, `REMOSAIC_REPROCESSING` (31) |
| Cropped RAW (later in-sensor zoom) | `SCALER_AVAILABLE_STREAM_USE_CASES` (33): `CROPPED_RAW` (34) |
| RAW from several lenses in one stream (later) | `SCALER_MULTI_RESOLUTION_STREAM_CONFIGURATION_MAP` (31) |

## RAW sessions

| Entry | Call |
| --- | --- |
| Most RAW streams at once | `REQUEST_MAX_NUM_OUTPUT_RAW` |
| Combinations with RAW that Android guarantees, with their preview limits | `SCALER_MANDATORY_STREAM_COMBINATIONS`, `SCALER_MANDATORY_TEN_BIT_OUTPUT_STREAM_COMBINATIONS` (33), `SCALER_MANDATORY_MAXIMUM_RESOLUTION_STREAM_COMBINATIONS` (31) |
| Preview + RAW accepted, for each RAW format and preview dynamic range | `CameraDeviceSetup.isSessionConfigurationSupported` (35), below |
| Zoom and stabilization available in that session | `CameraDeviceSetup.getSessionCharacteristics` (35) |
| One request can target both streams | `DynamicRangeProfiles.getProfileCaptureRequestConstraints` (33) is empty or includes `STANDARD` |

**Session check without opening the camera,** where `CameraManager.isCameraDeviceSetupSupported` is true:

1. `CameraManager.getCameraDeviceSetup("0")`.
2. Preview: `OutputConfiguration(size, SurfaceHolder.class)` with `setDynamicRangeProfile`. RAW: `OutputConfiguration(format, size)` (35), which needs no reader.
3. A `SessionConfiguration` with both, and its session parameters set from `CameraDeviceSetup.createCaptureRequest`.

Below API 35, or where that isn't true, both `CameraDeviceSetup` entries are Not Reported until the later [camera probe](../compatibility-camera-probe.md#raw-capture) fills in the first one from an open camera. Everything else in this doc works from API 30 unless its number says otherwise.

## Sensor

These fill `SensorProfile` ([frame-contract.md](frame-contract.md)).

| Entry | Call |
| --- | --- |
| Color filter layout | `SENSOR_INFO_COLOR_FILTER_ARRANGEMENT` |
| Pixel array, pre-correction active array, active array, each also at maximum resolution (31) | `SENSOR_INFO_PIXEL_ARRAY_SIZE`, `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE`, `SENSOR_INFO_ACTIVE_ARRAY_SIZE`, `..._MAXIMUM_RESOLUTION` |
| Physical size, and the size of one pixel | `SENSOR_INFO_PHYSICAL_SIZE` ÷ pixel array |
| White level; black level per color | `SENSOR_INFO_WHITE_LEVEL`, `SENSOR_BLACK_LEVEL_PATTERN` |
| Optical black regions | `SENSOR_OPTICAL_BLACK_REGIONS` |
| Lens shading already applied to RAW | `SENSOR_INFO_LENS_SHADING_APPLIED` |
| ISO range, **maximum analog ISO**, and the gain above it | `SENSOR_INFO_SENSITIVITY_RANGE`, `SENSOR_MAX_ANALOG_SENSITIVITY` |
| The gain check can run: twice the analog limit is within the ISO range | [calibration.md](calibration.md#gain-check) |
| Saved calibration: none, gain check or full; date; missing gain at the highest ISO | [calibration.md](calibration.md) |
| Post-RAW boost range | `CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE` |
| Shutter range, longest frame | `SENSOR_INFO_EXPOSURE_TIME_RANGE`, `SENSOR_INFO_MAX_FRAME_DURATION` |
| Manual sensor control, sensor settings readable | `REQUEST_AVAILABLE_CAPABILITIES`: `MANUAL_SENSOR`, `READ_SENSOR_SETTINGS` |
| Test patterns | `SENSOR_AVAILABLE_TEST_PATTERN_MODES` |

## Color calibration

These fill the color part of `SensorProfile` and drive [color.md](color.md). Matrices are shown in full.

| Entry | Call |
| --- | --- |
| Reference light sources 1 and 2 | `SENSOR_REFERENCE_ILLUMINANT1`, `SENSOR_REFERENCE_ILLUMINANT2` |
| Color matrices 1 and 2 | `SENSOR_COLOR_TRANSFORM1`, `SENSOR_COLOR_TRANSFORM2` |
| Forward matrices 1 and 2 | `SENSOR_FORWARD_MATRIX1`, `SENSOR_FORWARD_MATRIX2` |
| Calibration matrices 1 and 2 | `SENSOR_CALIBRATION_TRANSFORM1`, `SENSOR_CALIBRATION_TRANSFORM2` |
| Color correction, aberration and CCT modes; CCT range | `COLOR_CORRECTION_AVAILABLE_MODES` (36), `COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES`, `COLOR_CORRECTION_COLOR_TEMPERATURE_RANGE` (36) |

## Noise, defects and lens

| Entry | Call |
| --- | --- |
| Hot pixel map and correction modes | `STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES`, `HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES` |
| Noise reduction modes (preview only) | `NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES` |
| Lens shading map: size and modes | `LENS_INFO_SHADING_MAP_SIZE`, `STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES` |
| Focal lengths, apertures, closest focus, hyperfocal distance, focus accuracy | `LENS_INFO_AVAILABLE_FOCAL_LENGTHS`, `LENS_INFO_AVAILABLE_APERTURES`, `LENS_INFO_MINIMUM_FOCUS_DISTANCE`, `LENS_INFO_HYPERFOCAL_DISTANCE`, `LENS_INFO_FOCUS_DISTANCE_CALIBRATION` |
| Lens geometry: intrinsics, distortion (each also at maximum resolution, 31), pose | `LENS_INTRINSIC_CALIBRATION`, `LENS_DISTORTION`, `LENS_POSE_ROTATION`, `LENS_POSE_TRANSLATION`, `LENS_POSE_REFERENCE` |
| Optical stabilization, and whether its movement is reported | `LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION`, `STATISTICS_INFO_AVAILABLE_OIS_DATA_MODES` |

## Capture result keys

Each `FrameDescriptor` field: whether `getAvailableCaptureResultKeys` lists its key. Sample values need a live frame ([camera probe](../compatibility-camera-probe.md#raw-capture)).

| Field | Key in `CaptureResult` |
| --- | --- |
| Timestamp | `SENSOR_TIMESTAMP` |
| Active physical camera, pixel mode | `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID`, `SENSOR_PIXEL_MODE` (31) |
| Crop | `SCALER_RAW_CROP_REGION` (34), `SCALER_CROP_REGION`, `CONTROL_ZOOM_RATIO` |
| Black and white level for this frame | `SENSOR_DYNAMIC_BLACK_LEVEL`, `SENSOR_DYNAMIC_WHITE_LEVEL` |
| Lens shading map | `STATISTICS_LENS_SHADING_CORRECTION_MAP` |
| White balance | `SENSOR_NEUTRAL_COLOR_POINT`, `COLOR_CORRECTION_GAINS`, `COLOR_CORRECTION_TRANSFORM` |
| Noise profile, green split | `SENSOR_NOISE_PROFILE`, `SENSOR_GREEN_SPLIT` |
| Exposure | `SENSOR_SENSITIVITY`, `CONTROL_POST_RAW_SENSITIVITY_BOOST`, `SENSOR_EXPOSURE_TIME`, `SENSOR_FRAME_DURATION`, `SENSOR_ROLLING_SHUTTER_SKEW` |
| Lens | `LENS_APERTURE`, `LENS_FOCAL_LENGTH`, `LENS_FOCUS_DISTANCE`, `LENS_STATE`, `LENS_OPTICAL_STABILIZATION_MODE` |
| Hot pixel map | `STATISTICS_HOT_PIXEL_MAP` |
| Later, for frame alignment | `STATISTICS_OIS_SAMPLES`, `STATISTICS_LENS_INTRINSICS_SAMPLES` (35), `CONTROL_AE_STATE`, `CONTROL_AF_STATE` |

## Capture request keys

Each key RAW mode sends: whether `getAvailableCaptureRequestKeys` lists it.

- `CONTROL_CAPTURE_INTENT`, `CONTROL_ZOOM_RATIO`, `SCALER_CROP_REGION`
- `STATISTICS_LENS_SHADING_MAP_MODE` and `STATISTICS_HOT_PIXEL_MAP_MODE`, each only where its modes above list it as on
- `SENSOR_PIXEL_MODE` (31), for non-binned RAW later
- `CONTROL_AE_TARGET_FPS_RANGE`, and `CONTROL_AE_REGIONS`, `CONTROL_AF_REGIONS`, `CONTROL_AWB_REGIONS` for tap to meter
- Manual controls shared with video: `SENSOR_SENSITIVITY`, `SENSOR_EXPOSURE_TIME`, `SENSOR_FRAME_DURATION`, `LENS_FOCUS_DISTANCE`, `CONTROL_AE_MODE`, `CONTROL_AWB_MODE`, `CONTROL_POST_RAW_SENSITIVITY_BOOST`

RAW mode sends no `TONEMAP_*` keys, because the preview uses the camera's own tone mapping.

## Zoom (later)

| Entry | Call |
| --- | --- |
| Zoom range in RAW mode: the camera's range, capped where the crop reaches the encoder's smallest photo | `CONTROL_ZOOM_RATIO_RANGE`, `RawEncoderCapabilities` |
| Photo size at 1×, 2× and maximum zoom; zoom each video size allows without upscaling | Crop rules ([frame-contract.md](frame-contract.md#crop-geometry)) |
