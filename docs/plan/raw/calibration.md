# RAW Mode: Sensor Calibration

Status: planned, not implemented. Nothing in this doc exists in code yet.

How the app measures what a camera's RAW frames really contain, instead of relying only on what the phone reports. It works the same way on every phone, with no per-model rules. Related docs: [color.md](color.md) (where gain is applied), [frame-contract.md](frame-contract.md) (how results reach the engine), [capture.md](capture.md) (requests), [photo-output.md](photo-output.md) (DNG).

## Two parts

| | Gain check | Full calibration |
| --- | --- | --- |
| Runs | Automatically, the first time RAW mode uses a camera | When the user starts it |
| User does | Nothing | Covers the lens, then props the phone facing a plain wall |
| Measures | Whether gain above the analog limit reaches the RAW | Gain at every ISO, noise, dynamic range, black level, white level, shutter response, hot pixels, banding |
| Needed for | Correct brightness | Denoise and frame merging |
| Built with | Photo slice (M5) | Raw denoise (`1.4`) |

A result belongs to one camera id, sensor pixel mode, RAW format and RAW size. It is discarded when `Build.FINGERPRINT` changes, because a system update can change the camera's behavior.

Both parts need `MANUAL_SENSOR`. Without it, or until a part has run, the app uses Android's reported values and a missing gain of 1.

## Missing gain

The gain the phone reports as ISO but leaves out of the RAW:

```
rawIso(ISO)      = lowest ISO × (RAW brightness at ISO ÷ RAW brightness at lowest ISO)
missingGain(ISO) = max(1, ISO ÷ rawIso(ISO))
```

RAW brightness is the mean above black at one shutter time in constant light. A missing gain within 5% of 1 counts as 1.

- **All gain is in the RAW:** `rawIso` equals ISO and the missing gain is 1.
- **Some or none of the gain above a limit is in the RAW:** `rawIso` stops following ISO, and the missing gain is what the engine adds.

Between measured ISOs, `rawIso` is interpolated on a log scale. Above the highest measured ISO, it stays at the last value.

## Gain check

1. Read `SENSOR_MAX_ANALOG_SENSITIVITY`. If it's missing, or twice the limit is outside `SENSOR_INFO_SENSITIVITY_RANGE`, skip the check.
2. Choose a shutter time that gives AE's current exposure at twice the limit, so the brighter frame doesn't clip. If the camera can't use that shutter time, try again the next time RAW mode opens.
3. Capture three RAW frames at that shutter time: at the limit, at twice the limit, then at the limit again.
4. Compare the mean of unclipped green photosites, above black.
   - **The first and third differ by more than 3%:** the light or phone moved. Discard the result and try again later.
   - **The second is about 2× the others:** the RAW includes the gain, so the missing gain is 1.
   - **The second is about 1×:** gain stops at the limit, so `rawIso = min(ISO, limit)`.
   - **Anything between:** hold the ratio measured at twice the limit until a full calibration replaces it.

The frames go through the normal request handler, one after another, and never during a recording or a queued photo. The user's controls don't change. The preview may flicker for a few frames.

## Full calibration

A guided screen opened from the RAW settings, with two setups. The user doesn't need different lighting: the app changes ISO and shutter time itself, and the light must stay constant. Autofocus, white balance and AE are locked throughout. The screen shows progress and can be cancelled, which keeps the previous result.

The ISO steps are the lowest ISO, each doubling up to the analog limit, the limit itself, each doubling above it, and the highest ISO.

### Setup 1: lens covered

| Capture | Result |
| --- | --- |
| Two frames at each ISO step, short shutter | Black level per CFA channel, black noise `O`, row and column banding |
| Two frames each at a few long shutter times, lowest ISO | Hot pixels, and how black level and noise grow with time |

A setup frame that isn't dark enough stops the step with a prompt to cover the lens.

### Setup 2: phone propped up, facing a plain, steadily lit wall

| Capture | Result |
| --- | --- |
| Two frames at each ISO step | RAW brightness per ISO, light noise `S` |
| Rising shutter times at the lowest ISO, until the frame clips | White level per CFA channel, and whether brightness follows shutter time |

- **Large ISO ranges:** each ISO step is compared with the next at one shutter time, chosen so the brighter of the two stays under half of the RAW range. The ratios are multiplied together, so the whole range never has to fit in one exposure.
- **Flickering lights:** shutter times are multiples of 1/20 s where the light allows, which covers whole cycles of both 50 Hz and 60 Hz lighting. If the wall is too bright for that, the screen asks for dimmer light.
- **Movement:** the first capture is repeated at the end. If the two differ by more than 3%, the screen asks the user to run the setup again.
- **Uneven walls:** measurements use the same central region in every frame, before lens shading correction, and only photosites that aren't clipped.

### Calculations

The noise model has Android's form, `variance = S · signal + O`, per CFA channel, with the signal normalized to 0–1 between black and white.

- **`O`:** half the variance of the difference between the two dark frames at one ISO.
- **`S`:** the slope of half the difference variance against the mean, over small blocks of the two wall frames, with `O` fixed. Subtracting two frames removes wall texture and fixed patterns.
- **Between steps:** `S` and `O` are interpolated by `rawIso`, not by the reported ISO, so they stay constant where the RAW does.
- **Black level:** stored as the offset between the measured level and the reported dynamic level. It's added to each frame's dynamic level only where it is larger than the measurement's own error.
- **White level:** the lower of the reported level and the measured clipping level.
- **Hot pixels:** photosites far above their same-color neighbors in both long dark frames.

A fit that is negative, not finite or doesn't match its points is rejected, and that value stays as Android reports it.

### Dynamic range

Calculated per ISO step from the results above, with no extra captures. Signal and noise are equal where detail is lost, and the range runs from there up to clipping:

```
signal(k) = (k² · S + √(k⁴ · S² + 4 · k² · O)) ÷ 2     signal that is k times its own noise
range(k)  = log2(1 ÷ signal(k))                       in stops
```

| Result | `k` | Meaning |
| --- | --- | --- |
| Total range | 1 | Down to where shadow detail is lost to noise |
| Clean range | 10 | Down to where shadows still look clean at full size |

- **`O` here comes from a single dark frame,** measured across its photosites without the hot pixels. It then includes banding and fixed patterns, which subtracting two frames removes but which still hide shadow detail.
- **Around middle grey:** with grey developed from 18% of the range, highlights have `log2(1 ÷ 0.18) + log2(digital gain)` stops above it, and shadows have the rest of the range below it. Digital gain moves the split and never changes the total.
- **Check:** the rising shutter times in setup 2 measure signal and noise directly at many levels. Where they differ from the model by more than 10%, the range is shown as approximate.
- **Shown** on the calibration's result screen as a table: each ISO step with its total range, clean range, and stops above and below middle grey at 1× digital gain. Green is used, because it carries most of the detail.

This is the sensor's range for each photosite. Lens flare lowers it, while denoise, frame merging and viewing at a smaller size raise it.

## Where the results are used

| Result | Used in |
| --- | --- |
| Missing gain | Part of the digital gain ([capture.md](capture.md#iso-and-digital-gain)), multiplied into `s_exp` in stage `3.1` for each frame. Never applied earlier, so clipping, denoise and merging work on real sensor values |
| Highest ISO whose gain is all in the RAW | The top of the ISO slider ([capture.md](capture.md#iso-and-digital-gain)) |
| `rawIso` | The exposure ratio between merged frames ([temporal-denoise.md](temporal-denoise.md#core-warping--exposure-rules-shared)), and the split between real ISO and the app's gain in the later App AE |
| `S` and `O` | Denoise, merge rejection and demosaic thresholds, in place of `SENSOR_NOISE_PROFILE` |
| Black and white levels | Stage `1.1` |
| Hot pixels | Stage `1.2`, with `STATISTICS_HOT_PIXEL_MAP` |
| Banding | Row and column noise removal, when it is built |

- **DNG:** pixels are untouched. `BaselineExposure` holds `log2(digital gain)` and `NoiseProfile` holds the calibrated `S` and `O` ([photo-output.md](photo-output.md#dng-platform-dngcreator)).
- **Highlights:** added gain moves more of the sensor's range above 1.0, which the first version's hard clip in `4.1` cuts off. The highlight shoulder in `4.1` is what keeps it.

## Not calibrated

- **Color:** it needs a color chart, so the phone's color matrices and white balance are used.
- **Lens shading:** the phone's map is applied as reported.
- **Middle grey:** a camera measures brightness, not how reflective a surface is. Metering assumes a target brightness and offers tap to meter and exposure compensation.

## Code

- **Kotlin** runs the captures through the existing request handler, shows the screen, and stores results. The results and their `Codec` are a new `data/calibration/` package.
- **C++** does the measuring on the CPU, in `engine/core/calibration/`. RAW frames are already native, so only the resulting numbers cross JNI. It uses no GPU and no shaders.
- **Frame contract:** each `FrameDescriptor` carries its digital gain, and its noise and levels after calibration. The engine applies what it is given and never looks up a calibration.

## Device checks

On the S24, and on a phone whose RAW includes its digital gain:

1. Photos at one shutter time, with ISO doubling from the analog limit to the maximum, double in developed brightness each time.
2. The gain check and a full calibration agree on the missing gain.
3. Two full calibrations in a row agree within 5% on `S`, `O` and `rawIso`.
4. Moving the phone, changing the light and uncovering the lens are each detected.
5. The total range matches a backlit step chart, or bracketed exposures of one scene, within half a stop.
6. A saved DNG opens at the same brightness as the app's own photo in a RAW editor that reads `BaselineExposure`.
