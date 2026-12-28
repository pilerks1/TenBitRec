# RAW Mode: Engine

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

The C++/Vulkan engine that develops RAW frames for photos and video, and the native frame loop that feeds it: its input contract, input tiers, structure, output, and the desktop harness. The passes it runs are in [passes.md](passes.md). The overall design is in [design.md](design.md); color science is in [color.md](color.md).

## Native layout (`engine/`, a top-level CMake project)

The engine is its own CMake project at the repository root, so the Android build and the desktop build use the same source tree. Gradle points `externalNativeBuild` at `engine/CMakeLists.txt`.

```
engine/
  CMakeLists.txt
  core/        portable C++: Vulkan device, memory, pass graph and backends, tiling, frame
               slots, job queue, frame contract, curves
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

The engine's one input contract, used the same way on the phone and on the desktop: `SensorProfile` (per camera and sensor mode), `CaptureSet` (the frames that make one result), `FrameDescriptor` (per frame, including crop geometry and resampling), `DevelopRequest` (per photo or recording), how they cross JNI, and which fields survive a DNG. See [frame-contract.md](frame-contract.md).

## Capture input

The RAW readers are native: one `AImageReader` in `engine/android/` per RAW stream, whose surface Kotlin adds to the session. The first version has one, at the format and size from `RawSettings`. Images never pass through Kotlin. (Logical-camera RAW later needs the Java `MultiResolutionImageReader`; see [camera-session.md](camera-session.md#later-other-lenses).)

The frame loop serves photos and video:

- It pairs each image with its packed capture result by sensor timestamp. Failures (`onCaptureFailed`, `onCaptureBufferLost`, forwarded from Kotlin) drop the other half and are reported. Some HALs drop a RAW buffer without either callback, so pending entries are also swept: dropped and reported once three newer frames have completed on both sides (so a small reordering between images and results is harmless), after a timeout, or when the session closes. Nothing waits forever. The number of pending entries is capped (see Reader size); at the cap, a recording's oldest entry is dropped. A photo's entry never is, because its place was reserved.
- When a session ends, Kotlin tells the loop which one. The loop fails every photo of that session still missing a half, including those for which nothing ever arrived.
- It groups paired frames by capture set ([frame-contract.md](frame-contract.md#captureset-per-photo-or-recording)). A photo's set becomes one job when its last frame arrives (see Job queue). In the first version a photo's set is one frame.
- A recording is one open-ended capture set. Its frames are numbered in order as they are paired, and each is developed on its own as soon as a frame slot is free, without waiting for the set to end. It runs at depth 3–4 through the frame slots (see Structure) and drops the newest frame when all are in use, so the camera never stalls; dropped frames are counted and reported.
- A photo's frames are never dropped for lack of space: memory and pairing places (see Reader size) for the whole set are reserved before the capture is submitted, and the capture is refused if there aren't enough of both.
- It hands each paired frame to the input tier below, then to the engine.

### Input tiers

The engine reads RAW through one of three tiers, ranked by efficiency. The compatibility probe records which tiers work on the device ([compatibility-encoders.md](compatibility-encoders.md#16-input-and-encoder-input-tiers)); the engine uses the most efficient tier that passed, and the copy tier always works. Using a lower tier because a higher one failed its probe is an internal choice shown in the compatibility report, not a user setting. Every tier feeds the same first pass.

| Rank | Tier | How | CPU copy | Gate |
| --- | --- | --- | --- | --- |
| 1 | Hardware buffer import | The RAW image's `AHardwareBuffer` (`Image.getHardwareBuffer`, `AImage_getHardwareBuffer`) imported with `VK_ANDROID_external_memory_android_hardware_buffer`. The reader is created with GPU read usage. | None | Probe: the import gives a VkFormat or `BLOB` buffer the shader can read as raw values. Expected to fail on most devices: Android maps no VkFormat to RAW buffers, so they usually import only as an opaque external format, which a shader can sample but not read raw. |
| 2 | Host pointer import | The plane's mapped address (its direct `ByteBuffer`) imported as a `VkBuffer` with `VK_EXT_external_memory_host`; the GPU reads the camera buffer in place. | None | Static: the extension is present. Probe: the plane address meets `minImportedHostPointerAlignment` and a live import succeeds (some kernels refuse to import mapped camera memory), and the GPU reads the same values the CPU sees. |
| 3 (fallback) | Copy | One CPU copy of the plane into an engine pool buffer, stripping row padding. | One, ~3–6 ms for a 12 MP `RAW_SENSOR` frame | None: always works. |

The first version implements tier 3 only. Tiers 1 and 2 arrive with the later zero-copy work ([design.md](design.md#milestones)).

### Reader size

A reader at its `maxImages` limit can't hand out another image, not even to close it, so the loop must never reach that limit. `maxImages` is the sum of:

- pairing places, for images waiting for their capture result: 4, held by a photo's frames from the press until each is paired or has failed;
- images the engine or the DNG writer holds: one during the copy in the copy tier, one per frame slot plus any DNG writes in the import tiers;
- one kept free, to acquire and close a frame that is being dropped.

At the cap for held images, a recording drops the newest frame. A new photo is refused when that cap is reached or not enough pairing places are free.

### Import tiers (1 and 2)

- The camera image stays open until the GPU work that reads it has signalled, and, when DNG save is on, until `StillDngWriter` has written it (the engine lends the held plane as a direct `ByteBuffer`). Then the frame loop closes it.
- `DngCreator` writes 16-bit RAW only. With a packed format, or a plane with row padding, the DNG can't come from the held image: the engine writes a packed 16-bit copy into a pool buffer for the DNG writer, so that photo's input is zero-copy for developing but not for the DNG.
- Held images count toward the reader's limit (see Reader size). For photos the queue state reports full at that limit.
- Each camera buffer is imported once and found again by `AHardwareBuffer_getId` (tier 1, which therefore needs API 31+) or by its mapped address (tier 2), never re-imported per frame.

### Copy tier (3)

- For each paired frame, the frame loop copies the plane into a buffer from the engine's pool and closes the image at once. The camera's buffer is held only for the copy, so the buffer queue never stalls on processing.
- The copy strips the camera's row padding, so the pool buffer is tightly packed (`width × 2` bytes per row for `RAW_SENSOR`, `width × 5 / 4` for `RAW10`, `width × 3 / 2` for `RAW12`, `width × 7 / 4` for `RAW14`). For `RAW_SENSOR`, Vulkan and `DngCreator.writeByteBuffer` (which expects packed 16-bit rows) read the same buffer; for the packed formats the DNG needs the 16-bit copy described above.
- The pool buffers are host-visible Vulkan buffers. On a phone's unified memory, the GPU reads them directly, so this one copy is the only copy.
- **CPU-cached memory for buffers the CPU reads.** Host-visible memory without `HOST_CACHED` is write-combined on mobile GPUs: CPU writes into it are fast, but CPU reads are many times slower than ordinary RAM, which would turn the encoder copy and the DNG write from milliseconds into 100 ms or more. The CPU reads both the RAW pool buffers (the DNG writer) and the Y'CbCr hand-off buffers (the encoder row copies), so both are allocated `HOST_VISIBLE | HOST_CACHED` (with VMA's random-host-access flag), preferring a type that is also `HOST_COHERENT`. Where the chosen type isn't coherent, the engine flushes the RAW buffer after the copy-in, before the GPU reads it, and invalidates the hand-off buffer after the fence, before Kotlin reads it (`vmaFlushAllocation` / `vmaInvalidateAllocation`, no-ops on coherent memory). The memory type chosen is listed in the compatibility report.
- When DNG save is on, `StillDngWriter` reads the pool buffer through a direct `ByteBuffer` on an IO thread. The photo's RAW buffer is freed only after both developing and the DNG write are done.
- In a recording, pool buffers cycle with the frame slots.

## Structure

- **Passes and kernels** are defined in [passes.md](passes.md). Photos run a graph of passes; each declares its inputs, output, scale and **halo** (how many neighboring pixels it reads), so the scheduler can cut the image into tiles with enough overlap. Video runs the same passes grouped into as few dispatches as practical — **at least two in the first version** (benchmarking 2- vs. 3-dispatch layouts), without tiling.
- Global operations (histograms, statistics, pyramid-based tone mapping) run on a downscaled copy first (photos; for video, from the previous frame's statistics); full-resolution tiles then read those results.
- Spatial parameters are in units relative to image size, not pixels, so a downscaled run matches the full-size run.
- Work is submitted in small batches (a few tiles per command buffer), so no single submission runs long enough to trip the driver's GPU timeout and cause a device loss. The timeout is driver-specific; batch sizes are measured on both GPUs.
- Photo intermediates are tiles by default. A pass that can't work in tiles may ask for a full-size intermediate, which counts against the job's byte budget. The first version has one: the 16-bit mosaic between its two dispatches (about 25 MB at 12 MP), so every tile of the first dispatch finishes before the second starts and no tile recomputes a halo ([color-math.md](color-math.md#2-day-1-architecture-ab-two-dispatch-with-direct-24-sample-mhc)). The other full-size buffers are the RAW inputs, one per frame in the set, and the Y'CbCr output (about 37 MB for 10-bit P010 at 12 MP, 19 MB for 8-bit NV12). Writing straight into a buffer the encoder takes removes the Y'CbCr output where the device allows it (encoder tier 1 in [encoding.md](encoding.md#encoder-input-tiers)). Revisit for 50 MP.
- **Frame slots.** Work moves through a small ring of frame slots (command buffers, descriptor sets, input and output bindings), synchronized with timeline semaphores. Photos run one slot. Recordings run 3–4, so the camera, the GPU and the encoder work on different frames at once, on the same scheduler.
- A persistent `VkPipelineCache` on disk keeps device re-creation fast.
- Vulkan baseline: 1.1 plus 16-bit storage, float16 arithmetic and timeline semaphores. The exact feature list is pinned in `engine/core`; a device without it doesn't get RAW mode.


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
- **Conversion:** explicit matrix (BT.2020 non-constant-luminance or BT.709), range, and chroma downsampling filter and siting, all chosen by the engine (specified in [color-output.md](color-output.md)).
- **Color description:** primaries, transfer (the curve's encoding), matrix and range, sent with the image so the encoder can tag the file.

Where the CPU reads the output (the copy tier and the desktop harness), the job's last command is a buffer barrier from the output stage's write to `HOST_READ`; the fence alone doesn't make GPU writes visible to the CPU. For photos, the native worker waits on the job's Vulkan fence before invoking the photo-finished callback. In the copy tier, Kotlin receives the buffer as a direct `ByteBuffer` (no copy into the Java heap), hands it to the encoder ([photo-output.md](photo-output.md)), and returns it to the pool when the encoder has taken it. For video, the frame loop feeds the encoder input itself ([encoding.md](encoding.md#video-encoder-audio-and-muxing)).

The later 16-bit R'G'B' output stage is for formats that take RGB or high bit depths directly (PNG, JPEG XL, JPEG, 12-bit AVIF). It feeds software encoders; see "Beyond 10 bits" in [photo-output.md](photo-output.md#beyond-10-bits-later).

## Job queue and backpressure

This queue is for photos. A recording doesn't queue: its frames move through the fixed frame slots and are dropped when all are busy.

- One job per photo: its capture set (RAW frames and descriptors) + request → develop and Y'CbCr conversion (engine) → hand-off image → encode, mux and save (Kotlin) → done.
- Jobs develop in order on one GPU queue. Developing the next job overlaps encoding the previous one.
- The queue has a **byte budget**, not a count, because a 50 MP RAW is about 4× a 12 MP one and a set may hold several frames. The budget covers queued RAW buffers, RAW buffers held for a DNG write, the engine's working memory, and hand-off images still being encoded. The camera reader's buffers (`maxImages` × the frame size) and an estimate of the encoder's own input buffers are subtracted first, because they are allocated whether or not a photo is queued.
- Kotlin sets the budget at session start: the smaller of the user's choice (later, in Settings) and a default fraction of total RAM, tuned on device. New photos are refused past the budget instead of growing.
- Before each photo, Kotlin checks `ActivityManager.getMemoryInfo`. While it reports `lowMemory`, the budget is what's already queued, so new photos are refused until memory recovers or the queue drains.
- A small queue-state flow (jobs queued, bytes used, full or not) reports the queue, updated when jobs enter or leave, not per frame.
- Later option: spill queued RAWs to app-private storage when memory is full, to allow longer bursts.

## Vulkan device loss

- `VK_ERROR_DEVICE_LOST` ends the device and everything allocated from it, including the host-visible RAW and hand-off buffers. Their contents can't be trusted afterward.
- Every photo that still needs that memory fails and its output is aborted: queued, developing, being copied into the encoder, or being written as a DNG. A photo whose image is already in the encoder finishes. No spare CPU copies are kept for this rare case, because they would cost memory and time on every photo.
- Kotlin is told to stop using lent buffers and returns them as usual. The engine destroys the old device only once all of them are back, then creates a new one for the next photo.
- A recording stops with an error and its file is finalized with the frames already encoded.
- GPU work that doesn't finish within its time limit is treated as a device loss. Its memory is freed only once the driver reports the work finished or the device lost.
- Every device loss and every failed job is reported through `ErrorReporter` under new issue codes (`RAW_PROCESSING` for failed photos and recordings; `GPU_DEVICE_LOST` for device loss).
- A failed job writes nothing beyond what was requested. If DNG save was on, the DNG is still written when only developing failed; after a device loss it is not, because its RAW buffer is gone.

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
