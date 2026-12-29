# RAW Mode: Photo Output

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

How a developed photo becomes a file: the HEIC encoder and its container, the DNG, the EXIF block, and later formats beyond 10 bits. Storage, the encoder input tiers and licensing are shared with video and are in [encoding.md](encoding.md); the image's color, range and chroma are in [color-output.md](color-output.md).

## HEIC: hardware encoder and `MediaMuxer`

`StillHeifEncoder` uses two platform APIs directly:

- **`MediaCodec`** with the device's hardware HEIC image encoder (`image/vnd.android.heic`), in buffer input mode. The HEIC encoder splits the image into the HEIF tile grid itself.
- **`MediaMuxer`** in HEIF mode writes the container: the grid, rotation (`setOrientationHint`, written as HEIF `irot`), the requested color tags (from `KEY_COLOR_STANDARD`, `KEY_COLOR_TRANSFER` and `KEY_COLOR_RANGE`), and the EXIF item (see EXIF block for how it gets there). **Device check required:** AOSP `MPEG4Writer` gates HEIF `colr` (`nclx`) writing on platform flags and valid color aspects, so actual encoded container bytes must be verified by required output validation ([compatibility-encoders.md](compatibility-encoders.md#output-validation)). Where the box is missing or wrong, HDR and 10-bit HEIC are unavailable, with the reason.

How the image reaches the encoder in the copy tier (tier 4 in [encoding.md](encoding.md#encoder-input-tiers); the first version uses only this tier):

- Across JNI, only a pointer moves: the engine wraps its output buffer as a direct `ByteBuffer` (address and size). No pixels cross JNI.
- The encoder only accepts data in input buffers it allocates itself, so the image is copied once, whole, from the engine's buffer into the encoder's: about 37 MB for 10-bit and 19 MB for 8-bit at 12 MP. The copy is native memory to native memory (on the order of 10 ms), with nothing in the Java heap.
- **The copy is plane by plane and row by row, never one flat copy.** Hardware encoders pad their input buffers: rows are aligned to a stride (often 64 or 128 bytes) and planes to a slice height (often 16–64 rows), so a 4080 × 3060 image can sit in a 4096 × 3072 buffer. The engine's buffer is tightly packed. A single flat `put` would skew the rows and misplace the chroma plane. `StillHeifEncoder` reads the layout from `getInputImage` (each plane's row stride and pixel stride), falling back to `KEY_STRIDE` and `KEY_SLICE_HEIGHT` from the input format, and copies each row with a `put` between direct-buffer slices: about 4,500 native row copies at 12 MP, the same total bytes and roughly the same time as one copy.
- **Queuing the filled buffer.** `queueInputBuffer` takes a byte size, which must cover the padded layout (computed from the stride and slice height), not the tight `width × height × 3/2` size, or the end of the chroma plane is cut off. The buffer's capacity is read from `getInputBuffer` *before* `getInputImage` is called: calling either one invalidates whatever the other returned for that index.
- The copy tier keeps the color conversion in the engine and works the same on every device, so it is the fallback on every device. Where the encoder passes the round trip, encoder tier 1 removes the copy (see [encoding.md](encoding.md#encoder-input-tiers)).

8-bit and 10-bit:

- The encoder is told the input layout by its color format. 8-bit uses `COLOR_FormatYUV420Flexible`, available on every supported API level; the plane layout from `getInputImage` says whether chroma is planar or interleaved, and in which order (NV12 is U first, NV21 is V first), and the row copy follows it.
- 10-bit P010 uses `COLOR_FormatYUVP010`, the public constant for 10-bit buffer input, which exists only from API 33 (Android 13). Below API 33 there is no public way to hand an encoder 10-bit buffers, so 10-bit options need API 33+ (the S24 on Android 17 is far past that) and an encoder reporting a 10-bit HEIC profile.
- Offered bit depths come from what the encoder reports through `MediaCodecList`. Unsupported options are grayed, like the video codec options. Some encoders accept P010 yet output 8-bit, so a 10-bit option is enabled only once required output validation has read 10 bits from the encoded SPS ([compatibility-encoders.md](compatibility-encoders.md#output-validation)).

Why a HEIC encoder is required: a HEIC encoder takes the whole image and does the tiling itself. Jetpack `HeifWriter`, a thin layer over these same two APIs, can also make HEICs on phones that only have a plain HEVC video encoder, by cutting the image into tiles and encoding each as a frame. It isn't used because its buffer input (`addYuvBuffer`) takes a Java `byte[]` in 8-bit YUV only, which would force a heap copy and rule out 10-bit. Supporting HEVC-only phones later means either `HeifWriter` on those phones (8-bit only) or doing the same tiling ourselves.

Rotation: the EXIF block inside the HEIC always has `Orientation = 1`, because some viewers apply both `irot` and EXIF and would rotate twice. The real orientation goes only in the DNG (`DngCreator.setOrientation`).

Quality comes from the photo output part of `RawSettings`.

## DNG: platform `DngCreator`

- Optional, per the DNG save setting. `DngCreator` is built from camera 0's `CameraCharacteristics` and the capture's `TotalCaptureResult`, and writes the RAW from the engine's pool buffer (`writeByteBuffer`). A photo made from several frames saves one DNG per frame.
- It writes the DNG's own EXIF and orientation.
- `DngCreator` has no setters for `BaselineExposure` and `NoiseProfile`, so `StillDngWriter` sets both tags in the finished file from the calibration ([calibration.md](calibration.md#where-the-results-are-used)) before publishing it. With no calibration, the tags stay as `DngCreator` wrote them.

## EXIF block (`StillExifBuilder`)

EXIF for the HEIC holds exposure, ISO, aperture, focal length, make and model, date and time, `Orientation = 1`, and later GPS. Android has no public API that builds one (`ExifInterface` can't write HEIF).

**How the block reaches the file (an approved exception to the platform-API rule in `AGENTS.md`):** `MediaMuxer` has no public EXIF method. In HEIF mode it accepts an EXIF item as a sample written with `writeSampleData` and the buffer flag value `16` (`MediaCodec.BUFFER_FLAG_MUXER_DATA`, a hidden constant), with the block preceded by the `Exif\0\0` header. This is exactly how Jetpack `HeifWriter` adds EXIF, through the same platform muxer, so it is a de facto contract rather than a public one. Passing the integer value is not a hidden-API call, so Android's hidden-API restrictions don't block it. It is a device check on Android 17. If a future Android drops it, EXIF falls back to being written into the file after muxing; that fallback is not built unless needed. Keep this call: it is deliberate, documented here, and the only use of a hidden constant in the app.

TenBitRec builds the block itself, in Kotlin (`StillExifBuilder` in `camera/encoding/`), to the EXIF specification (CIPA DC-008): a TIFF header, IFD0 with a pointer to the Exif IFD (and later the GPS IFD), correct field types (RATIONAL, SRATIONAL, ASCII with terminator, and so on), and word-aligned offsets. It produces plain TIFF bytes starting at the byte-order mark (`II`/`MM`); each consumer adds whatever prefix its container expects (for example the `Exif\0\0` header or a TIFF-header offset), so the same block serves HEIF now and AVIF, JPEG XL or PNG `eXIf` later. It is validated by hand with `exiftool -validate -warning -a` on the PC, for both the block and the finished HEIC.

Why Kotlin: every input (capture result, camera characteristics, clock, orientation, location) and the consumer (the muxer) are in Kotlin, so nothing crosses JNI. A later C++ encoder receives the finished block as one opaque byte buffer, never individual fields.

## Beyond 10 bits (later)

- **Hardware encoders stop at 10 bits.** The public `MediaCodec` buffer formats are 8-bit and 10-bit (P010, and 10-bit 4:2:2 P210 on recent Android versions), and phone HEVC hardware encodes Main and Main 10 profiles only. There is no public 12-bit encoder input.
- **Higher depth means a software encoder,** and under the licensing rules in [encoding.md](encoding.md#licensing) a royalty-free one:
  - **JPEG XL** (libjxl, BSD-3): up to 16-bit integer or float, lossy or lossless, with HLG/PQ tagging. The strongest fit for high-depth stills; viewer support is still limited.
  - **AVIF** (libaom, BSD-2): 12-bit in AV1's Professional profile. SVT-AV1 is 8/10-bit only. Viewer support for 12-bit AVIF is limited.
  - **16-bit PNG** (libpng): lossless and widely viewable, but large files.
- **How:** these libraries take R'G'B' (or full-resolution 4:4:4) at high bit depth, so they use the engine's later R'G'B' output mode ([engine.md](engine.md)) at 16 bits per channel instead of the 4:2:0 hand-off. Both the pixels and the library are native, so the software encoder runs in native code: a separate encoder module beside the engine (not inside `engine/core`), called once per photo, with Kotlin still supplying the file descriptor and the EXIF block. It encodes on the CPU, where the ARMv9 runtime-detection note in [engine.md](engine.md) applies.

## Device checks

On the S24:

1. The HEIC encoder accepts NV12 and P010 buffer input (and, where the round trip passed, tier 1 buffers), and 10-bit HLG and PQ produce a 10-bit HEIC with the right `colr` tags (primaries, transfer, matrix, range).
2. The muxer writes the EXIF item from a `writeSampleData` call with flag `16`, and the `Exif\0\0` prefix it expects is confirmed with `exiftool -validate`.
3. The encoder's input layout: row stride, pixel stride and slice height for NV12 and P010, from `getInputImage` and the input format, and the minimum size and width/height alignment it reports.
4. Orientation displays correctly in Samsung Gallery, Google Photos, and on a PC.
5. Which frame-contract fields `DngCreator` writes into the DNG (see [engine.md](engine.md)).

Checks 1 and 3, and the presence of the EXIF item in check 2, are also measured by the compatibility report's output validation ([compatibility-encoders.md](compatibility-encoders.md#output-validation)).
