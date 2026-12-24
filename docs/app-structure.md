# TenBitRec App Structure

Status: current.

TenBitRec is one Android module. Kotlin sources start at `app/src/main/java/com/pilerks1/tenbitrec/` (abbreviated below) with three package roots: `ui`, `camera`, and `data`. CameraX owns preview and recording, and a Camera2 layer, independent of CameraX, describes the hardware and compiles manual-control requests that CameraX submits through Camera2 interop. A RAW mode, where the app owns Camera2 directly and captures both photos and video through a C++/Vulkan engine, is planned (see [plan/raw/design.md](plan/raw/design.md)).

This file holds the rules that apply whichever pipeline owns the camera.

## Docs index

**Current versus planned.** Docs in `docs/` describe code that exists. Docs in `docs/plan/` describe code that doesn't exist yet; files, types and packages named only there don't exist, and the Source map below lists what does. When a doc and the code disagree, the code is the truth for current behavior: fix the doc. When planned work lands, move its description into the current doc in `docs/` and delete it from `docs/plan/` in the same change.

Current:

| Doc | Covers |
| --- | --- |
| [app-structure.md](app-structure.md) | Source map, conventions, runtime flow, build variants, settings and compatibility policy, what the compatibility report shows today, device acceptance (this file) |
| [camera-control.md](camera-control.md) | Camera control shared by every pipeline (layer boundary, sources of truth, request compilation and submission, exposure handoffs, results and telemetry), then the CameraX video pipeline (session flow, request backend, settings policy, device checks) |

Planned:

| Doc | Covers |
| --- | --- |
| [plan/existing-code.md](plan/existing-code.md) | Changes to today's code: new packages and `engine/`, renames, one request-backend interface for both pipelines, tone curves move to C++ |
| [plan/compatibility-report.md](plan/compatibility-report.md) | The report's plan: tabs, kinds of entries, the probe, where the code goes, the shared Camera2 tab, CameraX probes, manual checks, order of work |
| [plan/raw/design.md](plan/raw/design.md) | RAW mode (Camera2 full ownership, photo and video): high-level design, decisions, settings, timelines, device support, milestones |
| [plan/raw/kotlin-integration.md](plan/raw/kotlin-integration.md) | RAW mode: Kotlin packages, frame loop ownership, the engine wrapper, background completion, `RawCaptureController` |
| [plan/raw/camera-session.md](plan/raw/camera-session.md) | RAW mode: Camera2 session, the RAW stream, camera binding, zoom, rotation, photo and recording capture |
| [plan/raw/preview.md](plan/raw/preview.md) | RAW mode: the live preview (ISP first, GPU later) |
| [plan/raw/engine.md](plan/raw/engine.md) | RAW mode: the C++/Vulkan engine, input tiers, structure, shaders and math, output, job queue, desktop harness |
| [plan/raw/frame-contract.md](plan/raw/frame-contract.md) | RAW mode: the engine's input contract, crop geometry and resampling, JNI packing |
| [plan/raw/native-code.md](plan/raw/native-code.md) | RAW mode: native toolchain, flags, CMake, Vulkan, Slang and JNI rules |
| [plan/raw/color.md](plan/raw/color.md) | RAW mode: color science |
| [plan/raw/encoding.md](plan/raw/encoding.md) | RAW mode: hand-off to encoding, encoder input tiers, photo container, EXIF, DNG, video encoding, audio and muxing, licensing |
| [plan/raw/compatibility-tab.md](plan/raw/compatibility-tab.md) | RAW mode: the compatibility report's RAW tab, table by table |

Update the doc that owns an area when you move files or change its ownership, flow, or rules. Rules that apply to more than one pipeline live in this file or the shared sections of `camera-control.md` only; pipeline docs and sections refer to them and do not repeat them. Docs in `docs/` and `docs/plan/` target 5-20 KB each (see `AGENTS.md`).

## Source map

| Responsibility | Location |
| --- | --- |
| Activity: permissions, CameraX provider warm-up, Compose host | `MainActivity.kt` |
| Application: crash handler, `StorageManager`/`ErrorReporter` singletons, CameraX config | `TenBitRecApplication.kt` |
| Root navigation (private `AppScreen` enum), permission message | `ui/AppContent.kt` |
| Shared choice row/dropdown used by settings and compatibility | `ui/ChoiceDropdown.kt` |
| Shared page heading (pinned top bar with back button) used by settings, compatibility, and diagnostics | `ui/TitledScreen.kt` |
| Theme, colors, dimensions, explicit typography | `ui/style/` (`AppTheme`, `UiDimensions`, `UiTextStyles`) |
| Camera lifecycle/ViewModel integration and rendering | `ui/camera/CameraRoute.kt`, `CameraScreen.kt` |
| Orientation, rotation, brightness, system UI, screen timeout effects | `ui/camera/CameraWindowEffects.kt` |
| Build-specific runtime contract | `ui/camera/CameraRuntime.kt` |
| ViewModel, factory, `UiState`/actions, `UiEvent`, controllers, preset mapping | `ui/camera/state/` |
| Control rail, primary actions, panel content and availability | `ui/camera/controls/` |
| Individual control panels (exposure, focus, WB/tint, zoom, resolution) | `ui/camera/controls/panels/` |
| Ribbon and range sliders: scales, drawing, gestures, sizing | `ui/camera/controls/slider/` |
| Preview surface and gestures | `ui/camera/preview/` |
| Orientation-aware layout geometry and slot layout | `ui/camera/layout/` |
| Statistics rail and its presentation model | `ui/camera/stats/` |
| Settings screen and sections | `ui/camera/settings/` |
| Compatibility screen/ViewModel; diagnostics host | `ui/compatibility/`, `ui/diagnostics/` |
| Shared capability, capture, recording, control, zoom, metering, gamma, low-light, and Camera2-mode models; bitrate validation; measurement formatting | `camera/model/` |
| Camera2 catalog, capabilities, request compiler/overrides, frame metadata, tonemaps, fixed FPS | `camera/camera2/` |
| CameraX session, control coordination, request backend, use-case configuration, metering, recording | `camera/camerax/` |
| Private documents, recording destinations/output, preferences | `data/storage/` |
| Preset schema and persistence | `data/presets/` |
| Telemetry sampling, aggregation, thermal, models | `data/telemetry/` |
| Compatibility scanning and persisted reports | `data/compatibility/` |
| Issue records, formatting, persistence, crash handling | `data/diagnostics/` |

### Grouping conventions

- Related declarations share a subject file. `CameraUiState.kt` includes `CameraActions` and manual-state helpers. `CameraControlPanel.kt` holds the panel enum and its availability function. `CameraLayoutGeometry.kt` holds the layout specification types. `CaptureSettings.kt` groups the capture, preview, resolution, and aspect-ratio types. `RecordingSettings.kt` groups the recording-option, color, and bitrate types. `GammaSettings.kt` includes the gamma curve. `RecordingSettingsSections.kt` holds the video, color, and audio sections and their shared codec/bitrate rows. `CameraViewModelFactory.kt` holds `createCameraViewModel`. `TelemetryModels.kt` holds all telemetry models. `CameraFrameMetadata.kt` holds `CameraResultReader`.
- Persisted document formats are `<Type>Codec` objects with `encode`/`decode`: `PresetCodec`, `CompatibilityReportCodec`, and `IssueRecordCodec`. Shared JSON extensions live in `data/storage/DocumentJson.kt`.
- The app's setting defaults are those of `CameraUiState`, including the model defaults it composes (such as `GammaSettings()`). `defaultPreset()` in `PresetStateMapping.kt` builds the Default preset from them, with Save Recording Options on, and the factory hands it to `PresetManager`. Preset types declare no defaults.
- `PresetCodec` requires only the schema version, id, and name. A missing or invalid value takes the Default preset's value; linked values (a manual toggle and its value) fall back together; unknown keys are ignored. Loading or restoring a preset reports replaced field names as `PRESET_UPGRADED`; listing does not. Saving rewrites the whole document, so never reuse a key with a new meaning: add a new key. Device support is reconciled after loading, not in the codec.
- Persisted enums that implement `StorageIdentified` are stored by `storageId`. Others, including `GammaMode`, `GammaPreset`, `Camera2Control`, `CompatibilityStatus`, and `IssueCode`, are stored by constant name. Neither form of identifier may change.

## Runtime flow

1. `TenBitRecApplication` creates `StorageManager` and `ErrorReporter`, installs the crash handler, and preloads preferences off the main thread.
2. `MainActivity` enables edge-to-edge (enforced on Android 15+, opted into below it) and selects a `CameraRuntime` from the intent. If the camera permission is already granted, it starts the CameraX provider before composition. Then it hosts `AppContent`, which shows the permission message until the camera permission is granted. It requests any missing camera or microphone permission at launch; the microphone is optional, and without it video records with no audio.
3. `AppContent` switches between the camera and compatibility screens. `CameraRoute` builds `CameraViewModel` through `createCameraViewModel`, which wires all managers by hand (no DI framework). The ViewModel survives configuration changes, so rotation does not rebuild the camera.
4. `CameraViewModel` owns `CameraUiState`, event gates, recording actions, collectors, and cleanup ordering. It delegates to four controllers that share its state flow; those that launch coroutines use its `viewModelScope`:
   - `CameraBindingController` handles binding and rebinding. Session-changing edits, including loading a preset, rebind once Settings closes (debounced when Settings is closed). A rebind happens only when the session configuration, excluding live zoom, differs from the last bind request; otherwise controls are reapplied. Only the first preset activation and attaching a new screen bind without that comparison, and they also wait while Settings is open. Settings stays open beneath the compatibility and diagnostics screens it opens, so edits bind only when the preview is entered.
   - `ManualControlsController` handles control changes, using `ManualControlsTransitions`.
   - `CameraSettingsController` handles settings.
   - `CameraPresetController` handles presets, using `PresetStateMapping`. When the camera screen stops or leaves composition, it stores the live settings in preset form (`PresetManager.saveLastUsed`; recording controls only when Save Recording Options is on) in the preloaded preferences file. The next launch restores them before the first bind, or Default when they are missing or unreadable. The UI testbed never stores them.
5. `CameraScreen` renders state and sends `CameraUiEvent`s back. It does not call camera or data APIs directly.

The CameraX session flow is in [camera-control.md](camera-control.md#session-flow).

## Build variants and UI testbed

Main defines the `CameraRuntime` contract and `RealCameraRuntime`. Debug and release each provide `ui/camera/CameraRuntimeProvider.kt`:

- The debug provider returns `UiTestbedCameraRuntime` when the `ui_testbed` extra is true. That runtime keeps its simulated data private in the same file.
- The release provider always returns `RealCameraRuntime`.

The runtime is screen-development infrastructure, not a camera-backend interface.

```powershell
adb shell am start -n com.pilerks1.tenbitrec/.MainActivity --ez ui_testbed true
```

Launch a fresh process when changing the flag. The testbed shows layout only. Validate camera behavior on the Samsung S24 / Android 17.

## Settings and compatibility policy

- Opening the compatibility screen shows the saved report, even if the device or app environment has changed since. It scans only when no completed report exists, or when the user refreshes. The report is advisory and never blocks entry to the camera.
- Session setup tries the requested configuration as-is. Nothing rejects a frame rate, resolution, stabilization, codec, or color combination in advance. Pipeline docs list their exceptions.
- Options the device does not report are grayed, never hidden; a grayed option stays selectable and is tried as-is.
- Preview frame rate and dynamic range are never rejected in advance or silently replaced.
- When construction, binding, or recording actually fails, the app reports diagnostics and cleans up. Numeric input checks and the recording/lifecycle concurrency gates remain.

## Compatibility report

What the compatibility screen reports today. The planned tabs, entries and probes are in [plan/compatibility-report.md](plan/compatibility-report.md). When a pipeline doc adds a device requirement or device check, add its report entry here, or to the plan if the pipeline is planned, in the same change.

- **Code:** `data/compatibility/`: `CompatibilityScanner` (runs the scan), `Camera2ReportCollector` (Camera2 tables), `CompatibilityReport` (model), `CompatibilityReportCodec` (saved JSON). `ui/compatibility/`: `CompatibilityScreen` and `CompatibilityViewModel`.
- **What it scans:** the default back camera (logical), with capability queries only. Constructing a use case never attaches it to a camera, and no camera is opened. The report is saved with its environment key (manufacturer, model, build fingerprint, API level, app version, CameraX version) and times; the screen shows neither and does not flag an outdated report.
- **CameraX tab:**
  - The recording combination grid (aspect ratio, codec, stabilization, resolution, color, frame rate), each combination checked with `isSessionConfigSupported`, and the AE boost status.
  - Tables: Capabilities (video and preview stabilization, AE boost), Video codecs, Audio codecs, Environment.
- **Camera2 tab:** Hardware, Exposure, Ranges, Processing, Dynamic range profiles, Metering, and "Preview · CameraX" (CameraX preview dynamic ranges, frame rates, stabilization).

## Physical-device acceptance

Desktop builds and lint cannot show whether a device honors the requested modes. Each pipeline doc lists its device checks; run them on the Samsung S24 / Android 17, on both the Snapdragon and Exynos variants where the pipeline depends on the GPU or ISP.
