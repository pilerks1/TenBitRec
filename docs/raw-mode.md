# RAW Mode

Status: current. RAW mode has its own camera session, controls and settings. It takes photos, develops them on the GPU and saves them as 8-bit HEIC, with a DNG beside it when asked for. Recording is grayed. What comes next is in [plan/raw/design.md](plan/raw/design.md).

What RAW mode adds beside the CameraX video mode: who owns the camera, the Camera2 session, photos, its controls, and its settings. The native frame loop is in [engine-android.md](engine-android.md#frame-loop). The control rules both modes share are in [camera-control.md](camera-control.md).

## Availability

- **Offered** in every build (`CameraRuntime.offersRawMode`).
- **`RawModeSupport`** (`camera/processing/`) reads metadata at startup, without opening a camera. RAW mode needs a 64-bit Arm phone, because of the native library, and camera 0 to face back, list the RAW capability, and have a 16-bit RAW stream with a 4:3 preview beside it. It also needs a hardware HEIC encoder that takes a full-size photo. Where something is missing, the RAW button is grayed and tapping it says why.
- **Anything else shows by trying.** An engine that can't start on this GPU shows on the first entry to RAW mode: the app goes back to CameraX, and the button is grayed with the reason until the app restarts. The compatibility report's [photo test](compatibility.md#tests) turns nothing off. Until it has a result, the engine places color samples on the left, which is HEVC's default.
- **The app starts in the mode it was left in** (`AppPreferences.captureMode`). RAW mode is remembered only once its camera session has started. Choosing the Default preset, or deleting the selected one, goes back to CameraX. Other presets don't change the mode. If RAW mode can't run, the app starts in CameraX. When it starts in RAW mode, CameraX isn't bound, so `CameraXSessionManager.warmUp` reads the choices its settings show.

## Who owns the camera

**The active mode owns the camera completely.** `CameraXSessionManager` and `Camera2RawSessionManager` both implement `CameraSessionManager` (`camera/control/`). Binding is each one's own, because their configurations differ. An inactive manager holds no camera, session, lifecycle observer, saved request or attachment to `CameraControlCoordinator`.

`CameraBindingController.switchCamera` runs one handover at a time:

1. The old manager's `deactivate()` gives up everything that could reopen the camera, then waits up to 3 seconds for the close.
2. **Android's own signal confirms the close.** CameraX reports `CLOSED` when it stops using the camera, about a second before it lets go of it, so `CameraManager.awaitAvailable` waits until Android lists the camera as free. RAW mode waits for `CameraDevice.StateCallback.onClosed`.
3. The newest capture mode becomes the owner and opens. A change made during a handover is picked up here.

If the close isn't confirmed, nothing opens, the failure is reported, and changing the mode again retries. Switching takes about 1.5 seconds from CameraX and well under one from RAW mode. A recording blocks it.

## Session

`camera/direct/`:

| File | Does |
| --- | --- |
| `Camera2RawSessionManager.kt` | Opens the camera exactly while RAW mode is active, the app is started and the preview surface exists. One session closes fully before the next opens |
| `CameraConnection.kt` | One opening of the camera, from the request until Android confirms the close |
| `RawSessionFactory.kt`, `RawPreviewRanges.kt` | Build the session's two streams, and ask the camera which dynamic ranges the preview can use beside RAW |
| `RawRequestBuilder.kt` | Builds complete preview and photo requests: RAW mode's base values, then the app's overrides, then the metering regions |
| `RawCaptureCallback.kt` | Sends photo results and failures to the frame loop, and the preview's results to telemetry |
| `Camera2RequestBackend.kt` | The only code that submits RAW-mode requests. It rebuilds the whole request every time |

- State lives on the main thread, and Camera2 calls run on the `RawCamera` thread.
- **Losing the camera** ends the session and is reported. If another app took it, RAW mode reopens once it is free. After any other error the user leaves RAW mode or the app and returns.
- **Two streams:** the preview, and RAW at its full size. The RAW stream is idle until a photo is taken. The engine is started first, which compiles its shaders the first time. The RAW surface comes from the native frame loop, which is created before the camera opens and closed after it.
- **RAW format** is a RAW setting: RAW10, RAW12, RAW14 (Android 17) or Unpacked, which is 16 bits per pixel. Android has no 8-bit RAW.
  - A packed format is offered when the camera lists it at the full RAW size and its bit depth is the white level's. Otherwise it isn't in the menu. With another depth, nothing says which scale its values use, so the black and white levels might not fit.
  - The default is that packed format, or else Unpacked. On the S24 it is RAW12, which holds the sensor's full 12 bits in 25% less memory. A saved format this phone can't use runs as the default.
  - A DNG has the same size and values either way, because the frame loop unpacks a 16-bit copy for it. A change reopens the camera, once Settings closes.
- **Preview dynamic range** is a RAW setting: Auto, which is SDR, or any range whose whole session the camera accepts (SDR and HLG on the S24). The list starts as what the camera lists, and opening it removes any that don't work beside the RAW stream. A saved range the camera doesn't accept shows as Auto and runs as SDR. A change reopens the camera, once Settings closes.
- **Preview.** A `SurfaceView` (`RawPreview.kt`) at the largest 4:3 size within 1920 × 1080, with the camera's own tone mapping. The system turns the buffers upright. `surfaceDestroyed` returns only once the session has stopped using the surface. The view asks for a frame after each layout, because `SurfaceView` creates its surface just before a frame is drawn, and nothing else changes on screen while no camera runs.
- **Tap to meter** sets the AE, AF and AWB regions and nothing else: no lock, no trigger. The region is a square 15% of the shorter side of the centered 4:3 part of the active array. `applyMetering` returns once a frame uses the region. Until then, frames still report the old area as settled, and counting them would end a temporary tap as soon as AE started moving. The settle rules after that are the same as in the CameraX video mode.

## Photos

One press takes one RAW frame. `RawCaptureController` reads the settings at that moment into a `RawPhotoJob`, and `RawOutputCoordinator` (`camera/encoding/`) owns it from then on. The coordinator lives as long as the process, so a photo finishes after the camera screen is gone.

1. **Reserve.** The frame loop takes the photo's memory from the engine. The photo button is grayed while the [queue](#photo-queue) has no room, during an exposure handoff, and until the camera is ready.
2. **Request.** `CameraControlCoordinator.capturePhoto` sends any slider change that is still waiting, then the photo. It doesn't wait for auto exposure to settle and never uses the flash. Only the RAW stream gets the frame, so the preview skips it rather than flashing at another brightness.
3. **Frame.** The native loop pairs the image with its capture result, copies the pixels, and has the engine develop them ([engine-android.md](engine-android.md#frame-loop)).
4. **HEIC.** `RawPhotoWriter` encodes the image as soon as it is developed ([HEIC writer](#heic-writer)). The encoder is started at the press, because that takes 0.1 to 0.2 seconds, and waits for the photo. It is turned off when the photo is done, also when capturing or developing fails. Two encoders run at once, and later photos wait for one, in order. On the S24, about 0.4 seconds pass from the press to the saved file, about 0.25 of them until the camera delivers the frame.
5. **DNG,** when Save DNG is on, at the same time. `StillDngWriter` writes it with Android's `DngCreator`, using the frame's own result and the phone's orientation at the press. `DngExifSection` then adds the standard EXIF section, because `DngCreator` puts the exposure tags only where galleries and Android's media scanner don't look, and leaves out the rest. `PhotoExifTags` lists what it holds.

Both files have the name of the press's time, with a number for a second photo in the same second. One can fail without losing the other. `MediaStorageManager.createPhoto` opens each in the RAW Photo folder, or in `DCIM/TenBitRec`, where galleries don't see it until it is complete. A file in a folder the user chose is visible while it is written. A failed file is deleted.

**Every press ends as saved or reported:** under `RAW_PROCESSING` when developing failed, `GPU_DEVICE_LOST` when the GPU was reset, and otherwise `RAW_PHOTO`. Leaving RAW mode or the app keeps the camera open up to 1 second for a photo that was just requested. A frame that never arrives is given up after 5 seconds plus twice the slowest exposure.

**Exposure** (`RawPhotoExposure`):

- **Manual:** the ISO slider's analog ISO and the shutter as set. The engine applies the digital gain.
- **Auto, and shutter or ISO priority:** what the camera's AE decides, unchanged. The photo's own result and the [calibration](calibration.md) say how much of its ISO isn't in the RAW, which the engine adds.

The phone's AE has its own slowest shutter. The S24's stops at 1/24 s and ISO 6939 in the dark, with every standard capture intent, even when each preview frame lasts 1/15 s. A slower photo needs manual exposure.

**The DNG's pixels hold the sensor's values.** Digital gain and the photo settings don't change them. The gain is written as `BaselineExposure`, in stops, so an editor that reads it opens the photo as bright as the preview. The desktop app doesn't read it.

The preview darkens for a moment at each press that takes a photo (`ShutterFlash`).

### Photo queue

`RawPhotoQueue` (`camera/processing/`) counts every photo from the press until its files are saved or its failure is reported.

- **Limit.** A photo is accepted while everything fits in 5% of the phone's memory. `RawPhotoMemory` estimates what that is: per photo its RAW, its image and the DNG's 16-bit copy, and shared by all the camera's six RAW buffers, the engine's mosaic and two encoder inputs. On the S24 in RAW12, that is five photos, or three with Save DNG on. At most four may wait for their frame.
- **Low memory.** While Android reports it, no photo is added to those in progress. The state is read with every change to the queue.
- **An empty queue always takes a photo,** also on a phone where the estimate leaves no room. So the button never stays gray because of the queue.
- **Leaving the app.** `RawProcessingService`, a foreground service, runs while photos are in progress, so Android keeps the process. It starts with the first press, while the app is still in front, and ends itself. Its type is `mediaProcessing` from Android 15 and `dataSync` before. Its notification counts the photos, but shows only if the user allowed notifications in Android's settings, because the app doesn't ask.
- **Android's time limit** for such services stops it. That is reported as `RAW_BACKGROUND`, photos in progress go on while the process lives, and new ones are refused until the queue is empty. A service that Android doesn't let start is reported the same way.
- Swiping the app away can still end the process, and photos in progress are lost.

## HEIC writer

`camera/encoding/` writes the finished image as an 8-bit HEIC, for photos and for the compatibility check.

- **`RawEncoderCapabilities`** finds the phone's hardware HEIC encoder. Software encoders are never used. Its alignment decides the photo's size: the RAW size, cut down to a multiple of it. The engine, the size menu, the output check and the encoder all use that one size.
- **`StillHeifEncoder`** gives the whole image to `MediaCodec`, which cuts it into tiles itself, and `MediaMuxer` writes the file. `YuvImage` copies the pixels row by row, because encoders pad their buffers, and one value at a time where the encoder's color values are in another order. Quality uses the encoder's constant quality mode. It is always sent, because the S24's encoder uses 100 when it is left out. Without that mode, it is a bitrate of up to a quarter of the uncompressed size. A photo that takes over 10 seconds to encode fails; waiting for the camera doesn't count. If the camera cropped the frame to another size than expected, a new encoder is started for it.
- **Rotation** is written twice, as Samsung's own camera does: as HEIF `irot`, which HEIF readers follow, and as the EXIF orientation. Samsung Gallery and Android's media database read only the EXIF one.
- **Color tag.** `MediaMuxer` can leave out the main image's `colr` box, as on the S24. `HeifColorTag` then adds it. The box that describes the file is the last one, so no image data moves; where it isn't last, the photo fails.
- **EXIF (an approved exception to the platform-API rule in `AGENTS.md`).** `StillExifBuilder` builds the block from `PhotoExifTags`. Its ISO is the total: analog ISO times digital gain. `MediaMuxer` has no public method for EXIF, but takes it as a sample with the buffer flag `16` (`MediaCodec.BUFFER_FLAG_MUXER_DATA`, a hidden constant). Jetpack's `HeifWriter` does the same. It is the only hidden constant in the app.

## Controls

RAW mode has its own values for every manual control (`CameraUiState.rawControls`). `manualControlsState` and `cameraCapabilities` are always the active mode's. Switching converts nothing. Presets store RAW mode's under `recording.raw`.

- **ISO and digital gain.** `CameraCapabilities.raw` (`RawControlLimits`) is set only in RAW mode. The ISO slider is analog ISO, up to `SENSOR_MAX_ANALOG_SENSITIVITY`, and the top slider is the engine's digital gain, 0.25× to 32×.
  - In auto exposure they show the camera's total, split at the limit. Entering manual starts from that split, so brightness holds.
  - While framing, manual exposure requests analog ISO × digital gain, so the preview is as bright as the photo will be, as far as the camera goes: in manual exposure the S24 applies ISO 25 to about 6400. The photo's own request takes the analog ISO alone, so with gain below 1× the RAW can clip highlights that the preview still shows.
  - Post-RAW boost is never sent. The ISO in the statistics is what the camera reports.
- **Frame rate.** One rate, never automatic, and a maximum while framing. Full manual takes any whole rate from the one that fits the slowest shutter (7 fps on the S24) up to what the RAW and preview streams can deliver (`RawStreamCapabilities`). Otherwise only the camera's fixed rates are allowed, and leaving full manual moves to the nearest one.
- **Preview frame rate** is a RAW setting: any range the camera lists up to what the RAW stream delivers at its size. Faster ranges aren't shown. It applies to auto exposure while framing. There is no Auto. The default is the widest range (15–30 on the S24), and an unset or unusable saved value uses it too, so presets hold no phone's own value. The S24's AE aims almost a stop brighter with a variable range than with a fixed one, so by default RAW mode exposes brighter than the CameraX video mode, whose range is fixed. AE keeps the level it has until something makes it readjust. A fixed rate keeps the shutter within one frame, such as 1/30 s at 30, because a frame can't be exposed longer than it lasts. A variable range lets it go slower in the dark. When the slider is lower than the choice, the range ends at the slider instead, and stays variable where the camera lists one (on the S24 not at 24 or 15).
- **Size and aspect** are menus with one choice each: the photo size, and 4:3.
- **Zoom** is 1× only, so its panel is grayed. Low-light boost doesn't exist here.
- The autofocus override, optical stabilization and Wait to Lock AE come from the RAW settings. No tone curve and no other processing override is sent, because they would change only the preview.

## Buttons and settings

- **Buttons** (`PrimaryCameraActions.kt`), left to right in portrait and bottom to top in landscape, always centered as a group: Settings, Record, RAW; in RAW mode Settings, Record, Photo, CAX; while recording Pause and Stop.
- **Settings** shows each setting once, at the level it applies to, and opens on the active mode's tab. Changing tabs never changes the mode.
  - Above the CameraX and RAW tabs: the preset, the display options, and the buttons to the compatibility and diagnostics screens. This block scrolls away before the page does, and the tabs stay (`CollapsingHeaderLayout`).
  - In RAW, first what photo and video share: preview and camera. Then the Photo and Video buttons, which pin under the tabs once scrolled past, and below them that type's algorithms, color, output and storage location. Swiping there switches between the two, and from Photo on to CameraX.
  - Filter Incompatible Settings is only on the CameraX tab. A grayed RAW row shows no description.
- **`RawSettings`** (`camera/model/RawSettings.kt`) holds one set of camera values (RAW format, optical stabilization, autofocus, Wait to Lock AE), because photos and video share one session, and a separate `RawPipeline` for each: algorithms, color space, tone mapping and curve. `RawStep` lists the steps in pipeline order with their `RawAlgorithm` choices. A required step has no switch; turning any other off will skip it. `isBuilt` and `BUILT_RAW_CURVES` say what the engine has a shader for; the rest is grayed. A photo's quality (1 to 100; by default the one Android lists for the phone's encoder, 80 on the S24) and Save DNG (off by default) can be changed; its format and bit depth are fixed. The video output is fixed and grayed until its encoder exists.
- A photo uses its pipeline's levels, lens shading and highlights steps and its grey point. The other steps have one way to run. Nothing reads the video pipeline yet. All of it is saved in presets under `raw`, except what can't be changed. A saved algorithm or curve that isn't built takes the default.
- White balance has no row, because the WB and TINT controls own it.
- **Display options** (Respect Display Cutouts, Force Display SDR, Dynamic Color) are app-wide. They are kept in `AppPreferences`, never in presets.
- **RAW preview** settings are its source, its dynamic range and its frame rate. The source is the camera's own processing (ISP), grayed until there is another. The resolution has no setting.
- **Storage.** CameraX video, RAW photos and RAW video each have their own folder, kept in `AppPreferences` and starting at the default one, so photos can stay on the phone while video goes to an external drive. Save Storage Location puts all three in the preset. A preset without RAW folders leaves the current ones.

## Device checks

On the Samsung S24 / Android 17:

1. Switch modes both ways, quickly and repeatedly, and leave and return in each mode. Only the active mode's client appears in `adb shell dumpsys media.camera`, and none after leaving.
2. The preview is upright and smooth in every rotation, and tap to meter hits the tapped spot in each.
3. Every control, and each exposure handoff. With ISO at the limit, brightness doesn't change when entering manual.
4. CameraX records after coming back from RAW mode.
5. Photos in auto and manual exposure, in every rotation, in quick succession, and with the app left or the mode changed right after the press. Each one is saved, upright, with the preview's framing and brightness, and its DNG develops to the same image in the desktop app.
6. The debug log's levels, neutral, matrices and shading gains (tag `TenBitRecEngine`) match the DNG's tags.
7. RAW12 and Unpacked photos have the same levels, and Samsung Gallery shows a DNG's camera details.
8. SDR and HLG previews both open beside the RAW stream (`adb shell dumpsys media.camera`).
9. Quick presses until the photo button grays, then Home: every photo is saved, and `adb shell dumpsys meminfo` shows the graphics memory freed.
10. Every photo setting changes the photo, and HEICs open in Samsung Gallery and Google Photos.
11. On a phone with a manual white balance (the S24 has none): the photo follows it as the preview does. The engine uses the neutral the camera reports, so if that doesn't follow, it must use the reported gains instead.
