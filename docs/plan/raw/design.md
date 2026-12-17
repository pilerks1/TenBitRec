# RAW Mode: Design

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

The high-level design of RAW mode, where the app owns Camera2 directly. RAW mode captures photos (one RAW frame) and video (continuous RAW frames until recording stops) from one camera session, one native frame loop, one engine and one set of RAW settings. Photo is built first; the architecture serves both from the start. The CameraX video mode is unchanged and separate.

Related docs: [camera-session.md](camera-session.md) (Camera2 session, the RAW stream, camera binding, capture), [preview.md](preview.md) (live preview), [kotlin-integration.md](kotlin-integration.md) (Kotlin packages, engine wrapper, background completion), [engine.md](engine.md) (C++/Vulkan engine, input tiers, shaders, desktop harness), [frame-contract.md](frame-contract.md) (the engine's input contract, crop geometry), [native-code.md](native-code.md) (toolchain, build and JNI rules), [color.md](color.md) (color science), [encoding.md](encoding.md) (encoder input tiers, photo and video encoding, storage), [compatibility-tab.md](compatibility-tab.md) (the compatibility report's RAW tab). Shared rules are in [../../app-structure.md](../../app-structure.md) and [../../camera-control.md](../../camera-control.md), with their planned changes in [../existing-code.md](../existing-code.md); this doc does not repeat them. These docs plan no UI elements; they describe the state and actions a UI will drive.

## Goal

1. Camera2 delivers RAW frames: one for a photo, a continuous stream while recording.
2. A C++ engine develops each frame on the GPU (Vulkan) using the user's RAW settings.
3. The developed frames are handed off to existing components that encode them (an image encoder for photos, a video encoder for recordings), write the container, EXIF or audio, and save the file.

### Ownership boundary

- **TenBitRec owns:** camera control, the shaders, the color science, and RAW processing, up to a finished, developed frame with a declared color description.
- **Existing components own everything after that:** encoding, audio encoding, muxing, EXIF embedding, DNG writing, and storage. These are platform APIs, Jetpack libraries, hardware encoders, and later open-source software encoders, used under their licenses. Kotlin drives them and picks the storage location, permissions and file names. The one exception is the EXIF block, which the app builds (see [encoding.md](encoding.md)).

RAW mode has **no grading sliders**. Its controls are the existing sensor controls (zoom, shutter, ISO, focus, white balance, and so on) and the RAW settings below. The curve settings are the same `GammaSettings` the CameraX video mode uses.

## Photo and video

| | Photo | Video |
| --- | --- | --- |
| Capture | One capture request with the preview and RAW targets (`CONTROL_CAPTURE_INTENT_STILL_CAPTURE`) | The repeating request gains the RAW target until recording stops |
| Frame loop depth | 1 | 3–4 frames in flight |
| Develop | The photo graph: each pass a separate, tiled dispatch; heavier algorithms allowed | The same pass functions fused into one shader per frame |
| Y'CbCr conversion | Always the engine's | The engine's (encoder tier 1, copy tier) or the encoder's (RGB tiers) |
| Encoder | Hardware HEIC | Hardware HEVC Main10 first; APV and AV1 where reported |
| Encoder input tiers | 1 and 4 ([encoding.md](encoding.md#encoder-input-tiers)) | 1–4 |
| Output | HEIC, and optionally a DNG | A video file with audio |
| Exposure | Auto: the converged AE. Manual: exactly the preview's values | Follows the user's exposure settings, as in the CameraX video mode |
| Leaving the app | Queued photos keep processing until saved (`RawProcessingService`) | Recording stops, as in the CameraX video mode |

Both use the same session, RAW stream, frame loop, frame contract, pass functions, curves, input tiers, encoder tiers and compatibility probes.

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
| Shaders | Slang, compiled to SPIR-V at build time. Each pass is a function in a Slang module, written once; photos run the passes as separate tiled dispatches, video runs them fused in one shader ([engine.md](engine.md#shader-passes-and-math)) |
| Camera API in RAW mode | Camera2 only. No CameraX. One session serves photo and video |
| Zoom | First version: 1× only, for photos and video. Later milestone: crop zoom for photos, crop and bicubic upscale for video, in-sensor zoom where the device allows it ([camera-session.md](camera-session.md#zoom)) |
| RAW stream | One per session. Its format and size come from the RAW settings and are shared by photo and video ([camera-session.md](camera-session.md#the-raw-stream)) |
| Frame loop | Native: the RAW reader, pairing each image with its packed capture result, and the engine, writing into encoder buffers Kotlin lends it. Depth 1 for photos, 3–4 for video |
| Camera API in the CameraX video mode | CameraX (unchanged) |
| Request, result and telemetry code | Shared by both pipelines through one backend interface |
| Curve math | Moves to C++. Kotlin calls it for the CameraX video mode when settings change |
| Live preview | First version: the camera ISP handles the preview end to end, in a dynamic range the camera reports (for example SDR 8-bit or HLG 10-bit), for photos and during recording. The RAW settings' curve is not sent to the preview. No GPU work. A GPU preview shader comes later |
| RAW input | Input tiers ranked by efficiency (hardware buffer import, host pointer import), with a copy fallback, chosen per device by the compatibility probe ([engine.md](engine.md#input-tiers)). First version: the copy tier |
| Output formats (first version) | Photos: HEIC on the hardware encoder, 8-bit SDR; 10-bit SDR, HLG or PQ on API 33+ where the encoder reports 10-bit. Video: HEVC Main10 on the hardware encoder |
| Engine lifetime | Process-scoped, lazily created, kept alive by a foreground service while photos are queued |
| Desktop | Standalone harness for debugging on a PC. Not part of the APK |
| ABI | `arm64-v8a` |

## RAW settings

One group of settings drives both photos and video. The data model is `RawSettings` (`camera/model/RawSettings.kt`), in three parts:

- **Shared look:** the curve (`GammaSettings`), color and white balance handling, output bit depth and transfer, and the RAW stream's format and size. Photos and video look the same by construction.
- **Algorithms:** demosaic, denoise, and later passes. Each algorithm declares whether it runs at video frame rates and may name a fast variant of itself for video. Video uses the algorithm or its fast variant; an algorithm with neither is unavailable for video at that frame rate (grayed, per the app-wide policy). Photos can use any algorithm.
- **Output per capture type:** photo (container and quality, DNG save); video (encoder, bitrate, frame rate, output size, audio). The video output size is the RAW crop's size or a smaller one; in the first version it is never larger, so video is never upscaled ([frame-contract.md](frame-contract.md#crop-geometry)).

The RAW stream's minimum frame duration at the chosen format and size bounds the video frame rate; frame rates it can't reach are grayed. New settings are new preset keys, following the existing `PresetCodec` rules (new keys only, never reuse a key).

## Code layout and Kotlin integration

The Kotlin packages, the frame loop's split between Kotlin and native code, `RawProcessingEngine`, background completion and `RawCaptureController` are in [kotlin-integration.md](kotlin-integration.md). The native engine's own layout is in [engine.md](engine.md).

## Per-photo timeline (estimates)

From capture to saved HEIC, for the default 12 MP binned RAW (4000 × 3000, 16-bit, 24 MB) with the hardware HEIC encoder, in the first version (copy tiers). Every figure is an estimate to be measured on both S24 variants; the GPU figure is for the milestone-1 pass graph and will grow as passes (denoise, local tone mapping) are added.

| # | Step | Where | Time | Notes |
| --- | --- | --- | --- | --- |
| 1 | Capture → capture request submitted | Kotlin | < 1 ms | |
| 2 | Exposure, sensor readout, HAL delivery | Camera | ~50–150 ms + exposure time | Capture-on-press: the frame lands one to a few frames after the press |
| 3 | RAW `AImage` and the packed `TotalCaptureResult` paired, descriptor built | Native frame loop | < 1 ms | Kotlin sends the packed result in one small call |
| 4 | **Copy 1:** RAW plane → engine pool buffer, row padding stripped | Engine, CPU | ~3–6 ms | 24 MB; the camera's image is closed right after |
| 5 | Develop: pass graph, then R'G'B' → Y'CbCr | Engine, GPU | ~20–80 ms | GPU reads the pool buffer directly (unified memory); waits on the Vulkan fence |
| 6 | Photo-finished callback with the hand-off image | Engine → Kotlin | < 1 ms | Pointer only |
| 7 | Encoder created and configured | Kotlin, `MediaCodec` | ~20–100 ms | Can overlap steps 4–5 if started at capture |
| 8 | **Copy 2:** Y'CbCr → encoder input buffer | Kotlin, native row copies | ~5–10 ms | 36 MB (10-bit P010) or 18 MB (8-bit NV12), row by row into the encoder's padded layout |
| 9 | Hardware HEVC encode of the tile grid | Encoder | ~30–100 ms | |
| 10 | Mux (grid, `irot`, `colr`, EXIF) and write the file | `MediaMuxer` | ~10–30 ms | A few MB to storage |
| 11 | MediaStore publish | Kotlin | ~10–30 ms | |

- **Total:** roughly 0.2–0.5 s from press to a saved HEIC, plus the exposure time.
- **Copies:** in the first version, exactly two whole-image CPU copies (steps 4 and 8), about 10–15 ms together. Nothing is copied into the Java heap. Each is the copy fallback of a tier ladder and goes away where the device passes a higher tier's probe: the input tiers in [engine.md](engine.md#input-tiers) and the encoder input tiers in [encoding.md](encoding.md#encoder-input-tiers).
- **What the next photo waits for:** only steps 1–4. After the copy the camera's buffer is free, so the next photo can be taken while the previous one develops and encodes. Developing the next photo overlaps encoding the previous one.
- **DNG save (when on):** `DngCreator` reads the pool buffer from step 4 on an IO thread in parallel with steps 5–11; no extra copy for `RAW_SENSOR`. Writing an uncompressed 24 MB file takes roughly 30–100 ms, and the RAW buffer is held until it's done.

## Per-frame budget for video (estimates)

At 30 fps each frame has 33 ms and at 60 fps 16.7 ms; with 3–4 frames in flight, each stage has to keep up with the frame rate, not finish within it. The target is GPU work well under the frame time (under 10–15 ms at 60 fps), leaving thermal headroom. The fused shader, including any downscale, is expected to take a few milliseconds at 4K; to be measured on both S24 variants.

Data rates at 3840 × 2160 (8.3 MP):

| Buffer | Per frame | At 30 fps | At 60 fps |
| --- | --- | --- | --- |
| `RAW10` in | 10.4 MB | 0.31 GB/s | 0.62 GB/s |
| `RAW_SENSOR` in | 16.6 MB | 0.50 GB/s | 1.0 GB/s |
| P010 out (4:2:0, 10-bit) | 24.9 MB | 0.75 GB/s | 1.5 GB/s |
| `RGBA_1010102` out | 33.2 MB | 1.0 GB/s | 2.0 GB/s |

Every copy tier used adds its buffer's rate in reads and again in writes, which is why video prefers the higher tiers and packed RAW formats.

## Device support

RAW mode is offered only where all of these hold:

- The main lens can be opened with RAW, directly or through the logical camera ([camera-session.md](camera-session.md#camera-binding-main-lens-only)).
- The engine creates a Vulkan device with the features it needs (see [engine.md](engine.md)).
- A hardware HEIC image encoder (`image/vnd.android.heic`) is reported. 10-bit options also need API 33+ and a 10-bit HEIC profile. (Phones with only a plain HEVC encoder would need tiling, a later option.)

Video recording in RAW mode additionally needs a RAW stream that sustains a video frame rate alongside the preview, and a hardware 10-bit video encoder. Where those fail, recording is unavailable in RAW mode with the reason; photos still work.

The compatibility report's RAW tab shows these results, computed by the same code that gates RAW mode (see [compatibility-tab.md](compatibility-tab.md#1-raw-mode-support-summary)). Where a check fails, the feature is shown as unavailable with the reason, never left to crash.

## Settings policy (RAW-mode exceptions)

The app-wide policy applies (tried as-is; grayed, never hidden), with these exceptions:

- Preview dynamic range offers only what the camera reports with a RAW stream in the session (see [preview.md](preview.md)).
- RAW mode itself is gated: where Device support fails, it is shown unavailable with the reason rather than tried. The same goes for recording within RAW mode.
- RAW mode uses the main lens only, at 1× in the first version: other lenses and zoom are unavailable, and the CameraX video mode's aspect setting doesn't apply (frames are 4:3). See [camera-session.md](camera-session.md).
- 10-bit output options below API 33 are grayed.
- Video frame rates the RAW stream can't reach at the chosen format and size, and algorithms too slow for video with no fast variant, are grayed for video.
- The post-RAW boost control doesn't appear in RAW mode, the same as on a phone that reports no post-RAW boost range, and RAW-mode requests don't send `CONTROL_POST_RAW_SENSITIVITY_BOOST`. The engine never applies the boost (see [color.md](color.md)), so the control could only change the preview. The CameraX video mode is unchanged.

## Device checks

Camera and recording device checks are in [camera-session.md](camera-session.md), preview device checks in [preview.md](preview.md); encoding device checks are in [encoding.md](encoding.md).

## Milestones

Photo first. Every milestone builds the shared structure (session shape, frame loop with a queue depth, frame slots, pass functions, the settings model, the tier ladders) rather than photo-only shortcuts, so video adds implementations, not rework.

1. **Desktop slice.** Harness: Bayer DNG → black level, white balance, bilinear demosaic, color matrix, one curve (the ported C++ curve) → 16-bit PNG of the finished image (see [engine.md](engine.md)). The passes are written as Slang functions from the start. Proves the frame contract, curve port and pass graph.
2. **Encoder check (before the photo slice).** Add the HEIC encoder's capabilities to the compatibility report: whether `image/vnd.android.heic` is reported, its 10-bit profile and `COLOR_FormatYUVP010` support, input alignment and minimum size. Run it on both S24 variants. The Exynos model is the risk: if it lacks a HEIC encoder or 10-bit input, the HEVC tiling path moves forward.
3. **Curve port in the app.** The CameraX video mode's `TonemapCurves` calls the C++ curves. Check on device that video output is unchanged.
4. **Camera2 RAW session.** `camera/control/` extraction, `Camera2RequestBackend`, main-lens binding at 1×, the one RAW stream with its format and size from `RawSettings`, the native frame loop with packed capture results (depth 1), ISP preview with the camera-reported dynamic ranges and its device checks, telemetry fed by Camera2, smooth rotation, mode switching.
5. **Photo slice.** Capture → binned RAW copy → the milestone-1 graph → Y'CbCr conversion → hardware HEIC encoder and `MediaMuxer` → saved file, with its device checks. DNG save through `DngCreator`. Foreground service and queue budget.
6. **Video slice.** The repeating request with the RAW target, the frame loop at depth 3–4 with frame slots, the fused shader built from the same pass functions, the copy input tier, encoder tier 2 or the copy tier into hardware HEVC Main10. 30 fps. No audio.
7. **Recording.** Audio capture and encoding, muxing, A/V sync, storage-full and thermal stops, through `MediaStorageManager`.
8. Then: **RAW zoom** (crop zoom for photos; crop and bicubic upscale for video; in-sensor zoom where the device allows it), better demosaic, denoise, the full color spec, the zero-copy input and encoder tiers (with their probes), 60 fps where the sensor allows it, hardware APV and AV1, more photo encoders and formats behind the same hand-off, LUTs, the GPU preview shader, full-resolution (non-binned) capture, other lenses and the logical camera, 16:9, ZSL, gain maps, location, photo during recording.

## Open questions

None at the moment.
