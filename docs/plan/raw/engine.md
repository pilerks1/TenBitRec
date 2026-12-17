# RAW Mode: Engine

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

The C++/Vulkan engine that develops RAW frames for photos and video, and the native frame loop that feeds it: its input contract, input tiers, structure, shader passes, output, and the desktop harness. The overall design is in [design.md](design.md); color science is in [color.md](color.md).

## Native layout (`engine/`, a top-level CMake project)

The engine is its own CMake project at the repository root, so the Android build and the desktop build use the same source tree. Gradle points `externalNativeBuild` at `engine/CMakeLists.txt`.

```
engine/
  CMakeLists.txt
  core/        portable C++: Vulkan device, memory, pass graph, tiling, frame slots,
               job queue, frame contract, curves
  shaders/     Slang sources (pass functions in modules, photo and video kernels),
               compiled to SPIR-V by CMake for both targets
  android/     JNI bridge, the native frame loop (AImageReader, pairing), RAW input
               tiers, encoder-buffer imports, hand-off buffers as direct ByteBuffers,
               Android logging
  desktop/     harness executable (DNG in via a DNG library, image out via an image library)
```

`core/` must not include Android or JNI headers. `android/` and `desktop/` are thin platform layers around it. The engine contains no encoder, container, EXIF or DNG code, and knows nothing about Camera2 objects: it receives packed descriptors and RAW pixels, and returns developed images. The frame loop in `android/` holds the Android objects (`AImage`, `AHardwareBuffer`) and hands `core/` pointers and descriptors.

The JNI boundary rules are in [native-code.md](native-code.md).

## Frame contract

The engine's one input contract, used the same way on the phone and on the desktop: `SensorProfile` (per camera), `FrameDescriptor` (per frame, including crop geometry and video resampling), `DevelopRequest` (per photo or recording), how they cross JNI, and which fields survive a DNG. See [frame-contract.md](frame-contract.md).

## Capture input

The RAW reader is native: an `AImageReader` in `engine/android/`, whose surface Kotlin adds to the session, at the format and size from `RawSettings`. Images never pass through Kotlin. (Logical-camera RAW later needs the Java `MultiResolutionImageReader`; see [camera-session.md](camera-session.md#later-other-lenses-and-the-logical-camera).)

The frame loop serves photos and video:

- It pairs each image with its packed capture result by sensor timestamp. Failures (`onCaptureFailed`, `onCaptureBufferLost`, forwarded from Kotlin) drop the other half and are reported. Some HALs drop a RAW buffer without either callback, so pending entries are also swept: dropped and reported once a newer frame has completed on both sides, after a timeout, or when the session closes. Nothing waits forever.
- A photo runs at depth 1 and becomes a job (see Job queue). A recording runs at depth 3–4 through the frame slots (see Structure) and drops the newest frame when all are in use, so the camera never stalls; dropped frames are counted and reported.
- It hands each paired frame to the input tier below, then to the engine.

### Input tiers

The engine reads RAW through one of three tiers, ranked by efficiency. The compatibility probe records which tiers work on the device ([compatibility-tab.md](compatibility-tab.md#16-input-and-encoder-input-tiers)); the engine uses the most efficient tier that passed, and the copy tier always works. Using a lower tier because a higher one failed its probe is an internal choice shown in the compatibility report, not a user setting. Every tier feeds the same first pass.

| Rank | Tier | How | CPU copy | Gate |
| --- | --- | --- | --- | --- |
| 1 | Hardware buffer import | The RAW image's `AHardwareBuffer` (`Image.getHardwareBuffer`, `AImage_getHardwareBuffer`) imported with `VK_ANDROID_external_memory_android_hardware_buffer`. The reader is created with GPU read usage. | None | Probe: the import gives a VkFormat or `BLOB` buffer the shader can read as raw values. Expected to fail on most devices: Android maps no VkFormat to RAW buffers, so they usually import only as an opaque external format, which a shader can sample but not read raw. |
| 2 | Host pointer import | The plane's mapped address (its direct `ByteBuffer`) imported as a `VkBuffer` with `VK_EXT_external_memory_host`; the GPU reads the camera buffer in place. | None | Static: the extension is present. Probe: the plane address meets `minImportedHostPointerAlignment` and a live import succeeds (some kernels refuse to import mapped camera memory), and the GPU reads the same values the CPU sees. |
| 3 (fallback) | Copy | One CPU copy of the plane into an engine pool buffer, stripping row padding. | One, ~3–6 ms for a 12 MP `RAW_SENSOR` frame | None: always works. |

The first version implements tier 3 only. Tiers 1 and 2 arrive with the later zero-copy work ([design.md](design.md#milestones)).

### Import tiers (1 and 2)

- The camera image stays open until the GPU work that reads it has signalled, and, when DNG save is on, until `StillDngWriter` has written it (the engine lends the held plane as a direct `ByteBuffer`). Then the frame loop closes it.
- `DngCreator` writes 16-bit RAW only. With a packed format, or a plane with row padding, the DNG can't come from the held image: the engine writes a packed 16-bit copy into a pool buffer for the DNG writer, so that photo's input is zero-copy for developing but not for the DNG.
- The reader's `maxImages` covers the images the engine holds plus what the camera needs to keep streaming. When every image is held, the newest frame is dropped (closed at once), never queued, so the camera never stalls. For photos the queue state then reports full.
- Each camera buffer is imported once and found again by `AHardwareBuffer_getId` (API 31+) or by address, never re-imported per frame.

### Copy tier (3)

- For each paired frame, the frame loop copies the plane into a buffer from the engine's pool and closes the image at once. The camera's buffer is held only for the copy, so the buffer queue never stalls on processing.
- The copy strips the camera's row padding, so the pool buffer is tightly packed (`width × 2` bytes per row for `RAW_SENSOR`, `width × 5 / 4` for `RAW10`, `width × 3 / 2` for `RAW12`, `width × 7 / 4` for `RAW14`). For `RAW_SENSOR`, Vulkan and `DngCreator.writeByteBuffer` (which expects packed 16-bit rows) read the same buffer; for the packed formats the DNG needs the 16-bit copy described above.
- The pool buffers are host-visible Vulkan buffers. On a phone's unified memory, the GPU reads them directly, so this one copy is the only copy.
- **CPU-cached memory for buffers the CPU reads.** Host-visible memory without `HOST_CACHED` is write-combined on mobile GPUs: CPU writes into it are fast, but CPU reads are many times slower than ordinary RAM, which would turn the encoder copy and the DNG write from milliseconds into 100 ms or more. The CPU reads both the RAW pool buffers (the DNG writer) and the Y'CbCr hand-off buffers (the encoder row copies), so both are allocated `HOST_VISIBLE | HOST_CACHED` (with VMA's random-host-access flag), preferring a type that is also `HOST_COHERENT`. Where the chosen type isn't coherent, the engine flushes the RAW buffer after the copy-in, before the GPU reads it, and invalidates the hand-off buffer after the fence, before Kotlin reads it (`vmaFlushAllocation` / `vmaInvalidateAllocation`, no-ops on coherent memory). The memory type chosen is listed in the compatibility report.
- When DNG save is on, `StillDngWriter` reads the pool buffer through a direct `ByteBuffer` on an IO thread. The photo's RAW buffer is freed only after both developing and the DNG write are done.
- In a recording, pool buffers cycle with the frame slots.

## Structure

- **Passes are functions, kernels are lists of them** (see Shader passes and math). Photos run a graph of Vulkan compute passes: each pass declares its inputs, outputs and **halo** (how many neighboring pixels it reads), so the scheduler can cut the image into tiles with enough overlap. Video runs the same pass functions fused into one shader per frame: no tiling, no intermediates.
- Global operations (histograms, statistics, pyramid-based tone mapping) run on a downscaled copy first (photos; for video, from the previous frame's statistics); full-resolution tiles then read those results.
- Spatial parameters are in units relative to image size, not pixels, so a downscaled run matches the full-size run.
- Work is submitted in small batches (a few tiles per command buffer), so no single submission runs long enough to trip the driver's GPU timeout and cause a device loss. The timeout is driver-specific; batch sizes are measured on both GPUs.
- Full-resolution intermediates are never held whole. The only full-size buffers are the RAW input and the Y'CbCr output (about 36 MB for 10-bit P010 at 12 MP, 18 MB for 8-bit NV12). Writing straight into a buffer the encoder takes removes the second one where the device allows it (encoder tier 1 in [encoding.md](encoding.md#encoder-input-tiers)). Revisit for 50 MP.
- **Frame slots.** Work moves through a small ring of frame slots (command buffers, descriptor sets, input and output bindings), synchronized with timeline semaphores. Photos run one slot. Recordings run 3–4, so the camera, the GPU and the encoder work on different frames at once, on the same scheduler.
- A persistent `VkPipelineCache` on disk keeps device re-creation fast.
- Vulkan baseline: 1.1 plus 16-bit storage, float16 arithmetic and timeline semaphores. The exact feature list is pinned in `engine/core`; a device without it doesn't get RAW mode.

## Shader passes and math

Each pass is written once, as a function in a Slang module, with its inputs and outputs, halo and precision declared. Two kinds of kernel call them:

- **Photo kernels:** one compute shader per pass, dispatched over tiles by the pass graph. Heavy algorithms fit here.
- **Video kernel:** one shader per frame that calls the passes' functions in order, keeping values in registers: unpack → black and white level → lens shading → white balance → demosaic → color matrix → curve lookup table → resample (see [frame-contract.md](frame-contract.md#resample-video-only)) → output stage. It is a fragment shader where the encoder buffer allows only color-attachment writes, and compute otherwise. Algorithms used here are the video-capable ones or their fast variants ([design.md](design.md#raw-settings)).

Because both call the same functions, a photo and a video frame with the same settings and algorithms come out the same. To be written as passes are built. First slice (milestone 1): black level, white balance, bilinear demosaic, color matrix, one curve. Each pass gets its own subsection here: inputs and outputs, halo, precision (fp16 or fp32), whether it runs at video rates, and the math. Color-science choices (which matrices, which illuminant interpolation, gamut handling) are specified in [color.md](color.md); this section covers how they are implemented.

## Output: the hand-off image

The develop graph ends at the finished, encoded R'G'B' (curve applied). An output stage follows, chosen per photo or recording:

| Output stage | Used by | Writes |
| --- | --- | --- |
| Y'CbCr conversion | Photos; video in encoder tier 1 and the copy tier | P010 or NV12, into an imported encoder buffer (encoder tier 1) or a host-visible pool buffer (copy tier) |
| R'G'B' encoder buffer | Video only, encoder tiers 2 and 3 | `RGBA_1010102` or `RGBA_8888` into an encoder buffer; the encoder converts to Y'CbCr |
| R'G'B' 16-bit (later) | Software encoders; the desktop harness's PNG | Up to 16 bits per channel |

The encoder input tiers and their ranking are in [encoding.md](encoding.md#encoder-input-tiers). The output stage may be a fragment pass (one full-screen triangle) on the same queue as the compute passes: encoder buffers often allow color-attachment writes but not storage writes.

For photos, and for video in encoder tier 1 and the copy tier, the engine owns the whole color pipeline, through Y'CbCr. Its last pass converts the finished R'G'B' to 4:2:0 Y'CbCr itself, so no driver or encoder decides the conversion:

- **Format:** P010 for 10-bit output, NV12 for 8-bit, written into an imported encoder buffer (encoder tier 1) or a host-visible pool buffer (copy tier).
- **Conversion:** explicit matrix (BT.2020 non-constant-luminance or BT.709), range, and chroma downsampling filter and siting, all chosen by the engine (specified in [color.md](color.md)).
- **Color description:** primaries, transfer (the curve's encoding), matrix and range, sent with the image so the encoder can tag the file.

For photos, the native worker waits on the job's Vulkan fence before invoking the photo-finished callback. In the copy tier, Kotlin receives the buffer as a direct `ByteBuffer` (no copy into the Java heap), hands it to the encoder ([encoding.md](encoding.md)), and returns it to the pool when the encoder has taken it. For video, the frame loop feeds the encoder input itself ([encoding.md](encoding.md#video-encoder-audio-and-muxing)).

The later 16-bit R'G'B' output stage is for formats that take RGB or high bit depths directly (PNG, JPEG XL, JPEG, 12-bit AVIF). It feeds software encoders; see "Beyond 10 bits" in [encoding.md](encoding.md).

## Job queue and backpressure

This queue is for photos. A recording doesn't queue: its frames move through the fixed frame slots and are dropped when all are busy.

- One job per photo: RAW + descriptor + request → develop and Y'CbCr conversion (engine) → hand-off image → encode, mux and save (Kotlin) → done.
- Jobs develop in order on one GPU queue. Developing the next job overlaps encoding the previous one.
- The queue has a **byte budget**, not a count, because a 50 MP RAW is about 4× a 12 MP one. The budget covers queued RAW buffers, the engine's working memory, and hand-off images still being encoded.
- Kotlin sets the budget at session start: the smaller of the user's choice (later, in Settings) and a default fraction of total RAM, tuned on device. New photos are refused past the budget instead of growing.
- On `onTrimMemory` (`RUNNING_LOW` or worse), the budget shrinks to the jobs already queued.
- A small queue-state flow (jobs queued, bytes used, full or not) reports the queue, updated when jobs enter or leave, not per frame.
- Later option: spill queued RAWs to app-private storage when memory is full, to allow longer bursts.

## Vulkan device loss

- `VK_ERROR_DEVICE_LOST` ends the device. The engine destroys it and creates a new one, keeping the queued RAW buffers (they are host memory).
- The photo job that was running is retried once. If it fails again, it fails. A recording stops with an error and its file is finalized with the frames already encoded.
- Every device loss and every failed job is reported through `ErrorReporter` under new issue codes (`RAW_PROCESSING` for failed photos and recordings; `GPU_DEVICE_LOST` for device loss).
- A failed job writes nothing beyond what was requested. If DNG save was on, the DNG is written independently of developing.

## Build and native conventions

Toolchain, compiler flags, CMake, Vulkan setup, Slang rules and the JNI boundary are in [native-code.md](native-code.md).

## Desktop harness

A separate program on your PC, built from the same `engine/core` and `engine/shaders` code the phone runs. It is **not** part of the app or the APK. The phone and the PC share the source code and the DNG files you copy between them, nothing else.

### Workflow

1. Take a RAW photo: in TenBitRec with DNG save on, or with any other app that saves Bayer DNGs.
2. Copy the DNG to the PC (USB, `adb pull`, or a synced folder).
3. Open it in the harness and press Process. The harness develops it on the PC GPU with the same graph, curves and output settings the phone would use, and saves the result.

The harness is a small desktop window (Dear ImGui on the engine's own Vulkan device): open file, choose curve and output settings, Process. You view the result in an external viewer. A command-line mode processes a whole folder.

### Input and output

- **Input:** a DNG library reads the DNG (LibRaw, or Adobe's DNG SDK) and the harness builds the [frame contract](frame-contract.md) from its tags. Bayer DNGs only, compressed or not. Linear (already demosaiced) DNGs such as Expert RAW's are out of scope.
- **Output:** a 16-bit PNG of the finished R'G'B' image, after all color rendering and before the Y'CbCr step, so there is no compression or chroma loss. It's the simplest file that opens anywhere: written with lodepng (two source files, zlib license). For HLG and PQ output the PNG carries a `cICP` chunk (a few bytes) that marks it as HDR, so HDR-aware viewers such as Chrome and Edge show it as HDR; other viewers show it as plain SDR. The harness doesn't encode: the PC's encoders aren't the phone's, and encoding isn't what the harness checks.
- Bit depth comes from the output setting, not the RAW format. RAW10/RAW12 describe how the sensor stores each photosite before demosaic; a 12-bit RAW can make a 10-bit or an 8-bit photo.

### Limits

- The harness doesn't prove phone performance, memory limits, or Adreno/Xclipse driver behavior (precision, subgroup size, driver bugs). The phones remain the authority for those.
- Per `AGENTS.md`, there are no automated tests. The harness can compare its output against a saved reference image and print the difference, but only when run by hand.
