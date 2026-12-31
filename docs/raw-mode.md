# RAW Mode

Status: current. RAW mode has its own camera session, controls and settings. It takes photos and saves them as DNG. Recording is grayed, and the engine doesn't develop anything yet, so the algorithm and color settings change nothing. What comes next is in [plan/raw/design.md](plan/raw/design.md).

What RAW mode adds beside the CameraX video mode: who owns the camera, the Camera2 session, photos, its controls, and its settings. The native frame loop is in [engine-android.md](engine-android.md#frame-loop). The control rules both modes share are in [camera-control.md](camera-control.md).

## Availability

- **Offered** by `CameraRuntime.offersRawMode`: debug builds and the UI testbed. Release builds show no RAW button and no RAW settings.
- **`RawModeSupport`** (`camera/processing/`) reads metadata at startup, without opening a camera. RAW mode needs a 64-bit Arm phone, because of the native library, and camera 0 to face back, list the RAW capability, and have a 16-bit RAW stream with a 4:3 preview beside it. Where it doesn't, the RAW button is grayed and tapping it says why.
- **The app starts in the mode it was left in** (`AppPreferences.captureMode`). Choosing the Default preset, or deleting the selected one, goes back to CameraX. Other presets don't change the mode. If RAW mode can't run, the app starts in CameraX. When it starts in RAW mode, CameraX isn't bound, so `CameraXSessionManager.warmUp` reads the choices its settings show.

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
- **Two streams:** the preview, and RAW at its full size. The RAW stream is idle until a photo is taken. Its surface comes from the native frame loop, which is created before the camera opens and closed after it.
- **RAW format** is a RAW setting: RAW10, RAW12, RAW14 (Android 17) or Unpacked, which is 16 bits per pixel. Android has no 8-bit RAW.
  - A packed format is offered when the camera lists it at the full RAW size and its bit depth is the white level's. Otherwise it isn't in the menu. With another depth, nothing says which scale its values use, so the black and white levels might not fit.
  - The default is that packed format, or else Unpacked. On the S24 it is RAW12, which holds the sensor's full 12 bits in 25% less memory. A saved format this phone can't use runs as the default.
  - The frame loop unpacks to 16 bits, so a DNG has the same size and values either way. A change reopens the camera, once Settings closes.
- **Preview dynamic range** is a RAW setting: Auto, which is SDR, or any range whose whole session the camera accepts (SDR and HLG on the S24). The list starts as what the camera lists, and opening it removes any that don't work beside the RAW stream. A saved range the camera doesn't accept shows as Auto and runs as SDR. A change reopens the camera, once Settings closes.
- **Preview.** A `SurfaceView` (`RawPreview.kt`) at the largest 4:3 size within 1920 × 1080, with the camera's own tone mapping. The system turns the buffers upright. `surfaceDestroyed` returns only once the session has stopped using the surface. The view asks for a frame after each layout, because `SurfaceView` creates its surface just before a frame is drawn, and nothing else changes on screen while no camera runs.
- **Tap to meter** sets the AE, AF and AWB regions and nothing else: no lock, no trigger. The region is a square 15% of the shorter side of the centered 4:3 part of the active array. `applyMetering` returns once a frame uses the region. Until then, frames still report the old area as settled, and counting them would end a temporary tap as soon as AE started moving. The settle rules after that are the same as in the CameraX video mode.

## Photos

One press takes one RAW frame. `RawCaptureController` starts it, and `RawOutputCoordinator` (`camera/encoding/`) owns it from then on. The coordinator lives as long as the process, so a photo finishes after the camera screen is gone.

1. **Reserve.** The frame loop sets one of its two buffers aside. The photo button is grayed while two photos are in progress, during an exposure handoff, and until the camera is ready.
2. **Request.** `CameraControlCoordinator.capturePhoto` sends any slider change that is still waiting, then the photo. It doesn't wait for auto exposure to settle and never uses the flash. Only the RAW stream gets the frame, so the preview skips it rather than flashing at another brightness.
3. **Frame.** The native loop pairs the image with its capture result and copies the pixels.
4. **Save.** `StillDngWriter` writes a DNG with Android's `DngCreator`, using the frame's own result and the phone's orientation at the press. `DngExifSection` then adds the standard EXIF section, because `DngCreator` puts the exposure tags only where galleries and Android's media scanner don't look, and leaves out the rest. `DngPhotoTags` lists what it holds. `MediaStorageManager.createPhoto` opens the file in the RAW Photo folder, or in `DCIM/TenBitRec`, where galleries don't see it until it is complete. A file in a folder the user chose is visible while it is written. A failed file is deleted.

**Every press ends as saved or reported,** under `RAW_PHOTO`. Leaving RAW mode or the app keeps the camera open up to 1 second for a photo that was just requested. A frame that never arrives is given up after 5 seconds plus twice the slowest exposure.

**Exposure** (`RawPhotoExposure`):

- **Manual:** the ISO slider's analog ISO and the shutter as set. Digital gain is kept with the frame for the engine.
- **Auto, and shutter or ISO priority:** what the camera's AE decides, unchanged. The photo's own result says how much of its ISO is digital gain.

The phone's AE has its own slowest shutter. The S24's stops at 1/24 s and ISO 6939 in the dark, with every standard capture intent, even when each preview frame lasts 1/15 s. A slower photo needs manual exposure.

**The DNG's pixels hold the sensor's values.** Digital gain and the RAW settings don't change them. The gain is written as `BaselineExposure`, in stops, so an editor that reads it opens the photo as bright as the preview. The desktop app doesn't read it.

The preview darkens for a moment at each press that takes a photo (`ShutterFlash`).

## Controls

RAW mode has its own values for every manual control (`CameraUiState.rawControls`). `manualControlsState` and `cameraCapabilities` are always the active mode's. Switching converts nothing. Presets store RAW mode's under `recording.raw`.

- **ISO and digital gain.** `CameraCapabilities.raw` (`RawControlLimits`) is set only in RAW mode. The ISO slider is analog ISO, up to `SENSOR_MAX_ANALOG_SENSITIVITY`, and the top slider is the engine's digital gain, 0.25× to 32×.
  - In auto exposure they show the camera's total, split at the limit. Entering manual starts from that split, so brightness holds.
  - While framing, manual exposure requests analog ISO × digital gain, so the preview is as bright as the photo will be, as far as the camera goes: in manual exposure the S24 applies ISO 25 to about 6400. The photo's own request takes the analog ISO alone, so with gain below 1× the RAW can clip highlights that the preview still shows.
  - Post-RAW boost is never sent. The ISO in the statistics is what the camera reports.
- **Frame rate.** One rate, never automatic, and a maximum while framing. Full manual takes any whole rate from the one that fits the slowest shutter (7 fps on the S24) up to what the RAW and preview streams can deliver (`RawStreamCapabilities`). Otherwise only the camera's fixed rates are allowed, and leaving full manual moves to the nearest one.
- **Preview frame rate** is a RAW setting: any range the camera lists up to what the RAW stream delivers at its size. Faster ranges aren't shown. It applies to auto exposure while framing. There is no Auto. The default is the widest range (15–30 on the S24), and an unset or unusable saved value uses it too, so presets hold no phone's own value. The S24's AE aims almost a stop brighter with a variable range than with a fixed one, so by default RAW mode exposes brighter than the CameraX video mode, whose range is fixed. AE keeps the level it has until something makes it readjust. A fixed rate keeps the shutter within one frame, such as 1/30 s at 30, because a frame can't be exposed longer than it lasts. A variable range lets it go slower in the dark. When the slider is lower than the choice, the range ends at the slider instead, and stays variable where the camera lists one (on the S24 not at 24 or 15).
- **Size and aspect** are menus with one choice each: the full RAW size, and 4:3.
- **Zoom** is 1× only, so its panel is grayed. Low-light boost doesn't exist here.
- The autofocus override, optical stabilization and Wait to Lock AE come from the RAW settings. No tone curve and no other processing override is sent, because they would change only the preview.

## Buttons and settings

- **Buttons** (`PrimaryCameraActions.kt`), left to right in portrait and bottom to top in landscape, always centered as a group: Settings, Record, RAW; in RAW mode Settings, Record, Photo, CAX; while recording Pause and Stop.
- **Settings** shows each setting once, at the level it applies to, and opens on the active mode's tab. Changing tabs never changes the mode.
  - Above the CameraX and RAW tabs: the preset, the display options, and the buttons to the compatibility and diagnostics screens. This block scrolls away before the page does, and the tabs stay (`CollapsingHeaderLayout`).
  - In RAW, first what photo and video share: preview and camera. Then the Photo and Video buttons, which pin under the tabs once scrolled past, and below them that type's algorithms, color, output and storage location. Swiping there switches between the two, and from Photo on to CameraX.
  - Filter Incompatible Settings is only on the CameraX tab. A grayed RAW row shows no description.
- **`RawSettings`** (`camera/model/RawSettings.kt`) holds one set of camera values (RAW format, optical stabilization, autofocus, Wait to Lock AE), because photos and video share one session, and a separate `RawPipeline` for each: algorithms, color space, tone mapping and curve. `RawStep` lists the steps in pipeline order with their `RawAlgorithm` choices. A required step has no switch; turning any other off will skip it. `isBuilt` and `BUILT_RAW_CURVES` say what the engine has a shader for; the rest is grayed. The photo and video outputs are fixed and grayed until their encoders exist; Save DNG shows on, because a DNG is all a photo makes until then.
- Nothing reads the pipelines and outputs yet. All of it is saved in presets under `raw`, except what can't be changed. A saved algorithm or curve that isn't built takes the default.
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
5. Photos in auto and manual exposure, in every rotation, in quick succession, and with the app left or the mode changed right after the press. Each one is saved, upright, with the preview's framing, and develops in the desktop app.
6. The debug log's levels, neutral, matrices and shading gains (tag `TenBitRecEngine`) match the DNG's tags.
7. RAW12 and Unpacked photos have the same levels, and Samsung Gallery shows a DNG's camera details.
8. SDR and HLG previews both open beside the RAW stream (`adb shell dumpsys media.camera`).
