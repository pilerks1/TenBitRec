# RAW Mode: Passes

Status: planned, not implemented. Nothing in this doc exists in code yet.

How the engine's processing steps are defined and combined for photos and video. The engine that runs them is in [engine.md](engine.md), the frames they receive in [frame-contract.md](frame-contract.md), the color architecture in [color.md](color.md), and the concrete Day-1 shader math and tiling rules in [color-math.md](color-math.md) (kept separate so this doc stays focused on the generic pass/scheduler contract).

## Goals

The shader architecture is flexible, light and fast from the first version:

- **Flexible:** a new algorithm is a new pass. The interface must be able to carry computational photography, neural networks, LUTs and other people's shaders without a change to the session, frame loop, frame contract or scheduler. None of these is designed here; each is planned when it is built.
- **Light:** the first version builds only the passes it uses. A hook that nothing uses yet is a field in the interface, not code behind it.
- **Fast:** a stage that isn't used costs nothing, video passes are fused, pixels stay on the GPU between passes, and pipelines are created at engine start.

## Pass interface

A pass is one processing step. The graph builder knows a pass only by what it declares:

- **Inputs and output**, each with an image type (below).
- **Frame count:** one frame, every frame of a capture set (finite photo bursts), or persistent streaming history (`t−1 → t`) with an explicit reset trigger (for future video TNR; see [temporal-denoise.md](temporal-denoise.md)).
- **Auxiliary outputs:** optional per-pixel side buffers such as the `1.3` saturation mask/confidence and, for future multi-frame / temporal `1.4`, a reduced residual variance map (`σ²_merged` / `N_eff`) consumed by downstream passes.
- **Output scale** relative to its input. 1 for every first-version pass.
- **Halo:** how many neighboring input pixels it reads.
- **Precision:** fp32 or fp16.
- **Backend:** what runs it. Vulkan is the only backend in the first version. The scheduler calls passes through the backend interface, so another one can be added in `engine/android/` while `core/` stays portable.
- **Video use:** whether it runs at video frame rates, and its fast variant if it has one.

### Image types

| Type | Contents |
| --- | --- |
| Mosaic | One value per photosite after black and white level, with the CFA layout from the `SensorProfile` |
| Saturation mask (auxiliary) | Per-photosite highlight confidence / clipped flag from `1.3`, carried explicitly as a secondary input across dispatch boundaries through `1.8` (never recomputed from the corrected mosaic) |
| Camera linear | RGB in the sensor's own primaries, white-balanced, scene-linear |
| Working linear | RGB in the working space, scene-linear (exposure-scaled after `3.1`) |
| Display linear | RGB in output primaries after `4.1` negative gamut pull-in and SDR shoulder / DRT, pre-encoding curve |
| Display | R′G′B′ with the output curve (`5.1`) applied |

The linear types are signed floating point and may hold negative values or values above 1.0 ([color.md](color.md#core-invariants-do-not-break-as-passes-grow)).

### Stages

The stage graph, matching [color.md](color.md). Deferred stages stay in the list as optional slots (pass-through on Day 1) so later passes drop in without changing the graph shape:

| Stage | From → to | Day 1 (M1 photo baseline) |
| --- | --- | --- |
| `1.1` Normalize | RAW → mosaic | Active (unpack, BL/WL, keep `< 0`) |
| `1.2` Hot/dead pixels | Mosaic → mosaic | Pass-through (later) |
| `1.3` Saturation mask | Mosaic → mosaic + auxiliary mask | Planned hook kept (unused by Day-1 `1.8`; consumed by `1.4`/`1.8` diffusion) |
| `1.4` Raw denoise *(pre-LSC/WB)* | Mosaic + mask → mosaic | Pass-through (later) |
| `1.5–1.6` Lens shading → white balance | Mosaic → mosaic (signed) | Active (bilinear LSC, `CameraNeutral` WB) |
| `1.7` Green equilibration | Mosaic + mask → mosaic | Pass-through (later) |
| `1.8` Highlight handling | Mosaic + mask → mosaic (signed) | Active (neutral clamp; diffusion later) |
| `2.1` Demosaic | Mosaic → camera linear | Active (MHC, signed output) |
| `2.2` False-color suppression | Camera linear → camera linear | Pass-through (later) |
| `3.1` Color matrix + `s_exp` | Camera linear → working linear (signed) | Active (DNG model → output primaries) |
| `4.1` Gamut / DRT | Working linear → display linear | Active (neg. pull-in + hard clip at `1.0`) |
| `5.1` Curve | Display linear → display `R′G′B′` | Active (BT.709 OETF only, pure encode) |
| Resample ([later](frame-contract.md#resample-later); prefer linear light before curve) | Working linear or display → resampled size | Later |
| `6.1` Output stage ([engine.md](engine.md#output-the-hand-off-image); halo includes chroma taps) | Display `R′G′B′` → encoder format | M5+ |

The builder checks that each pass's input type matches the output before it. A pass can go anywhere its types fit, and one pass may replace several stages by taking the first one's input type and returning the last one's output type.

## Kernels

Each Vulkan pass is written once, as a function in a Slang module. Kernels call the functions:

- **Photo (Day 1):** **two dispatches** (A: `1.1`–`1.8` → full-size 16-bit `half2` storage-buffer mosaic; one `VkBufferMemoryBarrier` after all A tiles; B: `2.1`–`5.1` → output, using `fp16` storage + `fp32` MHC with `[numthreads(16, 8, 1)]` quads and direct L1 24-sample reuse, no LDS). Theoretical payload at 12.5 MP is ~150 MB (`RGB16` buffer) / ~112 MB (`P010`) vs. ~950 MB for one dispatch per pass (see [color-math.md](color-math.md#2-day-1-architecture-ab-two-dispatch-with-direct-24-sample-mhc)). Uses a `half2` storage buffer rather than an `R16F` storage image (`shaderStorageImageExtendedFormats` is not in the baseline). Heavy algorithms (e.g. `1.4` denoise, `1.8` diffusion) split Dispatch A and activate the `1.3` mask slot when they land.
- **Video (future, M6):** benchmark A/B (direct 24-sample reuse vs. LDS `8×8`/`16×8`) against a fused single dispatch (single-channel `half` storage-buffer mosaic intermediate is ~1.5 GB/s at 30 fps / 3.0 GB/s at 60 fps vs. 6–24 GB/s for RGBA intermediates, and avoids the ~41% redundant mosaic halo work of `32×16` fused tiles); also benchmark full fusion for photos. Future multi-pass stages (such as `1.8` diffusion) stay as separate half-res passes or use a local-radius fast variant ([color-long-term.md](color-long-term.md)).

The final kernel is a fragment shader where the encoder buffer allows only color-attachment writes, and compute otherwise. Video kernels are built ahead of time, one per selectable demosaic. Curves and matrices are data, so changing them needs no new kernel.

A photo and a video frame with the same settings and algorithms come out the same, because both call the same functions.

As passes are built, each gets a subsection here with its math, halo, precision and video use. For the Day-1 baseline stage choices, see [color.md](color.md); for deferred algorithms, see [color-long-term.md](color-long-term.md).

## Adding shaders

A new pass is a `.slang` file that implements the pass interface, plus its entry in the pass list. It is compiled with the app, whoever wrote it. Slang never compiles on the phone; shaders imported by users would have to arrive as SPIR-V and run as their own kernel, never fused.
