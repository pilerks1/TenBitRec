# RAW Mode: Design

Status: planned, not implemented. Milestone 1, the engine core with its desktop app, exists and is described in [../../engine.md](../../engine.md), and so do RAW mode's buttons and settings pages, described in [../../app-structure.md](../../app-structure.md#raw-mode-ui). Nothing else in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

The high-level design of RAW mode, where the app owns Camera2 directly. RAW mode captures photos (a set of RAW frames, one in the first version) and video (continuous RAW frames until recording stops) from one camera session, one native frame loop and one engine, each with its own algorithms and color. Photo is built first; the architecture serves both from the start. The CameraX video mode is unchanged and separate.

Related docs: [camera-session.md](camera-session.md) (camera ownership, session, the RAW stream), [capture.md](capture.md) (requests, metering, photo and recording capture), [preview.md](preview.md) (live preview), [kotlin-integration.md](kotlin-integration.md) (Kotlin packages, engine wrapper, background completion), [engine.md](engine.md) (what the C++/Vulkan engine gains: frame loop, input tiers, output, job queue), [passes.md](passes.md) (the pass interface, stages, photo and video kernels, adding shaders), [frame-contract.md](frame-contract.md) (the engine's input contract, crop geometry, output sizes), [native-code.md](native-code.md) (Android build and JNI rules), [color.md](color.md) (color science), [calibration.md](calibration.md) (measuring each camera's real gain and noise), [encoding.md](encoding.md) (encoder input tiers, photo and video encoding, storage), [compatibility-tab.md](compatibility-tab.md), [compatibility-gpu.md](compatibility-gpu.md) and [compatibility-encoders.md](compatibility-encoders.md) (the compatibility report's RAW tab). Shared rules are in [../../app-structure.md](../../app-structure.md) and [../../camera-control.md](../../camera-control.md), with their planned changes in [../existing-code.md](../existing-code.md); this doc does not repeat them. RAW mode reuses the existing camera UI; these docs describe the state and actions it drives, and the one control that changes, aspect and resolution ([kotlin-integration.md](kotlin-integration.md#aspect-and-resolution-controls)).

## Goal

1. Camera2 delivers RAW frames: a capture set for a photo, a continuous stream while recording.
2. A C++ engine develops each photo's set, or each video frame, using the user's RAW settings. The work runs on the GPU (Vulkan).
3. The developed images are handed off to existing components that encode them (an image encoder for photos, a video encoder for recordings), write the container, EXIF or audio, and save the file.

### Ownership boundary

- **TenBitRec owns:** camera control, the shaders, the color science, and RAW processing, up to a finished, developed frame with a declared color description.
- **Existing components own everything after that:** encoding, audio encoding, muxing, EXIF embedding, DNG writing, and storage. These are platform APIs, Jetpack libraries, hardware encoders, and later open-source software encoders, used under their licenses. Kotlin drives them and picks the storage location, permissions and file names. The one exception is the EXIF block, which the app builds (see [encoding.md](encoding.md)).

RAW mode has **no grading sliders**. Its controls are the existing sensor controls (shutter, ISO, focus, white balance, and so on) and the RAW settings below. The curve settings use the same `GammaSettings` type as the CameraX video mode, with RAW mode's own values.

The first version is simple: one frame per photo, one RAW stream, a few shaders. The shader architecture is flexible, light and fast from the start, so computational photography, neural networks, LUTs and contributed shaders can be added later as passes, without changing the session, frame loop, contract or scheduler ([passes.md](passes.md#goals)).

## Photo and video
| | Photo | Video |
| --- | --- | --- |
| Capture | One capture request per frame in the set, with the preview and RAW targets (`CONTROL_CAPTURE_INTENT_STILL_CAPTURE`); one frame in the first version | The repeating request gains the RAW target until recording stops |
| Frames | A set, developed as one job | One RAW stream, 3–4 frames in flight |
| Develop | The photo graph: two tiled dispatches in the first version (RAW → mosaic, mosaic → output; see [passes.md](passes.md#kernels)); heavier algorithms allowed, as added dispatches | The same pass functions fused into as few dispatches as practical, at least two in the first version (benchmarking 2- vs. 3-dispatch layouts; see [passes.md](passes.md#kernels)) |
| Y'CbCr conversion | Always the engine's | The engine's (encoder tier 1, copy tier) or the encoder's (RGB tiers) |
| Encoder | Hardware HEIC | Hardware HEVC Main10 first; APV and AV1 where reported |
| Encoder input tiers | 1 and 4 ([encoding.md](encoding.md#encoder-input-tiers)) | 1–4 |
| Output | HEIC, and optionally a DNG | A video file with audio |
| Exposure | Auto: AE's exposure at the press, without waiting. Manual: exactly the preview's values | Follows the user's exposure settings, as in the CameraX video mode |
| Leaving the app | Queued photos keep processing until saved (`RawProcessingService`) | Recording stops, as in the CameraX video mode |

Both use the same session, RAW stream, frame loop, frame contract, pass functions, curves, input tiers, encoder tiers and compatibility checks.

**Photo during recording (later, opportunistic).** The RAW frame at the moment of the press is already in the stream, so a photo can be taken from it. Two ways, to be chosen when built: develop it with the video's algorithms (cheap; the photo has the video's quality), or hold the frame and develop it with the photo graph at lower priority while recording continues (photo quality; competes with the video for GPU time and thermal headroom). Not in the first version.

## Decisions at a glance

| Area | Decision |
| --- | --- |
| App, camera control, storage location | Kotlin |
| Develop (shaders, color science, RAW processing) | C++23 engine (NDK) |
| Encode, mux, DNG, file writing | Platform components, driven from Kotlin: hardware HEIC encoder (`MediaCodec`) and `MediaMuxer` in HEIF mode for photos; hardware video encoders, `AudioRecord`, an audio encoder and `MediaMuxer` for video; `DngCreator` |
| EXIF block | Built by the app in Kotlin, to spec |
| Hand-off | One finished frame: Y'CbCr 4:2:0 (NV12 for 8-bit, P010 for 10-bit) converted by the engine, or, for video in the RGB encoder tiers, an R'G'B' buffer the encoder converts; plus its color description. It reaches the encoder through the most efficient encoder input tier the device passed, with a copy fallback ([encoding.md](encoding.md#encoder-input-tiers)) |
| GPU | Vulkan compute, with a fragment output stage where encoder buffers need it |
| Shaders | Slang, compiled to SPIR-V at build time. Each pass is a function in a Slang module, written once; photos run them composed into two tiled dispatches in the first version, video runs them fused ([passes.md](passes.md)) |
| Extensibility | A pass declares its image types, scale, frame count and backend, so a new algorithm is a new pass ([passes.md](passes.md)) |
| Linear range | Signed floating point through `4.1` (no unconditional clamp at `1.0` in `1.1`–`3.1`; `s_exp` folded into `3.1`; Day-1 baseline uses neutral clamp in `1.8`, neg. pull-in + hard clip in `4.1`, and pure BT.709 encode in `5.1`; see [color.md](color.md)) |
| Camera API in RAW mode | Camera2 only. No CameraX. One session serves photo and video |
| Zoom | First version: 1× only, for photos and video. Later milestone: crop zoom for photos, crop and bicubic upscale for video, in-sensor zoom where the device allows it ([camera-session.md](camera-session.md#zoom)) |
| RAW stream | A list per session, with one entry in the first version. Its format and size come from the RAW settings and are shared by photo and video ([camera-session.md](camera-session.md#the-raw-stream)) |
| Output size | First version: 4:3 at the full binned RAW size (for example 4080 × 3060), for photos and video. More aspects and resolutions are a future milestone ([frame-contract.md](frame-contract.md#output-sizes)) |
| Frame loop | Native: the RAW reader, pairing each image with its packed capture result, and the engine, writing into encoder buffers Kotlin lends it. One job per capture set for photos, depth 3–4 for video |
| Camera API in the CameraX video mode | CameraX (unchanged) |
| Request, result and telemetry code | Shared by both pipelines through one backend interface |
| Curve math | Slang for RAW mode, on the phone and the desktop. The CameraX video mode keeps its Kotlin curves ([color.md](color.md#direction)) |
| Live preview | First version: the camera ISP handles the preview end to end, in a dynamic range the camera reports (for example SDR 8-bit or HLG 10-bit), for photos and during recording. The RAW settings' curve is not sent to the preview. No GPU work. A GPU preview shader comes later |
| RAW input | Input tiers ranked by efficiency (hardware buffer import, host pointer import), with a copy fallback, chosen per device by the compatibility report's checks ([engine.md](engine.md#input-tiers)). First version: the copy tier |
| Output formats (first version) | Desktop M1: 16-bit PNG (BT.709 SDR). Android photos (M5): HEIC on the hardware encoder, 8-bit SDR first; 10-bit SDR, HLG, PQ, and Apple Log once the additional curves land (API 33+ where 10-bit is reported). Video (M6): HEVC Main10 on the hardware encoder |
| Engine lifetime | Process-scoped, lazily created, kept alive by a foreground service while photos are queued |
| Desktop | Standalone harness for debugging on a PC ([../../engine.md](../../engine.md#desktop-app)). Not part of the APK |
| ABI | `arm64-v8a` |

## RAW settings

The data model `RawSettings` and its pages exist ([../../app-structure.md](../../app-structure.md#raw-mode-ui)). Photos and video each have their own algorithms, color space, tone mapping and curve, so they can differ, for example Apple Log video with BT.709 photos. They share what the one session fixes: the RAW stream's format and size, optical stabilization, autofocus and the preview's dynamic range. Each has its own storage location. Still to come:

- **Video algorithms:** each algorithm declares whether it runs at video frame rates and may name a fast variant of itself for video. Video uses the algorithm or its fast variant; an algorithm with neither is unavailable for video at that frame rate (grayed, per the app-wide policy). Photos can use any algorithm.
- **Output per capture type:** photo (output size, container and quality, DNG save); video (output size, encoder, bitrate, frame rate, audio, Wait For Exposure). In the first version both output sizes are the full binned RAW size ([frame-contract.md](frame-contract.md#output-sizes)).

The RAW stream's minimum frame duration at the chosen format and size sets the top of the frame rate slider ([kotlin-integration.md](kotlin-integration.md#frame-rate-slider)).

**Separate from the CameraX video mode.** RAW mode has its own settings pages and its own values for every setting and every manual control, ISO included, except the display options. Until its session exists, the manual controls are still the CameraX video mode's. The two modes share types and UI code, never values, and switching modes converts nothing. One preset stores both sets side by side, and each mode reads only its own. RAW mode's are new preset keys, following the existing `PresetCodec` rules (new keys only, never reuse a key); a preset without them gives RAW mode its defaults.

## Code layout and Kotlin integration

The Kotlin packages, the frame loop's split between Kotlin and native code, `RawProcessingEngine`, background completion and `RawCaptureController` are in [kotlin-integration.md](kotlin-integration.md). The native engine's own layout is in [../../engine.md](../../engine.md#layout), and what the phone adds to it in [engine.md](engine.md#native-layout).

## Per-photo timeline (estimates)

From capture to saved HEIC, for one frame of the default 12 MP binned RAW (4080 × 3060, 16-bit, 25 MB) with the hardware HEIC encoder, in the first version (copy tiers). Every figure is an estimate to be measured on the S24; the GPU figure is for the milestone-1 pass graph and will grow as passes (denoise, local tone mapping) are added.

| # | Step | Where | Time | Notes |
| --- | --- | --- | --- | --- |
| 1 | Capture → capture request submitted | Kotlin | < 1 ms | |
| 2 | Exposure, sensor readout, HAL delivery | Camera | ~50–150 ms + exposure time | Capture-on-press: the frame lands one to a few frames after the press |
| 3 | RAW `AImage` and the packed `TotalCaptureResult` paired, descriptor built | Native frame loop | < 1 ms | Kotlin sends the packed result in one small call |
| 4 | **Copy 1:** RAW plane → engine pool buffer, row padding stripped | Engine, CPU | ~3–6 ms | 25 MB; the camera's image is closed right after |
| 5 | Develop: pass graph, then R'G'B' → Y'CbCr | Engine, GPU | ~20–80 ms | GPU reads the pool buffer directly (unified memory); waits on the Vulkan fence |
| 6 | Photo-finished callback with the hand-off image | Engine → Kotlin | < 1 ms | Pointer only |
| 7 | Encoder created and configured | Kotlin, `MediaCodec` | ~20–100 ms | Can overlap steps 4–5 if started at capture |
| 8 | **Copy 2:** Y'CbCr → encoder input buffer | Kotlin, native row copies | ~5–10 ms | 37 MB (10-bit P010) or 19 MB (8-bit NV12), row by row into the encoder's padded layout |
| 9 | Hardware HEVC encode of the tile grid | Encoder | ~30–100 ms | |
| 10 | Mux (grid, `irot`, `colr`, EXIF) and write the file | `MediaMuxer` | ~10–30 ms | A few MB to storage |
| 11 | MediaStore publish | Kotlin | ~10–30 ms | |

- **Total:** roughly 0.2–0.5 s from press to a saved HEIC, plus the exposure time.
- **Copies:** in the first version, exactly two whole-image CPU copies (steps 4 and 8), about 10–15 ms together. Nothing is copied into the Java heap. Each is the copy fallback of a tier ladder and goes away where the device passes a higher tier's check: the input tiers in [engine.md](engine.md#input-tiers) and the encoder input tiers in [encoding.md](encoding.md#encoder-input-tiers).
- **What the next photo waits for:** only steps 1–4. After the copy the camera's buffer is free, so the next photo can be taken while the previous one develops and encodes. Developing the next photo overlaps encoding the previous one.
- **DNG save (when on):** `DngCreator` reads the pool buffer from step 4 on an IO thread in parallel with steps 5–11; no extra copy for `RAW_SENSOR`. Writing an uncompressed 25 MB file takes roughly 30–100 ms, and the RAW buffer is held until it's done.

## Per-frame budget for video (estimates)

At 30 fps each frame has 33 ms and at 60 fps 16.7 ms; with 3–4 frames in flight, each stage has to keep up with the frame rate, not finish within it. The target is GPU work well under the frame time (under 10–15 ms at 60 fps), leaving thermal headroom. The fused shader is expected to take a few milliseconds at 12.5 MP; to be measured on the S24.

Data rates at 4080 × 3060 (12.5 MP):

| Buffer | Per frame | At 30 fps | At 60 fps |
| --- | --- | --- | --- |
| `RAW10` in | 15.6 MB | 0.47 GB/s | 0.94 GB/s |
| `RAW12` in | 18.7 MB | 0.56 GB/s | 1.1 GB/s |
| `RAW_SENSOR` in | 25.0 MB | 0.75 GB/s | 1.5 GB/s |
| P010 out (4:2:0, 10-bit) | 37.5 MB | 1.1 GB/s | 2.2 GB/s |
| `RGBA_1010102` out | 49.9 MB | 1.5 GB/s | 3.0 GB/s |

Every copy tier used adds its buffer's rate in reads and again in writes, which is why video prefers the higher tiers and packed RAW formats.

## Device support

RAW mode is offered only where all of these hold:

- Camera 0 is back-facing and lists RAW ([camera-session.md](camera-session.md#camera-id-0)).
- The engine creates a Vulkan device with the features it needs (see [engine.md](engine.md)).
- A hardware HEIC image encoder (`image/vnd.android.heic`) is reported. 10-bit options also need API 33+ and a 10-bit HEIC profile. (Phones with only a plain HEVC encoder would need tiling, a later option.)

Video recording in RAW mode additionally needs a RAW stream that sustains a video frame rate alongside the preview, and a hardware 10-bit video encoder that accepts the recording as a whole: the final output size ([frame-contract.md](frame-contract.md#crop-geometry)), frame rate, profile, bitrate, and an encoder input tier that works at that size (`VideoCapabilities.areSizeAndRateSupported`, the profile and bitrate ranges, and the tier results). Supporting each of these in some other combination isn't enough. The HEIC encoder is checked the same way, at the final photo size, bit depth and input format. Where the video checks fail, recording is unavailable in RAW mode with the reason; photos still work.

The compatibility report's RAW tab shows these results, computed by the same code that gates RAW mode (see [compatibility-tab.md](compatibility-tab.md#raw-mode-support-summary)). Where a check fails, the feature is shown as unavailable with the reason, never left to crash.

## Settings policy (RAW-mode exceptions)

The app-wide policy applies (tried as-is; grayed, never hidden), with these exceptions:

- Preview dynamic range offers only what the camera reports with a RAW stream in the session (see [preview.md](preview.md)).
- RAW mode itself is gated: where Device support fails, it is shown unavailable with the reason rather than tried. The same goes for recording within RAW mode.
- RAW mode uses camera 0 at 1×: other lenses and zoom are unavailable and grayed, low-light boost doesn't appear, and the CameraX video mode's aspect and resolution settings don't apply (frames are 4:3 at the full binned size). See [camera-session.md](camera-session.md).
- 10-bit output options below API 33 are grayed.
- An output combination that hasn't passed required output validation (encoded bit depth, color tags, range, chroma location) is grayed with the reason, not tried as-is, even with Filter Incompatible Settings off ([compatibility-encoders.md](compatibility-encoders.md#output-validation)).
- The frame rate slider ends at what the RAW stream can deliver at the chosen format and size, so a faster rate can't be tried. Algorithms too slow for video with no fast variant are grayed for video.
- The ISO panel's two sliders are analog ISO and the engine's own digital gain, which takes the place of post-RAW boost in photos and video ([capture.md](capture.md#iso-and-digital-gain)). The CameraX video mode is unchanged.

## Device checks

Camera and recording device checks are in [camera-session.md](camera-session.md), preview device checks in [preview.md](preview.md); encoding device checks are in [encoding.md](encoding.md).

## Milestones

Photo first. Every milestone builds the shared structure (session shape, capture sets, frame loop with queue depth, frame slots, the pass interface with auxiliary buffer slots, `RawSettings`, and tier ladders) rather than photo-only shortcuts, so video and future shaders add implementations, not rework. Day-1 color scope is defined once in [color.md](color.md); deferred algorithm choices stay in [color-long-term.md](color-long-term.md).

1. **Minimal desktop slice (M1).** Exists: [../../engine.md](../../engine.md). Still open: the demosaic's precision ([color-math.md](color-math.md#open-decision-demosaic-precision)).
2. **Feasibility checks (M2).** Not a step of their own: each runs on the real code of the milestone below that needs it.
3. **Engine in the app (M3).** Exists: [../../engine-android.md](../../engine-android.md).
4. **Camera2 RAW session (M4).** The buttons, settings pages and presets exist. Still to come: camera ownership and mode switching, `camera/control/` extraction, `Camera2RequestBackend`, camera 0 at 1×, tap to meter, ISP preview with camera-reported dynamic ranges, one RAW stream from `RawSettings`, native frame loop with packed capture results and one-frame capture sets, aspect/resolution dropdowns, telemetry, smooth rotation. Checks on the S24:
   - Preview + RAW at 30 fps for 10 minutes, logging drops, spacing and thermals. It decides whether RAW video is worth building.
   - An HLG preview beside the RAW stream; SDR is the fallback ([preview.md](preview.md)).
   - Actual RAW metadata: neutral and gains, black and white levels, shading map, `SENSOR_GREEN_SPLIT`, hot-pixel map, packed RAW effective codes, center vs. corner noise.
5. **Photo slice (M5).** Capture → copy tier → M1 graph → `6.1` Y′CbCr → hardware HEIC encoder and `MediaMuxer` (+ optional DNG, EXIF) → `MediaStorageManager` → foreground service and queue budget. Includes the automatic gain check ([calibration.md](calibration.md#gain-check)). HEIC output is validated first, at 8 and 10 bits, including Apple Log's unspecified transfer ([compatibility-encoders.md](compatibility-encoders.md#output-validation)), because a bad result changes the output formats.
6. **Video slice & recording (M6).** Repeating request with RAW target, frame slots depth 3–4, fused shader from the same pass functions, copy/tier-2 encoder → HEVC Main10 at 30 fps; then audio capture/encoding, muxing, A/V sync, and storage-full/thermal stops. HEVC Main10 output gets the same validation first.

### Later (separate, independent milestones)

- **Color & quality upgrades** ([color-long-term.md](color-long-term.md), [temporal-denoise.md](temporal-denoise.md)): HLG, PQ, and Apple Log in RAW shaders; `4.1` BT.2390 SDR shoulder; `1.2` hot/dead pixels; `1.3` smoothstep ramp + flat-field calibration; `1.4` raw denoise with the full sensor calibration ([calibration.md](calibration.md#full-calibration)) (bilateral → guided → EAW → Hybrid BM3D+EAW) & temporal denoise; `1.7` green equilibration; `1.8` opposed-chroma highlight reconstruction (diffusion / local video) & Guided Laplacians; `2.2` false-color suppression; RCD and VNG4+RCD demosaic; ACES / AgX; `6.1` TPDF dither & luma-guided 4:2:0.
- **App AE and App WB** in RAW mode ([../app-ae-wb.md](../app-ae-wb.md)). They come to the CameraX video mode first, which depends on none of these milestones.
- **Performance & zero-copy:** the import tests on synthetic buffers ([compatibility-gpu.md](compatibility-gpu.md#zero-copy-input)), input tiers 1–2, encoder tiers 1 & 3, once the [camera probe](../compatibility-camera-probe.md) and the encoder round trips exist, 60 fps where the sensor allows it, GPU preview shader.
- **Features & formats:** RAW zoom (crop / bicubic / in-sensor), lens distortion + lateral CA, more aspects/resolutions (`21:9`, `18:9`, `16:9`, `3:2`), non-binned capture, hardware APV and AV1, additional photo encoders (JPEG XL / AVIF / 16-bit PNG), LUTs, other lenses, ZSL, gain maps, location, photo during recording.

## Open questions

None at the moment.
