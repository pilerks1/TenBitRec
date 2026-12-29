# App Auto Exposure and White Balance

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../camera-control.md](../camera-control.md).

The app's own auto exposure (App AE) and auto white balance (App WB), for the CameraX video mode and RAW mode. Each is a setting of its own, and either can be on without the other. The camera's AE and AWB stay the default.

## Structure

Measuring, deciding and applying are separate. Only measuring and applying differ between the modes:

| Step | CameraX video mode | RAW mode |
| --- | --- | --- |
| Measure | Kotlin, on a small `ImageAnalysis` frame | C++, on a sparse sample of the RAW frame |
| Decide | Kotlin, shared | Kotlin, shared |
| Apply exposure | Camera2 overrides, through `CameraControlCoordinator` | The same, plus the engine's digital gain |
| Apply white balance | `COLOR_CORRECTION_GAINS` and `COLOR_CORRECTION_TRANSFORM` | The engine's neutral, plus the same Camera2 keys for the ISP preview |

The decision code reads `FrameStatistics` only, never pixels, and doesn't know which mode it serves. In RAW mode no RAW pixel is read in Kotlin.

| Code | Contents |
| --- | --- |
| `camera/model/FrameStatistics.kt` | The statistics both modes produce |
| `camera/control/AppAutoExposure.kt` | Statistics and limits in, exposure out |
| `camera/control/AppAutoWhiteBalance.kt` | Statistics in, neutral, gains and transform out |
| `camera/camerax/CameraXFrameStatistics.kt` | The analyzer: `ImageAnalysis` frame to `FrameStatistics` |
| `engine/core/metering/` | RAW sampling, with no Android headers |

`camera/control/` is the package the RAW mode work also uses ([existing-code.md](existing-code.md#new-packages)); whichever is built first creates it.

## `FrameStatistics`

One small object per measured frame:

- Camera session generation and sensor timestamp.
- **Exposure:** exposure time × the gain really in the measured values. For CameraX frames that is ISO × post-RAW boost ÷ 100. For RAW frames it is `rawIso` ([raw/calibration.md](raw/calibration.md#missing-gain)), without boost or digital gain, because neither is in the RAW.
- **A grid of cells,** about 32 × 24. Each has the mean linear R, G and B of its unclipped samples, and the fraction of its samples that clipped.
- **A log2 luminance histogram** of about 256 bins.

Values are linear sensor RGB, with black at 0, sensor clip at 1, and white balance not applied. Changing the curve, the gains or the digital gain therefore never changes what is measured.

Every frame is matched to its own capture result by sensor timestamp, because a new request takes a few frames to appear. A frame with no matching result, or from an earlier generation, is dropped.

## Measuring

### CameraX video mode

`CameraXSessionFactory` adds an `ImageAnalysis` use case while App AE or App WB is on: `YUV_420_888`, about 640 × 480 at the recording's aspect ratio, with `STRATEGY_KEEP_ONLY_LATEST`. It is SDR 8-bit even when the preview and video are HDR, which is enough because each value is an average of many pixels. Turning the first of the two on, or the last one off, rebinds.

The analyzer runs on one background executor owned by `CameraXSessionManager`. It measures every second or third frame, closes the image at once, and keeps a short history of capture results to match against. For each sampled pixel it undoes the ISP's steps in reverse order, using the values in that frame's result:

1. Y'CbCr to R'G'B', with the matrix and range of the image's data space.
2. The tone curve, with the inverse of `TONEMAP_CURVE`.
3. The color transform, with the inverse of `COLOR_CORRECTION_TRANSFORM`.
4. The white balance, by dividing by `COLOR_CORRECTION_GAINS`.

A sample near the top or bottom of the 8-bit range counts as clipped.

### RAW mode

After a frame is paired, the native frame loop calls the engine's sampler, which reads about 1 in 64 Bayer quads (about 50,000 at 12.5 MP) directly from the RAW buffer. It reads every RAW format RAW mode offers, subtracts the black level, scales by the white level, and corrects each cell with the lens shading map. Clipping is tested on the raw values, before any correction. No GPU work is involved, so statistics don't wait for developing.

The result goes to Kotlin in a small direct buffer from a reused pool, through the engine's one callback ([raw/native-code.md](raw/native-code.md#kotlin-side)). When every buffer is in use, that frame's statistics are skipped. The frame loop never waits for Kotlin, so a slow or paused Kotlin thread delays an exposure update and never drops a frame.

RAW frames arrive continuously only during a recording. Before one, and before a photo, every Nth preview request also targets the RAW stream, so metering uses the same sensor data throughout. These frames are measured and closed, and never developed.

## Deciding

Both classes are plain Kotlin with no camera calls. They keep only their smoothing state, and restart it when the generation changes.

### App AE

- **Metering:** log-average luminance of the cells, `exp(mean(log(max(Y, ε))))`, weighted as center, spot or matrix. A tap raises the weight of the cells around it, in place of `CONTROL_AE_REGIONS`.
- **Target:** the average lands on the AE grey point in `GammaSettings` where a curve is active, moved by the EV control. An optional highlight limit lowers exposure until no more than a set share of the histogram clips (ETTR).
- **Smoothing:** no change inside a deadband of ±0.05–0.1 EV, and a maximum step per update, so exposure moves smoothly and doesn't hunt. The correction is computed from the exposure of the measured frame, not the last requested one.
- **Splitting the total:** shutter first, up to the user's limit and never longer than the frame interval (in RAW mode that applies only while recording), then analog ISO up to `SENSOR_MAX_ANALOG_SENSITIVITY`, then the remaining gain: higher ISO in the CameraX video mode, the engine's digital gain in RAW mode ([raw/capture.md](raw/capture.md#iso-and-digital-gain)).
- **Flicker:** the shutter is kept to multiples of 1/100 s or 1/120 s, following `STATISTICS_SCENE_FLICKER`, which the camera reports with its own AE off. When the light needs a shutter shorter than one multiple, exposure wins and flicker may show.
- **Priority:** with ISO or shutter set by the user, App AE solves for the other one. This needs no `CONTROL_AE_PRIORITY_MODE`, so it works below API 36.

### App WB

- **Input:** the cell averages, without clipped cells and deep shadows.
- **Estimate:** one of Grey World, Shades of Grey (Minkowski, `p = 6`), Grey Edge, or weighted voting along the Planckian and daylight loci. The distance from the locus (Duv) is limited, so a scene of one color doesn't pull the balance far off.
- **Smoothing:** in mireds and Duv, with a deadband, and a reset on a scene cut.
- **Output:** the neutral, its gains (normalized so the lowest is 1), and the color transform for that light, interpolated from the camera's two reference illuminants. Gains and transform always change together.

## Applying

- **One writer.** Results go to `CameraControlCoordinator`, which holds them apart from the user's controls and merges them whenever it builds overrides. They follow the same rules as slider changes: 33 ms coalescing, no submission when nothing changed, and the same failure handling. They never change `CameraUiState`, settings or presets. The sliders show the values in effect from telemetry, as they do for the camera's AE.
- **Request keys.** App AE sends what full manual exposure sends today, including `CONTROL_AE_MODE_OFF`. App WB sends `CONTROL_AWB_MODE_OFF`, `COLOR_CORRECTION_MODE_TRANSFORM_MATRIX`, the gains and the transform. `CameraRequestCompiler` compiles both.
- **Turning on.** App AE starts from the camera's current exposure through the existing exposure handoff. App WB starts from the gains and transform the camera used while AWB was locked, as [../camera-control.md](../camera-control.md#exposure-handoffs) requires for gains. Brightness and color don't jump. Turning either off releases its overrides.
- **During a handoff** both pause, then restart from its final values.
- **User controls win.** Full manual exposure pauses App AE, and manual CCT/tint pauses App WB.
- **RAW mode.** The neutral travels as a tag on the capture request and comes back with that frame's result, like the digital gain, so each frame is developed with its own white balance. A photo uses the values in effect at the press.

While App AE is on, the camera's AE features don't apply: low-light boost is withdrawn, as for manual exposure, and tap to meter sends the camera only the autofocus region. While App WB is on, the AWB region isn't sent either.

## Availability

A setting that can't work is grayed with the reason, per the app-wide policy ([../app-structure.md](../app-structure.md#settings-and-compatibility-policy)), and the camera's AE or AWB is used.

| Needs | App AE | App WB |
| --- | --- | --- |
| `MANUAL_SENSOR` | Yes | No |
| `MANUAL_POST_PROCESSING` | CameraX video mode | Yes |
| `TONEMAP_CURVE`, `COLOR_CORRECTION_GAINS` and `COLOR_CORRECTION_TRANSFORM` in results | CameraX video mode | CameraX video mode |
| Preview, video and `ImageAnalysis` accepted together | CameraX video mode | CameraX video mode |

The last row depends on resolution, frame rate, stabilization and dynamic range, because the phone must allow an SDR stream beside the HDR ones. `CameraXSessionFactory` tests it with `isSessionConfigSupported` on the same session it binds, for both the bind and the compatibility scan.

## Order of work

1. **Check the S24:** which dynamic ranges, resolutions and frame rates accept the third stream, and whether the SDR stream follows the reported tone curve and transform.
2. **CameraX video mode:** `FrameStatistics`, the analyzer, App AE, then App WB.
3. **RAW mode,** after the video slice ([raw/design.md](raw/design.md#milestones)): the sampler, the RAW metering frames before a capture, and the neutral tag.

## Device checks

- Statistics from the same scene stay the same when the curve, gains or ISO/shutter split change.
- CameraX and RAW statistics of the same scene agree closely enough to share one tuning.
- Exposure and color settle without hunting or visible steps, in steady light, when panning, and when a light is switched on.
- No banding under 50 Hz and 60 Hz light.
- The app's interpolated transform against the camera's own under the same light.
- Turning each one on and off, during a recording too, causes no jump.
- No added frame drops, and the effect on temperature over a 10-minute recording.

## To be decided

- The white balance estimator, and the metering weights, damping and highlight limit.
- How often RAW metering frames are taken outside a recording, by their effect on preview smoothness and power.
- Where the two settings and the metering mode appear in the UI.
