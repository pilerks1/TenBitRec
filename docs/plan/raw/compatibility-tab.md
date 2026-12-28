# RAW Mode: Compatibility Report Tab

Status: planned, not implemented. Nothing in this doc exists in code yet; what the report shows today is in [../../app-structure.md](../../app-structure.md#compatibility-report).

The new RAW tab of the compatibility screen: RAW mode from end to end, photos and video. The report's overall plan (tabs, kinds of entries, the probe, where the code goes, manual checks, order of work) is in [../compatibility-report.md](../compatibility-report.md).

Tables 1–10, the camera and capture side, are here. Tables 11–17 (GPU engine, memory, encoders, tiers, video capture) are in [compatibility-encoders.md](compatibility-encoders.md). Tables are in pipeline order. Every Camera2 entry reads the selected camera. What the app does with each result, such as the fallback when a key is missing, is in the doc that owns that area, mainly [color.md](color.md) for the color and shading metadata.

## 1. RAW mode support (summary)

The same result the app uses to offer RAW mode, with the reason when it's unavailable.

| Entry | Source | Kind |
| --- | --- | --- |
| Camera 0 is back-facing and lists RAW, with a RAW size | `LENS_FACING`, `REQUEST_AVAILABLE_CAPABILITIES`, `SCALER_STREAM_CONFIGURATION_MAP` | Static |
| GPU engine: device created with the required features | `describeDevice()` | Static |
| HEIC hardware encoder | `RawEncoderCapabilities` | Static |
| 10-bit output: API 33+, a 10-bit HEIC profile, and P010 input | `RawEncoderCapabilities` | Static |
| Result: Available, or Unavailable with the first failing reason | `RawModeSupport` | Static |
| Video capture: a RAW format and size whose minimum frame duration allows a video frame rate (table 3), a hardware 10-bit video encoder that accepts that exact size, rate, profile and bitrate (table 17), and, once probed, a sustained stream; Available or Unavailable with the first failing reason. Photos don't depend on it | `RawModeSupport` | Static, and Probe for the sustained stream |

## 2. Camera selection and zoom

| Entry | Source | Kind |
| --- | --- | --- |
| Camera RAW mode uses: id 0, and its default lens | `CameraCatalog` | Static |
| Later, with RAW zoom: zoom range in RAW mode, camera 0's `CONTROL_ZOOM_RATIO_RANGE` capped by the encoder's minimum photo size | `CameraCatalog`, `RawEncoderCapabilities` | Static |
| Later, with RAW zoom: photo size at 1×, 2× and maximum zoom, and for each video output size the zoom it allows with no upscaling | Crop geometry rules | Static |
| Later, with lens switching: multi-resolution RAW entries (physical ID, size) | `SCALER_MULTI_RESOLUTION_STREAM_CONFIGURATION_MAP` (API 31+) | Static |

## 3. RAW streams and sessions

| Entry | Source | Kind |
| --- | --- | --- |
| RAW formats listed: `RAW10`, `RAW12`, `RAW14` (where the platform defines `ImageFormat.RAW14`), `RAW_SENSOR` (16-bit container), `RAW_PRIVATE` (vendor layout, not used); output sizes for each | `SCALER_STREAM_CONFIGURATION_MAP` | Static |
| Sensor bit depth (10, 12, 14 or 16 bits), and the smallest listed format that holds it | `SENSOR_INFO_WHITE_LEVEL` (for example 1023 → 10-bit, 16383 → 14-bit) | Static |
| Default RAW size and bytes per frame for each listed format | Largest default-mode size; × 2 for `RAW_SENSOR`, × 1.25 for `RAW10`, × 1.5 for `RAW12`, × 1.75 for `RAW14` | Static |
| Preview-only frame rate in a RAW session: the slowest minimum frame duration among the configured preview and RAW streams, for each RAW format and size | `getOutputMinFrameDuration` | Static |
| Preview + RAW frame rate: the same limit plus the RAW stream's stall duration, which applies only when RAW is targeted; whether it reaches 24, 30 and 60 fps. The measured rate is in table 17 | `getOutputMinFrameDuration`, `getOutputStallDuration` | Static |
| Full-resolution RAW sizes (later, non-binned) and binning factor | `SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION`, `SENSOR_INFO_BINNING_FACTOR` (API 31+) | Static |
| `ULTRA_HIGH_RESOLUTION_SENSOR`, `REMOSAIC_REPROCESSING` capabilities | `REQUEST_AVAILABLE_CAPABILITIES` | Static |
| Maximum RAW streams at once | `REQUEST_MAX_NUM_OUTPUT_RAW` | Static |
| Mandatory stream combinations that include RAW with a preview, and the 10-bit ones | `SCALER_MANDATORY_STREAM_COMBINATIONS`, `SCALER_MANDATORY_TEN_BIT_OUTPUT_STREAM_COMBINATIONS` (API 33+) | Static |
| Preview + RAW session supported, for each preview dynamic range (SDR, HLG10, …) | `CameraDeviceSetup.isSessionConfigurationSupported` (API 35+); otherwise the probe | Static or Probe |
| `CROPPED_RAW` stream use case | `SCALER_AVAILABLE_STREAM_USE_CASES` | Static |

## 4. Sensor and CFA

These fill `SensorProfile` ([frame-contract.md](frame-contract.md#sensorprofile-per-camera-and-sensor-pixel-mode-sent-at-session-start)).

| Entry | Source | Kind |
| --- | --- | --- |
| CFA layout (RGGB, GRBG, GBRG, BGGR, RGB, mono, NIR) | `SENSOR_INFO_COLOR_FILTER_ARRANGEMENT` | Static |
| Pixel array, pre-correction active array, active array (and their maximum-resolution versions) | `SENSOR_INFO_PIXEL_ARRAY_SIZE`, `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE`, `SENSOR_INFO_ACTIVE_ARRAY_SIZE`, `*_MAXIMUM_RESOLUTION` | Static |
| Physical sensor size | `SENSOR_INFO_PHYSICAL_SIZE` | Static |
| White level (static) | `SENSOR_INFO_WHITE_LEVEL` | Static |
| Black level pattern (static, per CFA channel) | `SENSOR_BLACK_LEVEL_PATTERN` | Static |
| Optical black regions | `SENSOR_OPTICAL_BLACK_REGIONS` | Static |
| Lens shading already applied to RAW | `SENSOR_INFO_LENS_SHADING_APPLIED` | Static |
| Sensitivity range, max analog sensitivity, post-RAW boost range | `SENSOR_INFO_SENSITIVITY_RANGE`, `SENSOR_MAX_ANALOG_SENSITIVITY`, `CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE` | Static |
| Exposure range and max frame duration | `SENSOR_INFO_EXPOSURE_TIME_RANGE`, `SENSOR_INFO_MAX_FRAME_DURATION` | Static |
| `MANUAL_SENSOR`, `READ_SENSOR_SETTINGS` capabilities | `REQUEST_AVAILABLE_CAPABILITIES` | Static |

## 5. Color calibration

These fill the color part of `SensorProfile` and drive [color.md](color.md). Matrices are shown in full.

| Entry | Source | Kind |
| --- | --- | --- |
| Reference illuminants 1 and 2 | `SENSOR_REFERENCE_ILLUMINANT1`, `SENSOR_REFERENCE_ILLUMINANT2` | Static |
| Color matrices 1 and 2 | `SENSOR_COLOR_TRANSFORM1`, `SENSOR_COLOR_TRANSFORM2` | Static |
| Forward matrices 1 and 2 | `SENSOR_FORWARD_MATRIX1`, `SENSOR_FORWARD_MATRIX2` | Static |
| Calibration transforms 1 and 2 | `SENSOR_CALIBRATION_TRANSFORM1`, `SENSOR_CALIBRATION_TRANSFORM2` | Static |
| White balance modes and CCT range | `CONTROL_AWB_AVAILABLE_MODES`, CCT range (existing in Ranges) | Static |
| Color correction and aberration modes | `COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES`, CCT color correction mode (API 36+) | Static |

## 6. Noise and defects

| Entry | Source | Kind |
| --- | --- | --- |
| Noise profile reported per capture | `SENSOR_NOISE_PROFILE` in `availableCaptureResultKeys` | Static |
| Green split reported per capture | `SENSOR_GREEN_SPLIT` in result keys | Static |
| Hot pixel map modes and hot pixel correction modes | `STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES`, `HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES` | Static |
| Noise reduction modes (preview only; RAW is unprocessed) | `NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES` | Static |

## 7. Lens

| Entry | Source | Kind |
| --- | --- | --- |
| Focal lengths, apertures, minimum focus, hyperfocal distance, focus calibration quality | `LENS_INFO_AVAILABLE_FOCAL_LENGTHS`, `LENS_INFO_AVAILABLE_APERTURES`, `LENS_INFO_MINIMUM_FOCUS_DISTANCE`, `LENS_INFO_HYPERFOCAL_DISTANCE`, `LENS_INFO_FOCUS_DISTANCE_CALIBRATION` | Static |
| Lens shading map size and map modes | `LENS_INFO_SHADING_MAP_SIZE`, `STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES` | Static |
| Intrinsic calibration, distortion (and maximum-resolution distortion), pose | `LENS_INTRINSIC_CALIBRATION`, `LENS_DISTORTION`, `LENS_DISTORTION_MAXIMUM_RESOLUTION`, `LENS_POSE_*` | Static |
| Optical stabilization modes | `LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION` | Static |

## 8. Capture result keys (the frame descriptor)

Each `FrameDescriptor` field: whether the camera lists the key (Static), and a sample value from the probe (Probe).

| Field | Result key |
| --- | --- |
| Sensor timestamp | `SENSOR_TIMESTAMP` |
| Active physical camera | `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID` |
| Sensor pixel mode | `SENSOR_PIXEL_MODE` |
| Crop | `SCALER_RAW_CROP_REGION` (API 34+), `SCALER_CROP_REGION`, `CONTROL_ZOOM_RATIO` |
| Dynamic black and white level | `SENSOR_DYNAMIC_BLACK_LEVEL`, `SENSOR_DYNAMIC_WHITE_LEVEL` |
| Lens shading map | `STATISTICS_LENS_SHADING_CORRECTION_MAP` |
| As-shot neutral | `SENSOR_NEUTRAL_COLOR_POINT` |
| White balance gains and transform | `COLOR_CORRECTION_GAINS`, `COLOR_CORRECTION_TRANSFORM` |
| Noise profile | `SENSOR_NOISE_PROFILE` |
| Green split | `SENSOR_GREEN_SPLIT` |
| Exposure | `SENSOR_SENSITIVITY`, `CONTROL_POST_RAW_SENSITIVITY_BOOST`, `SENSOR_EXPOSURE_TIME`, `SENSOR_FRAME_DURATION`, `SENSOR_ROLLING_SHUTTER_SKEW` |
| Lens | `LENS_APERTURE`, `LENS_FOCAL_LENGTH`, `LENS_FOCUS_DISTANCE`, `LENS_STATE`, `LENS_OPTICAL_STABILIZATION_MODE` |
| Hot pixel map | `STATISTICS_HOT_PIXEL_MAP` |

## 9. RAW-mode capture request keys

Each key RAW mode sends: whether the camera lists it (`availableCaptureRequestKeys`). All Static.

- `CONTROL_CAPTURE_INTENT` (`STILL_CAPTURE` for photos, `VIDEO_RECORD` while recording), and whether `TEMPLATE_STILL_CAPTURE`, `TEMPLATE_RECORD` and `TEMPLATE_MANUAL` can be created.
- `STATISTICS_LENS_SHADING_MAP_MODE` (`ON`, needed for the shading map).
- `STATISTICS_HOT_PIXEL_MAP_MODE` (`true`, `Boolean` key, gated on `STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES`).
- `SENSOR_PIXEL_MODE` (default; maximum resolution later).
- `CONTROL_ZOOM_RATIO`, `SCALER_CROP_REGION`.
- `CONTROL_AE_TARGET_FPS_RANGE`, and `CONTROL_AE_REGIONS`, `CONTROL_AF_REGIONS` and `CONTROL_AWB_REGIONS` for tap to meter.
- The manual sensor keys shared with video (`SENSOR_SENSITIVITY`, `SENSOR_EXPOSURE_TIME`, `SENSOR_FRAME_DURATION`, `LENS_FOCUS_DISTANCE`, `CONTROL_AE_MODE`, `CONTROL_AWB_MODE`).
- No `TONEMAP_*` keys: RAW mode sends none (the preview uses the camera's own tone mapping).

## 10. RAW capture probe

Runs as part of the probe (later phase): opens the RAW session with the real `camera/direct/` code, takes one capture with default settings, writes a DNG to app-private temp storage, and closes. All Probe.

| Entry | What's recorded |
| --- | --- |
| Session | Preview + RAW session created, for each preview dynamic range offered; session creation time; then each kind of request works in it: preview only, a preview + RAW photo, and a repeating preview + RAW request |
| RAW image | Format, width, height, plane count, pixel stride, row stride (padding bytes per row) |
| Pairing | Image and result timestamps match; capture failures and buffer losses; any capture left unpaired until the sweep |
| Latency | Shutter to result, shutter to image, in milliseconds |
| Lens | Active physical ID, which should be the default lens |
| Frame descriptor values | One sample of every field in table 8: black levels, white level, neutral, gains, transform, noise profile coefficients, shading map size and corner gain range, crop regions |
| WB and illuminant consistency | Compare `SENSOR_NEUTRAL_COLOR_POINT` against `1 / COLOR_CORRECTION_GAINS` (and `G_even` vs. `G_odd` split) under multiple illuminants (e.g., daylight, tungsten) |
| Black level check | Dynamic black level against the static pattern and the optical black regions |
| Copy-in | Time to copy the RAW plane into the engine's pool buffer |
| DNG | `DngCreator` write succeeded, file size, time |
