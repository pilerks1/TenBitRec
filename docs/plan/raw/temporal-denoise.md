# RAW Mode: Temporal Denoise & Alignment

Status: planned, not implemented (long-term, after the first single-frame version). Nothing in this doc exists in code yet.

Both multi-frame photo burst merging (HDR+ style) and video temporal noise reduction (TNR) plug into **Stage `1.4`** (pre-LSC, pre-WB, signed mosaic, after `1.2` hot-pixel repair and `1.3` saturation mask; see [color.md](color.md) and [color-long-term.md](color-long-term.md#14-raw-denoise-pre-lsc-pre-wb)). All algorithms must be implemented **clean-room from published descriptions** (no GPL code; see [encoding.md](encoding.md#licensing)).

## Why Stage `1.4`

- Variance follows the noise profile (`S · x + O`; calibrated where available, else `SENSOR_NOISE_PROFILE`; see [calibration.md](../../calibration.md)) without LSC or WB scaling, giving exact motion-rejection and Wiener thresholds.
- Signed shadows (`< 0`) stay intact, so zero-mean read noise averages out without positive shadow tint bias.
- Merging happens before `2.1` demosaic turns independent noise into correlated colored blotches.
- `1.2` hot-pixel repair runs **per frame before alignment**, preventing shifted hot pixels from smearing across tiles or ringing inside DFT tiles.
- Everything from `1.5` through `6.1` stays unchanged, and single-frame `1.4` noise-aware bilateral (once added; Day 1 has no denoise) serves as the spatial fallback for moving/occluded regions.

## Core warping & exposure rules (shared)

- **CFA-phase-safe alignment & warping:** align on an averaged half-res luma proxy — `(Gr + Gb) / 2` or box-summed 2×2 quad luma (~2× better SNR in the dark than 4 separate planes) — then warp each of the **4 Bayer sub-planes (`R, Gr, Gb, B`) independently** in half-res space (`2040×1530` at 12 MP) so odd shifts never swap colors.
- **No pre-blur on merged pixels:** if applying a tiny Gaussian pre-blur so block matching doesn't chase shot noise, apply it **only to the alignment proxy**, never to pixels being merged.
- **Exposure-ratio brightness & variance scaling:** when scaling a frame by exposure ratio `r = (exp_ref · iso_ref) / (exp_i · iso_i)`, scale its noise variance by **`r²`** (not `r`). `iso` is the gain actually in the RAW, `rawIso` in [calibration.md](../../calibration.md#calculations), not the reported ISO.
- **Clipped-pixel isolation (`1.3` mask):** never warp saturated pixels into unclipped regions (or vice versa); carry saturation validity across the warp.

## Alignment ladder (fast → high quality)

Winning mobile combination: **OIS-aware gyro + rolling-shutter pre-warp** → **coarse-to-fine tiled block matching** → **sub-pixel refinement**.

| Tier | Algorithm | Fit | Cost / notes & tradeoffs |
| :--- | :--- | :--- | :--- |
| **1. Fast** | **Gyro homography + rolling-shutter row-strips + OIS compensation** | Video & Photo (pre-warp) | Tiny cost, handles global shake and `SENSOR_ROLLING_SHUTTER_SKEW`. **Must** use row-strip homographies interpolated along `y` (not one global 3×3 matrix), **undistorted coordinates** (`LENS_INTRINSIC_CALIBRATION`, `LENS_DISTORTION`) to prevent corner drift, `SENSOR_INFO_TIMESTAMP_SOURCE` clock alignment, and **OIS subtraction** (`STATISTICS_OIS_SAMPLES`, or test OIS off for bursts) — pure gyro *over-corrects* when OIS physically shifts the lens against rotation. Cannot track moving subjects or close parallax. |
| **2. Fast–Balanced** | **Coarse-to-fine tiled block matching** (3–4 level Gaussian pyramid) | **Video & Photo (ideal)** | Workhorse mobile GPU method. Use **overlapping tiles with bilinear vector blending** (avoids seams), **L1 (SAD)** at coarse levels (outlier/noise-robust) switching to **L2 (SSD)** at the finest level (cleaner parabola). Align on averaged `(Gr+Gb)/2` or 2×2 quad luma. Add optional **global phase correlation (FFT)** on the coarsest level for large pure translations under heavy noise or brightness shifts. |
| **3. Balanced** | **Block matching + parabolic sub-pixel refinement** | **Photo** & 30 fps Video | Preserves fine foliage/text detail. Parabolic fits carry slight pixel-grid lock and noise sensitivity at high ISO; use a tiny alignment-proxy-only Gaussian pre-blur. |
| **4. Quality** | **Dense optical flow** (LK / DIS / TV-L1) | Photo & heavy Video | Better on non-rigid motion and occlusions, high bandwidth/thermal cost, unstable in very dark frames. Add **forward–backward consistency** (`v(x) + v_back(x + v(x)) ≈ 0`) as a cheap occlusion detector. |
| **5. High Quality** | **HDR+ ICA / Gauss–Newton pyramid refinement** | **Photo** (bursts/brackets) | Preferred over sparse feature keypoints (which struggle in dark, low-texture frames). Handles large handheld shifts and exposure brackets; overkill for frame-to-frame video. |
| **6. Max Quality** | **ML deformable alignment** | Photo (future) | Typically tightly coupled with ML merging — not a drop-in swap for `1.4` bilateral/Wiener. |

### Additional alignment hazards to handle
- **Focus breathing / radial scale:** small AF moves change FOV by ~1–3%, which pure rotation/translation misses. Track `LENS_FOCUS_DISTANCE` / `LENS_STATE` and reject/down-weight frames where AF moved (`LENS_STATE_MOVING`).
- **Occlusion / disocclusion:** forward–backward vector consistency or local residual variance cleanly drops temporal weight to `0`.
- **Shutter-blur asymmetry:** in bracketed bursts (`1/1000s` vs. `1/15s`) or spiky video motion, match on a slightly blurred proxy of the sharper frame or align short↔short / long↔long.

## Photo burst merge ladder (finite `CaptureSet`)

- **Reference selection first:** pick the **sharpest frame** (gradient energy / Laplacian variance, or lowest gyro rotation during exposure) before aligning. Note: `O(1)` stream-accumulate only works if locked onto the *first* frame; sharpest-frame selection requires buffering the burst.

| Tier | Algorithm | Notes & tradeoffs |
| :--- | :--- | :--- |
| **1. Fast** | **Weighted spatial merge** (exposure + noise-aware L2/Huber/Tukey rejection) | Simple and robust against gross motion; less sharp/clean than frequency merging on subtle motion. |
| **Middle** | **Spatial robust covariance / anisotropic kernel merge** (Wronski et al., 2019 style) | Bridges Tier 1 and Tier 4. Often easier to tune on mobile GPUs for variable-length bursts than 2D FFTs, with better detail than plain L2/Huber. |
| **2. Quality** | **HDR+ 2D DFT/FFT Wiener pairwise merge** (Hasinoff et al., 2016) | **Sweet spot.** Use **50% tile overlap with Hann/raised-cosine windowing** (e.g., `32×32` step `16`) to avoid seams. Classic DFT Wiener assumes equal exposure and uniform variance — **mixed exposures do not work "for free"**: scale to a common exposure and track per-frame `σ_i²` (`r²`-scaled) and `1.3` saturation masks. |
| **3. Bracketed HDR** | **Tier 2 + exposure bracketing, per-channel robustness & clip-aware replacement** | Not a separate merge algorithm — short frames replace clipped long-frame highlights (`1.3` mask). **Requires Local Tone Mapping (LTM) at `3.1 → 4.1`** or merged HDR looks flat. |
| **4. Max Quality** | **Joint burst align + handheld MFSR / Drizzle** | Can bypass traditional demosaic only with **~10–15+ frames and sufficient sub-pixel shake diversity**; under-sampled regions still need demosaic fallback. |

### Post-merge requirements & pitfalls (photo)
- **Post-merge residual variance map (critical):** merging drops variance to `σ²_merged ≈ (∑ w_i² σ_i²) / (∑ w_i)²`. Feed this per-pixel reduced variance map forward into `1.4` spatial fallback, `1.2`, and `2.1` (RCD/VNG4 threshold) so downstream passes don't assume ISO 3200 noise and smear the clean merged result.
- **50/60 Hz flicker & rolling-shutter banding:** artificial light cycling across rows looks like motion to noise-only rejection; use `CONTROL_AE_ANTIBANDING_MODE` to pace bursts or tune flicker-band rejection.
- **OIS optical-center shift vs. LSC:** noticeable OIS movement shifts the optical center relative to `STATISTICS_LENS_SHADING_CORRECTION_MAP`; detect via `STATISTICS_OIS_SAMPLES` / LSC map changes.
- **Spatial fallback:** low-agreement regions (fast motion / occlusions) fall back smoothly to single-frame `1.4` noise-aware bilateral (once added).

## Video TNR ladder (streaming frames)

| Tier | Algorithm | Extra memory / latency | Notes & tradeoffs |
| :--- | :--- | :--- | :--- |
| **1. Fast** | **Uncompensated recursive IIR / EMA** | 1 `R16F` mosaic (~25 MB) / 0 frames | Tripod scenes only; handheld motion disables blending or ghosts. |
| **Middle** | **Chroma-only TNR** (`R−G`/`B−G` or post-demosaic `Cb/Cr`) | Smaller / 0 frames | Much cheaper and far more forgiving of slight misalignment or trails than filtering luma. |
| **2. Balanced** | **Motion-compensated recursive IIR / EMA (MCTF)** | 1 `R16F` mosaic + `N_eff`/`var_hist` + MV grid / **0 frames** | Mobile video standard. **Must track `N_eff` / `var_hist`** (since `σ²_hist < σ²_curr`; comparing only against `σ²_curr` skews rejection). **Cap `N_eff` (~4–8 frames)** or add a cheap un-filtered `t−1` raw check to stop dark-pan trails. Use **Catmull-Rom / bicubic** for recursive history reads (bilinear blurs textures to mush within ~10 panning frames!). |
| **3. Quality** | **Motion-compensated sliding window (`t−1, t, t+1`)** | 2–3 inputs + 2× MV grids / **1 frame** | Stops infinite feedback trails and handles occlusions better, **but doubles alignment work** (bidirectional `t→t−1` and `t→t+1`). |
| **4. High Quality** | **Spatiotemporal 3D transform** (2D spatial + 1D temporal) | 3–5 frames / 2+ frames | Offline or aggressive low-res only on a phone without hardware/NPU offload. |
| **5. Max Quality** | **Hybrid MCTF + lightweight ML residual video denoiser** | High / NPU or heavy GPU | Hard thermal budget; risk of shimmering or plastic texture. |

### Video state, rejection & reset rules
- **Error accumulation:** unlike symmetric photo burst merging against one `referenceFrameIndex`, recursive IIR feeds *already-denoised* output back in, so any alignment/clamp bias compounds over time.
- **Stronger rejection:** combine **forward–backward flow consistency** and **neighborhood/block SAD or Huber** (not single-pixel L1, which flickers marginal pixels on/off).
- **Hard resets / `N_eff` drops:** recording start, scene cut, dropped/stretched frames (timestamp gap `> 1.5× SENSOR_FRAME_DURATION`), lens/mode/crop change (`LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID`, `SENSOR_PIXEL_MODE`, `SCALER_RAW_CROP_REGION` / `SCALER_CROP_REGION` / `CONTROL_ZOOM_RATIO`), and active AE/AF convergence (`CONTROL_AE_STATE`, `CONTROL_AF_STATE`, `LENS_STATE_MOVING`).
- **Motion-blur mismatch:** damp temporal weight when shutter speed is slow or angular velocity spikes (`t−1` sharp vs. `t` smeared).

## Shared reuse & default policy

**Shared between photo and video (~70%):** half-res averaged-luma pyramid builder, OIS-aware gyro + rolling-shutter pre-warp, coarse-to-fine overlapping tiled block matcher, exposure-ratio (`r` brightness / `r²` variance) & `SENSOR_NOISE_PROFILE` similarity metric, CFA-phase-safe 4-sub-plane warp sampler, and `1.4` noise-aware bilateral spatial fallback. **Different:** finite `CaptureSet` vs. persistent video history + reset trigger, and DFT/Wiener or Wronski merge vs. recursive IIR / sliding window.

| Mode | Default | Notes |
| :--- | :--- | :--- |
| **Day 1 (both)** | **No** | No denoise in the Day-1 baseline; single-frame `1.4` bilateral lands first, then temporal. |
| **Video (later)** | **Yes — with Off / Low toggle** | Big shadow SNR & bitrate win with 0 latency via MCTF; ramp down (`α → 1`) in bright light. Keep Off/Low switch for users who want zero risk of trails on manual/Log pans. |
| **Photo (later)** | **Optional / Auto in low light** | Selectable Burst / HDR+ / Night mode (or auto above an ISO/DR threshold once ZSL exists); don't force bursts on fast bright daylight snaps. |

## Camera2 metadata supporting TNR & alignment

**Already in plan ([compatibility.md](../../compatibility.md)):** `SENSOR_NOISE_PROFILE`, `SENSOR_EXPOSURE_TIME`, `SENSOR_SENSITIVITY`, `SENSOR_MAX_ANALOG_SENSITIVITY`, `SENSOR_DYNAMIC_BLACK_LEVEL`, `SENSOR_DYNAMIC_WHITE_LEVEL`, `SENSOR_ROLLING_SHUTTER_SKEW`, `SENSOR_TIMESTAMP`, `SENSOR_FRAME_DURATION`, `LENS_INTRINSIC_CALIBRATION`, `LENS_DISTORTION`, `LENS_POSE_ROTATION`, `LENS_POSE_TRANSLATION`, `LENS_FOCUS_DISTANCE`, `LENS_STATE`, `LENS_OPTICAL_STABILIZATION_MODE`, `STATISTICS_LENS_SHADING_CORRECTION_MAP`, `STATISTICS_HOT_PIXEL_MAP`, `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID`, `SENSOR_PIXEL_MODE`, `SCALER_RAW_CROP_REGION`, `SCALER_CROP_REGION`, `CONTROL_ZOOM_RATIO`, `CONTROL_POST_RAW_SENSITIVITY_BOOST` (never in the RAW, so never in the exposure ratio).

**Check / add later to `SensorProfile` / `FrameDescriptor`:**
- `STATISTICS_OIS_DATA_MODE` (`ON`) + `STATISTICS_OIS_SAMPLES` (API 28+; gate on `STATISTICS_INFO_AVAILABLE_OIS_DATA_MODES`): physical mid-frame lens shift to cancel OIS against gyro.
- `SENSOR_INFO_TIMESTAMP_SOURCE` (static): verifies whether `SENSOR_TIMESTAMP` shares `elapsedRealtimeNanos()` with Android `TYPE_GYROSCOPE` (`REALTIME` vs. `UNKNOWN`).
- `CONTROL_AE_ANTIBANDING_MODE`: expected 50/60 Hz flicker period for burst pacing and band rejection.
- `CONTROL_AE_LOCK` / `CONTROL_AWB_LOCK`: uniform burst locking.
- `CONTROL_AE_STATE` / `CONTROL_AF_STATE`: flags active convergence transitions for video TNR damping/reset.
