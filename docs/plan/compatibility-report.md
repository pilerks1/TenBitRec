# Compatibility Report: Planned Changes

Status: planned, not implemented. What the report shows today is in [../compatibility.md](../compatibility.md). Everything the first plan had that needs no camera session exists, except what is listed here. Encoder profiles, output formats, requests and sessions, guaranteed RAW combinations, the gyroscope and flash were built and removed again, because nobody needed them.

When a planned pipeline doc adds a device requirement or device check, add its report entry in the same change: here, in [raw/compatibility-encoders.md](raw/compatibility-encoders.md) for encoders, or in [compatibility-camera-probe.md](compatibility-camera-probe.md) when it has to open the camera.

## Zoom in RAW mode

| Entry | Call |
| --- | --- |
| Zoom range: the camera's range, capped where the crop reaches the encoder's smallest photo | `CONTROL_ZOOM_RATIO_RANGE`, `RawEncoderCapabilities` |
| Photo size at 1×, 2× and maximum zoom; zoom each video size allows without upscaling | Crop rules ([raw/frame-contract.md](raw/frame-contract.md#crop-geometry)) |

## Input and encoder tiers

When zero copy is built, `camera/processing/ProcessingTierSelector.kt` (new) picks the tiers from the results, and the report shows its choice. Input tiers 1 and 2 also need the result on [real camera buffers](compatibility-camera-probe.md#zero-copy-input-on-real-camera-buffers).

## Manual checks

Not in the report. The pipeline docs list them as device checks.

| Check | How | Owner |
| --- | --- | --- |
| Everything the GPU driver reports, to compare with the app | `adb shell cmd gpu vkjson` | [../engine-android.md](../engine-android.md#debugging-on-the-phone) |
| Preview buffer dataspace matches the chosen profile | `adb shell dumpsys SurfaceFlinger` | [raw/preview.md](raw/preview.md#device-checks) |
| HLG preview looks like HDR | By eye | [raw/preview.md](raw/preview.md#device-checks) |
| EXIF block valid to spec | `exiftool -validate -warning -a` on the PC | [raw/photo-output.md](raw/photo-output.md#device-checks) |
| Which frame-contract fields `DngCreator` writes | `exiftool` on a DNG | [raw/photo-output.md](raw/photo-output.md#device-checks) |
| CameraX handoffs, focus, CCT, metering, recording behavior | On device | [../camera-control.md](../camera-control.md#device-checks) |
