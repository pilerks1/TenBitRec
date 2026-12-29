# RAW Mode: Compatibility Report, Encoders

Status: planned, not implemented. Nothing in this doc exists in code yet; what the report shows today is in [../../app-structure.md](../../app-structure.md#compatibility-report).

The output side of the compatibility report: photo and video encoders, validation of what they write, whether developed frames can reach them without a copy, and video capture as a whole. The report's overall plan, including what a query and a test are and when they run, is in [../compatibility-report.md](../compatibility-report.md). Nothing here opens the camera.

What the app does with the results is in the doc that owns each area: range and chroma location in [color-output.md](color-output.md), HEIC color tags and bit depth in [photo-output.md](photo-output.md), encoder tiers in [encoding.md](encoding.md#encoder-input-tiers).

## Encoders

All queries, through `RawEncoderCapabilities`. One group of rows per encoder in `MediaCodecList(REGULAR_CODECS).getCodecInfos()` for each type below. Aliases (`isAlias`) are skipped.

| Type | Constant | Used for |
| --- | --- | --- |
| HEIC | `MIMETYPE_IMAGE_ANDROID_HEIC` | Photos |
| HEVC | `MIMETYPE_VIDEO_HEVC` | Video; later, tiled photos on phones without a HEIC encoder |
| APV | `MIMETYPE_VIDEO_APV` (36) | Later video |
| AV1 | `MIMETYPE_VIDEO_AV1` | Later video |
| AVIF | `MIMETYPE_IMAGE_AVIF` (34) | Later photos |

| Entry | Call |
| --- | --- |
| Name, hardware or software, from the manufacturer | `MediaCodecInfo.getName`, `isHardwareAccelerated`, `isSoftwareOnly`, `isVendor` |
| Profiles and levels, and whether any is 10-bit. Android has no 10-bit HEIC profile constant, so for HEIC only output validation settles bit depth | `CodecCapabilities.profileLevels` |
| Input formats: 8-bit 4:2:0, 10-bit 4:2:0, 10-bit 4:2:2, surface, 10-bit RGB | `CodecCapabilities.colorFormats`: `COLOR_FormatYUV420Flexible`, `COLOR_FormatYUVP010` (33), `COLOR_FormatYUVP210` (36), `COLOR_FormatSurface`, `COLOR_Format32bitABGR2101010` (33) |
| Sizes and alignment | `VideoCapabilities.getSupportedWidths`, `getSupportedHeights`, `getWidthAlignment`, `getHeightAlignment` |
| The final output size after snapping ([frame-contract.md](frame-contract.md#crop-geometry)), and whether it is accepted | `VideoCapabilities.isSizeSupported` |
| Frame rates at that size: allowed, and measured by the manufacturer | `getSupportedFrameRatesFor`, `getAchievableFrameRatesFor` |
| Size and rate combinations the manufacturer guarantees | `getSupportedPerformancePoints` |
| Bitrate range; bitrate modes; quality and complexity ranges | `getBitrateRange`; `EncoderCapabilities.isBitrateModeSupported`, `getQualityRange`, `getComplexityRange` |
| Encoders that can run at once | `CodecCapabilities.getMaxSupportedInstances` |
| Optional features: HLG and HDR editing, color changes while running, quantizer limits, detached surface | `CodecCapabilities.isFeatureSupported`: `FEATURE_HlgEditing` (35), `FEATURE_HdrEditing` (33), `FEATURE_DynamicColorAspects` (35), `FEATURE_QpBounds` (31), `FEATURE_DetachedSurface` (35) |

Software HEVC encoders are listed and never used ([encoding.md](encoding.md#licensing)).

## Output validation

A test. It decides which output combinations may be offered, because an encoder can accept a setting and still write something else.

Encodes a synthetic pattern through the real `StillHeifEncoder` (and, with M6, `RawVideoEncoder`) at the **real output size** (for example 4080 × 3060), since a small image can pass where a full-size one fails on tiling or alignment. One run each for **8-bit SDR, 10-bit SDR, 10-bit HLG, 10-bit PQ and 10-bit Apple Log** (transfer left out), where the encoder lists the input format. It has a time limit, reports progress, and saves each result.

| Entry | How |
| --- | --- |
| Input buffer layout: strides, slice height | `MediaCodec.getInputFormat`, `getInputImage` |
| Encoded and written; time; file size | The real encoder and `MediaMuxer` |
| Tile size and grid | Output `MediaFormat`: `KEY_TILE_WIDTH`, `KEY_TILE_HEIGHT`, `KEY_GRID_COLUMNS`, `KEY_GRID_ROWS` |
| Color tags: primaries, transfer, matrix, range | `MediaExtractor.getTrackFormat` **and** the file's own `colr` (`nclx`) box and its link to the main image. `MediaExtractor` alone isn't trusted |
| Bit depth and full-range flag | The HEVC sequence header: `bit_depth_luma_minus8`, `video_full_range_flag`, color description |
| Real 10-bit precision | Decode a fine ramp and count its steps ([color-output.md](color-output.md#output-color-description)) |
| Chroma sample location, given to the engine's output stage | `chroma_sample_loc_type` in the sequence header, and a decoded chroma edge |
| Rotation | `KEY_ROTATION` and HEIF `irot` |
| EXIF present and readable | `ExifInterface` |

- **Apple Log:** Android may fill in an omitted transfer with SDR (`TransferSMPTE170M`). Accepted only when the encoded transfer is unspecified (ISO code `2`) or absent with the other tags kept. BT.709/SDR, HLG and PQ are rejected.
- **A combination that fails or hasn't run** isn't offered ([design.md](design.md#settings-policy-raw-mode-exceptions)).

## Zero-copy output

Whether the engine can write straight into the encoder's own buffers. The tiers are defined in [encoding.md](encoding.md#encoder-input-tiers): YUV hardware buffer (1), RGB through `ImageWriter` (2), RGB through the block model (3) and the copy (4). HEIC is checked for tiers 1 and 4; the video encoders for all four. The encoder needs no camera, so these results are final.

### Queries

| Entry | Call |
| --- | --- |
| The phone can allocate the buffer for GPU writing and video encoding: `YCBCR_P010` (33), `YCBCR_420_888`, `RGBA_1010102`, `RGBA_8888`, and `YCBCR_P210` (36) for APV | `HardwareBuffer.isSupported` with `USAGE_GPU_COLOR_OUTPUT` and `USAGE_VIDEO_ENCODE`; again with `USAGE_GPU_DATA_BUFFER` |
| Vulkan can write each format, as a storage image and as a color attachment: `G10X6_B10X6R10X6_2PLANE_420_UNORM_3PACK16`, `G8_B8R8_2PLANE_420_UNORM`, their planes (`R10X6`, `R10X6G10X6`, `R8`, `R8G8`), `A2B10G10R10_UNORM_PACK32`, `R8G8B8A8_UNORM` | `vkGetPhysicalDeviceFormatProperties` |
| The same for an imported hardware buffer | `vkGetPhysicalDeviceImageFormatProperties2` with `VkPhysicalDeviceExternalImageFormatInfo` |
| Tier 4: the encoder takes buffers in ordinary memory | Input formats above |

### Import test

Gets a buffer the way each tier would, imports it and writes one color. Lands with M3.

| Entry | Call |
| --- | --- |
| Tiers 1 and 2: the encoder's input surface accepts each buffer format and dataspace (SDR, HLG, PQ) | `MediaCodec.createInputSurface`; `ImageWriter.Builder` (33): `setHardwareBufferFormat`, `setDataSpace`, `setUsage` |
| Tiers 1 and 2: the buffer it hands out | `ImageWriter.dequeueInputImage`, `Image.getHardwareBuffer`, `Image.getFence` (33) |
| Tiers 1 and 3: the encoder starts in block mode and accepts the engine's buffer | `MediaCodec.CONFIGURE_FLAG_USE_BLOCK_MODEL`, `MediaCodec.QueueRequest.setHardwareBuffer` |
| What the buffer is to Vulkan, and whether it imports | `vkGetAndroidHardwareBufferPropertiesANDROID`, `vkAllocateMemory` with `VkImportAndroidHardwareBufferInfoANDROID` |
| The engine can write it: each plane (tier 1), or as a color attachment (tiers 2 and 3) | One clear, then a CPU or decoder read-back |

A pass here means **Possible**, not usable. The round trip decides.

### Round trip

For each tier that is possible, at each bit depth and dataspace the encoder offers. Tier 2 lands with M6 if M6 uses it; the rest is later work.

| Entry | How |
| --- | --- |
| Decoded values match | Encode a grey ramp, color bars and near-black and near-white codes, decode with `MediaCodec`, compare. Shows whether bit depth, matrix, range and transfer were really kept |
| Tags match | As in output validation |
| Frames per second, against the copy tier | Encode a few seconds of synthetic frames at the output size, untimed by any display or camera |
| Encoder tier chosen, per encoder | `ProcessingTierSelector` |

## Video capture

Whether RAW mode can record, and the first reason it can't. The conditions are in [design.md](design.md#device-support).

| Entry | Kind | Call |
| --- | --- | --- |
| Highest frame rate per RAW format and size | Query | [RAW formats and streams](compatibility-tab.md#raw-formats-and-streams) |
| A hardware 10-bit encoder accepts the exact size, rate, profile and bitrate together | Query | `VideoCapabilities.areSizeAndRateSupported`, `CodecCapabilities.isFormatSupported` with the full `MediaFormat` |
| Audio clock that matches the camera's | Query | `SENSOR_INFO_TIMESTAMP_SOURCE`: `REALTIME` → `TIMEBASE_BOOTTIME`, `UNKNOWN` → `TIMEBASE_MONOTONIC` |
| Highest frame rate: the lower of the camera's and the encoder's | Computed | The entries above |

What the camera really sustains, and how fast the engine develops, come from the later [camera probe](../compatibility-camera-probe.md#sustained-raw-stream).
