# RAW Mode: Frame Contract

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

The engine has one input contract, used the same way on the phone and on the desktop. It has two parts: what the sensor delivered, and what to do with it. On the phone it is built from Camera2 metadata; on the desktop it is built from a DNG's tags.

## `SensorProfile` (per camera, sent at session start)

From the bound camera's `CameraCharacteristics`. The first version binds only the main lens, so one profile is sent per session; the camera id is part of the profile so several can be sent once other lenses and the logical camera arrive.

- Camera id (and, for a hidden main lens, the logical id it's reached through), sensor orientation, facing
- Pixel array, active array (normal and maximum-resolution), pre-correction active array
- CFA arrangement (RGGB, GRBG, GBRG, BGGR, mono), and quad-Bayer/maximum-resolution capability
- Static black level pattern, white level
- Reference illuminants 1 and 2; color matrices 1/2; forward matrices 1/2; calibration transforms 1/2
- Whether lens shading is already applied to RAW (`SENSOR_INFO_LENS_SHADING_APPLIED`)
- Lens intrinsics and distortion, where reported

## `FrameDescriptor` (per frame)

From the RAW image and its `TotalCaptureResult`, for every photo and every recorded frame:

- Descriptor version, capture id, camera session generation, sensor timestamp
- Camera id the frame came from, which selects the `SensorProfile` (always the main lens in the first version; from `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID` once logical-camera RAW arrives)
- Image layout: width, height, row stride, sensor pixel mode (default binned; maximum resolution later), and pixel format: `RAW_SENSOR` (16 bits per photosite) or packed `RAW10`, `RAW12` or `RAW14` (`RAW14` where the platform defines `ImageFormat.RAW14`: four pixels in 7 bytes). The first pass reads all of them through the same stride-aware indexing, so neither the format nor the input tier (see [engine.md](engine.md#capture-input)) changes shader logic. The format comes from `RawSettings`; the packed formats carry less data than `RAW_SENSOR` (`RAW10` 37.5% less, `RAW14` 12.5% less), which matters most for video
- Crop: the effective field of view as one rectangle in RAW pixel coordinates, computed by Kotlin from `SCALER_RAW_CROP_REGION` where reported (API 34+), else from `SCALER_CROP_REGION` and `CONTROL_ZOOM_RATIO`, so the output matches the preview's field of view (geometry rules below; how zoom works is in [camera-session.md](camera-session.md#zoom))
- Levels: dynamic black level per CFA channel, dynamic white level (falling back to the static values)
- Lens shading map: size and 4-channel gains (requires `STATISTICS_LENS_SHADING_MAP_MODE_ON` in the photo and recording requests)
- White balance: as-shot neutral, color correction gains and transform, the requested WB mode and CCT/tint
- Noise profile (scale and offset per CFA channel)
- Exposure: sensitivity, post-RAW sensitivity boost (recorded for reference, not applied; see [color.md](color.md)), exposure time, frame duration, aperture, focal length, focus distance
- Hot pixel map, where reported

### Crop geometry

The RAW frame is the full active array whatever the zoom. In the first version RAW mode is 1× only, so the crop is the 4:3 field of view of the whole active array; digital zoom, a smaller crop, comes with the later zoom milestone ([camera-session.md](camera-session.md#zoom)). In the default (binned) mode the crop region's active-array coordinates map directly onto the binned RAW. The rectangle also covers the 4:3 preview aspect, so the photo's and video's framing matches the preview.

- The crop rectangle is snapped to even coordinates and even width and height, so it keeps the 2×2 CFA phase and gives the even dimensions 4:2:0 chroma needs.
- Width and height are then rounded down to the encoder's reported width and height alignment (the HEIC encoder for photos, the video encoder for recordings).
- **Photos** are the cropped size, never scaled. With zoom (later), a 2× crop of a 12 MP RAW gives about a 3 MP photo of real pixels, and zoom is capped so the crop never falls below the encoder's minimum size.
- **Video** has a fixed output size from `RawSettings`: the native crop size or a smaller one. The output stage resamples the crop to it (see Resample). In the first version that is a downscale or nothing, never an upscale, so video is always full quality. Upscaling arrives with zoom.
- Kotlin computes the snapped rectangle (it knows the encoder's limits) and sends it in the descriptor, so the engine and the encoder agree on the output size.

### Resample (video only)

The last step of the video kernel maps each output pixel onto the crop.

- **Same size:** no resampling.
- **Downscale (first version):** each output pixel filters the source pixels under it inside the fused shader, so there's no intermediate and the total work is about the same as developing the crop once. Downscaling is supersampling and looks good; for example 4000 × 3000 to 1440 × 1080.
- **Upscale (later, with zoom):** the crop is developed into a small intermediate and resampled with a bicubic filter, about 0.5–1.5 ms per 4K frame (estimate, to be measured). A zoomed crop develops fewer RAW pixels, so the frame costs about the same as at 1×. Quality is the crop's real detail: up to about 1.3× upscale is hard to see, 1.5–2× is visibly soft, beyond 2× clearly soft. The zoom with no upscaling is the crop width over the output width: about 1.39× for 2880 × 2160 output and 2.78× for 1440 × 1080, from a 4000-wide RAW. In-sensor zoom (camera-session.md) is what adds real detail.

Orientation, capture time, device make and model, and location are not engine inputs. They go only to the hand-off (EXIF, `irot`, DNG), which Kotlin drives.

## `DevelopRequest` (per photo, or per recording)

The user's intent from `RawSettings`, as far as the engine needs it:

- Curve settings (packed `GammaSettings`)
- Algorithms: the photo choices, or, for a recording, the video choices (each algorithm or its fast variant)
- Output image: bit depth (8 or 10), transfer (SDR/HLG/PQ), primaries, size, and the output stage (see [engine.md](engine.md#output-the-hand-off-image))

Encoder choice, quality, bitrate, DNG save, file destinations and location stay in Kotlin's records; the engine never sees them.

## How it crosses JNI

Kotlin packs each frame's capture result (the descriptor fields it reads from the `TotalCaptureResult`) into a small direct `ByteBuffer` with a version and a fixed header, then offsets to the variable-size parts (shading map, hot pixel map), and passes it in one call; the frame loop pairs it with the image by sensor timestamp and completes the descriptor from the image (layout, row stride). Profiles are packed the same way, once per session; the develop request once per photo or recording. C++ parses them into its structs. At 60 fps this is 60 small calls a second, which is cheap; no pixels cross.

## DNG on the desktop

The phone writes DNGs with `DngCreator`; the desktop reads them with a DNG library. A field only reaches the desktop if `DngCreator` writes it. Which descriptor fields survive the round trip (dynamic black levels, RAW crop, noise profile, shading gain map) is a device check; the harness fills missing fields from the DNG's static values, so desktop output can differ for those fields.

