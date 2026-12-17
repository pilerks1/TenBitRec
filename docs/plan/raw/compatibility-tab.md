# RAW Mode: Compatibility Report Tab

Status: planned, not implemented. Nothing in this doc exists in code yet; what the report shows today is in [../../app-structure.md](../../app-structure.md#compatibility-report).

The new RAW tab of the compatibility screen: RAW mode from end to end, photos and video. The report's overall plan (tabs, kinds of entries, the probe, where the code goes, manual checks, order of work) is in [../compatibility-report.md](../compatibility-report.md).

Tables in pipeline order. Every Camera2 entry reads the selected camera.

## 1. RAW mode support (summary)

The same result the app uses to offer RAW mode, with the reason when it's unavailable.

| Entry | Source | Kind |
| --- | --- | --- |
| Main lens with RAW: binding case (single camera, public main lens, hidden main lens, or not supported) | `RawCameraSelector` | Static |
| GPU engine: device created with the required features | `describeDevice()` | Static |
| HEIC hardware encoder | `RawEncoderCapabilities` | Static |
| 10-bit output: API 33+, a 10-bit HEIC profile, and P010 input | `RawEncoderCapabilities` | Static |
| Result: Available, or Unavailable with the first failing reason | `RawModeSupport` | Static |
| Video capture: a RAW format and size whose minimum frame duration allows a video frame rate (table 3), a hardware 10-bit video encoder (table 17), and, once probed, a sustained stream; Available or Unavailable with the first failing reason. Photos don't depend on it | `RawModeSupport` | Static, and Probe for the sustained stream |

## 2. Camera selection and zoom

| Entry | Source | Kind |
| --- | --- | --- |
| Main lens and how it was found (zoom ratio 1.0, unique; or a single-camera phone) | `RawCameraSelector` | Static |
| Main lens lists RAW | Its own `REQUEST_AVAILABLE_CAPABILITIES` (`RAW`) | Static |
| How it's opened: directly (public id), or through the logical camera with `setPhysicalCameraId` (hidden id) | Public camera list | Static |
| Hidden main lens only: physical request keys available (zoom, manual sensor keys) | `availablePhysicalCameraRequestKeys` | Static |
| Later, with RAW zoom: zoom range in RAW mode, the main lens's `CONTROL_ZOOM_RATIO_RANGE` capped by the encoder's minimum photo size | `RawCameraSelector`, `RawEncoderCapabilities` | Static |
| Later, with RAW zoom: photo size at 1×, 2× and maximum zoom, and for each video output size the zoom it allows with no upscaling | Crop geometry rules | Static |
| Later, logical camera: logical camera lists RAW; multi-resolution RAW entries (physical ID, size) | `REQUEST_AVAILABLE_CAPABILITIES`, `SCALER_MULTI_RESOLUTION_STREAM_CONFIGURATION_MAP` (API 31+) | Static |

## 3. RAW streams and sessions

| Entry | Source | Kind |
| --- | --- | --- |
| RAW formats listed: `RAW10`, `RAW12`, `RAW14` (where the platform defines `ImageFormat.RAW14`), `RAW_SENSOR` (16-bit container), `RAW_PRIVATE` (vendor layout, not used); output sizes for each | `SCALER_STREAM_CONFIGURATION_MAP` | Static |
| Sensor bit depth (10, 12, 14 or 16 bits), and the smallest listed format that holds it | `SENSOR_INFO_WHITE_LEVEL` (for example 1023 → 10-bit, 16383 → 14-bit) | Static |
| Default RAW size and bytes per frame for each listed format | Largest default-mode size; × 2 for `RAW_SENSOR`, × 1.25 for `RAW10`, × 1.5 for `RAW12`, × 1.75 for `RAW14` | Static |
| Minimum frame duration and stall duration for each listed RAW format at each size, and the frame rate that allows (whether it reaches 24, 30 and 60 fps) | `getOutputMinFrameDuration`, `getOutputStallDuration` | Static |
| Full-resolution RAW sizes (later, non-binned) and binning factor | `SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION`, `SENSOR_INFO_BINNING_FACTOR` (API 31+) | Static |
| `ULTRA_HIGH_RESOLUTION_SENSOR`, `REMOSAIC_REPROCESSING` capabilities | `REQUEST_AVAILABLE_CAPABILITIES` | Static |
| Mandatory stream combinations that include RAW with a preview, and the 10-bit ones | `SCALER_MANDATORY_STREAM_COMBINATIONS`, `SCALER_MANDATORY_TEN_BIT_OUTPUT_STREAM_COMBINATIONS` (API 33+) | Static |
| Preview + RAW session supported, for each preview dynamic range (SDR, HLG10, …) | `CameraDeviceSetup.isSessionConfigurationSupported` (API 35+); otherwise the probe | Static or Probe |
| `CROPPED_RAW` stream use case | `SCALER_AVAILABLE_STREAM_USE_CASES` | Static |

## 4. Sensor and CFA

These fill `SensorProfile` ([frame-contract.md](frame-contract.md#sensorprofile-per-camera-sent-at-session-start)).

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

Each key RAW mode sends: whether the camera lists it (`availableCaptureRequestKeys`, and `availablePhysicalCameraRequestKeys` for keys sent to a physical camera). All Static.

- `CONTROL_CAPTURE_INTENT` (`STILL_CAPTURE` for photos, `VIDEO_RECORD` while recording), and whether `TEMPLATE_STILL_CAPTURE`, `TEMPLATE_RECORD` and `TEMPLATE_MANUAL` can be created.
- `STATISTICS_LENS_SHADING_MAP_MODE` (`ON`, needed for the shading map).
- `STATISTICS_HOT_PIXEL_MAP_MODE`.
- `SENSOR_PIXEL_MODE` (default; maximum resolution later).
- `CONTROL_ZOOM_RATIO`, `SCALER_CROP_REGION`.
- `CONTROL_POST_RAW_SENSITIVITY_BOOST`.
- The manual sensor keys shared with video (`SENSOR_SENSITIVITY`, `SENSOR_EXPOSURE_TIME`, `SENSOR_FRAME_DURATION`, `LENS_FOCUS_DISTANCE`, `CONTROL_AE_MODE`, `CONTROL_AWB_MODE`).
- No `TONEMAP_*` keys: RAW mode sends none (the preview uses the camera's own tone mapping).

## 10. RAW capture probe

Runs as part of the probe (later phase): opens the RAW session with the real `camera/direct/` code, takes one capture with default settings at each lens shortcut, writes a DNG to app-private temp storage, and closes. All Probe.

| Entry | What's recorded |
| --- | --- |
| Session | Preview + RAW session created, for each preview dynamic range offered; session creation time |
| RAW image | Format, width, height, plane count, pixel stride, row stride (padding bytes per row) |
| Pairing | Image and result timestamps match; capture failures and buffer losses; any capture left unpaired until the sweep |
| Latency | Shutter to result, shutter to image, in milliseconds |
| Lens switching | Active physical ID at each lens shortcut; whether RAW follows the lens; RAW size per lens |
| Frame descriptor values | One sample of every field in table 8: black levels, white level, neutral, gains, transform, noise profile coefficients, shading map size, crop regions |
| Black level check | Dynamic black level against the static pattern and the optical black regions |
| Copy-in | Time to copy the RAW plane into the engine's pool buffer |
| DNG | `DngCreator` write succeeded, file size, time |

## 11. GPU engine

From one `describeDevice()` call into the engine. The same description gates RAW mode.

| Entry | Source | Kind |
| --- | --- | --- |
| Vulkan instance and device API version | `vkEnumerateInstanceVersion`, `VkPhysicalDeviceProperties.apiVersion` | Static |
| GPU name, vendor and device IDs, device type | `VkPhysicalDeviceProperties` | Static |
| Driver ID, name, info and version, conformance version | `VkPhysicalDeviceDriverProperties` | Static |
| Required features: 16-bit storage buffers, `shaderFloat16` | `VkPhysicalDevice16BitStorageFeatures`, `VkPhysicalDeviceShaderFloat16Int8Features` | Static |
| Other useful features: `shaderInt16`, 8-bit storage | `VkPhysicalDeviceFeatures`, `VkPhysicalDevice8BitStorageFeatures` | Static |
| Compute limits: workgroup size, count and invocations, shared memory size | `VkPhysicalDeviceLimits` | Static |
| Buffer and memory limits: max storage buffer range, max allocation count, push constant size, storage buffer offset alignment, non-coherent atom size | `VkPhysicalDeviceLimits` | Static |
| Timestamps: period, compute queue support, valid bits | `timestampPeriod`, `timestampComputeAndGraphics`, queue family `timestampValidBits` | Static |
| Subgroups: size, supported operations and stages, size control | `VkPhysicalDeviceSubgroupProperties`, `VK_EXT_subgroup_size_control` | Static |
| Memory heaps and types: device-local and host-visible, coherent and cached (unified memory check) | `VkPhysicalDeviceMemoryProperties` | Static |
| Memory type chosen for the RAW and hand-off pool buffers: cached, and whether coherent (flush and invalidate needed) | Engine allocator | Static |
| Memory budget support | `VK_EXT_memory_budget` | Static |
| Compute queue families | `vkGetPhysicalDeviceQueueFamilyProperties` | Static |
| Required feature: timeline semaphores | `VkPhysicalDeviceTimelineSemaphoreFeatures` | Static |
| Extensions used now or later | `VK_KHR_16bit_storage`, `VK_KHR_shader_float16_int8`, `VK_KHR_driver_properties`, `VK_EXT_debug_utils`, `VK_KHR_timeline_semaphore`, `VK_EXT_memory_budget`, `VK_ANDROID_external_memory_android_hardware_buffer`, `VK_EXT_external_memory_host`, `VK_KHR_sampler_ycbcr_conversion`, `VK_EXT_queue_family_foreign` | Static |
| Host pointer import: alignment the device requires | `VkPhysicalDeviceExternalMemoryHostPropertiesEXT.minImportedHostPointerAlignment` | Static |
| Storage support for the formats the passes use | `vkGetPhysicalDeviceFormatProperties` per format | Static |
| Pipeline cache: present on disk, size | Engine | Static |
| All shader pipelines build on this driver | Engine, at device creation | Static |
| CPU features | `getauxval(AT_HWCAP/AT_HWCAP2)`: FP16, dot product, I8MM, BF16, SVE, SVE2 | Static |
| Engine probe: develop a synthetic RAW at the default size; time per pass and total; peak engine memory; slowest command-buffer batch (against the driver's GPU timeout) | Engine | Probe |

## 12. Memory and queue

| Entry | Source | Kind |
| --- | --- | --- |
| Total and available RAM, low-memory threshold | `ActivityManager.getMemoryInfo` | Static |
| Memory class, large memory class, low-RAM device | `ActivityManager` | Static |
| Bytes per job: RAW, 8-bit and 10-bit hand-off images at the default size | Computed | Static |
| Default queue byte budget, and how many photos fit | Engine budget rule ([engine.md](engine.md#job-queue-and-backpressure)) | Static |

## 13. HEIC encoder

From `MediaCodecList` through `RawEncoderCapabilities`. One row group per encoder for `image/vnd.android.heic`.

| Entry | Source | Kind |
| --- | --- | --- |
| Encoder name, canonical name, hardware-accelerated, software-only, vendor | `MediaCodecInfo` | Static |
| Input color formats: `COLOR_FormatYUV420Flexible`, `COLOR_FormatYUVP010` (API 33+) | `CodecCapabilities.colorFormats` | Static |
| Profiles: Main Still, Main, Main 10 | `CodecCapabilities.profileLevels` | Static |
| Supported widths and heights, width and height alignment, minimum size; default size supported | `VideoCapabilities` | Static |
| Bitrate modes (constant quality), quality range, complexity range | `EncoderCapabilities` | Static |
| Input layout for NV12 and P010: stride, slice height, plane row and pixel strides | `getInputFormat`, `getInputImage` | Probe |
| Output grid: tile size, grid rows and columns | Output `MediaFormat` | Probe |

## 14. Encode probe

Part of the probe (later phase). Encodes a small synthetic image to an app-private temporary file through the real `StillHeifEncoder`, then reads it back. Runs for 8-bit SDR, 10-bit HLG and 10-bit PQ, each where supported. All Probe.

| Entry | How |
| --- | --- |
| Encode and mux succeeded; time; file size | `StillHeifEncoder` |
| Color tags read back: primaries, transfer, matrix, range | `MediaExtractor` track `KEY_COLOR_STANDARD`, `KEY_COLOR_TRANSFER`, `KEY_COLOR_RANGE` |
| Bit depth read back | Track format and profile |
| Rotation read back | Track `KEY_ROTATION` |
| EXIF item present (flag `16` accepted), and fields read back | `ExifInterface` on the file |

## 15. Later formats and fallbacks

Listed so the later options can be judged per device. All Static.

| Entry | Source | Used for |
| --- | --- | --- |
| Hardware HEVC video encoders with Main 10 and P010 | `MediaCodecList` (`video/hevc`) | HEIC tiling fallback on phones without a HEIC encoder |
| Hardware AVIF / AV1 encoders, 10-bit | `MediaCodecList` (`image/avif`, `video/av01`) | Later AVIF output |
| Hardware APV encoders | `MediaCodecList` (`video/apv`, API 36+) | Later formats, video in RAW mode |
| AV1 and JPEG XL software options | Bundled libraries (none yet) | "Beyond 10 bits" ([encoding.md](encoding.md)) |

## 16. Input and encoder input tiers

The tiers are defined in [engine.md](engine.md#input-tiers) (input) and [encoding.md](encoding.md#encoder-input-tiers) (encoder input), ranked by efficiency, each with a copy fallback that needs no probe. A tier that fails or can't be probed isn't used, and the reason is shown.

**Input tiers.** Run for each RAW format the camera lists, at the default size, on a live image from the real reader.

| Entry | Source | Kind |
| --- | --- | --- |
| A reader with GPU read usage can be created for the format | `ImageReader.Builder.setUsage` / `AImageReader_newWithUsage` | Probe |
| Tier 1: the RAW image's hardware buffer imports into Vulkan in a form the shader can read raw (a VkFormat, or a `BLOB` buffer), not only as an external format; the reported format, external format and memory types | `vkGetAndroidHardwareBufferPropertiesANDROID`, `AHardwareBuffer_describe` | Probe |
| Tier 2: the plane's address meets the alignment, and imports as a `VkBuffer` | `vkGetMemoryHostPointerPropertiesEXT`, then the import | Probe |
| Tier 1 and 2: the GPU reads the same values the CPU sees (a checksum over the plane, computed on both sides) | Engine | Probe |
| Tier 3 (copy): copy-in time for the format | Engine | Probe |
| Input tier chosen | `ProcessingTierSelector` | Probe |

**Encoder input tiers.** Static entries for every encoder below; probes for the HEIC encoder (photos, tiers 1 and 4) and, for video, the hardware HEVC Main10, APV and AV1 encoders (tiers 1–4).

| Entry | Source | Kind |
| --- | --- | --- |
| Hardware buffers allocatable with GPU write and video-encode usage: `YCBCR_P010`, NV12 (`YCBCR_420_888`), `RGBA_1010102`, `RGBA_8888` | `HardwareBuffer.isSupported` | Static |
| Vulkan format support for those buffers: storage and color-attachment usage for the two-plane formats and their per-plane views (`G10X6_B10X6R10X6_2PLANE_420_UNORM_3PACK16`, `G8_B8R8_2PLANE_420_UNORM`), and color attachment for `A2B10G10R10_UNORM_PACK32` and `R8G8B8A8_UNORM` | `vkGetPhysicalDeviceFormatProperties`, `vkGetPhysicalDeviceImageFormatProperties2` with `VkPhysicalDeviceExternalImageFormatInfo` | Static |
| `ImageWriter` on the encoder's input surface accepts each hardware buffer format and dataspace (SDR, HLG, PQ) | `ImageWriter.Builder` (`setHardwareBufferFormat`, `setDataSpace`, `setUsage`) | Probe |
| Tier 1: a P010 or NV12 buffer dequeued from that `ImageWriter` imports into Vulkan and each plane can be written; the encoder accepts it, including any vendor-compressed layout | Engine, `ImageWriter` | Probe |
| Tier 1, block model: the codec configured with `CONFIGURE_FLAG_USE_BLOCK_MODEL` accepts the engine's own P010 or NV12 buffer through `setHardwareBuffer`, and Vulkan can write it | `MediaCodec`, engine | Probe |
| Tier 2: an `RGBA_1010102` or `RGBA_8888` buffer dequeued from that `ImageWriter` imports as a color attachment and can be rendered into | Engine, `ImageWriter` | Probe |
| Tier 3: the block-model codec accepts an RGBA hardware buffer | `MediaCodec`, engine | Probe |
| Round trip, for each tier that passed, at each bit depth and dataspace the encoder offers: encode a test pattern (grey ramp, color bars, near-black and near-white codes), decode it, and compare the decoded values. Shows whether the encoder kept the bit depth and honored the declared dataspace (matrix, range and transfer), not only whether it wrote the tags | `MediaCodec` encoder and decoder | Probe |
| Tags read back from the round trip: `colr`/VUI primaries, transfer, matrix and range | `MediaExtractor` track format | Probe |
| Encoder tier chosen, per encoder | `ProcessingTierSelector` | Probe |

## 17. Video capture

| Entry | Source | Kind |
| --- | --- | --- |
| For each RAW format and size, whether its minimum frame duration allows 30 and 60 fps | Table 3 | Static |
| Sustained RAW stream: a preview + RAW session with a repeating request at 30 and at 60 fps, for each format at the largest size whose minimum frame duration allows that rate; delivered frame rate, dropped frames and buffer losses over a few seconds | Real `camera/direct/` session code | Probe |
| Timestamp source is `REALTIME` (needed for A/V sync) | `SENSOR_INFO_TIMESTAMP_SOURCE` | Static |
| Hardware video encoders for video in RAW mode, with 10-bit profiles and maximum size and frame rate: HEVC Main10, APV 422-10, AV1 10-bit | `MediaCodecList`, `VideoCapabilities.getSupportedFrameRatesFor` | Static |

