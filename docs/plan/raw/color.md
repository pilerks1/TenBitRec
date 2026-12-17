# RAW Mode: Color

Status: planned, not implemented, and mostly not yet specified. Nothing in this doc exists in code yet.

The color science of the RAW develop, the same for photos and video: how sensor values become the encoded output image. Implementation of each step (passes, precision) is in [engine.md](engine.md).

## Decided so far

### Curves

- RAW photos and video use the same `GammaSettings` curves as the CameraX video mode: BT.709, HLG, PQ (the BT.2100 reference OOTF, with its peak limit, BT.2390 EETF or hard clip), and Apple Log, with the AE grey point anchoring 18% grey. The math is shared C++ (see [../existing-code.md](../existing-code.md#tone-curves-move-to-c)).
- The curve's input domain is scene-linear with 1.0 at sensor clip, the same as the ISP's tonemap input in the CameraX video mode. The develop must feed the curve that domain.
- The preview does not use these curves; it is the ISP's own rendering (see [preview.md](preview.md)).

### Exposure normalization and clipping (first version)

The curve's input must mean the same thing in RAW mode as in the CameraX video mode, or RAW photos and video come out brighter or darker than the preview and CameraX video at the same settings. These steps decide that, in this order, before the color matrix:

1. **Black and white levels:** subtract the black level and divide by (white level − black level), per CFA channel, using the dynamic levels from the capture result. 1.0 is now sensor clip for every channel.
2. **White balance gains**, normalized so the green gain is 1.0 and red and blue are usually above it. After this, a channel's own clip point is its gain, so red and blue clip above 1.0 while green clips at 1.0.
3. **Clip handling:** every channel is clamped at the white point: the lower of 1.0 (the curve domain's white) and the lowest per-channel clip point after step 2. With both gains at or above 1.0 that is simply 1.0; it is lower only when a gain is below 1.0. A pixel where any channel reached its clip then becomes neutral white instead of magenta or pink. This gives up the highlight detail above that point (the price of not reconstructing it). Highlight reconstruction, which recovers detail from the channels that didn't clip and desaturates toward white, replaces this clamp later.

**Post-RAW sensitivity boost is not applied.** `CONTROL_POST_RAW_SENSITIVITY_BOOST` is digital gain the camera's ISP adds after RAW readout (100 = none, 200 = +1 stop). The RAW never contains it, and the engine replaces the ISP, so the photo develops at the sensor's own exposure: `SENSOR_SENSITIVITY` and the exposure time. The post-RAW boost control doesn't appear in RAW mode and RAW-mode requests don't send the key ([design.md](design.md#settings-policy-raw-mode-exceptions)). Where the camera still boosts on its own (in auto exposure, often at high ISO and in low light), the preview and CameraX video are brighter than RAW photos and video by that amount; this deviation is accepted. The result's boost is still recorded in the frame descriptor for reference, and the photo's EXIF ISO is `SENSOR_SENSITIVITY`, the gain the RAW actually received.

The curve then sees scene-linear values where 1.0 is white, matching the ISP's tonemap input in the CameraX video mode as closely as the first version can, and the AE grey point keeps anchoring 18% grey in that domain.

Checked by hand: at the same manual ISO, shutter and WB, a RAW photo, a RAW video frame and a CameraX video frame of a grey card and a bright highlight match in brightness, and clipped highlights are white, not magenta. Runs are with a reported boost of 100; at a higher boost the preview is expected to be brighter than the photo by the boost.

### Output color description

The engine converts the finished R'G'B' to Y'CbCr itself and declares the result's primaries, transfer (the curve's encoding), matrix and range. The encoder writes these as the HEIC's `colr` (nclx) tags, so the color description is the engine's responsibility and the tags are the encoder's.

Photos always use the engine's conversion. Only video's RGB encoder tiers ([encoding.md](encoding.md#encoder-input-tiers)) leave the conversion to the encoder, from the declared dataspace; the compatibility probe's round trip checks that the encoder honors it.

### How 10-bit and HDR photos work

A 10-bit image tagged SDR looks the same as an 8-bit one, with finer steps (less banding). What makes an image display as HDR is its transfer function and primaries in the `colr` box: HLG or PQ with BT.2020 tell the viewer to show values brighter than SDR white. Whether a given gallery app shows an HLG/PQ HEIC as HDR varies by app and Android version, so check it on device. Gain maps (an SDR image plus a map that brightens it on HDR screens) are a future feature.

## To be specified

- Lens shading application, and what to do when the RAW is already shading-corrected.
- White balance: as-shot neutral versus the user's CCT/tint, and how manual WB maps to sensor gains.
- Camera-to-output color: color matrices versus forward matrices, interpolation between the two reference illuminants, and the working space.
- Highlight reconstruction above the clamp (replacing the first version's clamp to white).
- Gamut mapping into the output primaries (BT.709 or BT.2020).
- Y'CbCr conversion: matrix per output (BT.709 or BT.2020 non-constant-luminance), range (limited or full), chroma downsampling filter and siting.
- Tags for curves with no standard transfer (Apple Log).
- Noise-profile use in denoise (once denoise exists).
