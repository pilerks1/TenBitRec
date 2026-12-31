# RAW Mode: Photo Output

Status: planned, not implemented. 8-bit HEIC and optional DNG photos exist ([../../raw-mode.md](../../raw-mode.md#photos)); other existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

How a developed photo becomes a file: the HEIC encoder and its container, the DNG, the EXIF block, and later formats beyond 10 bits. Storage, the encoder input tiers and licensing are shared with video and are in [encoding.md](encoding.md); the image's color, range and chroma are in [color-output.md](color-output.md).

## 8-bit HEIC: the HEIC encoder

Exists, in encoder tier 4 of [encoding.md](encoding.md#encoder-input-tiers), with one CPU copy into the encoder's own buffer. Where the encoder passes the round trip, tier 1 later removes the copy.

A HEIC encoder is required for 8-bit because it takes the whole image and does the tiling itself. Phones with only a plain HEVC encoder could later use the tiled path below at 8 bits.

## 10-bit HEIC: tiled HEVC (later)

After M5. HLG, PQ and Apple Log photos need it too. A HEIC encoder can list 10-bit input and still write nothing, or 8 bits. The HEVC video encoder does write 10 bits, but some phones can't open a large 10-bit HEIC made of one HEVC picture. So the app cuts the image into tiles, the layout HEIC encoders use.

`TiledHeifEncoder` (`camera/encoding/`), beside `StillHeifEncoder` with the same interface:

1. **Tiles of 512 × 512** from the engine's P010 image, row by row. The engine's `6.1` writes NV12 today and gains P010 with this. The right and bottom edges repeat the last pixels to fill a tile, and the grid's size crops them away.
2. **One HEVC encoder session** at 512 × 512: Main 10, P010 input, every tile a key frame, the photo's color tags, full range, and the encoder's constant quality mode. Without that mode, a bitrate set from the photo's size and quality. Tiles go in row by row, and the end-of-stream flag is on the last one.
3. **`MediaMuxer`** in HEIF mode gets the encoder's output format as `image/vnd.android.heic`, with the whole photo's size, `KEY_TILE_WIDTH`, `KEY_TILE_HEIGHT`, `KEY_GRID_COLUMNS` and `KEY_GRID_ROWS`. Rotation, EXIF and the color tag work as at 8 bits.

### Hardware gate

`RawEncoderCapabilities.tiledHevcEncoder()`. The path exists only where one encoder meets all of these, and otherwise 10-bit is grayed with the first missing one as the reason:

| Needs | Call |
| --- | --- |
| Android 13, for P010 buffers | `SDK_INT` ≥ 33 |
| An HEVC encoder in hardware. Software ones are never used ([encoding.md](encoding.md#licensing)) | `isHardwareAccelerated`, not an alias |
| 10-bit input from memory | `COLOR_FormatYUVP010` in `colorFormats` |
| The Main 10 profile | `HEVCProfileMain10` in `profileLevels` |
| 512 × 512 | `VideoCapabilities.isSizeSupported` |
| All of it together | `CodecCapabilities.isFormatSupported` with the exact format that is configured |

### Which path a 10-bit photo takes

The gate only says that the path can be tried. The output check ([compatibility-encoders.md](compatibility-encoders.md#output-validation)) decides, for each encoding: the HEIC encoder if it passed, else the tiled path if it passed, else 10-bit is grayed with the reason. The app never changes a 10-bit photo to 8 bits.

## Phones without a HEIC encoder

RAW mode is grayed today where there is no hardware HEIC encoder. That is a limit of the first version, not of RAW mode.

- **Once a second output exists** (tiled HEVC at 8 bits, or a format from [Beyond 10 bits](#beyond-10-bits-later)), the photo format setting lists what the phone can write, and the best one is the default. `NO_PHOTO_ENCODER` then means that the phone can write none of them, and its text says "no supported photo encoder" instead of naming HEIC.
- **Once an output needs no hardware encoder,** such as 16-bit PNG or a DNG alone, every phone can write a photo. The requirement and its reason are removed.
- The photo's size then comes from the chosen output's alignment, not always from the HEIC encoder's.

## DNG: platform `DngCreator`

`StillDngWriter` exists. Still to come:

- A photo made from several frames saves one DNG per frame.
- `DngCreator` has no setters for `BaselineExposure` and `NoiseProfile`, so `StillDngWriter` sets both tags in the finished file from the calibration (`BaselineExposure` holds the digital gain today) ([calibration.md](../../calibration.md#where-the-results-are-used)) before publishing it. With no calibration, the tags stay as `DngCreator` wrote them.

## EXIF block (`StillExifBuilder`)

EXIF for the HEIC holds exposure, ISO, aperture, focal length, make and model, date and time, orientation, and later GPS. Android has no public API that builds one (`ExifInterface` can't write HEIF).

How the block reaches the file exists ([../../raw-mode.md](../../raw-mode.md#heic-writer)).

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

1. A real 10-bit photo from the tiled path opens in Samsung Gallery, Google Photos and on a PC, with no visible seams between tiles.
2. `exiftool -validate -warning -a` finds nothing wrong in the EXIF block or the HEIC.
3. The tiled path's time for one 12 MP photo.
4. Orientation displays correctly in Samsung Gallery, Google Photos, and on a PC.
