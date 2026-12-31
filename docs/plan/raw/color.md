# RAW Mode: Color

Status: planned, except the photo baseline for BT.709 (the "Day 1" column below, apart from the `1.3` hook), which exists and is described in [../../engine.md](../../engine.md).

The color architecture for RAW photos and video: how sensor values flow from mosaic to encoded `R′G′B′`, what stays fixed from Day 1, and what is minimal on Day 1 versus deferred. Shader math still to come, precision and layouts to benchmark live in [color-math.md](color-math.md). Every chosen algorithm (both Day 1 and deferred/long-term) is recorded in [color-long-term.md](color-long-term.md). Stage `6.1` (Y′CbCr, range, chroma siting, tags) is in [color-output.md](color-output.md).

## Direction

- **Day 1 goal:** the smallest photo-only pipeline that produces a valid image **and** becomes the permanent highest-performance, lowest-quality baseline path — inside the real domain/pass architecture so future algorithms slot in without changing the frame loop, contract, or scheduler.
- **Industry specs:** follow DNG, BT.709, BT.2020, BT.2100, BT.2408, ST 2084, Apple Log, and later ACES / AgX. Clean-room implementations only (no GPL code).
- **Shared math:** photos and video run the same pass functions and curve math, each with its own settings, so equal settings look the same. Preview stays ISP-rendered ([preview.md](preview.md)).
- **Output primaries:** **BT.709** (D65) for BT.709 (SDR); **BT.2020** (D65) for HLG, PQ, and Apple Log. Monochrome / non-Bayer sensors are excluded in the first version.
- **Curves:** RAW mode uses only curve-based `GammaSettings` (`BT.709`, `HLG`, `PQ`, `Apple Log`; no `AUTO`/`FAST`/`HIGH_QUALITY`). **BT.709 exists**; HLG, PQ, and Apple Log follow next (10-bit+ only for HDR/Log; 8-bit is SDR only). Curves are evaluated analytically in `fp32` in Slang (no LUT). The CameraX video mode keeps its own Kotlin versions (`TonemapCurves`, `PqReferenceOotf`), which make the points the ISP applies, so each curve exists twice: Kotlin and Slang. Both use the same constants and formulas, and a change to one is made to the other in the same change. The engine's C++ holds no curve, only the per-photo values a shader needs: the exposure scale, and for PQ the source and target peaks and the BT.2390 knee.

## Pipeline stages (Day 1 vs. later)

Stage numbers follow **color domain (`Domain.Step`)**. Every stage sits behind the pass interface in [passes.md](passes.md).

| Stage | Purpose | Domain / range | Day 1 (M1 photo baseline) | Later upgrades ([color-long-term.md](color-long-term.md)) |
| --- | --- | --- | --- | --- |
| `0.1` | Capture + exposure | `0` Packed CFA int | ISP AE or manual | [App AE](../app-ae-wb.md) |
| `1.1` | Unpack & normalize | `1` Signed CFA mosaic `[<0..1]` | BL/WL per CFA channel (on the phone: dynamic, else static); keep `< 0` | `RAW14`, optical-black FPN check |
| `1.2` | Hot/dead pixels | `1` Signed CFA mosaic | **Pass-through (none)** | Mapped defects + noise-gated outliers + star/glint guard |
| `1.3` | Saturation mask | `1` Mosaic + auxiliary mask | Auxiliary buffer hook kept (unused by Day-1 `1.8`) | Calibrated `smoothstep` ramp + `C_c(x, y) = L_c · g_c` |
| `1.4` | Raw denoise *(pre-LSC/WB)* | `1` Signed CFA mosaic | **Pass-through (none)** | Bilateral → guided → EAW → Hybrid BM3D+EAW; [temporal](temporal-denoise.md) |
| `1.5` | Lens shading (LSC) | `1` Signed CFA mosaic `(-∞, +∞)` | **Bilinear** map (`1.0` when absent) | — (permanent) |
| `1.6` | White balance | `1` Signed CFA mosaic `(-∞, +∞)` | One `CameraNeutral` `N` (`R`, `G_even`, `G_odd`, `B`) | [App WB](../app-ae-wb.md) |
| `1.7` | Green equilibration | `1` Signed CFA mosaic `(-∞, +∞)` | **Pass-through (none)** | `SENSOR_GREEN_SPLIT` symmetric local blend |
| `1.8` | Highlight handling | `1` Signed CFA mosaic `(-∞, +∞)` | **Neutral clamp** (no diffusion / no magenta) | Quad-proxy opposed-chroma (diffusion / local video) → Guided Laplacians |
| `2.1` | Demosaic | `2` Signed camera linear RGB | **Malvar–He–Cutler (MHC)** | RCD, VNG4+RCD hybrid, ML |
| `2.2` | False-color suppression | `2` Signed camera linear RGB | **Pass-through (none)** | Selective `R−G`/`B−G` median; wide chroma denoise |
| `3.1` | DNG CST + `s_exp` | `3` Signed working linear RGB | Adobe DNG dual-illuminant → output primaries, `s_exp` folded in | Wide working space (`BT.2020` / `ACEScg`), DCP `HueSatMap` |
| `4.1` | Gamut / DRT | `4` Display linear | **Negative pull-in + hard clip at `1.0`** (BT.709) | BT.2390 SDR shoulder, identity HLG/PQ/Log, AgX, ACES, RGC/OkLCh |
| `5.1` | Encoding curve | `5` Encoded `R′G′B′` `[0..1]` | **BT.709 OETF only** (analytic `fp32`, pure encode; `4.1` already clamps) | HLG, PQ (+ BT.2390 / hard clip), Apple Log; DRT inverse EOTF |
| `6.1` | Quantize & Y′CbCr | `6` `Y′CbCr` 4:2:0 | *M5+* ([color-output.md](color-output.md)) | TPDF dither, luma-guided 4:2:0 |

## Core invariants (do not break as passes grow)

1. **Signed floating point through `4.1`:** never unconditionally clamp `< 0` or `> 1.0` in `1.1`–`3.1`. Early clamping biases shadow noise upward (green/purple cast) and breaks LSC corners, WB gains, matrix conversion, and MHC overshoot. *Day-1 exception:* `1.8`'s neutral clamp applies `min(corrected, minClipCeil)` to every site (using each channel's effective saturation code) to prevent magenta highlights when green clips first; this intentionally drops unclipped R/B detail above `minClipCeil` until diffusion reconstruction lands.
2. **Auxiliary `1.3` mask slot:** keep the slot in [passes.md](passes.md) and carry the saturation buffer forward across dispatch boundaries once `1.4` or `1.8` diffusion consumes it; never recompute it from a denoised, shaded, or reconstructed mosaic. (Day-1 `1.8` neutral clamp needs no mask.)
3. **One authoritative `CameraNeutral` `N`:** normalize `N` once to green `1` (`sqrt(G_even · G_odd)`), then derive `1.6` mosaic gains and `3.1` WB compensation (`G_wb = diag(1/N.r, 1, 1/N.b)`) from the same `N`, enforcing the neutrality invariant (unclipped neutral input `N` exits `3.1` with equal `R, G, B` scaled by `s_exp`). Never silently fall back to unity `(1, 1, 1)` on missing WB (retain last valid in video; fail/preserve RAW for photo).
4. **Exposure scale folded into `3.1`:** separate *measured sensor grey*, *assumed `GammaSettings.aeGreyPoint`*, and each curve's fixed grey reference (`0.18` BT.709/Apple Log, `0.04769326` HLG, `PqReferenceOotf.SCENE_GREY` PQ). Multiply `s_exp = curveGreyReference / assumedSensorGrey · digitalGain` into the CPU `CameraToOutput` matrix so `4.1` sees exposure-scaled linear values and `5.1` purely encodes. `digitalGain` is the user's digital gain plus any gain the phone reports as ISO but leaves out of the RAW ([capture.md](capture.md#iso-and-digital-gain)).
5. **Pre-LSC noise model:** future `1.4` denoise runs *before* `1.5` LSC and `1.6` WB, where the noise profile (`S`, `O`; calibrated where available, else `SENSOR_NOISE_PROFILE`; see [calibration.md](../../calibration.md)) stays nominally constant across the sensor (verify center vs. corner uniformity when `SENSOR_INFO_LENS_SHADING_APPLIED` is `true`).
6. **Channel-order rule:** `SENSOR_BLACK_LEVEL_PATTERN`, `SENSOR_DYNAMIC_BLACK_LEVEL`, and `SENSOR_NOISE_PROFILE` use **CFA order**; `COLOR_CORRECTION_GAINS` and `STATISTICS_LENS_SHADING_CORRECTION_MAP` use **row-parity `[R, G_even, G_odd, B]`** (not `[R, Gr, Gb, B]`, which swaps greens on `GBRG` and `BGGR`). Always apply `STATISTICS_LENS_SHADING_CORRECTION_MAP` even when `SENSOR_INFO_LENS_SHADING_APPLIED` is `true` (Android stores remaining gains).
7. **Post-RAW sensitivity boost is the preview's only:** `CONTROL_POST_RAW_SENSITIVITY_BOOST` is ISP digital gain not present in RAW. The engine's own `digitalGain` takes its place in photos and video, and EXIF holds the total ISO ([capture.md](capture.md#iso-and-digital-gain)). ISP AE brightness mismatches across curves are accepted for early milestones.
8. **Skip `COLOR_CORRECTION_TRANSFORM`:** use the Adobe DNG dual-illuminant model in `3.1` (works for both phone and desktop DNGs, and targets BT.2020 cleanly).
9. **Bad-metadata guards (CPU, when packing `FrameDescriptor`):** validate dynamic black levels (`finite`, `0 <= black < white * 0.5`, else static; fail cleanly if `white - black < 1.0`). When `1.4` is enabled later, validate `SENSOR_NOISE_PROFILE` (`S > 0`, finite; clamp `O < 0` to `0`, else bypass `1.4`).
10. **Pack all RAW metadata early:** capture and pack all Camera2 RAW constants once the Camera2 session exists (M4), even when a consuming pass arrives later.

## Performance note

At `4080 × 3060`, RAW mode processes `~375 MP/s` (30 fps) and `~749 MP/s` (60 fps). The Day-1 baseline stages (`1.1`, `1.3`, `1.5`, `1.6`, `1.8` neutral clamp, `2.1` MHC, `3.1`, `4.1` hard clip, `5.1` BT.709, `6.1`) are well-suited to mobile GPUs and fuse cleanly for video ([passes.md](passes.md#kernels)).

## Open questions

- **Open items:**
  - Whether to warn in UI when extreme `aeGreyPoint` sacrifices highlight headroom.
  - S24 grey-card measurement (informs a future single-measured-grey Auto default).
  - S24 comparison of `SENSOR_NEUTRAL_COLOR_POINT` vs. `COLOR_CORRECTION_GAINS` (and relative green balance).
