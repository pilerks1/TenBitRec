# RAW Mode: Camera Session

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

How RAW mode owns Camera2 directly: who owns the camera, the session, the RAW stream shared by photos and video, which camera it uses, resolution, zoom and rotation. Requests, tap to meter, and photo and recording capture are in [capture.md](capture.md), and the live preview in [preview.md](preview.md). The overall design is in [design.md](design.md); shared request rules are in [../../camera-control.md](../../camera-control.md), and their planned RAW-mode changes in [../existing-code.md](../existing-code.md).

## Camera ownership

**The active mode owns the camera completely, and the other mode owns nothing.** While RAW mode is active, CameraX can't open, bind, reopen or send anything to the camera; in the CameraX video mode, the Camera2 RAW pipeline can't either.

`CameraXSessionManager` and `Camera2RawSessionManager` implement one interface, `CameraSessionManager` (`camera/control/`): bind, update rotation, and `deactivate()`, which gives the camera up completely, returns once it's confirmed closed, and leaves the manager able to bind again later. It is separate from today's `CameraXSessionManager.release()`, which cancels the manager's coroutine scope for good and is still called only when the ViewModel is cleared. `CameraBindingController` holds the active one and sends every bind, lifecycle, rotation and control event only to it. The two share no session: whether the camera is ready, and what it can do, come only from the active manager. Today readiness comes from CameraX's zoom state (`CameraZoomState.isReady`), which RAW mode never sets.

**An inactive manager holds** no camera, session or bound use case, no lifecycle observer, no saved bind request, no pending bind job, and no attachment to `CameraControlCoordinator` or telemetry. It has nothing left to reconnect with. The CameraX library itself may stay initialized, because an unbound provider doesn't hold the camera.

**Switching modes:**

1. Recording blocks the switch, as it blocks other session changes today.
2. The old manager's `deactivate()` cancels its bind job, removes its lifecycle observer, clears its saved request, detaches its controls and closes the camera. Only then does it wait for the close: `CameraInfo.cameraState` reaching `CLOSED` for CameraX, `CameraDevice.StateCallback.onClosed` for Camera2.
3. The new manager becomes the active one and binds.
4. If the close isn't confirmed within a timeout, the new mode doesn't open the camera. The camera stays unbound, the failure is reported, and the user can retry. A failed switch is always `BindOutcome.Failed`, never `Retained`, because the old session is already gone.

**Overlapping events.** `CameraBindingController` runs one transition at a time, and each has a generation number that only goes up:

- **Switching again before the close finishes:** the newest choice wins. The close still completes first, then only the newest mode binds.
- **App stopped or surface destroyed during a switch:** the close completes and nothing opens until the app and surface are back.
- **Late callbacks:** a callback from an old generation never changes state, but what it delivers is still cleaned up. A late `onOpened` closes that device, and a late `onConfigured` closes that session.
- **`onClosed` after the timeout:** it marks the camera closed, so the user's retry can go ahead.
- **Availability callbacks** are ignored while a transition is running.

**Changes this needs in today's code:**

- `CameraXSessionManager` rebinds its saved request on `ON_START`. `deactivate()` clears that request and the observer, so returning to the app in RAW mode starts only RAW mode.
- `CameraXSessionManager` detaches the shared coordinator on `ON_STOP`. `CameraControlCoordinator.detach` takes the backend being detached and does nothing if that backend isn't the attached one, so neither pipeline can disconnect the other.
- `invalidateAttachment()` removes the `cameraState` observer before `unbindAll()`. During `deactivate()` the observer stays until `CLOSED` or the timeout.
- Bind results from a manager that is no longer active are ignored.
- When the app starts in RAW mode, the CameraX provider warm-up is skipped (`MainActivity`, `CameraViewModel`). It runs on the first switch to the CameraX video mode.

## Camera2 session

### Session and lifecycle

- `RawCaptureConfiguration` holds the RAW format, the RAW size and the preview dynamic range. `CameraBindingController` compares it in RAW mode, and `CaptureConfiguration` in the CameraX video mode, so a setting of one mode never rebinds the other. A mode change is a session change and follows Camera ownership above.
- The rebind rule is the same as today: rebind only when the session configuration differs. In RAW mode that means the RAW stream's format or size, or the preview dynamic range. Changing the frame rate, taking a photo or starting and stopping a recording never rebinds.
- Mode switches take a camera close and reopen (roughly half a second to a second).
- `Camera2RawSessionManager` opens the `CameraDevice`, creates the session (preview output + the RAW output, which is the native `AImageReader`'s surface), and runs Camera2 callbacks on its own handler thread, never on main. Each repeating-request result is wrapped in `CameraFrameMetadata` and given to `CameraResultReader` and `TelemetryCoordinator`, exactly as the CameraX repeating-capture callback does now. A result whose request included the RAW target is also packed (the fields the frame descriptor needs) and sent to the native frame loop in one small call ([engine.md](engine.md#capture-input)).
- The app owns the `CameraDevice` and session here, so it also closes them: on lifecycle stop, on rebind, and on mode switch. Closing ends the generation, as with CameraX. Queued photos keep processing. A recording in progress stops, and its file is finalized in the background after the session closes, never on the main thread ([encoding.md](encoding.md#video-encoder-audio-and-muxing)).
- The session also needs the preview surface; its lifecycle is in [preview.md](preview.md#preview-surface).
- **Losing the camera.** On `onDisconnected` (another app took it) or `onError`, the device is closed, the generation ends, a recording is finalized with what it has, and the failure is reported. RAW mode opens the camera again on the next `ON_START`, or when `CameraManager.AvailabilityCallback` reports camera 0 available while the app is in the foreground. That callback is registered only while RAW mode is active.

### The RAW stream

The session takes a list of RAW streams, each with its format, size and sensor pixel mode. The first version's list has one entry, shared by photos and video: phones usually allow only one (`REQUEST_MAX_NUM_OUTPUT_RAW`), and one stream keeps the shutter and recording instant. A second entry, for full-resolution RAW, comes later on phones that support it (see Resolution).

- **Format and size** come from `RawSettings` ([design.md](design.md#raw-settings)): `RAW_SENSOR`, `RAW10`, `RAW12` or `RAW14` (where the platform defines `ImageFormat.RAW14`), at a size camera 0 lists. The default is `RAW_SENSOR` at the largest size in the default (binned) list, the only size the first version offers. Changing either rebinds.
- **Frame rate.** The stream's minimum frame duration at that format and size (`getOutputMinFrameDuration`) sets the top of the frame rate slider ([kotlin-integration.md](kotlin-integration.md#frame-rate-slider)); the compatibility report shows it per format and size, and the later camera probe measures what a preview + RAW session actually sustains.
- **Idle.** The repeating request targets only the preview, so no RAW frames are delivered or processed. The configured stream still counts: Android limits every request in a session by the slowest configured stream, so where RAW runs at 30 fps at most, so does the preview, even while framing. Its effect on power is a device check.
- **Photo.** One capture request per frame in the set, one in the first version, targets the preview and the RAW stream ([capture.md](capture.md#photo-capture)).
- **Recording.** The repeating request has the RAW target until recording stops ([capture.md](capture.md#recording-capture)). No session rebuild, so recording starts at once.

### Camera: id 0

RAW mode opens camera id `0`, the default back camera, for photos and video, and uses it at 1×. The CameraX video mode is unchanged and keeps its lens switching.

- **One lens.** Camera 0 is usually a logical camera made of several lenses. When a session has a RAW stream, Android keeps the default lens active and doesn't switch to another, so there is one sensor, one `SensorProfile` and one RAW size. No physical camera is opened or addressed.
- **If the lens changes anyway,** the frame loop compares each result's `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID` (where reported) with the session's first one. A frame from another lens is dropped and reported, never developed with the wrong `SensorProfile`: a photo fails, and a recording counts a dropped frame.
- **Requirement.** Camera 0 is back-facing and lists the `RAW` capability and a RAW size. If not, RAW mode is unavailable, with the reason shown.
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
7. Digital gain with the ISO slider at the analog limit: the preview and the photo have the same brightness, and the RAW's own level doesn't change with the gain.
8. Ownership: switch modes both ways, then leave and return to the app in each mode; only the active mode's client appears in `adb shell dumpsys media.camera`.
9. Tap to meter hits the tapped spot in every display rotation, including upside down, and continuous AF refocuses there without a trigger.
10. Switching modes repeatedly and quickly, and leaving the app right after the shutter, leaves no open camera, no stuck photo count and no running service.
11. Preview frame rate and power while framing, with the RAW stream configured and without it.

Preview device checks are in [preview.md](preview.md#device-checks); encoding device checks are in [encoding.md](encoding.md). The frame rate in check 3 is also measured by the compatibility report's later camera probe ([../compatibility-camera-probe.md](../compatibility-camera-probe.md#sustained-raw-stream)).

