# RAW Mode: Camera Session

Status: planned, not implemented. The session it extends exists and is described in [../../raw-mode.md](../../raw-mode.md).

What the RAW session gains: recording from its RAW stream, other RAW formats and sizes, and zoom. Requests, and photo and recording capture are in [capture.md](capture.md), and the live preview in [preview.md](preview.md). The overall design is in [design.md](design.md); shared request rules are in [../../camera-control.md](../../camera-control.md), and their planned RAW-mode changes in [../existing-code.md](../existing-code.md).

## Camera2 session

### Session and lifecycle

Who owns the camera, the handover, and the session with its preview and RAW streams exist ([../../raw-mode.md](../../raw-mode.md)). Still to come:

- `RawCaptureConfiguration` holds the RAW format, the RAW size and the preview dynamic range, once there is more than one format or size. Changing one of them rebinds, as the dynamic range does today; changing the frame rate or starting and stopping a recording never does.
- When the session closes, queued photos keep processing. A recording in progress stops, and its file is finalized in the background, never on the main thread ([encoding.md](encoding.md#video-encoder-audio-and-muxing)).

### The RAW stream

The session takes a list of RAW streams, each with its format, size and sensor pixel mode. The first version's list has one entry, shared by photos and video: phones usually allow only one (`REQUEST_MAX_NUM_OUTPUT_RAW`), and one stream keeps the shutter and recording instant. A second entry, for full-resolution RAW, comes later on phones that support it (see Resolution).

- **Format and size** come from `RawSettings` ([design.md](design.md#raw-settings)): `RAW_SENSOR`, `RAW10`, `RAW12` or `RAW14` (where the platform defines `ImageFormat.RAW14`), at a size camera 0 lists. Choosing the format exists ([../../raw-mode.md](../../raw-mode.md#session)). The size is the largest in the default (binned) list, the only one the first version offers.
- **Frame rate.** The stream's minimum frame duration at that format and size (`getOutputMinFrameDuration`) sets the top of the frame rate slider ([kotlin-integration.md](kotlin-integration.md#frame-rate-slider)); the compatibility report shows it per format and size, and the later camera probe measures what a preview + RAW session actually sustains.
- **Idle.** The repeating request targets only the preview, so no RAW frames are delivered or processed. The configured stream still counts: Android limits every request in a session by the slowest configured stream, so where RAW runs at 30 fps at most, so does the preview, even while framing. Its effect on power is a device check.
- **Photo.** One capture request per frame in the set, one in the first version, targets only the RAW stream ([capture.md](capture.md#photo-capture)).
- **Recording.** The repeating request has the RAW target until recording stops ([capture.md](capture.md#recording-capture)). No session rebuild, so recording starts at once.

### Camera: id 0

RAW mode opens camera id `0`, the default back camera, for photos and video, and uses it at 1×. The CameraX video mode is unchanged and keeps its lens switching.

- **One lens.** Camera 0 is usually a logical camera made of several lenses. When a session has a RAW stream, Android keeps the default lens active and doesn't switch to another, so there is one sensor, one `SensorProfile` and one RAW size. No physical camera is opened or addressed.
- **If the lens changes anyway,** the frame loop compares each result's `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID` (where reported) with the session's first one. A frame from another lens is dropped and reported, never developed with the wrong `SensorProfile`: a photo fails, and a recording counts a dropped frame.
- **Metadata.** `SensorProfile`, `DngCreator` and telemetry use camera 0's own characteristics and results.
- The RAW output is a native `AImageReader` at the format and size from `RawSettings`, created with GPU read usage where input tier 1 is used ([engine.md](engine.md#input-tiers)).

### Later: other lenses

Lens shortcuts and lens switching come after zoom. Lens switching gives each lens its own RAW size and `SensorProfile`, and each `FrameDescriptor` names its lens. It uses `MultiResolutionImageReader` (API 31+), a Java API with no NDK equivalent, so Kotlin would then pass each image's buffer to the native frame loop.

### Resolution

The default RAW is the sensor's binned output (usually 12–12.5 MP). The rest of this section is for later.

**Full-resolution (non-binned) RAW** is offered only where the phone reports it through the standard API: `SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION` lists a RAW size larger than the default one, and the session check accepts it with the preview. Vendor-specific camera keys aren't used.

- It may deliver a quad-Bayer pattern, which needs a demosaic or remosaic pass that accepts it, and it can't stream at preview rates.
- Phones with the `ULTRA_HIGH_RESOLUTION_SENSOR` capability guarantee a session with the preview, one full-resolution RAW stream and one default RAW stream, so both kinds of frame can be captured without a rebind. The stream is declared with `OutputConfiguration.addSensorPixelModeUsed`.
- One request can't target streams of both pixel modes. A full-resolution request therefore leaves out the preview, which holds its last frame for that moment.

### Zoom

**First version: none.** RAW mode is 1× only, for photos and video alike. The request carries `CONTROL_ZOOM_RATIO` 1.0, the lens shortcuts and zoom slider are grayed, and pinch does nothing. Everything below is the design for the later zoom milestone.

Zoom in RAW mode is digital zoom within the default lens: a crop of the sensor.

**Control.** The existing zoom slider and pinch drive `CONTROL_ZOOM_RATIO` (API 30+, so every supported device) through the shared coordinator, exactly as in the CameraX video mode. The range is camera 0's `CONTROL_ZOOM_RATIO_RANGE`, from 1.0×, capped by the minimum photo size below.

**Preview.** The ISP crops the sensor to the zoomed field of view and scales that crop to the preview's size, with its own processing. At high zoom the preview looks magnified and smoothed; on quad-Bayer sensors (like the S24's), the ISP may switch to reading the center of the sensor at full resolution around 2×, so the preview can look sharper than plain cropping would.

**The RAW frame isn't zoomed.** A `RAW_SENSOR` stream in the default (binned) mode always delivers the full active array, whatever the zoom. The capture result reports where the zoomed view is: `SCALER_CROP_REGION` and `CONTROL_ZOOM_RATIO` (and `SCALER_RAW_CROP_REGION` on API 34+ where reported).

**The photo.** Kotlin turns the result into one crop rectangle in RAW pixel coordinates (the effective field of view the preview showed), snaps it to the CFA and encoder rules ([frame-contract.md](frame-contract.md#crop-geometry)), and the engine develops only that rectangle. The field of view matches the preview. At the native output size the photo isn't scaled back up: its size is the crop.

| Zoom | Crop of a 4080 × 3060 RAW | Native photo size |
| --- | --- | --- |
| 1× | 4080 × 3060 | 12.5 MP |
| 1.5× | 2720 × 2040 | 5.5 MP |
| 2× | 2040 × 1530 | 3.1 MP |
| 3× | 1360 × 1020 | 1.4 MP |
| 5× | 816 × 612 | 0.5 MP |
| 10× | 408 × 306 | below a typical encoder minimum; zoom is capped before this |

(Sizes before snapping to the encoder's alignment.)

**How the photo looks compared with the preview.** Same framing and the same real detail per pixel, with no invented detail. Viewed full screen, a zoomed photo is scaled up by the viewer, so at 2× and beyond it looks softer than the preview, which the ISP enlarged and sharpened. Around 2× on a quad-Bayer sensor the gap is largest, because the preview may come from the full-resolution sensor center while the RAW stays binned. Two small differences remain until later passes exist: the preview may be distortion-corrected while RAW isn't (slightly different edges; see `LENS_DISTORTION`), and the preview carries the ISP's sharpening and noise reduction.

**Later options:**

- **In-sensor zoom:** capture the full-resolution RAW (`SENSOR_PIXEL_MODE` maximum resolution, or the `CROPPED_RAW` stream use case on API 34+) and crop it. A 2× zoom on a 50 MP quad-Bayer sensor then gives a 12 MP photo of real pixels. Needs the remosaic pass and full-resolution support (see Resolution).
- **Upscaling:** scale the crop back up to a fixed output size in the engine.
- **Other lenses:** the shortcuts above, for optical zoom.

### Aspect ratio

RAW mode's preview, photos and video are 4:3, the sensor's native aspect, so their framing matches the preview exactly. RAW mode has its own aspect and resolution choices, separate from the CameraX video mode's ([kotlin-integration.md](kotlin-integration.md#aspect-and-resolution-controls)). Other aspects are a future milestone ([frame-contract.md](frame-contract.md#output-sizes)): one more crop of the same rectangle, with the preview cropped to match.

### Rotation

Rotation must stay as smooth as it is now, and it does, for the same reasons:

- `MainActivity` handles orientation config changes itself, so the Activity and ViewModel survive and nothing rebinds.
- The preview transform is applied on the display side, without touching the camera session.
- Rotation only updates the orientation recorded for the next photo, and the orientation a recording starts with (the muxer's orientation hint). A recording keeps the orientation it started with. The engine never renders to the screen, so it has no swapchain to rebuild.

## Device checks

On the S24:

1. Camera 0 delivers RAW from the default lens throughout: `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID` doesn't change with a close subject or in low light.
2. Framing: the preview, the photo and the video have the same framing at 1×. With the later zoom milestone, also at 2× and the maximum zoom.
3. Recording: a preview + RAW session sustains the chosen frame rate at the chosen format and size for 10 minutes, with dropped frames counted; starting and stopping never rebinds.
4. Rotation during a recording leaves the recording's orientation unchanged and the preview smooth.
5. Changing every control during a recording never drops the RAW stream, and every exposure handoff completes without timing out. The frame rate stays constant throughout.
6. Starting a recording in a dim scene, with the camera's AE at a shutter longer than one frame: the preview doesn't pause, AE comes within one frame inside 1 second, and with Wait For Exposure on no recorded frame is longer.
7. Digital gain with the ISO slider at the analog limit: the preview and the developed photo have the same brightness.
10. Switching modes repeatedly and quickly, and leaving the app right after the shutter, leaves no running service.
11. Preview frame rate and power while framing, with the RAW stream configured and without it.

Preview device checks are in [preview.md](preview.md#device-checks); encoding device checks are in [encoding.md](encoding.md). The frame rate in check 3 is also measured by the compatibility report's later camera probe ([../compatibility-camera-probe.md](../compatibility-camera-probe.md#sustained-raw-stream)).

