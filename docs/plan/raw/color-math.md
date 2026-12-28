# RAW Mode: Day-1 Color Math & Shader Implementation Plan

Status: planned, not implemented. Nothing in this doc exists in code yet.

Exact formulas, Slang data layouts, dispatch topology, and precision budget for the Day-1 baseline stages (`1.1`, `1.3`, `1.5`, `1.6`, `1.8`, `2.1` MHC, `3.1`, `4.1`, `5.1`, plus `6.1` output linkage).

**Relationship to [passes.md](passes.md):** intentionally **separate**. `passes.md` owns the generic engine/scheduler contract (pass interface, image types, stage slots, kernel strategy, adding passes). This doc owns the concrete Day-1 shader math and mobile-GPU rules. Architecture and invariants live in [color.md](color.md); deferred/long-term algorithms in [color-long-term.md](color-long-term.md); Stage `6.1` in [color-output.md](color-output.md); native/Slang build rules in [native-code.md](native-code.md).

## 1. Design policy: `fp16` storage, targeted `fp32` compute

Keep **storage** in **`fp16` (`half` 16-bit storage buffers, `RGBA16F` sampled LSC map)** and **integers (`uint16`/`uint8`/packed RAW)** wherever safe. Use **`fp32` (`float`)** compute where rounding, cancellation, or Vulkan baseline limits require it — notably `1.1` normalization, LSC UVs, **`2.1` MHC arithmetic**, `3.1` matrix, `4.1` pull-in, and `5.1` curves.

### Why `fp16` storage works (and why `fp16` MHC compute needs benchmarking)

IEEE 754 `fp16` has 1 sign bit, 5 exponent bits, and 10 mantissa bits (~0.05% relative precision per octave), doubling resolution every stop toward zero while retaining headroom above `1.0`:

| Linear value | `fp16` ULP | vs. `RAW10` (`~9.8e-4`) | vs. `RAW12` (`~2.4e-4`) | vs. `RAW14` (`~6.1e-5`) |
| --- | --- | --- | --- | --- |
| `1.0` | `4.88e-4` | **2× finer** | 2× coarser | 8× coarser |
| `0.5` | `2.44e-4` | **4× finer** | equal | 4× coarser |
| `0.1` | `6.10e-5` | **16× finer** | **4× finer** | equal |
| `0.01` | `7.63e-6` | **128× finer** | **32× finer** | **8× finer** |

Other compact types are unsuitable: `unorm8` (256 linear steps band after OETF), `fp8` (unsupported on Vulkan 1.1 mobile; 2–3 mantissa bits), `R16_UNORM`/`R16_SNORM` (cannot hold both `< 0` and `> 1.0`), and `bf16` (7 mantissa bits).

### Power-of-two mosaic scale (`kMosaicScale = 64.0`)

Normal `fp16` minimum is `2^-14 ≈ 6.10e-5`, right where `RAW14` `1 LSB` sits (`1/16383`), risking subnormal flush-to-zero (FTZ). Scaling the `half` mosaic between `1.1` and `3.1` by **`kMosaicScale = 64.0` (`2^6`)** shifts `RAW14` `1 LSB` to `~3.9e-3` (64× above FTZ) with zero mantissa loss; `1.0 × 4× LSC × 4× WB = 16.0` becomes `1024.0` (64× below `65,504`). `3.1` folds `1.0 / kMosaicScale` into `M_final` for free. *(Note: scaling prevents FTZ; it does **not** add mantissa bits.)*

### Per-stage precision matrix

| Stage | Storage / buffer format | Compute precision | Notes / reason for `fp32` |
| --- | --- | --- | --- |
| `0.1` RAW input | `ByteAddressBuffer` (packed ints) | — | No float buffer |
| `1.1` Normalize | Registers | `float` | Fractional BL + preserves `RAW12`/`14` delta |
| `1.3` Clip flag | Planned `R8_UINT` slot (unused Day 1) | `uint` (later) | Hook kept for `1.4` / `1.8` diffusion |
| `1.5–1.6` LSC + WB | `Texture2D<half4>` (`RGBA16F`, sampled) | `float` mul; `float2` UV | Rounds once at store; `4080 > 2048` `fp16` int limit |
| `1.8` Neutral clamp | `RWStructuredBuffer<half2>` mosaic | `float` → single `half4` store | Avoids double rounding between `1.1`–`1.8` |
| `2.1` MHC demosaic | `StructuredBuffer<half2>` mosaic | **`float`** (`float3` out) | `half` sums round (`64.0h + 0.015625h == 64.0h`); feeds `3.1` with no cast |
| `3.1` DNG CST + `s_exp` | Push constant `float4[3]` | `float3` | No `storagePushConstant16`; guards PQ/HLG `s_exp << 1` |
| `4.1` Pull-in + clip | Registers | `float3` | Avoids `Y - minC` cancellation near zero |
| `5.1` BT.709 OETF | Registers | `float3` | Analytic `pow(x, 0.45f)` / C++ parity ([color.md](color.md)) |
| `6.1` Y′CbCr 4:2:0 | `P010` (`uint16`) / `NV12` (`uint8`) | `half` (verify ±0.5 LSB M5) | `0..1023` exact in `fp16` |

> **Vulkan baseline alignment:** `native-code.md` enables `storageBuffer16BitAccess` and `shaderFloat16`, **not** `storagePushConstant16`, `uniformAndStorageBuffer16BitAccess`, or `shaderStorageImageExtendedFormats`. Use a **16-bit storage buffer** (`RWStructuredBuffer<half2>` / `StructuredBuffer<half2>`, one element per horizontal pixel pair) — **not** an `R16F` storage image. `Texture2D<half4>` for `1.5` is *sampled* (mandatory in Vulkan 1.1). Keep push constants and UBOs `fp32`.

## 2. Day-1 architecture: A/B two-dispatch with direct 24-sample MHC

Passes stay separate Slang module functions, composed into **two dispatches**:
- **Dispatch A (`1.1` → `1.5–1.6` → `1.8`):** `1 thread = 1 2×2 Bayer quad`. Writes the signed, scaled `half` mosaic storage buffer (rounding **once** at store). All constants and `lscWbTex` are pre-swizzled into **quad order `[p00, p10, p01, p11]` on CPU**, so Dispatch A has **zero CFA-pattern variants**. *(Future `1.4` / `1.8` diffusion split A and activate the `1.3` mask slot.)*
- **Memory dependency:** one **`VkBufferMemoryBarrier`** (`SHADER_WRITE_BIT → SHADER_READ_BIT`, `COMPUTE_SHADER_BIT → COMPUTE_SHADER_BIT`) on the full-size `half2` mosaic buffer, after all A tiles and before any B tile. **Zero workgroup barriers, zero CPU waits, zero LDS.**
- **Dispatch B (`2.1` → `3.1` → `4.1` → `5.1`, plus `6.1` in M5+):** **`[numthreads(16, 8, 1)]` quads = `32×16` px (128 threads)**, **direct storage-buffer reads via L1 with quad-local 24-sample reuse (no LDS)**, aligned `half2` pair loads (14 per quad), `fp32` MHC arithmetic with shared `H1/V1/H2/V2/D` subexpressions. Only B needs a `cfaPattern` spec constant. Process and emit **one pixel at a time** after `2.1` to limit register pressure.
- **Full-size mosaic:** one `half2` buffer holds the whole image (`width × height × 2` bytes, ~25 MB at 12 MP) and counts against the photo's byte budget ([engine.md](engine.md#structure)). B reads across tile borders directly, so no tile recomputes a halo.
- **Macro-tiles:** both dispatches iterate the same macro-tiles (e.g. `512×512` px) via `tileRect`, all A tiles first and then all B tiles, so no submission trips `VK_ERROR_DEVICE_LOST`. Tile sizes are multiples of `32×16` px; threads past the image edge exit early.
- **Output readback:** where the CPU reads B's output (copy tier, desktop PNG), a final `VkBufferMemoryBarrier` (`SHADER_WRITE_BIT → HOST_READ_BIT`, `COMPUTE_SHADER_BIT → HOST_BIT`) follows the last B tile ([engine.md](engine.md#output-the-hand-off-image)).

### Theoretical payload @ `4080×3060` (`RAW_SENSOR` input, ideal R+W)

| Output format | A/B (`half` mosaic) | Fully fused | Savings |
| --- | --- | --- | --- |
| `RGB16` packed buffer (6 B/px)* | **149.8 MB** | 99.9 MB | 49.9 MB |
| `P010` (3 B/px) | **112.4 MB** | 62.4 MB | 49.9 MB |
| `NV12` (1.5 B/px) | **93.6 MB** | 43.7 MB | 49.9 MB |

*\*An `RGBA16` storage image adds 25 MB (`174.8 MB` A/B; Vulkan does not guarantee `R16G16B16` as a storage image). Full fusion trades that 49.9 MB for redundant `1.1–1.8` halo work: **56.25%** (`16×16`), **40.63%** (`32×16`), **26.56%** (`32×32`). Benchmark full fusion in photo dev too, not only M6.*

## 3. Shared structs, push constants & UBO

Compiled with `-target spirv -profile spirv_1_3 -O2 -matrix-layout-row-major` (**`-fp-mode default`**, enabling FMAs; opt into `-fp-mode precise` only for measured cross-GPU mismatches beyond harness tolerance). **No `float3` in buffers/push constants**; check `sizeof`/`offsetof` via `slangc -reflection-json`. Vulkan 1.1 guarantees **128 bytes** for **one** push-constant block per pipeline layout:

```slang
// Dispatch A (1.1 - 1.8): 96 B (<= 128 B). Quad order = [p00, p10, p01, p11].
struct DispatchAPushConstants
{
    float4 blackLevel;     // fractional BL preserved (Camera2 float[4] / DNG rationals)
    float4 invRangeScaled; // kMosaicScale / (whiteLevel - blackLevel)
    float4 satNormScaled;  // (satCode - blackLevel) * invRangeScaled (== kMosaicScale when sat==WL)
    uint4  rawDims;        // x=width, y=height, z=rowStrideBytes, w=mosaicStridePairs (half2 elements)
    float4 lscUvScaleBias; // x=(mapW-1)/((activeW-1)*mapW), y=..., z=0.5/mapW-originX*sx, w=...
    uint4  tileRect;       // x=tileOriginX, y=tileOriginY, z=tileW, w=tileH (even, pixels)
};

// Dispatch B (2.1 - 5.1): 80 B (<= 128 B).
struct DispatchBPushConstants
{
    float4 mFinalRow0;     // (s_exp / kMosaicScale) * M_xyzToOut * M_adapt * CameraToXYZ * inv(G_wb)
    float4 mFinalRow1;
    float4 mFinalRow2;     // 48 B, row-major
    uint4  dims;           // x=width, y=height, z=mosaicStridePairs, w=outStride
    uint4  tileRect;       // x=tileOriginX, y=tileOriginY, z=tileW, w=tileH (even, pixels)
};
```

*(Store `ycbcrParams` in a small **UBO** when `6.1` attaches. `cfaPattern` is a spec constant on B only; RAW format is a variant on A only.)*

## 4. Stage `0.1` / `1.1`: Format import, unpacking & normalization

- **Never repack/trim on CPU:** on UMA there is no PCIe upload; repacking `RAW_SENSOR`/`RAW12`/`RAW14` to `RAW10` wastes >40 MB/frame, loses 2–4 shadow bits, and breaks direct `DngCreator` sharing. Choose `RAW10` (1.25 B/px), `RAW12` (1.50 B/px), `RAW14` (1.75 B/px), or `RAW_SENSOR` (2.00 B/px) at Camera2 stream level (gated by M2 validation). Copy tier (`3`) strips `rowStride` padding with row-wise `memcpy` into `HOST_VISIBLE | HOST_CACHED` memory ([engine.md](engine.md#copy-tier-3)).
- **Aligned 32-bit loads (`ByteAddressBuffer`, no scalar byte loads):**
  - `RAW_SENSOR` (2 px/`uint`): `v = buf.Load(rowOffset + (xEven << 1))`; `p0 = v & 0xFFFF`, `p1 = v >> 16`.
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
  - `RAW14` (API 37+, 4 px/7 B): bytes 0–3 = `P0..P3[13:6]`, bytes 4–6 = packed 4×6 LSBs (verify exact Android bit order and effective codes in M2). Benchmark `4×2` threads for `RAW10`/`RAW14` to share packed groups.
- **Fractional BL normalization (`float`, stays signed):**
  ```slang
  float4 normalizeQuad(uint4 rawQuad)
  {
      return (float4(rawQuad) - pc.blackLevel) * pc.invRangeScaled; // keep < 0; no early half cast
  }
  ```

## 5. Stages `1.5`, `1.6`, and `1.8` (quad-folded LSC+WB & neutral clamp)

Multiply the tiny `STATISTICS_LENS_SHADING_CORRECTION_MAP` on CPU by `wbGain` (`[1/N.r, 1/N.gEven, 1/N.gOdd, 1/N.b]`), **swizzle to quad order**, and upload as `RGBA16F` (`Texture2D<half4>`). `N` is already normalized to green `1` ([`3.1`](#31-cpu-folded-dng-16-matrix-fp64-on-cpu--single-33-on-gpu)). When LSC is absent, upload a `1×1` texture holding the quad-ordered `wbGain` with UV scale `0` and bias `0.5`, so the shader path is the same.

Android maps pixel `0` to texel center `0.5 / mapW` and `activeW - 1` to `(mapW - 0.5) / mapW`. Fold `-activeOrigin * scale` (covering `pixelArray` optical-black margins or crop offsets) into `bias` on CPU, and sample at zero-based quad midpoint **`px00 + 0.5f`**:

```slang
float4 sampleLscWbQuad(Texture2D<half4> lscWbTex, SamplerState linSamp, uint2 px00)
{
    float2 uv = (float2(px00) + 0.5f) * pc.lscUvScaleBias.xy + pc.lscUvScaleBias.zw;
    return float4(lscWbTex.SampleLevel(linSamp, uv, 0.0f));
}
```

Apply `min(corrected, minClipCeil)` to **every site** (so unclipped R/B never turn clipped green highlights magenta) and **round to `half4` once** on store:

```slang
half4 applyLscWbAndNeutralClamp(float4 m, float4 lscWb)
{
    float4 corrected = m * lscWb;
    float4 chCeil = pc.satNormScaled * lscWb; // simplifies to kMosaicScale * lscWb when sat == WL
    float minClipCeil = min(min(chCeil.x, chCeil.y), min(chCeil.z, chCeil.w));
    return half4(min(corrected, float4(minClipCeil))); // single rounding to half4 on store
}
```

*(Intentional Day-1 trade-off: drops unclipped R/B detail above `minClipCeil`; exempted from Invariant #1 in [color.md](color.md). Unclipped values below `minClipCeil` and `< 0` stay untouched. `1.3` auxiliary mask slot remains a planned hook for `1.4` / `1.8` diffusion.)*

## 6. Stage `2.1`: Malvar–He–Cutler (MHC) demosaic (`fp16` storage, `fp32` math)

### Direct L1 + quad-local 24-sample reuse (no LDS)

| Access pattern | Mosaic samples per `2×2` quad |
| --- | --- |
| 4 independent pixels (13 taps each) | 52 |
| **Quad-local reuse (Day-1 Dispatch B)** | **24** (union inside `6×6` excluding 4 corners & 2×2 side gaps) |
| LDS `32×16` output tile (M6 benchmark) | 5.625 amortized (`1,440 B` `fp16` LDS) |

For a `2×2` quad at `(x0, y0)`, read the 24 distinct samples once into `float` locals. `x0` is always even, so on interior quads they come from **14 aligned `half2` loads** of `StructuredBuffer<half2>` at `y * mosaicStridePairs + (x >> 1)`. Missing corners in the `6×6` neighborhood `x ∈ [x0-2..x0+3], y ∈ [y0-2..y0+3]` are never touched:
- Rows `y0-2`, `y0+3`: `x0..x0+1` (2 each, 1 load)
- Rows `y0-1`, `y0+2`: `x0-1..x0+2` (4 each, 3 loads)
- Rows `y0`, `y0+1`: `x0-2..x0+3` (6 each, 3 loads)

### Parity-preserving edge mirror

Edge clamping and Vulkan `MIRRORED_REPEAT` repeat the edge pixel and flip Bayer parity in the outer 2 pixels. Mirror without repeating the edge. Only edge quads (`x0 < 2`, `y0 < 2`, `x0 + 3 >= width` or `y0 + 3 >= height`) take this path, reading each sample on its own as `mosaic[y * mosaicStridePairs + (x >> 1)][x & 1]` with mirrored `x` and `y`; interior quads skip it:

```slang
int mirrorIndex(int i, int n)
{
    if (i < 0) return -i;               // -1 -> 1, -2 -> 2
    if (i >= n) return 2 * (n - 1) - i; // w -> w-2, w+1 -> w-3
    return i;
}
```

### Shared subexpressions & exact 5×5 kernels (`float`)

Compute each pixel's 5 sums once (`H1 = W+E`, `V1 = N+S`, `H2 = WW+EE`, `V2 = NN+SS`, `D = NW+NE+SW+SE`) and convert each loaded `half` to `float` as they are formed (keeps intermediate sums exact and feeds `3.1`'s `float3` with no cast):

```slang
float mhcGreenAtRB(float C, float H1, float V1, float H2V2)
{
    return 0.5f * C + 0.25f * (H1 + V1) - 0.125f * H2V2;
}

float mhcRBAtBR(float C, float D, float H2V2)
{
    return 0.75f * C + 0.25f * D - 0.1875f * H2V2;
}

// R at G in R-row / B-col (or B at G in B-row / R-col): horizontal W, E.
float mhcRBAtG_Horiz(float C, float H1, float D, float H2, float V2)
{
    return 0.625f * C + 0.5f * H1 - 0.125f * (D + H2) + 0.0625f * V2;
}

// R at G in B-row / R-col (or B at G in R-row / B-col): vertical N, S.
float mhcRBAtG_Vert(float C, float V1, float D, float V2, float H2)
{
    return 0.625f * C + 0.5f * V1 - 0.125f * (D + V2) + 0.0625f * H2;
}
```

*(Constant-field unity: `G@RB = 0.5+1-0.5 = 1`, `RB@BR = 0.75+1-0.75 = 1`, `RB@G = 0.625+1-0.75+0.125 = 1`. Map the 4 quad corners by `cfaPattern` spec constant. Keep signed output; evaluate and emit one pixel at a time into `3.1`–`5.1`.)*

## 7. Stages `3.1`, `4.1`, `5.1`, and `6.1` linkage

### `3.1` CPU-folded DNG 1.6 matrix (`fp64` on CPU → single `3×3` on GPU)

Build **once per frame on CPU in `double`** (per Adobe DNG 1.6 Ch. 6). First normalize `N` by `N.g = sqrt(N.gEven * N.gOdd)`, so its green is `1`; every use of `N`, including `wbGain`, takes the normalized value:
1. Interpolate **`CC`, `CM`, and `FM` individually** linearly in inverse CCT `1/T` (`CC = g*CC1 + (1-g)*CC2`, `CM = g*CM1 + (1-g)*CM2`, `FM = g*FM1 + (1-g)*FM2`). Robertson CCT/tint and guards live in [color-long-term.md](color-long-term.md).
2. **Choose transform + `M_adapt` by path:**
   - **`ForwardMatrix1/2` (preferred):**
     ```text
     ReferenceNeutral = inverse(AB * CC) * N
     D                = diag(1 / ReferenceNeutral)
     CameraToXYZ      = FM * D * inverse(AB * CC)     // maps N -> FM*(1,1,1) = XYZ_D50
     M_adapt          = Bradford(XYZ_D50 -> XYZ_D65)  // or -> XYZ_D60 for ACEScg
     ```
   - **`ColorMatrix1/2` (fallback):**
     ```text
     XYZtoCamera      = AB * CC * CM
     CameraToXYZ      = inverse(XYZtoCamera) / whiteY // maps N -> XYZ_scene_white / whiteY
     M_adapt          = Bradford(XYZ_scene_white -> XYZ_D65) // or -> XYZ_D60
     ```
3. Undo `1.6` WB with `inv(G_wb) = diag(N.r, 1, N.b)`, fold `s_exp = curveGreyReference / assumedSensorGrey`, and fold `1.0 / kMosaicScale`:
   ```text
   M_final = (s_exp / kMosaicScale) * (M_xyzToOut * M_adapt * CameraToXYZ * inv(G_wb))
   ```

On GPU (`float3`, 9 FMAs — row-major, `-fp-mode default`):
```slang
float3 applyColorMatrix(float3 camRgbScaled)
{
    return float3(dot(pc.mFinalRow0.xyz, camRgbScaled),
                  dot(pc.mFinalRow1.xyz, camRgbScaled),
                  dot(pc.mFinalRow2.xyz, camRgbScaled));
}
```

### `4.1` Day-1 negative pull-in + hard clip & `5.1` BT.709 OETF

```slang
float3 gamutPullInAndClipBt709(float3 rgb)
{
    float y = dot(rgb, float3(0.2126f, 0.7152f, 0.0722f)); // BT.2020 weights later for HDR/Log
    if (y <= 0.0f) return float3(0.0f);
    float minC = min(rgb.r, min(rgb.g, rgb.b));
    if (minC < 0.0f) rgb = y + (y / (y - minC)) * (rgb - y);
    return clamp(rgb, 0.0f, 1.0f);
}

// Precondition: v ∈ [0, 1] guaranteed by 4.1 (do not duplicate clamp here).
float bt709Oetf(float v)
{
    return (v < 0.018f) ? (4.5f * v) : (1.099f * pow(v, 0.45f) - 0.099f);
}
```

### `6.1` Output linkage (M5+, full spec in [color-output.md](color-output.md))

Scalar `Kr`/`Kb` form (5 ops instead of 9), range scale/offset in a small **`ycbcrParams` UBO** (`half` compute once M5 verifies ±0.5 LSB ramp parity vs. `float`). Vectorized writes: **P010** (`code10 << 6`) writes one aligned `uint` (2 `Y` samples) per row and one `uint` (`Cb, Cr`) to UV per quad; **NV12** writes aligned `uint` words across 2 horizontal quads (`4×2` px).

## 8. Benchmarks & checks (M1 / M2 / M6)

- **M1 (desktop):** verify neutral invariant on **both** `ForwardMatrix` (`FM*D*inv(AB*CC)`) and `ColorMatrix` paths, fractional BL, edge-mirror Bayer parity, neutral white highlights, and 3-way MHC precision (`fp32/fp32` ref, `fp16` storage + `fp32` MHC default, `fp16/fp16` speed candidate).
- **M2 (both S24s):** query `VkPhysicalDeviceLimits`, subgroup size, RAW formats, and `fp16` FTZ.
- **Photo / M6 (AGI, Adreno & Xclipse):** benchmark 14 `half2` pair loads vs. 24 single `half` loads; direct reuse vs. LDS `8×8` / `16×8` quads (edge mirror moved into halo fill); A/B vs. fully fused (photos and video); full-size mosaic vs. a small one reused per tile; `4×2` threads for `RAW10`/`RAW14`; `fp16` vs. `fp32` MHC; `half3` vs. `float3` in `3.1` (SDR); `-fp-mode default` vs. `precise`.
