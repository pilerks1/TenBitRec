# RAW Mode: Compatibility Report, Engine and Encoders

Status: planned, not implemented. Nothing in this doc exists in code yet; what the report shows today is in [../../app-structure.md](../../app-structure.md#compatibility-report).

The second half of the compatibility report's RAW tab: tables 11–17, the GPU engine, memory, encoders, input and encoder input tiers, and video capture. Tables 1–10 are in [compatibility-tab.md](compatibility-tab.md), and the report's overall plan is in [../compatibility-report.md](../compatibility-report.md).

What the app does with the results is in the doc that owns each area: range and chroma location in [color-output.md](color-output.md), HEIC color tags and bit depth in [photo-output.md](photo-output.md), encoder tiers in [encoding.md](encoding.md#encoder-input-tiers).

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
| Profiles: Main Still, Main, Main 10 (note: Android exposes no dedicated HEIC Main10 profile constant; check actual encoder profile levels and output bitstream bit depth) | `CodecCapabilities.profileLevels` | Static |
| Supported widths and heights, width and height alignment, minimum size; default size supported | `VideoCapabilities` | Static |
| Bitrate modes (constant quality), quality range, complexity range | `EncoderCapabilities` | Static |
| Input layout for NV12 and P010: stride, slice height, plane row and pixel strides | `getInputFormat`, `getInputImage` | Probe |
| Output grid: tile size, grid rows and columns | Output `MediaFormat` | Probe |

## 14. Encode probe

Runs during the **first-launch required scan** (encoder-only synthetic buffers, no camera opened; bounded execution with progress reporting and saved results; [../compatibility-report.md](../compatibility-report.md#the-probe-later-phase)). Final acceptance encodes a synthetic pattern at the **actual resolved output dimensions** (for example `4080 × 3060`), since small images can pass while full-size HEIC grid tiling, alignment, or buffer paths fail; small patterns are kept only for quick preliminary diagnostics. Runs for **8-bit SDR, 10-bit SDR, 10-bit HLG, 10-bit PQ, and 10-bit Apple Log** (transfer omitted), each where supported. All Probe.

- **Apple Log transfer acceptance rule:** AOSP `ColorUtils` may default an omitted transfer to `TransferSMPTE170M` (SDR). Accept Apple Log only when the encoded transfer is **unspecified (ISO transfer code `2`)** or **absent** (with other required metadata preserved); reject BT.709/SDR, HLG, and PQ.

| Entry | How |
| --- | --- |
| Encode and mux succeeded; time; file size | `StillHeifEncoder` |
| Color tags read back: primaries, transfer, matrix, range | `MediaExtractor` track keys **and** direct binary parsing of the HEIF `colr` (`nclx`) box and its association with the primary item (do not trust `MediaExtractor` alone) |
| Bit depth and full-range flag read back | Direct HEVC SPS/VUI bitstream inspection (`bit_depth_luma_minus8`, `video_full_range_flag`, colour description) |
| Effective chroma sample location | Direct HEVC VUI `chroma_sample_loc_type` inspection (plus chroma-edge test pattern decode); passed into the engine's Y′CbCr output stage |
| Rotation read back | Track `KEY_ROTATION` and HEIF `irot` |
| EXIF item present (flag `16` accepted), and fields read back | `ExifInterface` on the file |

## 15. Later formats and fallbacks

Listed so the later options can be judged per device. All Static.

| Entry | Source | Used for |
| --- | --- | --- |
| Hardware HEVC video encoders with Main 10 and P010 | `MediaCodecList` (`video/hevc`) | HEIC tiling fallback on phones without a HEIC encoder |
| Hardware AVIF / AV1 encoders, 10-bit | `MediaCodecList` (`image/avif`, `video/av01`) | Later AVIF output |
| Hardware APV encoders | `MediaCodecList` (`video/apv`, API 36+) | Later formats, video in RAW mode |
| AV1 and JPEG XL software options | Bundled libraries (none yet) | "Beyond 10 bits" ([photo-output.md](photo-output.md#beyond-10-bits-later)) |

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
| Tags read back from the round trip: `colr`/VUI primaries, transfer, matrix, range, `video_full_range_flag`, and `chroma_sample_loc_type` | `MediaExtractor` track format **and** direct SPS/VUI bitstream parser | Probe |
| Encoder tier chosen, per encoder | `ProcessingTierSelector` | Probe |

## 17. Video capture

| Entry | Source | Kind |
| --- | --- | --- |
| For each RAW format and size, whether its minimum frame duration and stall duration allow 30 and 60 fps | Table 3 | Static |
| Sustained RAW stream: a preview + RAW session with a repeating request at 30 and at 60 fps, for each format at the largest size whose minimum frame duration allows that rate; delivered frame rate, dropped frames and buffer losses over a few seconds | Real `camera/direct/` session code | Probe |
| Timestamp source, `REALTIME` or `UNKNOWN`, and the audio clock it is matched with | `SENSOR_INFO_TIMESTAMP_SOURCE` | Static |
| Hardware video encoders for video in RAW mode, with 10-bit profiles and maximum size and frame rate: HEVC Main10, APV 422-10, AV1 10-bit | `MediaCodecList`, `VideoCapabilities.getSupportedFrameRatesFor` | Static |
