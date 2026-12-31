# Sensor Calibration

Status: current. RAW mode measures what a camera's RAW frames really contain, instead of relying only on what the phone reports. It works the same way on every phone, with no per-model rules. Related docs: [raw-mode.md](raw-mode.md) (photos and controls), [engine-android.md](engine-android.md) (native code).

## When it runs

- **At the first launch,** after the compatibility check, where RAW mode is offered and can run. The screen says what is less accurate without it, and can be put off with Not Now. It is offered once for each Android build, because a system update can change how the camera behaves, which discards the results.
- **Any time later,** with Refresh on the compatibility screen, which offers it once the check is done. The saved results stay until the new ones are finished. The RAW tab there says when each RAW format was calibrated. It calibrates the format chosen in the RAW settings.
- A result belongs to camera 0, one RAW format and one Android build. RAW mode always uses the camera's one full RAW size. Another format needs its own run.
- It needs `MANUAL_SENSOR`. Until it has run, the app uses the levels and noise the phone reports, and takes gain above `SENSOR_MAX_ANALOG_SENSITIVITY` as missing from the RAW. There is no automatic check.

The calibration switches to RAW mode for as long as it takes, waits for photos that are still being saved, and holds focus at infinity with stabilization off. Its frames go through the normal request handler, one exposure at a time. Nothing is developed or saved. Cancelling or leaving the app keeps the previous results.

## The two setups

Every exposure is two frames, so that random noise can be told from everything the two share. The ISO steps are the lowest ISO, each doubling up to the analog limit, the limit itself, each doubling above it, and the highest ISO. A doubling within 10% of the limit or the highest ISO is left out. On the S24 that is 25, 50, 100, 200, 403, 806, 1612 and 3200.

### Lens covered

| Exposure | Result |
| --- | --- |
| Each ISO step at 1/250 s | Black level, dark noise, row and column banding |
| The highest ISO at the longest shutter time | Whether light gets in, and the hot pixels |
| A quarter, half and all of the longest shutter time, lowest ISO | How black level and noise grow with time |

The longest shutter time is the camera's own, up to 2 seconds. The first two exposures come first, so an uncovered lens shows at once.

### Facing a plain, steadily lit wall

| Exposure | Result |
| --- | --- |
| Each ISO step and the next one at one shutter time | Real gain, light noise |
| Rising shutter times, at the lowest ISO that the light can clip | White level, whether brightness follows the shutter time within 5%, and a check of the noise model |
| The first exposure again | Whether anything moved |

- **Large ISO ranges:** the shutter time puts the brighter of the two ISOs at 40% of the RAW range. The ratios are multiplied together, so the whole range never has to fit in one exposure.
- **Flickering light:** the camera's own flicker detection (`STATISTICS_SCENE_FLICKER`) says whether to use whole pulses of the light, which are 1/100 or 1/120 s long. If one pulse is already too bright, the screen asks for dimmer light.
- **Changes:** two frames of one exposure, or the first and last exposure, that differ by more than 3% stop the setup.
- **Small movements** show in the noise first, because the two frames no longer match. Light's noise grows exactly with the gain, so an ISO whose `S` per gain is over 25% above the lowest one stops the setup. Each ISO but the first and last is measured twice, and the lower `S` counts. The setup waits 3 seconds after the tap, so the phone can settle.
- **The wall:** parts more than three times as bright as others stop the setup.

## Calculations

`core/calibration/frame_measurement.*` measures on the CPU: the middle half of the frame's width and height, for each place in the color filter's quad, on 16-bit values. Kotlin (`camera/calibration/`) chooses the exposures and turns the measurements into results. Signals run from 0 at black to 1 at white.

- **Real gain.** `rawIso` is the gain that is in the RAW, on the ISO scale: the lowest ISO times how much brighter the RAW became. **The missing gain** is `ISO / rawIso`. Within 5% of 1 it counts as 1.
- **Noise** has Android's form, `variance = S * signal + O`. `O` is half the variance of the difference of the two dark frames. `S` is fitted over 32 × 32 blocks of the two wall frames, with `O` fixed. A fit that is negative or not finite leaves the phone's own profile for that ISO.
- **Black level** is kept as the offset from the reported one, unless that is smaller than what the two frames differ by.
- **White level** is where most photosites stop, if that is below the reported level. Light too dim to clip the frame leaves the reported one.
- **Hot pixels** are more than ten times the dark noise above every neighbor of their color, in both frames. 10,000 or more are ignored as wrong.
- **Between measured ISOs,** values are interpolated on a log scale. Beyond them, the nearest step applies.

Measured on the S24: the RAW follows ISO up to the analog limit 403 and stops there (`rawIso` about 424, because the camera reports 417 for 403), and two runs agree within 1% on it. Each setup takes 10 to 15 seconds.

**Dynamic range,** in stops, is `log2(1 / signal)` where the signal is `k` times its own noise:

```
signal(k) = (k² · S + √(k⁴ · S² + 4 · k² · O)) ÷ 2
```

Total is `k = 1`, where shadow detail is lost, and Clean is `k = 10`. `O` here is one dark frame's variance across its photosites, which includes the fixed pattern that also hides detail. Above middle grey there are `log2(1 / 0.18)` stops plus the missing gain, and the rest is below. It is the green photosites' range. The screen calls it approximate where the rising exposures' noise differs from the model by more than 10%.

## Where the results are used

`FrameCorrection` (`camera/processing/`) works out each frame's values, and the frame contract carries them. The engine applies what it is given.

| Result | Used in |
| --- | --- |
| Missing gain | The engine's digital gain, the DNG's `BaselineExposure`, the ISO in EXIF |
| Highest ISO whose gain is all in the RAW | The top of the ISO slider, where that is below the analog limit |
| Black and white levels | The engine's normalization, unless the levels step is set to static |
| `S` and `O` | The DNG's `NoiseProfile`, and the frame contract for a later denoise |
| Hot pixels, banding, growth with time, linearity | Saved for steps that don't exist yet |

A DNG's pixels and level tags stay as the sensor and `DngCreator` wrote them.

**Not calibrated:** color, which needs a color chart, and lens shading. The phone's matrices, white balance and shading map are used.

## Code

- `camera/calibration/`: `CalibrationPlan` (exposures), `SensorCalibrator` (the two setups), `ExposureMeasurement` (fits).
- `data/calibration/`: `SensorCalibration` (results, interpolation, dynamic range), `SensorCalibrationCodec`, and `CalibrationRepository`, which keeps one document for each RAW format in `files/calibration/`.
- `ui/camera/state/CalibrationController` runs it for the camera screen, and `ui/calibration/CalibrationScreen` shows it over the preview.
- Failures the user can fix are shown on the screen. Others are reported under `CALIBRATION`, in the history only.

## Device checks

On the S24, and on a phone whose RAW includes its digital gain:

1. A fresh install runs the compatibility check, then offers the calibration once.
2. Two calibrations in a row agree within 5% on `S`, `O` and `rawIso`.
3. Uncovering the lens, moving the phone and changing the light are each detected. Leaving the app cancels.
4. Photos at one shutter time, with total ISO doubling from the analog limit up, double in developed brightness.
5. The total range matches bracketed exposures of one scene within half a stop.
6. A DNG opens at the app's own brightness in an editor that reads `BaselineExposure`.
