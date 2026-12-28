# RAW Mode: Color Algorithm Catalog & Long-Term Work

Status: planned, not implemented. Nothing in this doc exists in code yet.

The lossless record of every color algorithm choice for RAW mode — both the **deferred single-frame upgrades** moved out of Day 1 ([color.md](color.md)) and the **longer-term features**. Day-1 implementation formulas and shader code live in [color-math.md](color-math.md). Every item plugs into the pass interface in [passes.md](passes.md). Clean-room implementations only (no GPL code).

## Deferred Day-1 & single-frame upgrades

These are decided algorithms pulled out of the minimal Day-1 (M1) baseline so Day 1 stays simple, without losing any design choice.

### `1.2` Hot / dead pixel removal
- **Choice:** mapped defects from `STATISTICS_HOT_PIXEL_MAP` (`CaptureRequest.STATISTICS_HOT_PIXEL_MAP_MODE = true`, a `Boolean`; coordinates offset from sensor pixel array to buffer origin; skip lookup if absent/empty) **plus** symmetric noise-gated unmapped outliers using `SENSOR_NOISE_PROFILE` (`k_hp = 6.0` hot, `5.0` dead, minimum threshold floor, `G_even`/`G_odd` separate).
- **Guards:** hot-only opposite-color star/glint protection (check 4 adjacent opposite-color photosites on their own channel scale so pre-WB imbalance doesn't trigger false skips). Defective-neighbor fallback excludes only *mapped* defects (`≥ 5` median; `2–4` median/mean; `< 2` leave untouched so clusters aren't fabricated).
- **Placement:** immediately after `1.1`, before `1.3` saturation mask and `1.4` denoise (prevents single hot pixels from blooming into denoise/FFT blotches).
- **Video use:** fast local check; verify cost on device.

### `1.3` Saturation mask & confidence ramp
- **Day 1:** simple clipped flag carried in the auxiliary buffer slot.
- **Upgrade:** smooth `smoothstep(t_start, t_full, v_norm)` ramp (`0` = valid, `1` = clipped; starting defaults `0.985` / `0.999`, calibrated on M2 flat fields) paired with spatially varying post-LSC/WB clip ceiling `C_c(x, y) = L_c(x, y) · g_c`.
- **Note:** packed `RAW10`/`RAW12` effective black/white/saturation codes must be validated against `RAW_SENSOR` (disable any packed format whose correspondence can't be established; never guess bit shifts).

### `1.4` Raw denoise *(pre-LSC, pre-WB)*
- **Day 1:** none (pass-through).
- **Placement:** before `1.5` LSC and `1.6` WB, keeping `SENSOR_NOISE_PROFILE` (`S`, `O`, CFA order) constant across the frame (post-LSC turns variance into `(L·S)·y + L²·O`). Keep `< 0` unclamped; preserve saturated centers and exclude/down-weight saturated neighbors via `1.3`. Optional tungsten guard: scale `k` conservatively on WB-boosted channels (`clamp(sqrt(g_c), 1.0, 1.5)`).
- **Planned filter ladder:**
  1. **Noise-aware single-pass 3×3 bilateral** *(permanent fast / video option, no GAT needed)*: per CFA sub-plane (5×5 sensor footprint), variance estimated from the local 3×3 mean `μ` **excluding saturated pixels** (avoids upward shadow bias and highlight-adjacent blurring), starting at `k = 1.25–1.5`.
  2. **Multi-pass guided filter** *(separate-pass option)*.
  3. **Edge-Avoiding À Trous Wavelets (EAW), 3–5 levels** *(all 4 sub-planes)*: uses Generalized Anscombe Transform (GAT) + **Mäkitalo–Foi unbiased inverse** (clamp only the radicand, never naive inverse, or shadows tint positive).
  4. **Hybrid GAT + BM3D (Step 1) on G + GAT + EAW (or G-guided EAW) on R & B** *(photo quality tier; benchmark first)*.
- **Temporal / burst denoise:** photo burst merging and video MCTF plug into this same stage — see [temporal-denoise.md](temporal-denoise.md).

### `1.7` Green equilibration *(post-LSC, post-WB)*
- **Choice:** symmetric local blend using `SENSOR_GREEN_SPLIT` — an unsigned severity ratio (`≥ 1.0`; does **not** tell which green is higher). Bypass when absent, non-finite, or `< 1.03`.
- **Guards:** immutable neighborhood, skip saturated center *and* diagonal opposite-green neighbors, `0.5` blend factor (preserves average green brightness), flat-region / edge / SNR smoothstep gating using LSC/WB-scaled noise variance.

### `1.8` Highlight reconstruction *(post-WB, pre-demosaic)*
- **Day 1:** neutral clamp (no diffusion, no magenta).
- **Placement:** matches darktable *relative to demosaic* (after `1.5` LSC, `1.6` WB, `1.7` green eq., directly on the raw mosaic before `2.1`). Uses `1.3` mask/confidence and `C_c(x, y) = L_c(x, y) · g_c`. Clean-room only.
- **Planned ladder:**
  1. **Half-res Bayer quad proxy opposed-chroma** *(photo: 2–3 masked diffusion iterations, ~16–32 sensor px; video fast variant: 2–3 proxy-quad local radius in shared memory)*: build `rgb = (R, G_proxy, B)` with confidence-weighted greens, seed opposed chroma `c = rgb − L` from unclipped quads only, stop-relative edge weighting on `G`, symmetric 0/1/2-clipped reconstruction with clip-ceiling floor, neutral fade `Y_white = max(R, G, B, rgbRec)` via `wAll`, bilinear write-back gated by each photosite's own `wSite` (unclipped pixels untouched).
  2. **Guided Laplacians / Inpaint** *(photo quality tier)*: seeded with opposed-chroma, solved across a multi-scale pyramid guided by unclipped channel(s).

### `2.1` Demosaic & `2.2` False-color suppression
- **`2.1` Day 1:** **Malvar–He–Cutler (MHC)** — 5×5 gradient-corrected, halo = 2, sharp, zero-branch, signed output. *(Patent note: Microsoft `US7502505B2` adjusted expiration ~January 25, 2027 — relevant only if shipping before then.)*
- **`2.1` Upgrades:** **RCD standalone** (clean-room, low false color/maze), **VNG4 + RCD hybrid** (`SENSOR_NOISE_PROFILE`-driven threshold scaled by `L_c · g_c` and attenuated for `1.4` denoise strength, plus optional slider), and optional **ML / joint denoise-demosaic**.
- **`2.2` False-color suppression** *(deferred from Day 1)*: blend `R−G` and `B−G` toward their 3×3 medians (leaving `G` untouched) gated by *both* high-frequency green contrast and low surrounding chroma (suppresses B&W zipper/branch fringes while preserving small red LEDs / saturated text). Pair later with a wider low-res `R−G`/`B−G` chroma denoise pass for high-ISO photos.

### `3.1` Adobe DNG CST nuances *(details for the math plan)*
- Dual-illuminant interpolation per **Adobe DNG 1.6 Ch. 6**: interpolate `CameraCalibration1/2` (`CC`), `ColorMatrix1/2` (`CM`), and `ForwardMatrix1/2` (`FM`) **individually** linearly in inverse CCT `1/T` (never interpolate combined `AB · CC · CM`).
- **Robertson** CCT/tint estimation (not McCamy); map all DNG/EXIF `LightSource` enum codes; guard `T1 == T2`, iteration caps, and singular matrices.
- Prefer **`ForwardMatrix1/2`** (single FM allowed per DNG SDK; per-row normalize `FM_i · (1,1,1) = XYZ_D50`), computing `ReferenceNeutral = inv(AB · CC) · N`, `D = diag(1 / ReferenceNeutral)`, and `CameraToXYZ_D50 = FM · D · inv(AB · CC)`. Fallback to `ColorMatrix` (`XYZtoCamera = AB · CC · CM`), normalizing **both** `CameraToXYZ` and `XYZ_scene_white` by `whiteY`.
- **Bradford** chromatic adaptation: **D50 → D65** (or D60 for `ACEScg`) on the `ForwardMatrix` path; **`XYZ_scene_white → D65`** (or D60) on the `ColorMatrix` fallback path (which outputs `XYZ_scene_white`, not D50).
- Carry real `AnalogBalance` and verify calibration signatures on external desktop DNGs; `CalibrationTransform` defaults to identity; single-illuminant uses illuminant 1 directly.
- Fold in `s_exp` and compensate `inverse(G_wb)` on both paths.

### `4.1` Tone map / DRT & `5.1` Encoding curves
- **Day 1 (`4.1` + `5.1`):** negative gamut pull-in (luminance-preserving desaturation using output primaries' luminance weights; `Y ≤ 0 → 0`) + **hard clip at `1.0`** → pure **BT.709 OETF** encode.
- **Curve upgrades (right after M1):**
  - **Negative pull-in** applies to BT.709, HLG, and PQ; **skipped for Apple Log** (preserves `R0` toe).
  - **BT.709 SDR shoulder (ITU-R BT.2390 EETF):** evaluated in ST 2084 **PQ domain** (BT.2408 `203 nits` diffuse white, `sourcePeak = max(targetPeak, pqEncode(203 · s_exp))`, clamp `e1 ∈ [0, 1]`, bypass if `sourcePeak ≤ targetPeak`, middle-channel lerp guarding `maxC ≤ minC` to preserve RGB-HSV hue).
  - **HLG:** identity in `4.1`, BT.2100 HLG OETF in `5.1` (10-bit+ only; grey ref `0.04769326`).
  - **PQ:** identity in `4.1`, ST 2084 inverse EOTF of `PqReferenceOotf.nits(v)` + peak limiting (BT.2390 EETF with `sourcePeak = pqEncode(PqReferenceOotf.nits(s_exp))` and clamped `e1`, or hard clip) in `5.1` (10-bit+ only). Note: per-channel BT.2390 can skew bright colored hues; luminance-based compression is future work.
  - **Apple Log:** identity in `4.1` (no neg. pull-in), BT.2020 primaries, piecewise quadratic toe + `log2` with **spec cutoff `0` for `s < R0` (`-0.05641088`)** and raised black `≈ 0.1505` (10-bit+ only; manual-grading CST workflow — verify unspecified ISO transfer `2` or absent in probe, and verify limited-range transport in DaVinci Resolve).
- **CameraX curve parity (M3):** `TonemapCurves.kt` ports all 4 curves + BT.2390 EETF to C++ independently of M1's BT.709-only shader milestone.
- **AE grey-point headroom note:** extreme `aeGreyPoint = 0.00553` clips highlights severely on SDR/HLG/Apple Log (BT.709 hits `1.0` at `3.07%` sensor, HLG at `11.59%`, Apple Log at `36.87%`, PQ near `100%`).

## Long-term color systems

### Wide working space & Display Rendering Transforms (`3.1` → `4.1` → `5.1`)
- **Optional wide working space:** **Linear BT.2020 (D65)** (simplest for AgX + BT.2100/BT.2408 HDR) or **ACEScg / AP1 (D60)** (Resolve / Nuke / OpenColorIO interop; requires D50→D60 Bradford).
- **Mutually exclusive `4.1` DRT modes behind the pass interface:**
  1. **Log bypass:** scene-referred (`Apple Log` / future `ACEScct`); no DRT, no gamut compression, no neg. pull-in.
  2. **Broadcast mode:** neg. pull-in + BT.2390 SDR shoulder / identity HLG & PQ, matching CameraX curves as closely as RAW allows.
  3. **Filmic DRT:** **AgX** or **ACES (1.3 / 2.0)** converts wide-gamut scene-linear to display-referred linear; `5.1` then applies only the display inverse EOTF (BT.1886/sRGB, inv. HLG OOTF+OETF, or direct ST 2084). Treat ACES 1.3 (RRT+ODT) and ACES 2.0 (perceptual CAM DRT) as distinct pipelines.

| | ACES (1.3 / 2.0) | AgX | Broadcast / Apple Log |
| --- | --- | --- | --- |
| Pipeline role | Full cinema CM (`ACEScg`/AP1 + RGC + RRT/ODT) | Lightweight DRT (inset → log2 → sigmoid → outset) | Scene-referred broadcast or Log |
| Stages touched | `3.1`, `4.1`, `5.1` | `4.1` (feeds `5.1` inv. EOTF) | `4.1` & `5.1` |
| Native HDR | Matched Rec.709/P3/BT.2020 HLG & PQ ODTs | SDR-first; HDR needs peak-extended curves | Native HLG, PQ & Apple Log |
| Highlights / neons | Punchy; 2.0 fixes 1.x neon/skin skews | Smooth "path to white" desaturation | Clinical (Log) or shouldered |
| GPU cost (video) | Moderate (ACES 2.0 often baked to shaper + `65³` LUT) | Very low (matrices + `log2` + sigmoid) | Lowest |
| Interop | Gold standard (Resolve/Nuke/OCIO) | Open-source, easy to tune (Blender 4.0) | Apple Log matches Resolve CST |

- **Gamut compression:** **ACES RGC** (AP1 radial), **OkLCh clip**, or soft desaturation; **luminance-based PQ BT.2390** to eliminate per-channel hue skew.
- **Creative / detail stages (placement TBD):** sharpening (CAS / unsharp mask), LTM, LCE, CLAHE, Richardson–Lucy deconvolution, raw anti-moiré low-pass filter, post-demosaic/CST denoise, and 3D LUTs.

### App AE
- Closed-loop Kotlin controller driving `SENSOR_EXPOSURE_TIME` and `SENSOR_SENSITIVITY` from GPU stats on a downscaled linear `3.1` buffer (**pre-`s_exp`**, or divided by `s_exp`, so switching curves never shifts metering).
- **Metering:** center/spot/matrix protected log-average luminance (`exp(mean(log(max(Y, ε))))`), optional ETTR highlight-cap % tapped at `1.3` (pre-denoise, pre-LSC).
- **Safety:** pair each stat with its own `FrameDescriptor` exposure (2–4 frame latency); damped steps with deadband (±0.05–0.1 EV) and max step; respect `SENSOR_FRAME_DURATION`; prefer `≤ SENSOR_MAX_ANALOG_SENSITIVITY`. Outside recording, choose periodic RAW metering frames (recommended), continuous RAW, or ISP preview stats.

### App WB
- Computed on a small downscaled linear buffer *after* `1.5` LSC (avoids vignetting color casts).
- Candidates: **Grey World**, **Shades of Grey / Minkowski (`p = 6`)**, **Grey Edge**, and **weighted Planckian / daylight-locus voting** (discard clipped/deep shadows, constrain Duv).
- Temporal smoothing in **mireds + Duv** (or log-gain) with deadband and scene-cut reset. Manual CCT/tint fallback where API 36+ `COLOR_CORRECTION_MODE_CCT` is absent.

### Lens distortion & lateral chromatic aberration
- Combined in **one linear-light warp/resample pass before `5.1`**: backward Brown–Conrady warp from optional `LENS_DISTORTION` (`[k1, k2, k3, p1, p2]`) and `LENS_INTRINSIC_CALIBRATION` (`[fx, fy, cx, cy, s]`), scaled from `PRE_CORRECTION_ACTIVE_ARRAY` to binned RAW coords and cropped to the valid inscribed rectangle (verify tags aren't zeroed on binned modes; OIS shifts `(cx, cy)`).
- Android provides no RAW CA tag; leave slots for optional per-channel radial `R`/`B` offsets in the same single sample (per-device profile or auto-CA).

### Additional single-frame quality upgrades

| Slot | Upgrade | Notes |
| --- | --- | --- |
| `0.x` | ETTR App AE + analog-ISO cap | Largest single-frame DR gain |
| `1.x` | Optical-black drift & row/col FPN removal | Uses `SENSOR_OPTICAL_BLACK_REGIONS`; helps Apple Log / HDR LTM |
| `2.x` | Wide low-res `R−G` / `B−G` chroma denoise | Needed for high-ISO photos (3×3 cannot remove broad blotches) |
| `3.x` | Calibrated DCP-style `HueSatMap` | Only if measured ColorChecker ΔE00 warrants it |
| `6.x` | Edge-aware / luma-guided 4:2:0 chroma subsampling | Cuts saturated red/orange edge bleeding vs. `[1,2,1]/4` |
| `6.x` | Dynamic `±1 LSB` TPDF dither | User-selectable banding fix (8-bit & SDR 10-bit) |
| Format | `RAW14` support | 2×–4× finer shadows than `RAW10`/`RAW12`, 12.5% smaller than `RAW_SENSOR` |

## WB precedence reference (for M4+ and desktop DNGs)

| WB mode | Source for `CameraNeutral` `N` |
| --- | --- |
| Auto, colorimetric RAW *(test on S24)* | `SENSOR_NEUTRAL_COLOR_POINT` (optionally keeping relative `G_even`/`G_odd` from `COLOR_CORRECTION_GAINS`) |
| Auto, ISP appearance match | Applied `COLOR_CORRECTION_GAINS` (`G_ref = sqrt(G_even · G_odd)`) |
| Manual gains | User's applied gains |
| Manual CCT / tint | Applied gains (API 36+ `COLOR_CORRECTION_MODE_CCT`) or target `XYZ_white` via `3.1`'s DNG-interpolated transform (never scene `SENSOR_NEUTRAL_COLOR_POINT`) |
| Desktop DNG | `AsShotNeutral` (note: `DngCreator` always writes `SENSOR_NEUTRAL_COLOR_POINT`) |
| Missing / invalid | Never silently unity `(1, 1, 1)`. Video retains last valid WB + transform; photo fails or preserves RAW |

## To be specified (when each item is built)

- Exact placement of optional creative/detail stages (CAS/unsharp, RL deconvolution, post-demosaic/CST denoise, LTM, LCE, CLAHE, anti-moiré).
- Exact App AE/WB algorithm, metering weights, damping, and pre-recording metering cadence.
- Wide working space choice (`Linear BT.2020` vs. `ACEScg`), ACES 1.3 vs. 2.0 (analytic vs. baked LUT), AgX HDR extension, gamut compression method.
- `2.1` VNG4+RCD noise-threshold curve and optional slider range.
- Desktop-harness validation targets (against darktable/RawTherapee with creative look disabled): grey card WB `< 1–2%`, ColorChecker daylight median `ΔE00 < 3`, tungsten `ΔE00 < 4`, dark-frame shadow neutrality, red LED/flower retention, 10-bit ramp precision.
