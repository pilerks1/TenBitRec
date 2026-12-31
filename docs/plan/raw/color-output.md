# RAW Mode: Color Output

Status: planned, not implemented. The engine's 8-bit full-range BT.709 output exists, with all three chroma locations ([../../engine.md](../../engine.md#passes)). The rest doesn't exist in code yet.

The last color step, for photos and video: from the finished R'G'B' of [color.md](color.md) to the encoder's Y'CbCr, with its range, chroma location, dither and color tags. It is Stage `6.1` of the pipeline. How the image then reaches the encoder is in [encoding.md](encoding.md), and photo files are in [photo-output.md](photo-output.md).

## Output color description

The engine converts the finished R'G'B' to Y'CbCr itself and declares the result's primaries, transfer (the curve's encoding), matrix and range. The encoder writes these as the HEIC's `colr` (nclx) tags, so the color description is the engine's responsibility and the tags are the encoder's.

**HEIC/HEVC tagging is the largest platform dependency.** Android's `MediaMuxer` can leave out the HEIF `colr` tag, so the app adds a missing one itself ([../../raw-mode.md](../../raw-mode.md#heic-writer)). The public SDK exposes no dedicated HEIC Main10 profile constant, Apple Log transfer constant, or chroma-location setter. Output validation must inspect the actual encoded container/bitstream bytes (not only `MediaExtractor`) — see [compatibility-encoders.md](compatibility-encoders.md#output-validation).

- **Range (interoperability policy per container):** **full (PC) range** for **HEIC still photos** (`COLOR_RANGE_FULL`), **limited (TV) range** for **video** (`COLOR_RANGE_LIMITED`) — chosen policy rather than a hard container requirement, explicitly declared in `DevelopRequest` ([frame-contract.md](frame-contract.md#developrequest-per-photo-or-per-recording)) and verified by the round-trip probe before selecting any fallback.
- **Chroma siting and filter:** the **effective chroma location probed from the encoded stream** drives the engine's output filter so filter and bitstream never disagree (otherwise colored edges shift by 0.5 luma pixel vertically). Per ITU-T H.265, a **probed** HEVC stream that omits `chroma_sample_loc_type` defaults to **Type 0 (left)**. An **unprobed** encoder is not the same as a probed one that omits the field: nothing is assumed for it. The filters are under [Chroma subsampling](#quantization-dither-and-ycbcr-420).
- **Precision & cross-layer consistency:** HDR and Log probes must verify **genuine 10-bit source precision** using fine ramps (an 8-bit `RGBA_8888` input encoded into a Main10 bitstream still carries only 8-bit precision), and inspect MP4 `colr` (where present), HEVC VUI, and HEIF primary-item properties together for conflicting color tags.

The encoder configuration, shader, and container tags all consume the **same resolved output description** in `DevelopRequest` ([frame-contract.md](frame-contract.md#developrequest-per-photo-or-per-recording)).

Photos always use the engine's conversion. Only video's RGB encoder tiers ([encoding.md](encoding.md#encoder-input-tiers)) leave the conversion to the encoder, from the declared dataspace; equivalence is **measured within a tolerance** by the probe's round trip, since vendor conversion can differ from the engine's.

## How 10-bit and HDR photos work

A 10-bit image tagged SDR looks the same as an 8-bit one, with finer steps (less banding). What makes an image display as HDR is its transfer function and primaries in the `colr` box: HLG or PQ with BT.2020 tell the viewer to show values brighter than SDR white. Whether a given gallery app shows an HLG/PQ HEIC as HDR varies by app and Android version, so check it on device. Gain maps (an SDR image plus a map that brightens it on HDR screens) are a future feature.

## Quantization, dither and Y'CbCr 4:2:0

- **What Android gives:**
  - `MediaCodec` + `MediaMuxer` (HEIC via `image/vnd.android.heic`; video via HEVC Main10, APV, AV1).
  - Buffer formats: `COLOR_FormatYUV420Flexible` (8-bit NV12/NV21, strides via `getInputImage` / `KEY_STRIDE` / `KEY_SLICE_HEIGHT`) and `COLOR_FormatYUVP010` (API 33+, 10-bit sample in top 10 bits: `code10 << 6`).
  - Video RGB tiers (tiers 2–3 in [encoding.md](encoding.md#encoder-input-tiers)): `RGBA_1010102` / `RGBA_8888` via `ImageWriter` with `DataSpace` (encoder owns Y′CbCr).
  - Color tags on `MediaFormat` (written to HEIC `colr` nclx / MP4 VUI): `KEY_COLOR_STANDARD` (`COLOR_STANDARD_BT709`, `COLOR_STANDARD_BT2020`), `KEY_COLOR_TRANSFER` (`COLOR_TRANSFER_SDR_VIDEO`, `COLOR_TRANSFER_HLG`, `COLOR_TRANSFER_ST2084`), `KEY_COLOR_RANGE` (`COLOR_RANGE_LIMITED`, `COLOR_RANGE_FULL`). No standard Android transfer constant exists for Apple Log — and omitting `KEY_COLOR_TRANSFER` does **not** guarantee unspecified transfer because AOSP `ColorUtils` may default it to `TransferSMPTE170M` (SDR). The probe accepts Apple Log only when encoded transfer is unspecified (ISO code `2`) or absent, rejecting BT.709/SDR, HLG, and PQ.
  - **RGB encoder tiers (video tiers 2–3):** keep **input RGB dataspace range** (for example `DATASPACE_BT2020_HLG` uses **full range** on the `RGBA_1010102` input buffer) strictly separate from the **encoded YUV output range** (limited range), so the shader and vendor encoder never both apply limited-range scaling.
- **Algorithms:**
  - **Optional `±1 LSB` TPDF dither (later, user-selectable on/off):** `u1 − u2` for independent `u1, u2 ∈ [0, 1)`, added right before `round()` during quantization (cuts sky/gradient banding; `±0.5 LSB` is uniform RPDF, not TPDF). Not part of M5/M6.
  - Non-constant-luminance matrix on **encoded `R′G′B′`**:
    - BT.709: `Kr = 0.2126`, `Kb = 0.0722`
    - BT.2020 NCL: `Kr = 0.2627`, `Kb = 0.0593`
    - `Y′ = Kr·R′ + (1 − Kr − Kb)·G′ + Kb·B′`, `Cb = (B′ − Y′) / (2(1 − Kb))`, `Cr = (R′ − Y′) / (2(1 − Kr))`
  - **Range (by-the-book per container, resolved in `DevelopRequest`):** **full (PC) range** for **HEIC still photos** (`COLOR_RANGE_FULL`), **limited (TV) range** for **video** (`COLOR_RANGE_LIMITED`). Any fallback range must itself pass the round-trip probe before being selected. Dither is added before `round()`, image-edge extension is clamp-to-edge, and P010 shifts left by 6 bits (`code10 << 6`).
    - *Full range (`M = 2^bitDepth − 1`, `C = 2^(bitDepth − 1)`):*
      - `Ycode  = clamp(round(Y′ · M), 0, M)`
      - `Cbcode = clamp(round(Cb · M + C), 0, M)`
      - `Crcode = clamp(round(Cr · M + C), 0, M)`
      - Neutral chroma: `128` (8-bit), `512` (10-bit).
    - *Limited (TV) range (`S = 2^(bitDepth − 8)`):*
      - `Ycode  = clamp(round((16 + 219 · Y′) · S), 16 · S, 235 · S)`
      - `Cbcode = clamp(round((128 + 224 · Cb) · S), 16 · S, 240 · S)`
      - `Crcode = clamp(round((128 + 224 · Cr) · S), 16 · S, 240 · S)`
      - 8-bit: Y `16–235`, C `16–240`, neutral `128`. 10-bit: Y `64–940`, C `64–960`, neutral `512`.
  - **Chroma subsampling (4:4:4 → 4:2:0):** compute `Cb/Cr` at full resolution, then downsample with the filter matching the **effective chroma location resolved in `DevelopRequest`** (from the encoder probe; Android exposes no public `chroma_sample_loc_type` setter). Per ITU-T H.265, a **probed** HEVC stream that omits the field defaults to **Type 0 (left)**:
    - **Type 0 (left)** — `(2x, 2y + 0.5)`: horizontal `[1, 2, 1]/4`, vertical `[1, 1]/2` (BT.709 default and omitted HEVC VUI).
    - **Type 1 (center)** — `(2x + 0.5, 2y + 0.5)`: `2×2` box average.
    - **Type 2 (top-left)** — `(2x, 2y)`: separable `[1, 2, 1]/4` in both axes (BT.2020 / BT.2100 UHD HDR default).
    - **Unsupported location:** mark that output combination unavailable.
    - **Note:** Type 0 and Type 2 multi-tap filters widen the pass halo / tile boundary neighborhood in both photo tiles and the fused video shader.
