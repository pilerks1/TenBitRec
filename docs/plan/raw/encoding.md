# RAW Mode: Encoding and Output

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

Everything after the engine's hand-off image (a finished Y'CbCr image; for video, possibly an R'G'B' encoder buffer), for photos and video: how it reaches the encoder, encoding, container, EXIF, DNG, audio, muxing and storage. Apart from the EXIF block, none of this is TenBitRec code. Kotlin drives platform components in `camera/encoding/`, writing to file descriptors from `data/storage/` (`createOutput`, then `complete` or `abort`). The hand-off image itself is described in [engine.md](engine.md).

## HEIC: hardware encoder and `MediaMuxer`

`StillHeifEncoder` uses two platform APIs directly:

- **`MediaCodec`** with the device's hardware HEIC image encoder (`image/vnd.android.heic`), in buffer input mode. The HEIC encoder splits the image into the HEIF tile grid itself.
- **`MediaMuxer`** in HEIF mode writes the container: the grid, rotation (`setOrientationHint`, written as HEIF `irot`), the color tags (`colr` nclx, from the encoder format's `KEY_COLOR_STANDARD`, `KEY_COLOR_TRANSFER` and `KEY_COLOR_RANGE`), and the EXIF item (see EXIF block for how it gets there).

How the image reaches the encoder in the copy tier (tier 4 under Encoder input tiers; the first version uses only this tier):

- Across JNI, only a pointer moves: the engine wraps its output buffer as a direct `ByteBuffer` (address and size). No pixels cross JNI.
- The encoder only accepts data in input buffers it allocates itself, so the image is copied once, whole, from the engine's buffer into the encoder's: about 36 MB for 10-bit and 18 MB for 8-bit at 12 MP. The copy is native memory to native memory (on the order of 10 ms), with nothing in the Java heap.
- **The copy is plane by plane and row by row, never one flat copy.** Hardware encoders pad their input buffers: rows are aligned to a stride (often 64 or 128 bytes) and planes to a slice height (often 16–64 rows), so a 4000 × 3000 image can sit in a 4096 × 3072 buffer. The engine's buffer is tightly packed. A single flat `put` would skew the rows and misplace the chroma plane. `StillHeifEncoder` reads the layout from `getInputImage` (each plane's row stride and pixel stride), falling back to `KEY_STRIDE` and `KEY_SLICE_HEIGHT` from the input format, and copies each row with a `put` between direct-buffer slices: about 4,500 native row copies at 12 MP, the same total bytes and roughly the same time as one copy.
- **Queuing the filled buffer.** `queueInputBuffer` takes a byte size, which must cover the padded layout (computed from the stride and slice height), not the tight `width × height × 3/2` size, or the end of the chroma plane is cut off. The buffer's capacity is read from `getInputBuffer` *before* `getInputImage` is called: calling either one invalidates whatever the other returned for that index.
- The copy tier keeps the color conversion in the engine and works the same on every device, so it is the fallback on every device. Where the device passes the probe, encoder tier 1 removes the copy (see Encoder input tiers).

8-bit and 10-bit:

- The encoder is told the input layout by its color format. 8-bit uses `COLOR_FormatYUV420Flexible`, available on every supported API level; the codec reports whether its planes are semi-planar (NV12-like) or not, and the row copy follows that layout.
- 10-bit P010 uses `COLOR_FormatYUVP010`, the public constant for 10-bit buffer input, which exists only from API 33 (Android 13). Below API 33 there is no public way to hand an encoder 10-bit buffers, so 10-bit options need API 33+ (the S24 on Android 17 is far past that) and an encoder reporting a 10-bit HEIC profile.
- Offered bit depths come from what the encoder reports through `MediaCodecList`. Unsupported options are grayed, like the video codec options.

Why a HEIC encoder is required: a HEIC encoder takes the whole image and does the tiling itself. Jetpack `HeifWriter`, a thin layer over these same two APIs, can also make HEICs on phones that only have a plain HEVC video encoder, by cutting the image into tiles and encoding each as a frame. It isn't used because its buffer input (`addYuvBuffer`) takes a Java `byte[]` in 8-bit YUV only, which would force a heap copy and rule out 10-bit. Supporting HEVC-only phones later means either `HeifWriter` on those phones (8-bit only) or doing the same tiling ourselves.

Rotation: the EXIF block inside the HEIC always has `Orientation = 1`, because some viewers apply both `irot` and EXIF and would rotate twice. The real orientation goes only in the DNG (`DngCreator.setOrientation`).

Quality comes from the photo output part of `RawSettings`.

## Encoder input tiers

How the developed image reaches the encoder, ranked by efficiency. The compatibility probe tests each tier per encoder: HEIC for photos; HEVC Main10, APV and AV1 for video, where reported ([compatibility-tab.md](compatibility-tab.md#16-input-and-encoder-input-tiers)). The app uses the most efficient tier that passed for that encoder, and the copy tier always works. Using a lower tier because a higher one failed its probe is an internal choice shown in the compatibility report, not a user setting.

The copy costs about 10 ms and one extra full-size buffer per 12 MP photo, small next to developing and encoding. It matters at 50 MP (a ~150 MB second buffer) and for video (1.5 GB/s of copying at 4K60 P010).

| Rank | Tier | How | Y'CbCr conversion | Copies | Gate |
| --- | --- | --- | --- | --- | --- |
| 1 | YUV hardware buffer | The engine writes P010 or NV12 straight into a two-plane hardware buffer the encoder takes: one dequeued from an `ImageWriter` on the encoder's input surface (`ImageWriter.Builder`, API 33+, with a YUV hardware buffer format), or one from the engine's own ring queued with the block model (`CONFIGURE_FLAG_USE_BLOCK_MODEL`, `QueueRequest.setHardwareBuffer`). | Engine | None | Probe: Vulkan imports the buffer and writes each plane (per-plane views with storage or color-attachment usage); the encoder accepts the buffer, including any vendor-compressed layout (such as UBWC) it expects; the round trip matches. Few drivers allow it. |
| 2 | RGB via `ImageWriter` | An `ImageWriter` on the encoder's input surface with `RGBA_1010102` (10-bit) or `RGBA_8888` (8-bit), GPU color-output usage and the output dataspace. The engine's final stage is a fragment pass into the imported buffer. | Encoder (vendor) | None of the app's. The vendor's conversion may run as its own GPU or 2D-engine pass, which costs bandwidth and heat. | Probe: the buffer imports as a color attachment; the round trip shows the bit depth kept and the declared matrix, range and transfer honored. |
| 3 | RGB via block model | The same image as tier 2, in the engine's own ring of RGBA hardware buffers queued with `setHardwareBuffer`. | Encoder (vendor) | As tier 2 | Probe: the codec accepts graphic buffers in block mode; the round trip as tier 2. Used only where tier 2 fails. |
| 4 (fallback) | Copy | `ByteBuffer` input with the row-by-row copy described above. | Engine | One CPU copy | Static: the encoder reports `COLOR_FormatYUVP010` (API 33+) or `COLOR_FormatYUV420Flexible`. |

Rules:

- **Photos use tiers 1 and 4 only.** A photo's Y'CbCr conversion belongs to the engine ([color.md](color.md)), so the vendor-converting tiers 2 and 3 are for video only, where the vendor's conversion is accepted in exchange for no copy.
- **Order of work.** Photos start with tier 4 only. Video starts with tier 2 or tier 4 ([design.md](design.md#milestones)). Tier 1, and tier 3 where tier 2 fails, come with the later zero-copy work.
- **Who drives it.** `ImageWriter` and the block model are Java APIs with no NDK equivalent, so Kotlin drives the encoder input for every tier, and the native code writes into the buffers it is lent (see Video: encoder, audio and muxing).
- **Timestamps.** Each frame's time is set with `Image.setTimestamp` (`ImageWriter`) or `QueueRequest.setPresentationTimeUs` (block model). Nothing goes through a Vulkan swapchain.
- **Fences.** Before the engine writes a dequeued `ImageWriter` image, it waits on `Image.getFence()`. Before the buffer is queued, the job's Vulkan fence is waited on. No public API passes either fence across, so both are CPU waits. With several frames in flight they add latency, not lost throughput.
- **Imports.** An encoder surface cycles through a fixed set of buffers. Each is imported into Vulkan once and found again by `AHardwareBuffer_getId` (API 31+), never re-imported per frame.
- **Round trip.** The probe encodes a known test pattern, decodes it, and compares the decoded values, not only the `colr`/VUI tags. The tags show what the encoder declared; the values show what it did (bit depth, matrix, range, transfer). A tier whose round trip fails isn't used.

## Video: encoder, audio and muxing

`RawVideoEncoder` drives the video encoder and the muxer; `RawAudioRecorder` drives `AudioRecord` and an audio encoder. Both write through `MediaStorageManager`'s `createOutput`/`complete`/`abort` flow, as photos do.

| Encoder | Use |
| --- | --- |
| HEVC Main10, hardware | Default |
| APV 422-10, hardware | Where reported (for example Snapdragon 8 Elite Gen 5 phones on Android 16+), through the same encoder input tiers |
| AV1 10-bit, hardware | Where reported |
| APV, software (OpenAPV, BSD-3) | Later, only where no hardware APV exists. The engine writes 4:2:2 into memory the encoder reads directly (no copy), but CPU load and heat are high: expect 4K30, or a lower resolution at 60 fps |

Excluded: ProRes (no openly licensed encoder) and any software AVC, HEVC or VVC encoder (see Licensing).

- **Setup (once per recording, Kotlin):** configure the encoder, get its input surface and wrap it in an `ImageWriter` with the buffer format, dataspace and usage (or set up the block-model ring, or `ByteBuffer` input for the copy tier); create the `MediaMuxer` and `RawAudioRecorder`; open the output through `MediaStorageManager`.
- **Per frame:**
  1. `RawVideoEncoder` keeps 2–3 encoder buffers dequeued ahead (`dequeueInputImage`, or the next block-model or `ByteBuffer` input buffer), so the frame loop never waits on Kotlin.
  2. **JNI in:** it lends each one to the native frame loop: the `HardwareBuffer` reference (or, in the copy tier, the direct `ByteBuffer`), never pixels. Native code converts it with `AHardwareBuffer_fromHardwareBuffer`; a buffer it hasn't seen is imported into Vulkan once and cached by `AHardwareBuffer_getId`.
  3. **JNI in:** the frame's packed capture result, a few hundred bytes; the lens shading map only when it changes.
  4. The frame loop develops into the lent buffer (in the copy tier, native code row-copies from the pool buffer) and waits on the Vulkan fence.
  5. **JNI out:** a `frameReady(slot, timestampNs)` callback, which only posts the event.
  6. Kotlin sets the timestamp (`Image.setTimestamp` or `setPresentationTimeUs`) and queues the buffer.
  7. Encoded output goes from the encoder's output callback to `MediaMuxer.writeSampleData` in Kotlin; audio is Kotlin end to end.

  That is three small JNI crossings per frame (about a microsecond each) and one thread hop (about 0.1–1 ms), hidden by the buffers dequeued ahead and the 3–4 frames in flight. No pixels reach the Java heap. The encoder input runs on its own Kotlin thread, not a shared dispatcher, to keep that hop short.
- **Why Kotlin, not C++.** The NDK has `AMediaCodec` (with async callbacks and `AMediaCodec_createInputSurface`), `AMediaMuxer` and AAudio, but no `ImageWriter` and no block model. Natively, an encoder input surface can only be filled through a Vulkan swapchain, EGL or `ANativeWindow_lock` (see Considered and rejected), so an all-C++ encoder path would have only the copy tier. C++ would remove the thread hop and ART's sub-millisecond GC pauses, but give up zero-copy input and duplicate the storage and error paths that photos and CameraX recording already use in Kotlin.
- **Timestamps.** Each frame keeps its sensor timestamp into the encoder. A/V sync needs `SENSOR_INFO_TIMESTAMP_SOURCE` `REALTIME`, or a measured mapping to the audio clock.
- **Orientation.** The muxer's orientation hint is the orientation when recording started.
- **Stopping.** On stop, error, storage full, thermal limit or leaving the foreground, the frames in flight finish, the encoders are drained, and the file is finalized with what was recorded.
- **Storage.** High-bitrate HEVC and APV fill storage fast. The existing bitrate validation and free-space telemetry apply.

### Considered and rejected

- **A Vulkan swapchain on the encoder's input surface.** The swapchain picks the formats, swapchain images often can't be written by compute shaders, and per-frame timestamps (`VK_GOOGLE_display_timing`) are documented for display surfaces only.
- **An EGL window surface, for `eglPresentationTimeANDROID`.** Needs a GPU copy of every frame into the EGL surface.
- **Host pointer import of the encoder's own `ByteBuffer` input.** Codec2 may hand out a different block on each dequeue, the kernel may refuse the import, coherence between GPU writes through a host mapping and the encoder's reads is unspecified, and the framework may copy behind it anyway.

## Beyond 10 bits (later)

- **Hardware encoders stop at 10 bits.** The public `MediaCodec` buffer formats are 8-bit and 10-bit (P010, and 10-bit 4:2:2 P210 on recent Android versions), and phone HEVC hardware encodes Main and Main 10 profiles only. There is no public 12-bit encoder input.
- **Higher depth means a software encoder,** and under the licensing rules below a royalty-free one:
  - **JPEG XL** (libjxl, BSD-3): up to 16-bit integer or float, lossy or lossless, with HLG/PQ tagging. The strongest fit for high-depth stills; viewer support is still limited.
  - **AVIF** (libaom, BSD-2): 12-bit in AV1's Professional profile. SVT-AV1 is 8/10-bit only. Viewer support for 12-bit AVIF is limited.
  - **16-bit PNG** (libpng): lossless and widely viewable, but large files.
- **How:** these libraries take R'G'B' (or full-resolution 4:4:4) at high bit depth, so they use the engine's later R'G'B' output mode ([engine.md](engine.md)) at 16 bits per channel instead of the 4:2:0 hand-off. Both the pixels and the library are native, so the software encoder runs in native code: a separate encoder module beside the engine (not inside `engine/core`), called once per photo, with Kotlin still supplying the file descriptor and the EXIF block. It encodes on the CPU, where the ARMv9 runtime-detection note in [engine.md](engine.md) applies.

## DNG: platform `DngCreator`

- Optional, per the DNG save setting. `DngCreator` is built from the bound camera's (the main lens's) `CameraCharacteristics` and the capture's `TotalCaptureResult`, and writes the RAW from the engine's pool buffer (`writeByteBuffer`).
- It writes the DNG's own EXIF and orientation.

## EXIF block (`StillExifBuilder`)

EXIF for the HEIC holds exposure, ISO, aperture, focal length, make and model, date and time, `Orientation = 1`, and later GPS. Android has no public API that builds one (`ExifInterface` can't write HEIF).

**How the block reaches the file (an approved exception to the platform-API rule in `AGENTS.md`):** `MediaMuxer` has no public EXIF method. In HEIF mode it accepts an EXIF item as a sample written with `writeSampleData` and the buffer flag value `16` (`MediaCodec.BUFFER_FLAG_MUXER_DATA`, a hidden constant), with the block preceded by the `Exif\0\0` header. This is exactly how Jetpack `HeifWriter` adds EXIF, through the same platform muxer, so it is a de facto contract rather than a public one. Passing the integer value is not a hidden-API call, so Android's hidden-API restrictions don't block it. It is a device check on Android 17. If a future Android drops it, EXIF falls back to being written into the file after muxing; that fallback is not built unless needed. Keep this call: it is deliberate, documented here, and the only use of a hidden constant in the app.

TenBitRec builds the block itself, in Kotlin (`StillExifBuilder` in `camera/encoding/`), to the EXIF specification (CIPA DC-008): a TIFF header, IFD0 with a pointer to the Exif IFD (and later the GPS IFD), correct field types (RATIONAL, SRATIONAL, ASCII with terminator, and so on), and word-aligned offsets. It produces plain TIFF bytes starting at the byte-order mark (`II`/`MM`); each consumer adds whatever prefix its container expects (for example the `Exif\0\0` header or a TIFF-header offset), so the same block serves HEIF now and AVIF, JPEG XL or PNG `eXIf` later. It is validated by hand with `exiftool -validate -warning -a` on the PC, for both the block and the finished HEIC.

Why Kotlin: every input (capture result, camera characteristics, clock, orientation, location) and the consumer (the muxer) are in Kotlin, so nothing crosses JNI. A later C++ encoder receives the finished block as one opaque byte buffer, never individual fields.

## Device checks

On both S24 variants:

1. The HEIC encoder accepts NV12 and P010 buffer input (and, where the probe chose it, tier 1 buffers), and 10-bit HLG and PQ produce a 10-bit HEIC with the right `colr` tags (primaries, transfer, matrix, range).
2. The muxer writes the EXIF item from a `writeSampleData` call with flag `16`, and the `Exif\0\0` prefix it expects is confirmed with `exiftool -validate`.
3. The encoder's input layout: row stride, pixel stride and slice height for NV12 and P010, from `getInputImage` and the input format, and the minimum size and width/height alignment it reports.
4. Orientation displays correctly in Samsung Gallery, Google Photos, and on a PC.
5. Which frame-contract fields `DngCreator` writes into the DNG (see [engine.md](engine.md)).
6. Video: the encoder tier the probe chose produces the declared bit depth, matrix, range and transfer, by the round trip and by eye on an HDR display.
7. Video: A/V sync over a 10-minute recording, and power and temperature of encoder tier 2 against tier 1 and the copy tier where more than one passes (the vendor's RGB conversion isn't free).

Checks 1, 3 and 6, and the presence of the EXIF item in check 2, are also measured by the compatibility report's probes ([compatibility-tab.md](compatibility-tab.md)).

## Licensing

TenBitRec is licensed under the Mozilla Public License 2.0. Any component the app uses must allow use in an MPL-2.0 app:

- **Patent-encumbered codecs are hardware-only.** No software AVC, HEVC or VVC encoder ever ships in the APK: a permissive code license doesn't cover the codec's patents. These codecs are used only through the phone's encoders (`MediaCodec`), which the manufacturer licenses.
- **In the APK:** platform APIs (`MediaCodec`, `MediaMuxer`, `DngCreator`, `ImageReader`). Later third-party code must be permissive (Apache, MIT, BSD, zlib) and royalty-free. Candidates: SVT-AV1 and libaom (AV1/AVIF), libjxl (JPEG XL), libjpeg-turbo (JPEG), libpng, OpenAPV (APV). LGPL only as a separate, replaceable shared library with its notice. No GPL code.
- **Desktop harness only (not distributed with the app):** a DNG reader (for example LibRaw, LGPL-2.1/CDDL), lodepng (zlib), Dear ImGui (MIT).
- Third-party notices are shipped with the app for everything in the APK.

This is an engineering rule of thumb, not legal advice.
