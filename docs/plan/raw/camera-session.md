# RAW Mode: Camera Session and Preview

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

How RAW mode owns Camera2 directly: the session, the RAW stream shared by photos and video, which camera it binds, resolution, zoom, rotation, and photo and recording capture. The live preview is in [preview.md](preview.md). The overall design is in [design.md](design.md); shared request rules are in [../../camera-control.md](../../camera-control.md), and their planned RAW-mode changes in [../existing-code.md](../existing-code.md).

## Camera2 session

### Session and lifecycle

- `CameraBindingController` gains a capture mode (CameraX video or RAW) in the session configuration. A mode change is a session change: the CameraX use cases are unbound and **the device is confirmed closed** (`CameraInfo.cameraState` reaches `CLOSED`) before Camera2 opens it, and the reverse. Opening before close completes would fail with camera-in-use.
- The rebind rule is the same as today: rebind only when the session configuration differs. In RAW mode that means the RAW stream's format or size, the preview dynamic range, or the camera. Taking a photo or starting and stopping a recording never rebinds.
- Mode switches take a camera close and reopen (roughly half a second to a second).
- `Camera2RawSessionManager` opens the `CameraDevice`, creates the session (preview output + the RAW output, which is the native `AImageReader`'s surface), and runs Camera2 callbacks on its own handler thread, never on main. Each capture result is wrapped in `CameraFrameMetadata` and given to `CameraResultReader` and `TelemetryCoordinator`, exactly as the CameraX repeating-capture callback does now. A result whose request included the RAW target is also packed (the fields the frame descriptor needs) and sent to the native frame loop in one small call ([engine.md](engine.md#capture-input)).
- The app owns the `CameraDevice` and session here, so it also closes them: on lifecycle stop, on rebind, and on mode switch. Closing ends the generation, as with CameraX. Queued photos keep processing; a recording in progress is stopped and finalized first ([design.md](kotlin-integration.md#background-completion)).

### The RAW stream

The session has one RAW stream, shared by photos and video. Phones usually allow only one (`REQUEST_MAX_NUM_OUTPUT_STREAMS_RAW`), and one stream keeps the shutter and recording instant.

- **Format and size** come from `RawSettings` ([design.md](design.md#raw-settings)): `RAW_SENSOR`, `RAW10`, `RAW12` or `RAW14` (where the platform defines `ImageFormat.RAW14`), at a size the main lens lists. The default is `RAW_SENSOR` at the main lens's default RAW size. Changing either rebinds.
- **Frame rate.** The stream's minimum frame duration at that format and size (`getOutputMinFrameDuration`) bounds the video frame rate; the compatibility report shows it per format and size, and a probe measures what a preview + RAW session actually sustains.
- **Idle.** The repeating request targets only the preview. The RAW stream is configured but receives no frames, so it costs nothing.
- **Photo.** One capture request targets the preview and the RAW stream (see Photo capture).
- **Recording.** The repeating request gains the RAW target until recording stops (see Recording capture). No session rebuild, so recording starts at once.

### Camera binding: main lens only

RAW mode uses one camera, the main lens, and stays on it, for photos and video. The CameraX video mode is unchanged: it keeps the logical camera and its lens switching.

The app's default back camera is usually a logical camera made of several physical lenses, and the HAL switches between them as zoom changes. With RAW, a lens switch changes the sensor behind the frame (CFA layout, levels, color matrices, lens data) from one shot to the next. Locking RAW mode to the main lens removes that whole problem for the first version: one sensor, one `SensorProfile`, one RAW size, a plain `ImageReader`.

**The main lens** is the physical camera of the default back camera whose focal length gives zoom ratio 1.0 relative to the logical camera (`CameraCatalog.lensZoomRatio`, the ratio the zoom shortcuts already use), among the physical cameras with ordinary image output. If no physical camera, or more than one, is at 1.0, there is no main lens. A default back camera with no physical cameras (a single-sensor phone) is itself the main lens.

**How it is opened**, following Android's guidance for using one specific physical camera, in this order (`RawCameraSelector`, in `camera/camera2/`):

1. **Single camera:** the default back camera has no physical cameras and lists RAW. Open it directly.
2. **Public main lens:** the main lens's id is in `CameraManager.cameraIdList` and it lists RAW. Open that id directly, like any other camera. Its own characteristics (zoom range, sizes, calibration) apply.
3. **Hidden main lens:** the main lens isn't in the public list but lists RAW in its own physical characteristics. Open the logical camera and bind both outputs (preview and RAW) to the main lens with `OutputConfiguration.setPhysicalCameraId`. Settings the main lens needs individually (zoom crop, and any key the logical request doesn't pass through) are set with `CaptureRequest.Builder.setPhysicalCameraKey`, for keys in `availablePhysicalCameraRequestKeys`. The session check (see [preview.md](preview.md#first-version-the-isp-handles-the-preview)) must accept the configuration.
4. **Not supported:** none of the above. RAW mode is unavailable, with the reason shown.

In RAW mode:

- Other lenses (ultrawide, telephoto) are unavailable. The first version is 1× only; zoom comes later and stays within the main lens (see Zoom).
- `SensorProfile` is sent once per session, for the main lens. `DngCreator` is given the main lens's characteristics.
- The RAW output is a native `AImageReader` at the format and size from `RawSettings`, created with GPU read usage where input tier 1 is used ([engine.md](engine.md#input-tiers)).
- Results are read from the main lens: directly in cases 1 and 2, and from the physical result (`TotalCaptureResult.getPhysicalCameraTotalResults`) in case 3. Telemetry reads the same.

Which case the S24 lands on is a device check. The compatibility report shows it.

### Later: other lenses and the logical camera

After RAW mode works on the main lens:

- **Other lenses by shortcut:** a lens shortcut rebinds RAW mode to that lens, the same way as the main lens (open it directly, or through the logical camera). Live zoom within a lens still doesn't rebind.
- **Logical camera with lens switching (API 31+):** zoom switches lenses as in the CameraX video mode. `SensorProfile`s are sent for every physical camera, each `FrameDescriptor` names the lens that produced it (`LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID`), and the RAW reader is `MultiResolutionImageReader` when the logical camera's multi-resolution stream map lists `RAW_SENSOR` (so each lens delivers its own size). `MultiResolutionImageReader` is a Java API with no NDK equivalent, so this moves the RAW reader to Kotlin, which then passes each image's hardware buffer or plane to the native frame loop in one call per frame. The frame loop is otherwise unchanged.

### Resolution

The default RAW is the sensor's binned output (usually 12–12.5 MP). Full-resolution (non-binned) capture is a later option: it may deliver a quad-Bayer pattern that needs its own remosaic pass, and it can't stream at preview rates. The frame contract already carries the sensor pixel mode and CFA layout for it.

### Zoom

**First version: none.** RAW mode is 1× only, for photos and video alike: one zoom control serves both, and 1× gives full quality with no scaling. The request carries `CONTROL_ZOOM_RATIO` 1.0. Everything below is the design for the later zoom milestone.

Zoom in RAW mode is digital zoom within the main lens: a crop of the sensor.

**Control.** The existing zoom slider and pinch drive `CONTROL_ZOOM_RATIO` (API 30+, so every supported device) through the shared coordinator, exactly as in the CameraX video mode. In the hidden-main-lens case it's set on the main lens with `setPhysicalCameraKey` if that key is listed for physical cameras; otherwise zoom is unavailable in RAW mode (1× only) and the slider is grayed. The range is the main lens's own `CONTROL_ZOOM_RATIO_RANGE`, from 1.0×, capped by the minimum photo size below.

**Preview.** The ISP crops the sensor to the zoomed field of view and scales that crop to the preview's size, with its own processing. At high zoom the preview looks magnified and smoothed; on quad-Bayer sensors (like the S24's), the ISP may switch to reading the center of the sensor at full resolution around 2×, so the preview can look sharper than plain cropping would.

**The RAW frame isn't zoomed.** A `RAW_SENSOR` stream in the default (binned) mode always delivers the full active array, whatever the zoom. The capture result reports where the zoomed view is: `SCALER_CROP_REGION` and `CONTROL_ZOOM_RATIO` (and `SCALER_RAW_CROP_REGION` on API 34+ where reported).

**The photo.** Kotlin turns the result into one crop rectangle in RAW pixel coordinates (the effective field of view the preview showed), snaps it to the CFA and encoder rules ([frame-contract.md](frame-contract.md#crop-geometry)), and the engine develops only that rectangle. The field of view matches the preview. The photo isn't scaled back up: its size is the crop.

| Zoom | Crop of a 4000 × 3000 RAW | Photo size |
| --- | --- | --- |
| 1× | 4000 × 3000 | 12 MP |
| 1.5× | 2666 × 2000 | 5.3 MP |
| 2× | 2000 × 1500 | 3 MP |
| 3× | 1332 × 1000 | 1.3 MP |
| 5× | 800 × 600 | 0.5 MP |
| 10× | 400 × 300 | below a typical encoder minimum; zoom is capped before this |

(Sizes before snapping to the encoder's alignment.)

**How the photo looks compared with the preview.** Same framing and the same real detail per pixel, with no invented detail. Viewed full screen, a zoomed photo is scaled up by the viewer, so at 2× and beyond it looks softer than the preview, which the ISP enlarged and sharpened. Around 2× on a quad-Bayer sensor the gap is largest, because the preview may come from the full-resolution sensor center while the RAW stays binned. Two small differences remain until later passes exist: the preview may be distortion-corrected while RAW isn't (slightly different edges; see `LENS_DISTORTION`), and the preview carries the ISP's sharpening and noise reduction.

**Later options:**

- **In-sensor zoom:** capture the full-resolution RAW (`SENSOR_PIXEL_MODE` maximum resolution, or the `CROPPED_RAW` stream use case on API 34+) and crop it. A 2× zoom on a 50 MP quad-Bayer sensor then gives a 12 MP photo of real pixels. Needs the remosaic pass and full-resolution support (see Resolution).
- **Upscaling:** scale the crop back up to a fixed output size in the engine.
- **Other lenses:** the shortcuts above, for optical zoom.

### Aspect ratio

RAW mode's preview, photos and video are 4:3, the sensor's native aspect, so their framing matches the preview exactly. The CameraX video mode's aspect setting doesn't apply in RAW mode. 16:9 is a later option for both: one more crop of the same rectangle.

### Rotation

Rotation must stay as smooth as it is now, and it does, for the same reasons:

- `MainActivity` handles orientation config changes itself, so the Activity and ViewModel survive and nothing rebinds.
- The preview transform is applied on the display side, without touching the camera session.
- Rotation only updates the orientation recorded for the next photo, and the orientation a recording starts with (the muxer's orientation hint). A recording keeps the orientation it started with. The engine never renders to the screen, so it has no swapchain to rebuild.

### Photo capture

1. A photo submits one capture with the preview and RAW targets, built from the same overrides as the repeating request plus `CONTROL_CAPTURE_INTENT_STILL_CAPTURE`. In manual exposure the capture uses exactly the preview's values; in auto it uses the converged AE.
2. The RAW image arrives in the native `AImageReader`; the `TotalCaptureResult` arrives in Kotlin on the session's handler thread, which packs it and sends it to the native frame loop. The frame loop pairs them by sensor timestamp.
3. A paired capture becomes one photo job at frame-loop depth 1: the frame loop builds the descriptor and hands image and descriptor to the engine (see [engine.md](engine.md)).
4. Failures: `onCaptureFailed` and `onCaptureBufferLost` are forwarded to the frame loop, which drops the other half and reports. Some HALs drop a RAW buffer without either callback, so the pairing map is also swept: an entry is dropped and reported once a newer capture has completed on both sides, after a timeout, or when the session closes. Nothing waits in the map forever.

The frame comes from one pipeline depth after the press (typically one to a few frames). Outside a recording there is no continuous RAW stream.

A photo during a recording is a later opportunistic feature ([design.md](design.md#photo-and-video)).

### Recording capture

1. Starting a recording replaces the repeating request with one that targets the preview and the RAW stream, built from the same overrides, with the frame duration of the chosen frame rate. Exposure follows the user's settings, as in the CameraX video mode.
2. Every frame's image and packed result are paired in the native frame loop exactly as for a photo, at depth 3–4 with frame slots ([engine.md](engine.md#structure)).
3. When every frame slot or camera image is in use, the newest frame is closed unprocessed and counted as dropped. The camera never stalls.
4. Each frame reaches the encoder with its sensor timestamp ([encoding.md](encoding.md#video-encoder-audio-and-muxing)).
5. Stopping replaces the repeating request with the preview-only one, lets the frames in flight finish, and finalizes the file.

Pairing failures are handled as for photos. A recording whose results stop arriving for longer than a timeout stops with an error and keeps what was recorded.

Later option, zero shutter lag (ZSL): the camera keeps writing RAW frames into a small ring of the last few frames, overwriting the oldest, and the shutter picks the frame closest to the press. This costs constant memory, bandwidth and heat, so it would be a user setting.

## Device checks

On both S24 variants (Snapdragon and Exynos):

1. Which binding case the S24 lands on (single camera, public main lens, or hidden main lens), and that the main lens is found.
2. Framing: the preview, the photo and the video have the same framing at 1×. With the later zoom milestone, also at 2× and the maximum zoom, and in the hidden-main-lens case zoom works through the physical key.
3. Recording: a preview + RAW session sustains the chosen frame rate at the chosen format and size for 10 minutes, with dropped frames counted; starting and stopping never rebinds.
4. Rotation during a recording leaves the recording's orientation unchanged and the preview smooth.

Preview device checks are in [preview.md](preview.md#device-checks); encoding device checks are in [encoding.md](encoding.md). Check 1 and the frame rate in 3 are also measured by the compatibility report's RAW tab ([compatibility-tab.md](compatibility-tab.md)).

