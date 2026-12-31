# Compatibility Report

Status: current. What the compatibility screen shows, where each value comes from, and the tests behind it. What the app does with the report (settings filter, required scans) is in [app-structure.md](app-structure.md#settings-and-compatibility-policy). What only live camera frames could tell is planned in [plan/compatibility-camera-probe.md](plan/compatibility-camera-probe.md).

When a pipeline doc adds a device requirement or device check, add its report entry here, or to [plan/compatibility-report.md](plan/compatibility-report.md) if the pipeline is planned, in the same change.

- **Code:** `data/compatibility/`: `CompatibilityScanner` (runs the scan), `CompatibilityRepository` (the one shared report and its state, one scan at a time, created by `TenBitRecApplication`), `CompatibilityFilter` (lookups for settings), one collector for each group of tables, `ReportFormatting` (what they share), `CompatibilityReport` (model), `CompatibilityReportCodec` (saved JSON). `ui/compatibility/`: `CompatibilityScreen`, `CompatibilityScanProgress` (shared progress and the required-scan dialog), and `CompatibilityViewModel`. `ui/camera/state/CompatibilityRules.kt` applies the filter to the camera settings.
- **No camera session is opened.** The scan asks Android, the encoders and the GPU driver, and tests made-up images. Constructing a use case never attaches it to a camera. The CameraX session of the camera screen can stay bound meanwhile.
- **The whole report is saved** with its environment key and times; the screen shows neither. It takes about 15 seconds on the S24. Values that change while the app runs are labeled "at the Check". Raise `SCAN_RULES_VERSION` in `CompatibilityScanner` when changed scan code could give the same phone different results or table text.
- **Progress** has two parts, each with a bar and a count: Capabilities (the tables, test photos and zero-copy tests) and Combinations (the recording grid). Zero-copy tests that can't run on a GPU are skipped, so the first count can end early.
- **Each value is queried on its own,** so a failing one doesn't end the scan. It goes to the error history and shows as Not Reported or Unknown.
- **Refresh** repeats all of it. Where RAW mode can run, it then offers once to redo the [sensor calibration](calibration.md). A scan the app starts by itself never does.
- **The clipboard button** saves a raw text dump of everything Android tells an app about the cameras (`CameraDump`), not the tables. It covers listed cameras, physical ones, and unlisted ones that answer when the app guesses their ID (0 to 255). For each: every characteristic with its value, the manufacturer's own keys included, all request, result and session keys, every output and input format with sizes and durations, camera extensions, and recording profiles. The user picks the place; the picker opens in Documents (`CreateDumpDocument`). It opens no camera, so values that come only with a frame are missing. A file that can't be written is reported as `CAMERA_DUMP`.
- **An entry appears in one tab only.**
- **Tabs** are swiped or tapped: CameraX, Camera2, RAW, GPU. A table wider than the screen scrolls first, and the swipe changes the tab at its end.

## CameraX tab

- A key, then the recording combination grid (aspect ratio, codec, stabilization, resolution, color, frame rate) and the AE boost status:

  | `isSessionConfigSupported` | CameraX lists the frame rate for the session | A Camera2 AE range includes it | Result |
  | --- | --- | --- | --- |
  | Yes | Yes | Yes | Green ✓ |
  | Yes | No | Yes | Yellow ✓ |
  | Yes | No | No | Red × |
  | Yes | Not checked | No usable ranges reported | Green ✓ |
  | No | Not checked | Not checked | Red × |
  | Query failed | | | Gray ? |

- With Stabilization on, green and yellow cells name what the session requests: P+V (preview and video) or V (video). See [camera-control.md](camera-control.md#settings-policy-camerax-specific).
- MAX is checked as "any quality binds". CameraX may pick a lower resolution to satisfy the other settings, and the grid doesn't show that.
- Tables: Capabilities (stabilization type: optical, digital, both, or none; AE Boost) and Audio Codecs. `CameraXReportCollector` collects them. The video codecs are the choices above the grid.

## Camera2 tab

About the default back camera. Hardware, Exposure, Ranges, Processing, Dynamic Range Profiles, Metering and Physical Cameras (`Camera2ReportCollector`); Device, Display, Audio Inputs and Audio Encoders (`DeviceReportCollector`). Display values are the phone's own screen's. The processor's math instructions come from the native library, so they need a 64-bit Arm phone.

## RAW tab

About camera 0, which is the one RAW mode uses. The calibration's date is read when the tab is shown, so it isn't part of the saved report. What the Camera2 tab already shows, such as the ISO range, focal length and capabilities, isn't repeated here. The two tabs describe the same camera on phones whose default back camera is camera 0, as on the S24.

| Tables | What they say | Code |
| --- | --- | --- |
| RAW Mode Support | The result of `RawModeSupport`, with what the phone lacks when RAW mode can't run, and the zero-copy and recording results | `RawReportCollector` |
| RAW Formats, RAW Details | Unpacked (16-bit), RAW14, RAW12, RAW10 and the manufacturer's own layout, listed or not; for each size whether a DNG can hold it, its fastest rate and its data rate; the sensor's real bit depth | `RawReportCollector` |
| Preview and RAW Sessions | Whether preview and RAW work together, for each format and preview range. Android 15 can answer without opening the camera where the phone supports it. The S24 doesn't, so it shows Not Reported | `RawReportCollector` |
| Sensor, Color Calibration, Noise, Defects and Lens | What the camera reports. Its keys are in the camera dump | `SensorReportCollector` |
| Photo Test, Zero Copy In, Zero Copy Out | [Tests](#tests) | `PhotoReportCollector` |
| One table for each hardware encoder | Every image and video encoder: profiles, 10-bit, input formats, sizes, frame rates, bitrates, features. Android has no names for HEIC profiles. Software encoders are only named | `EncoderReportCollector` |
| RAW Video Capture | Whether an encoder with a 10-bit profile takes the RAW size and rate. RAW recording doesn't exist yet | `EncoderReportCollector` |

RAW mode reads the photo test only for where the encoder puts its color samples. A failed test doesn't turn RAW mode off.

## GPU tab

Engine Support (whether the GPU meets the engine's baseline, or the first missing part), GPU, Compute Limits, Queue Families, Features, Cooperative Matrix Types (when there are any), Image Formats, Memory, GPU Memory Heaps and Types, Shader Test (every pipeline builds on this driver, and how long that takes without a cache), Vulkan Extensions, and Photo Memory (what photos take, and how many fit). `EngineReportCollector` collects them, with Vulkan's names from `VulkanFormatting`.

## Tests

All of them use made-up images. None opens a camera.

- **Photo Test.** `RawTestImage` makes a RAW image with an `ImageWriter` in the camera's place and an `ImageReader`. It holds a grey ramp and color bars (`PhotoTestPattern`) as a sensor with BT.709's own colors would see them. The engine develops it as it does a real photo (`photo_test.*`), and the app's own encoder writes the HEIC. `PhotoOutputValidator` reads the file back: bit depth, color tags of the file and of the image data, color sample location, grey steps, colors, rotation and EXIF.
  - `HeifOutputInspector` and `HevcSequenceHeader` read the file's own bytes, because Android's readers fill in what is missing. A color tag the app had to add is marked.
  - **Fallbacks:** where the phone makes no such RAW image, the frame starts in ordinary memory. Where the engine can't develop it, the encoder is tested with the finished pattern. "Made From" says which it was.
  - The 10-bit kinds test the encoder alone, because the engine makes only 8-bit images.
- **Zero Copy In.** For each RAW format, native code (`hardware_buffer_import.*`) imports the image as a hardware buffer and by its memory address, copies it on the GPU, and compares the copy with what the processor sees. A pass is Likely, because a camera may allocate its buffers differently.
- **Zero Copy Out.** For each hardware HEIC and HEVC encoder and four kinds of buffer: the GPU writes a buffer from the encoder's input surface, and the encoder gets a buffer the app made (`EncoderBufferTest`). A pass is Possible.
- **The app acts on neither.** It always copies.
- **On the S24:** no zero copy in. RAW12 is opaque to the GPU, 16-bit RAW is read with another row length than the buffer has, and the driver has no import by address. Zero copy out is possible in 8-bit and 10-bit RGB from the encoder's surface, not in 4:2:0, which is opaque too.

**One Vulkan instance at a time:** the tests wait for a closing RAW session and for photos that are still being saved, up to 15 seconds, and release an idle engine. When the app starts in RAW mode, a required scan finishes before the camera opens.

**Crashing drivers.** All GPU work runs behind a marker file. A driver that crashes takes the app down, and a required scan starts again at the next launch, so a check that never finished is skipped then. Refresh tries it again. The encoder is still tested.
