# Changes to Existing Code (RAW mode)

Status: planned, not implemented. Nothing in this doc exists in code yet except what it marks as existing, and the engine, its bridge in the app and the desktop app ([../engine.md](../engine.md), [../engine-android.md](../engine-android.md)); the current structure and control rules are in [../app-structure.md](../app-structure.md) and [../camera-control.md](../camera-control.md). When each change lands, rewrite the current doc to describe it and remove it here.

How today's code changes as the rest of RAW mode arrives: which packages it goes to. The RAW-mode design itself is in [raw/design.md](raw/design.md).

## New packages

These packages do not exist yet, except the ones marked as existing, which gain the listed work.

| Future work | Package |
| --- | --- |
| The app's own AE and WB ([app-ae-wb.md](app-ae-wb.md)) | `camera/control/` (exists) |
| Encoding and file output hand-off: photos (HEIC, DNG, EXIF) and video (video encoder, audio, muxing) | `camera/encoding/` (exists) |
| Frame-contract packing, engine and frame-loop control, tier selection, foreground service | `camera/processing/` (exists) |
| Native frame loop | `app/src/main/cpp/android/` (exists) |

## Names that stay

These serve both pipelines or video only, and keep their names: `camera/camera2/` (the Camera2 vocabulary both pipelines use: catalog, capabilities, compiler, overrides, results), `CameraBindingController` and the other controllers (they serve both modes), `RecordingSettings.kt` and `RecordingSettingsSections.kt` (video only).
