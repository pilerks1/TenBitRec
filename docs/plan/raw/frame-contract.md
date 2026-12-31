# RAW Mode: Frame Contract

Status: planned, not implemented. The parts the photo baseline reads exist in the engine's `core/contract/` and are described in [../../engine.md](../../engine.md#input): CFA pattern, calibrations, analog balance, frame size, levels, neutral, shading map, digital gain, packing, grey point, the three step switches and the output's format and chroma location. So do the static levels, optical black areas, crop, noise model, green split and hot pixels, most of them without a pass that reads them yet. The phone packs the same fields, plus photo id, timestamp, ISO and exposure ([../../engine-android.md](../../engine-android.md#frame-loop)). The rest of this doc doesn't exist in code yet.

The engine has one input contract, used the same way on the phone and on the desktop. It has two parts: what the sensor delivered (one or more frames), and what to do with it. On the phone it is built from Camera2 metadata; on the desktop it is built from a DNG's tags.

## `SensorProfile` (per camera and sensor pixel mode, sent at session start)

From the camera's `CameraCharacteristics`. The first version uses only camera 0 in its default (binned) mode, so one profile is sent per session. Camera id and pixel mode together identify a profile, so several can be sent once full-resolution capture and other lenses arrive.

- Camera id, sensor pixel mode, sensor orientation, facing
- Pixel array, active array and pre-correction active array, for that pixel mode
- CFA arrangement (RGGB, GRBG, GBRG, BGGR, mono) and the size of its same-color blocks (1 × 1 for Bayer, 2 × 2 for quad-Bayer)
- Static black level pattern, white level
- Reference illuminants 1 and 2; color matrices 1/2; forward matrices 1/2; calibration transforms 1/2; analog balance (identity on Android when absent; carried from external DNGs on desktop)
- Optical black regions (`SENSOR_OPTICAL_BLACK_REGIONS`), green split (`SENSOR_GREEN_SPLIT`), and lens intrinsics and distortion, where reported (packed in the early milestone along with all other RAW-photo Camera2 constants)

## `CaptureSet` (per photo or recording)

The frames that make one result:

- Set id, and the number of frames: one or more for a photo, open-ended for a recording, which is one set from start to stop
- The index of the reference frame, which decides framing, white balance and output exposure

In the first version a photo's set always has one frame: if it is lost, the photo fails. In a recording, each frame is its own reference. Each frame's own exposure, size and pixel mode are in its `FrameDescriptor`, so the frames of a set may differ.

## `FrameDescriptor` (per frame)

From the RAW image and its `TotalCaptureResult`, for every photo and every recorded frame:

- Descriptor version, capture set id and index in the set, camera session generation, sensor timestamp
- Camera id the frame came from, which with the sensor pixel mode selects the `SensorProfile` (always camera 0 in the first version; from `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID` once lens switching arrives)
- Image layout: width, height, row stride, sensor pixel mode (default binned; maximum resolution later), and pixel format: `RAW_SENSOR` (16 bits per photosite) or packed `RAW10`, `RAW12` (2 pixels per 3 bytes, equivalently 4 in 6) or `RAW14` (API 37+: 4 pixels in 7 bytes). The first pass reads all of them through the same stride-aware indexing, so neither the format nor the input tier (see [engine.md](engine.md#capture-input)) changes shader logic. The format comes from `RawSettings`; the packed formats carry less data than `RAW_SENSOR` (`RAW10` 37.5% less, `RAW14` 12.5% less), which matters most for video
- Crop: the effective field of view as one rectangle in RAW pixel coordinates, computed by Kotlin from `SCALER_RAW_CROP_REGION` where reported (API 34+), else from `SCALER_CROP_REGION` and `CONTROL_ZOOM_RATIO`, so the output matches the preview's field of view (geometry rules below; how zoom works is in [camera-session.md](camera-session.md#zoom)). Explicitly preserve one shared **CFA phase and coordinate origin** across cropping, hot-pixel coordinates (sensor pixel array relative), lens shading (`activeWidth`/`activeHeight`), black levels, and green row parity
- Levels: dynamic black level per CFA channel, dynamic white level (falling back to the static values). Treat `RAW_SENSOR` as the reference: establish **effective black level, white level, and saturation code** for each packed format (simple bit shifts like `1023 << 2 = 4092` vs. `4095` break exact equality tests), validate them against dark frames and saturated flat fields, and **disable any packed format whose correspondence cannot be established**. The 16-bit DNG copy of a packed frame uses the same scale
- Lens shading map: size and 4-channel gains (requires `STATISTICS_LENS_SHADING_MAP_MODE_ON` in the photo and recording requests)
- White balance: as-shot neutral, color correction gains and transform, the requested WB mode and CCT/tint, and later App WB's neutral from the request tag ([../app-ae-wb.md](../app-ae-wb.md#applying))
- Noise profile (scale and offset per CFA channel; calibrated where available, see [calibration.md](../../calibration.md)) and green split (`SENSOR_GREEN_SPLIT`, unsigned ratio)
- Exposure: sensitivity, digital gain, which already includes any post-RAW boost and missing gain ([capture.md](capture.md#iso-and-digital-gain)), exposure time, frame duration, aperture, focal length, focus distance
- Hot pixel map, where reported (requires `CaptureRequest.STATISTICS_HOT_PIXEL_MAP_MODE = true` — a `Boolean` key, gated on `STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES` — with coordinates relative to the sensor pixel array)

### Crop geometry

The RAW frame is the full active array whatever the zoom. In the first version RAW mode is 1× only, so the crop is the 4:3 field of view of the whole active array; digital zoom, a smaller crop, comes with the later zoom milestone ([camera-session.md](camera-session.md#zoom)). The rectangle also covers the 4:3 preview aspect, so the photo's and video's framing matches the preview.

- **From active-array to RAW coordinates.** Where the RAW size equals the pre-correction active array's, that array's top-left offset is subtracted. Where it equals the full pixel array's, coordinates are used as they are, and the pixels outside the active array (such as optical black) are never developed. `DngCreator` accepts only these two sizes. The first version offers no other RAW size.
- The crop rectangle is snapped to even coordinates and even width and height, so it keeps the 2×2 CFA phase and gives the even dimensions 4:2:0 chroma needs.
- Width and height are then rounded down to the encoder's reported width and height alignment (the HEIC encoder for photos, the video encoder for recordings).
- The crop decides the field of view; the output size is a separate setting (below). At the native size, a photo is the crop's own pixels: with zoom (later), a 2× crop of a 12 MP RAW gives about a 3 MP photo, and zoom is capped so the crop never falls below the encoder's minimum size.
- In a set, the reference frame's crop is the output's field of view.
- **One result, used everywhere.** Kotlin computes the snapped rectangle once per RAW size and encoder, before checking whether the encoder supports it. That final size is what the capability check tests, the resolution dropdown shows, the compatibility report lists, the descriptor carries and the encoder is configured with. Photos and video can differ by a few pixels where their encoders' alignments differ; the preview shows the uncropped 4:3 view, so its edges can show those few extra pixels.

### Output sizes

**First version:** 4:3 at one size, for both photos and video: the largest size camera 0 lists for its binned RAW, for example 4080 × 3060. Nothing is cropped or scaled beyond the snapping above. If the video encoder doesn't support the final snapped size, recording is unavailable with the reason.

**Future milestone:** 21:9, 18:9, 16:9 and 3:2 as well, with a list of resolutions for each aspect derived from that same RAW size. The app builds the list, so the camera's own list of processed sizes isn't used.

### Resample (later)

Not in the first version, where the output is the crop's own pixels. The resample stage arrives with the future sizes or with zoom, whichever is built first. It maps each output pixel onto the crop: inside the fused shader for video, as its own tiled pass for photos.

- **Same size:** no resampling.
- **Downscale:** each output pixel filters the source pixels under it inside the fused shader, so there's no intermediate and the total work is about the same as developing the crop once.
- **Upscale (with zoom):** the crop is developed into a small intermediate and resampled with a bicubic filter, about 0.5–1.5 ms per 4K frame (estimate, to be measured). A zoomed crop develops fewer RAW pixels, so the frame costs about the same as at 1×. Quality is the crop's real detail: up to about 1.3× upscale is hard to see, 1.5–2× is visibly soft, beyond 2× clearly soft. The zoom with no upscaling is the crop width over the output width: about 1.42× for 2880 × 2160 output and 2.83× for 1440 × 1080, from a 4080-wide RAW. In-sensor zoom (camera-session.md) is what adds real detail.

Orientation, capture time, device make and model, and location are not engine inputs. They go only to the hand-off (EXIF, `irot`, DNG), which Kotlin drives.

## `DevelopRequest` (per photo, or per recording)

The user's intent from `RawSettings`, as far as the engine needs it:

- Curve settings (packed `GammaSettings`)
- Algorithms: the photo choices, or, for a recording, the video choices (each algorithm or its fast variant)
- **Resolved output description** (one shared contract consumed by the shader, encoder config, and container metadata): bit depth (8 or 10), primaries (`BT.709`/`BT.2020`), transfer (`SDR`/`HLG`/`PQ`/`Apple Log`), Y′CbCr matrix (`BT.709`/`BT.2020 NCL`), range (`Full`/`Limited` — resolved per container and probe; for video RGB tiers, keep **input RGB dataspace range** such as full-range `DATASPACE_BT2020_HLG` distinct from **encoded YUV output range** so neither side double-scales), chroma sample location (`Left`/Type 0, `Center`/Type 1, `Top-left`/Type 2 — resolved from encoder probe, defaulting to Type 0 when HEVC omits it), output format (`NV12`/`P010`/`RGBA_8888`/`RGBA_1010102`), size, and the output stage (see [engine.md](engine.md#output-the-hand-off-image))

Encoder choice, quality, bitrate, DNG save, file destinations and location stay in Kotlin's records; the engine never sees them.

## How it crosses JNI

Kotlin packs each frame's capture result (the descriptor fields it reads from the `TotalCaptureResult`) into a small direct `ByteBuffer` with a version and a fixed header, then offsets to the variable-size parts (shading map, hot pixel map), and passes it in one call; the frame loop pairs it with the image by sensor timestamp and completes the descriptor from the image (layout, row stride). Profiles are packed the same way, once per session; the capture set and the develop request once per photo or recording, before its first frame. C++ parses them into its structs. At 60 fps this is 60 small calls a second, which is cheap; no pixels cross.

## DNG on the desktop

The phone writes DNGs with `DngCreator`; the desktop app reads them with LibRaw ([../../engine.md](../../engine.md#what-a-dng-must-have)). A field only reaches the desktop if `DngCreator` writes it. **Two confirmed `DngCreator` gaps:**
- `AsShotNeutral` is always populated from `ANDROID_SENSOR_NEUTRAL_COLOR_POINT` (no public setter to override it with TenBitRec's manual rendering neutral), so explicitly distinguish the sensor-reported neutral, TenBitRec's rendering neutral, and the effective 4-channel WB gains.
- The 4 Bayer noise-profile pairs (`R, G_even, G_odd, B`) are collapsed into 3 DNG color-plane pairs (`R, G, B`). When developing from a DNG alone, expand `G` to both green positions.

For exact phone-versus-desktop validation parity, allow the harness to load a diagnostic copy of the original packed `FrameDescriptor` alongside the DNG (filling missing fields from static DNG tags otherwise). Which other descriptor fields survive the round trip (dynamic black levels, RAW crop, shading gain map) is a device check.
