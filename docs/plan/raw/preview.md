# RAW Mode: Live Preview

Status: planned, not implemented. The ISP preview, its surface and its dynamic ranges exist and are described in [../../raw-mode.md](../../raw-mode.md#session).

What the viewfinder shows in RAW mode, for photos and during recording: the ISP preview in the first version, and the later GPU preview. The Camera2 session and the RAW stream are in [camera-session.md](camera-session.md).

## Two paths from one sensor

A Camera2 session has several output streams at once, and each capture request names which streams get that frame:

- **Preview stream** (`PRIVATE` format, shown on screen). The phone's hardware ISP processes it: demosaic, color, noise reduction, sharpening and the tone curve, all in fixed-function silicon, at low power and with no GPU work.
- **RAW stream** (`RAW_SENSOR`). It skips that processing and goes to the engine.

The repeating request targets only the preview stream, and a photo request only the RAW stream, so the viewfinder costs the GPU nothing. While recording, the repeating request targets both. While framing, the GPU is idle; it only works on photos and recordings.

## First version: the ISP handles the preview

The preview's size stays capped at 1080p with no setting and follows the aspect ratio: 1440 × 1080 for 4:3 today, and 1920 × 1080 for 16:9 once RAW mode has more aspects.

The ISP handles the preview end to end: tone, color, and encoding for the screen. The app only chooses the preview's dynamic range, from those whose session with the RAW stream the camera accepts.

- **Before the camera has been opened** the list is only what the camera lists. On API 35+, where `CameraManager.isCameraDeviceSetupSupported` is true, `CameraDeviceSetup.isSessionConfigurationSupported` could answer without opening it, which the compatibility report also needs.
- **No curve on the preview.** In RAW mode the request carries no `TONEMAP_*` keys (the compiler is given no gamma settings), so the ISP applies its own tone mapping for the chosen profile. `TONEMAP_*` only affects processed outputs, never the RAW stream, so leaving it out doesn't change photos or video.
- **The RAW settings go only to the engine.** The user's curve (BT.709, HLG, PQ with its peak, Apple Log, and the rest), bit depth and transfer are carried in the `DevelopRequest` and applied by the GPU shaders. Any curve can be used, because the preview no longer has to display it.
- **Display path.** The preview is drawn in a `SurfaceView`, never a `TextureView`, so the buffer keeps the dataspace the camera set and the system compositor maps it to the panel. HDR headroom uses the existing `HdrBrightnessManagement`, as in the CameraX video mode.

What this means for "what you see is what you get": the preview shows framing, focus, exposure and the camera's own rendering in a dynamic range the phone supports. It does not show the RAW settings' curve or the engine's processing. A closer match is the job of the later GPU preview.

## GPU preview (later)

The RAW preview's Source setting, shown grayed as ISP today, gains a GPU choice here.

A GPU preview shader comes after the first version. It is where the RAW settings' curves reach the screen, and it can only output what the display path supports (the same reported dynamic ranges). Two ways to build it, to be decided then:

- **Shader on the ISP preview stream.** The preview frames are imported into Vulkan with no copy (processed `PRIVATE`-format buffers are the well-supported zero-copy case on Android, unlike RAW), a shader runs at preview size, and the result goes to the `SurfaceView`. It's cheap, but **approximate**: the ISP output is a finished image in the ISP's own color processing (its color matrix, saturation, local tone mapping). A LUT that expects a specific reference encoding, such as a log curve in a known gamut, only works as far as the ISP output really is that encoding.
- **Develop from a low-resolution RAW stream.** The engine runs a reduced version of the photo graph at preview rate. It's accurate, costs much more GPU and power, and depends on the device offering a small enough RAW stream.

Either way, the engine then draws to the screen, so it needs a swapchain that's recreated on surface changes, handles Android pre-rotation, and keeps rotation smooth without touching the camera session or Vulkan device. CameraX `ImageAnalysis` isn't used for this: RAW mode has no CameraX, and `ImageAnalysis` is built for CPU analysis frames, not display.

## Device checks

On the S24:

1. HLG preview displays as HDR on the screen, by eye.

Which dynamic ranges work beside the RAW stream is also measured by the compatibility report's RAW tab ([compatibility-tab.md](compatibility-tab.md#raw-sessions)).
