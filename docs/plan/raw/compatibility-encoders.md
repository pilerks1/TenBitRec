# RAW Mode: Compatibility Report, Encoders

Status: planned, not implemented. The encoder tables, the 8-bit photo test and the zero-copy test exist ([../../compatibility.md](../../compatibility.md)). This is what they still gain. Nothing here opens the camera.

What the app does with the results is in the doc that owns each area: range and chroma location in [color-output.md](color-output.md), HEIC color tags and bit depth in [photo-output.md](photo-output.md), encoder tiers in [encoding.md](encoding.md#encoder-input-tiers).

## Output validation

- **Tiled HEVC photos** ([photo-output.md](photo-output.md#10-bit-heic-tiled-hevc-later)), after M5, for each 10-bit encoding the HEIC encoder failed:
  - The gate's entries are shown first. Where one is missing, the test doesn't run and that entry is the reason.
  - The same checks as today run through the real `TiledHeifEncoder` at the real photo size. A small image isn't enough: a large 10-bit one can fail to open where a small one works.
  - **Opens on this phone:** the finished file must decode through `ImageDecoder`, as in other apps.
  - **Real 10-bit precision:** the decoded grey ramp must keep at least 600 of its 1,024 steps. `ImageDecoder` may return 8 bits, so the steps are counted by decoding the tiles with `MediaCodec` to P010. A phone that can't do that shows Unknown, and 10-bit isn't offered.
  - **Tile seams:** pixels on both sides of each tile edge differ no more than the pattern does there.
  - The time for the whole photo is shown.
- **Video,** with M6: the same checks through `RawVideoEncoder`.
- **10-bit from RAW:** once the engine makes 10-bit images, those kinds start from the made-up RAW frame too.
- A 10-bit or HDR kind that fails or hasn't run isn't offered. 8-bit photos are always offered.

## Zero-copy output

Today's test shows whether the GPU can write an encoder's buffer (Possible). The round trip decides whether a tier is used.

For each tier that is possible, at each bit depth and dataspace the encoder offers. Tier 2 lands with M6 if M6 uses it; the rest is later work.

| Entry | How |
| --- | --- |
| Decoded values match | Encode a grey ramp, color bars and near-black and near-white codes, decode with `MediaCodec`, compare. Shows whether bit depth, matrix, range and transfer were really kept |
| Tags match | As in output validation |
| Frames per second, against the copy tier | Encode a few seconds of synthetic frames at the output size, untimed by any display or camera |
| Encoder tier chosen, per encoder | `ProcessingTierSelector` |

## Video capture

The report shows whether an encoder takes the RAW size and rate. Before recording is offered, it also asks for the size, rate, profile and bitrate together (`CodecCapabilities.isFormatSupported` with the full `MediaFormat`). What the camera really sustains, and how fast the engine develops, come from the later [camera probe](../compatibility-camera-probe.md#sustained-raw-stream).
