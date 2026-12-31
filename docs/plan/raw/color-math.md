# RAW Mode: Color Math & Shader Plan

Status: planned, not implemented. The photo baseline this builds on exists and is described in [../../engine.md](../../engine.md): `1.1` for 16-bit RAW, `1.5`–`1.6`, `1.8` neutral clamp, `2.1` MHC, `3.1`, `4.1`, `5.1` BT.709, in two dispatches.

What the phone, video and later stages add to the shader math: packed RAW formats, Android's metadata, the `6.1` output stage, precision, and the layouts to benchmark.

**Relationship to [passes.md](passes.md):** intentionally **separate**. `passes.md` owns the generic engine/scheduler contract (pass interface, image types, stage slots, kernel strategy, adding passes). This doc owns concrete shader math and mobile-GPU rules. Architecture and invariants live in [color.md](color.md); deferred/long-term algorithms in [color-long-term.md](color-long-term.md); Stage `6.1` in [color-output.md](color-output.md).

## 1. Precision

Storage is `fp16` or integer wherever safe; compute is `fp32` where rounding, cancellation, or Vulkan baseline limits require it. The baseline follows this today ([../../engine.md](../../engine.md#precision)).

IEEE 754 `fp16` has 1 sign bit, 5 exponent bits, and 10 mantissa bits (~0.05% relative precision per octave), doubling resolution every stop toward zero while retaining headroom above `1.0`:

| Linear value | `fp16` ULP | vs. `RAW10` (`~9.8e-4`) | vs. `RAW12` (`~2.4e-4`) | vs. `RAW14` (`~6.1e-5`) |
| --- | --- | --- | --- | --- |
| `1.0` | `4.88e-4` | **2× finer** | 2× coarser | 8× coarser |
| `0.5` | `2.44e-4` | **4× finer** | equal | 4× coarser |
| `0.1` | `6.10e-5` | **16× finer** | **4× finer** | equal |
| `0.01` | `7.63e-6` | **128× finer** | **32× finer** | **8× finer** |

Other compact types are unsuitable: `unorm8` (256 linear steps band after OETF), `fp8` (unsupported on Vulkan 1.1 mobile; 2–3 mantissa bits), `R16_UNORM`/`R16_SNORM` (cannot hold both `< 0` and `> 1.0`), and `bf16` (7 mantissa bits).

The mosaic scale of `64.0` shifts `RAW14` `1 LSB` from `6.1e-5`, right at the smallest normal `fp16` (`2^-14`), to `~3.9e-3`. `1.0 × 4× LSC × 4× WB = 16.0` becomes `1024.0`, 64× below `65,504`. Scaling prevents flush-to-zero; it does **not** add mantissa bits.

### Per-stage precision matrix

Stages and inputs still to come:

| Stage | Storage / buffer format | Compute precision | Notes / reason for `fp32` |
| --- | --- | --- | --- |
| `0.1` Packed RAW input | `ByteAddressBuffer` (packed ints) | — | No float buffer |
| `1.3` Clip flag | `R8_UINT` slot | `uint` | For `1.4` / `1.8` diffusion |
| `3.1` with PQ/HLG | Push constant `float4[3]` | `float3` | Guards `s_exp << 1` |
| `6.1` Y′CbCr 4:2:0 | `P010` (`uint16`) / `NV12` (`uint8`) | `half` (verify ±0.5 LSB M5) | `0..1023` exact in `fp16` |

### Open decision: demosaic precision

The default is `fp16` storage with `fp32` MHC (`fp16-storage`). It stays the default if it matches the `fp32` reference closely enough on real photos. `fp16` MHC replaces it only if it also matches and is measurably faster on the phones: `half` sums round (`64.0h + 0.015625h == 64.0h`).

## 2. Dispatch layout

The photo graph's two dispatches stay as they are. Changes that later stages bring:

- `1.4` denoise and `1.8` diffusion split the first dispatch and activate the `1.3` mask slot.
- `6.1` joins the second dispatch in M5+.
- The full-size mosaic counts against the photo's byte budget ([engine.md](engine.md#job-queue-and-backpressure)).

### Theoretical payload @ `4080×3060` (`RAW_SENSOR` input, ideal R+W)

| Output format | A/B (`half` mosaic) | Fully fused | Savings |
| --- | --- | --- | --- |
| `RGB16` packed buffer (6 B/px)* | **149.8 MB** | 99.9 MB | 49.9 MB |
| `P010` (3 B/px) | **112.4 MB** | 62.4 MB | 49.9 MB |
| `NV12` (1.5 B/px) | **93.6 MB** | 43.7 MB | 49.9 MB |

*\*An `RGBA16` storage image adds 25 MB (`174.8 MB` A/B; Vulkan does not guarantee `R16G16B16` as a storage image). Full fusion trades that 49.9 MB for redundant `1.1–1.8` halo work: **56.25%** (`16×16`), **40.63%** (`32×16`), **26.56%** (`32×32`). Benchmark full fusion in photo dev too, not only M6.*

## 3. Parameters

- **Saturation code.** `satNormScaled` is `(satCode - blackLevel) * invRangeScaled` per photosite. Today the saturation code is always the white level, which makes it the mosaic scale; the phone's packed formats bring their own code ([frame-contract.md](frame-contract.md#framedescriptor-per-frame)).
- **`ycbcrParams`** go in a small **UBO** when `6.1` attaches.
- The RAW format is a variant of the first dispatch only.
- Keep push constants and UBOs `fp32`: `storagePushConstant16` and `uniformAndStorageBuffer16BitAccess` aren't in the baseline.

## 4. Stage `0.1` / `1.1`: packed RAW

- **Never repack/trim on CPU:** on UMA there is no PCIe upload; repacking `RAW_SENSOR`/`RAW12`/`RAW14` to `RAW10` wastes >40 MB/frame, loses 2–4 shadow bits, and breaks direct `DngCreator` sharing. Choose `RAW10` (1.25 B/px), `RAW12` (1.50 B/px), `RAW14` (1.75 B/px), or `RAW_SENSOR` (2.00 B/px) at Camera2 stream level (gated by M2 validation). Copy tier (`3`) strips `rowStride` padding with row-wise `memcpy` into `HOST_VISIBLE | HOST_CACHED` memory ([engine.md](engine.md#copy-tier-3)).
- **Aligned 32-bit loads (`ByteAddressBuffer`, no scalar byte loads):**
  - `RAW12` (2 px/3 B): bytes 0–1 = `P0/P1[11:4]`, byte 2 = `{P1[3:0], P0[3:0]}` (1 group/row per `2×2` quad).
  - `RAW10` (4 px/5 B, round pool buffer tail up to 4 B multiple):
    ```slang
    uint4 unpackRaw10Group(ByteAddressBuffer buf, uint byteOff)
    {
        uint a0 = byteOff & ~3u;
        uint sh = (byteOff & 3u) << 3;
        uint w0 = buf.Load(a0);
        uint w1 = buf.Load(a0 + 4u);
        uint lo = (sh == 0u) ? w0 : ((w0 >> sh) | (w1 << (32u - sh)));
        uint lsb = (w1 >> sh) & 0xFFu; // byte 4 is always at (byteOff & 3) + 4 inside w1
        return uint4(
            (((lo >>  0u) & 0xFFu) << 2) | ((lsb >> 0u) & 0x3u),
            (((lo >>  8u) & 0xFFu) << 2) | ((lsb >> 2u) & 0x3u),
            (((lo >> 16u) & 0xFFu) << 2) | ((lsb >> 4u) & 0x3u),
            (((lo >> 24u) & 0xFFu) << 2) | ((lsb >> 6u) & 0x3u)
        );
    }
    ```
  - `RAW14` (API 37+, 4 px/7 B): bytes 0–3 = `P0..P3[13:6]`, bytes 4–6 = packed 4×6 LSBs (bit order per Android's documentation, not yet seen on a phone). Benchmark `4×2` threads for `RAW10`/`RAW14` to share packed groups.

## 5. Lens shading and white balance from Android

The engine takes any `LensShadingMap` grid; on the phone the descriptor is filled like this:

- Android puts the center of active pixel `0` on the first map point and pixel `activeW - 1` on the last. As fractions of the frame that is `originX = 0.5 / activeW` and `spacingX = (activeW - 1) / (activeW * (mapW - 1))`, and the same for y. A frame that starts outside the active array (`pixelArray` optical-black margins, a crop) moves the origin.
- `STATISTICS_LENS_SHADING_CORRECTION_MAP` gains come as `[R, G_even, G_odd, B]` and are swizzled to quad order.
- `N` has separate `G_even` and `G_odd` values where the camera reports them. DNGs have one green.

The `1.8` neutral clamp uses the shaded, white-balanced clip level of each photosite, `C_c(x, y) = L_c · g_c`, which `1.3` and `1.8` diffusion reuse.

## 6. Stage `3.1` for other outputs

`s_exp` becomes `curveGreyReference / assumedSensorGrey` with each curve's own reference ([color.md](color.md#core-invariants-do-not-break-as-passes-grow)). `M_xyzToOut` becomes BT.2020 for HLG, PQ and Apple Log, and `4.1` then uses BT.2020 luminance weights. A working space of ACEScg adapts to D60 instead of D65.

## 7. Stage `6.1` output linkage (M5+, full spec in [color-output.md](color-output.md))

Scalar `Kr`/`Kb` form (5 ops instead of 9), range scale/offset in the `ycbcrParams` UBO (`half` compute once M5 verifies ±0.5 LSB ramp parity vs. `float`). Vectorized writes: **P010** (`code10 << 6`) writes one aligned `uint` (2 `Y` samples) per row and one `uint` (`Cb, Cr`) to UV per quad; **NV12** writes aligned `uint` words across 2 horizontal quads (`4×2` px).

## 8. Benchmarks & checks (M4 / M6)

- **M4 (S24):** RAW formats and `fp16` FTZ. The compatibility report's RAW tab shows the limits and subgroup size.
- **Photo / M6 (AGI, Adreno):** benchmark 14 `half2` pair loads vs. 24 single `half` loads; direct reuse (24 samples per quad) vs. LDS `8×8` / `16×8` quads (5.6 samples amortized; edge mirror moved into halo fill); A/B vs. fully fused (photos and video); full-size mosaic vs. a small one reused per tile; `4×2` threads for `RAW10`/`RAW14`; `fp16` vs. `fp32` MHC; `half3` vs. `float3` in `3.1` (SDR); `-fp-mode default` vs. `precise`.
