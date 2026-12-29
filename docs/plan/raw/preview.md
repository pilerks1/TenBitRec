# RAW Mode: Live Preview

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

What the viewfinder shows in RAW mode, for photos and during recording: the ISP preview in the first version, and the later GPU preview. The Camera2 session and the RAW stream are in [camera-session.md](camera-session.md).

## Two paths from one sensor

A Camera2 session has several output streams at once, and each capture request names which streams get that frame:

- **Preview stream** (`PRIVATE` format, shown on screen). The phone's hardware ISP processes it: demosaic, color, noise reduction, sharpening and the tone curve, all in fixed-function silicon, at low power and with no GPU work.
- **RAW stream** (`RAW_SENSOR`). It skips that processing and goes to the engine.

The repeating request targets only the preview stream, so the viewfinder costs the GPU nothing. A photo request targets both, so the same moment is shown by the ISP and developed by the GPU. While recording, the repeating request targets both. While framing, the GPU is idle; it only works on photos and recordings.

## First version: the ISP handles the preview

The ISP handles the preview end to end: tone, color, and encoding for the screen. The app only chooses the preview's dynamic range, and only from what the camera reports. On the S24 today that is SDR 8-bit and HLG 10-bit.

- **Preview options.** Candidates come from the camera's `DynamicRangeProfiles` (API 33+; below that, SDR is the only option). That only says which profiles can be combined with each other, not whether a 10-bit preview stream works alongside `RAW_SENSOR` in one session, so each candidate is then checked as a full session (preview at that profile + RAW):
  - API 35+, where `CameraManager.isCameraDeviceSetupSupported` is true: `CameraDeviceSetup.isSessionConfigurationSupported`, without opening the camera.
  - Otherwise: `CameraDevice.isSessionConfigurationSupported` on the opened device (API 29+).
  - A session being accepted doesn't mean one request can target both streams. A 10-bit profile is offered only if `getProfileCaptureRequestConstraints` for it is empty (no limits) or includes `STANDARD`, which is what the RAW stream uses.
  - Results are cached per camera id and session shape, so the check runs once, not on every rebind.
  - Only candidates the check accepts are offered. Where the check can't answer (it throws `UnsupportedOperationException` on some HALs), the candidate is offered and tried as-is, per the app-wide policy; if session creation then fails, it's reported through `ErrorReporter` and the user picks another profile. Nothing is substituted automatically.
  - The preview never shows a format the phone hasn't said it can show.
- **No curve on the preview.** In RAW mode the request carries no `TONEMAP_*` keys (the compiler is given no gamma settings), so the ISP applies its own tone mapping for the chosen profile. `TONEMAP_*` only affects processed outputs, never the RAW stream, so leaving it out doesn't change photos or video.
- **The RAW settings go only to the engine.** The user's curve (BT.709, HLG, PQ with its peak, Apple Log, and the rest), bit depth and transfer are carried in the `DevelopRequest` and applied by the GPU shaders. Any curve can be used, because the preview no longer has to display it.
- **Display path.** The preview is drawn in a `SurfaceView`, never a `TextureView`, so the buffer keeps the dataspace the camera set and the system compositor maps it to the panel. HDR headroom uses the existing `HdrBrightnessManagement`, as in the CameraX video mode.

### Preview surface

- **Size.** The largest 4:3 size in the camera's list for `SurfaceHolder` that fits within 1920 × 1080, usually 1440 × 1080. That keeps the session inside the preview + RAW combination Android guarantees. It's set with `SurfaceHolder.setFixedSize`, and the view is laid out at the matching aspect.
- **Rotation.** The system turns the camera's buffers upright in a `SurfaceView`, so the app only picks the aspect. The clockwise turn from buffer to screen is `(SENSOR_ORIENTATION − display rotation + 360) % 360`: at 90 or 270 the view is 3:4, at 0 or 180 it is 4:3, fitted inside the available space.
- **Taps.** A tap at `(u, v)`, 0–1 across the view, is at this point in the buffer: turn 0 → `(u, v)`; 90 → `(v, 1 − u)`; 180 → `(1 − u, 1 − v)`; 270 → `(1 − v, u)`.
- **Created.** The session is created only once the surface exists at that size (`surfaceChanged`).
- **Destroyed.** `surfaceDestroyed` stops the repeating request and closes the session before it returns, because the surface can't be used afterward. A recording in progress stops: no new frames arrive, and the encoder drain and muxer finish in the background, never on the main thread, because they don't need the preview surface. The camera device stays open unless the app is also stopping, and a new surface creates a new session.
- `CameraPreview` picks the view by mode: `CameraXViewfinder` for CameraX, the `SurfaceView` for RAW mode. The gestures and overlays on top are the same.

What this means for "what you see is what you get": the preview shows framing, focus, exposure and the camera's own rendering in a dynamic range the phone supports. It does not show the RAW settings' curve or the engine's processing. A closer match is the job of the later GPU preview.

## GPU preview (later)

A GPU preview shader comes after the first version. It is where the RAW settings' curves reach the screen, and it can only output what the display path supports (the same reported dynamic ranges). Two ways to build it, to be decided then:

- **Shader on the ISP preview stream.** The preview frames are imported into Vulkan with no copy (processed `PRIVATE`-format buffers are the well-supported zero-copy case on Android, unlike RAW), a shader runs at preview size, and the result goes to the `SurfaceView`. It's cheap, but **approximate**: the ISP output is a finished image in the ISP's own color processing (its color matrix, saturation, local tone mapping). A LUT that expects a specific reference encoding, such as a log curve in a known gamut, only works as far as the ISP output really is that encoding.
- **Develop from a low-resolution RAW stream.** The engine runs a reduced version of the photo graph at preview rate. It's accurate, costs much more GPU and power, and depends on the device offering a small enough RAW stream.

Either way, the engine then draws to the screen, so it needs a swapchain that's recreated on surface changes, handles Android pre-rotation, and keeps rotation smooth without touching the camera session or Vulkan device. CameraX `ImageAnalysis` isn't used for this: RAW mode has no CameraX, and `ImageAnalysis` is built for CPU analysis frames, not display.

## Device checks

On the S24:

1. The RAW-mode preview offers exactly the dynamic ranges whose preview + RAW session the session check accepts, and each offered one actually opens.
2. The preview buffer's dataspace matches the chosen profile (`adb shell dumpsys SurfaceFlinger` lists each layer's dataspace), and HLG preview displays as HDR.

Check 1 is also measured by the compatibility report's RAW tab ([compatibility-tab.md](compatibility-tab.md#raw-sessions)), except for opening the session.
