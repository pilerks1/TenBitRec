# TenBitRec App Structure

Status: current.

TenBitRec is one Android module. Kotlin sources start at `app/src/main/java/com/pilerks1/tenbitrec/` (abbreviated below) with three package roots: `ui`, `camera`, and `data`. CameraX owns preview and recording, and a Camera2 layer, independent of CameraX, describes the hardware and compiles manual-control requests that CameraX submits through Camera2 interop. A RAW mode, where the app owns Camera2 directly and captures both photos and video through a C++/Vulkan engine, is planned (see [plan/raw/design.md](plan/raw/design.md)). The engine itself exists in `app/src/main/cpp/engine/`, and a desktop app in `desktop/` develops photos with it ([engine.md](engine.md)). The Android app contains it but only checks the GPU with it so far ([engine-android.md](engine-android.md)).

This file holds the rules that apply whichever pipeline owns the camera.

## Docs index

**Current versus planned.** Docs in `docs/` describe code that exists. Docs in `docs/plan/` describe code that doesn't exist yet; files, types and packages named only there don't exist, and the Source map below lists what does. When a doc and the code disagree, the code is the truth for current behavior: fix the doc. When planned work lands, move its description into the current doc in `docs/` and delete it from `docs/plan/` in the same change.

Current:

| Doc | Covers |
| --- | --- |
| [app-structure.md](app-structure.md) | Source map, conventions, runtime flow, build variants, settings and compatibility policy, what the compatibility report shows today, device acceptance (this file) |
| [camera-control.md](camera-control.md) | Camera control shared by every pipeline (layer boundary, sources of truth, request compilation and submission, exposure handoffs, results and telemetry), then the CameraX video pipeline (session flow, request backend, settings policy, device checks) |
| [engine.md](engine.md) | The C++/Vulkan engine, its Slang shaders and the desktop app: layout, building, adding shaders, what each pass does, native build rules, supported DNGs |
| [engine-android.md](engine-android.md) | The engine in the Android app: the Gradle build, the JNI bridge, the Kotlin wrapper, debugging on the phone |
| [manual/manual.html](manual/manual.html) | The user manual for people using the app, not agents. Exempt from the doc rules in `AGENTS.md`; `manual/build.ps1` makes its PDF |

Planned:

| Doc | Covers |
| --- | --- |
| [plan/existing-code.md](plan/existing-code.md) | Changes to today's code: new packages, renames, the request-backend interface and what RAW mode reuses |
| [plan/app-ae-wb.md](plan/app-ae-wb.md) | The app's own auto exposure and white balance for both modes: statistics, measuring in each mode, the shared Kotlin decisions, applying, availability |
| [plan/compatibility-report.md](plan/compatibility-report.md) | The report's plan: kinds of entries, when they run, where the code goes, device, display, shared camera and CameraX entries, manual checks, order of work |
| [plan/compatibility-camera-probe.md](plan/compatibility-camera-probe.md) | The report's later checks that open the camera: RAW capture, zero-copy input on live buffers, sustained RAW stream, throughput, CameraX resolution and bitrate |
| [plan/raw/design.md](plan/raw/design.md) | RAW mode (Camera2 full ownership, photo and video): high-level design, decisions, settings, timelines, device support, milestones |
| [plan/raw/kotlin-integration.md](plan/raw/kotlin-integration.md) | RAW mode: Kotlin packages, frame loop ownership, the engine wrapper, background completion, aspect and resolution controls, `RawCaptureController` |
| [plan/raw/camera-session.md](plan/raw/camera-session.md) | RAW mode: camera ownership and mode switching, the Camera2 session, the RAW stream, camera 0, resolution, zoom, rotation |
| [plan/raw/capture.md](plan/raw/capture.md) | RAW mode: the one request handler, frame rate ownership, ISO and digital gain, tap to meter, photo and recording capture |
| [plan/raw/preview.md](plan/raw/preview.md) | RAW mode: the live preview (ISP first, GPU later) |
| [plan/raw/engine.md](plan/raw/engine.md) | RAW mode: what the engine gains for the phone: frame loop, input tiers, output, job queue; desktop harness additions |
| [plan/raw/passes.md](plan/raw/passes.md) | RAW mode: the shader architecture: pass interface, stages, photo and video kernels, adding shaders |
| [plan/raw/frame-contract.md](plan/raw/frame-contract.md) | RAW mode: the engine's input contract, capture sets, crop geometry, output sizes and resampling, JNI packing |
| [plan/raw/native-code.md](plan/raw/native-code.md) | RAW mode: rules for the native code still to come: frames, callbacks and handles across JNI, HWASan |
| [plan/raw/calibration.md](plan/raw/calibration.md) | RAW mode: measuring each camera's real gain, noise, dynamic range, black and white levels: the automatic gain check, the guided calibration, where the results are used |
| [plan/raw/color.md](plan/raw/color.md) | RAW mode: color architecture, Day-1 baseline stage map (BT.709, no denoise, neutral clamp, hard clip), and core invariants |
| [plan/raw/color-math.md](plan/raw/color-math.md) | RAW mode: shader math still to come: packed RAW unpacking, Android's shading map, precision, `6.1` output, layouts to benchmark |
| [plan/raw/color-output.md](plan/raw/color-output.md) | RAW mode: color output: Y'CbCr conversion, range, chroma location, dither, color tags, HDR photos |
| [plan/raw/color-long-term.md](plan/raw/color-long-term.md) | RAW mode: color algorithm catalog — deferred Day-1 upgrades and long-term systems (denoise, highlights, demosaic, curves, ACES/AgX) |
| [plan/raw/temporal-denoise.md](plan/raw/temporal-denoise.md) | RAW mode: future Stage `1.4` temporal denoise and alignment for photo bursts and video MCTF |
| [plan/raw/encoding.md](plan/raw/encoding.md) | RAW mode: hand-off to encoding, storage, encoder input tiers, video encoding, audio and muxing, licensing |
| [plan/raw/photo-output.md](plan/raw/photo-output.md) | RAW mode: photo files: HEIC, DNG, EXIF, formats beyond 10 bits |
| [plan/raw/compatibility-tab.md](plan/raw/compatibility-tab.md) | RAW mode: the compatibility report's RAW tab: support summary, RAW formats and sessions, sensor, color, lens, capture keys |
| [plan/raw/compatibility-gpu.md](plan/raw/compatibility-gpu.md) | RAW mode: the compatibility report's RAW tab: memory per photo, zero-copy input |
| [plan/raw/compatibility-encoders.md](plan/raw/compatibility-encoders.md) | RAW mode: the compatibility report's RAW tab: encoders, output validation, zero-copy output, video capture |

Update the doc that owns an area when you move files or change its ownership, flow, or rules. Rules that apply to more than one pipeline live in this file or the shared sections of `camera-control.md` only; pipeline docs and sections refer to them and do not repeat them. Docs in `docs/` and `docs/plan/` target 5-20 KB each (see `AGENTS.md`).

## Source map

| Responsibility | Location |
| --- | --- |
| Activity: permissions, CameraX provider warm-up, Compose host | `MainActivity.kt` |
| Application: crash handler, `StorageManager`/`ErrorReporter` singletons, CameraX config | `TenBitRecApplication.kt` |
| Root navigation (private `AppScreen` enum), permission message | `ui/AppContent.kt` |
| Shared choice row/dropdown used by settings and compatibility | `ui/ChoiceDropdown.kt` |
| Shared page heading (pinned top bar with back button) used by settings, compatibility, and diagnostics | `ui/TitledScreen.kt` |
| Shared swipeable tabs used by settings and compatibility | `ui/TabbedPages.kt` |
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
| Settings screen, its common block, CameraX and RAW tabs, and their sections | `ui/camera/settings/` |
| Compatibility screen/ViewModel; diagnostics host, history, and error dialog | `ui/compatibility/`, `ui/diagnostics/` |
| Shared capability, capture, recording, control, zoom, metering, gamma, low-light, Camera2-mode, and RAW settings models; bitrate validation; measurement formatting | `camera/model/` |
| Camera2 catalog, capabilities, request compiler/overrides, frame metadata, tonemaps, fixed FPS | `camera/camera2/` |
| CameraX session, control coordination, request backend, use-case configuration, metering, recording | `camera/camerax/` |
| Native engine access: library loading, the engine wrapper, the GPU description | `camera/processing/` |
| Private documents, recording destinations/output, preferences | `data/storage/` |
| Preset schema and persistence | `data/presets/` |
| Telemetry sampling, aggregation, thermal, models | `data/telemetry/` |
| Compatibility scanning, persisted reports, settings filter lookups, and suggestions for rejected settings | `data/compatibility/` |
| Issue records, causes, formatting, persistence, crash handling | `data/diagnostics/` |
| RAW engine and shaders (folders in [engine.md](engine.md#layout)) | `app/src/main/cpp/engine/` |
| JNI bridge and Android logging for the engine | `app/src/main/cpp/android/` |
| Desktop app (never in the Android app) | `desktop/` (repository root) |

### Grouping conventions

- Related declarations share a subject file. `CameraUiState.kt` includes `CameraActions` and manual-state helpers. `CameraControlPanel.kt` holds the panel enum and its availability function. `CameraLayoutGeometry.kt` holds the layout specification types. `CaptureSettings.kt` groups the capture, preview, resolution, and aspect-ratio types. `RecordingSettings.kt` groups the recording-option, color, and bitrate types. `GammaSettings.kt` includes the gamma curve. `RecordingSettingsSections.kt` holds the video, color, and audio sections and their shared codec/bitrate rows. `CameraViewModelFactory.kt` holds `createCameraViewModel`. `TelemetryModels.kt` holds all telemetry models. `CameraFrameMetadata.kt` holds `CameraResultReader`.
- Persisted document formats are `<Type>Codec` objects with `encode`/`decode`: `PresetCodec`, `CompatibilityReportCodec`, and `IssueRecordCodec`. `RawSettingsCodec` writes the preset's `raw` section, and `PresetFields` holds the reading rules both preset codecs use. Shared JSON extensions live in `data/storage/DocumentJson.kt`.
- The app's setting defaults are those of `CameraUiState`, including the model defaults it composes (such as `GammaSettings()`). `defaultPreset()` in `PresetStateMapping.kt` builds the Default preset from them, with Save Recording Options on, and the factory hands it to `PresetManager`. Preset types declare no defaults.
- `PresetCodec` requires only the schema version, id, and name. A missing or invalid value takes the Default preset's value; linked values (a manual toggle and its value) fall back together; unknown keys are ignored. Loading or restoring a preset reports replaced field names as `PRESET_UPGRADED`; listing does not. Saving rewrites the whole document, so never reuse a key with a new meaning: add a new key. Device support is reconciled after loading, not in the codec.
- Persisted enums that implement `StorageIdentified` are stored by `storageId`. Others, including `GammaMode`, `GammaPreset`, `Camera2Control`, `CompatibilityStatus`, `IssueCode`, and `IssueCause`, are stored by constant name. Neither form of identifier may change.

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

## RAW mode UI

RAW mode's buttons and settings exist; its camera session, capture and connection to the engine don't ([plan/raw/design.md](plan/raw/design.md)).

- **Offered** by `CameraRuntime.offersRawMode`: debug builds and the UI testbed. Release builds show no RAW button and no RAW settings.
- **Mode.** `CameraUiState.captureMode` starts as CameraX on every launch and isn't saved. In RAW mode the CameraX preview keeps running, the rails and sliders still control it with the same values, and record and photo are disabled (`isRawCaptureAvailable`, which only the testbed sets).
- **Buttons** (`PrimaryCameraActions.kt`), left to right in portrait and bottom to top in landscape, always centered as a group: Settings, Record, RAW; in RAW mode Settings, Record, Photo, CAX; while recording Pause and Stop.
- **Settings** shows each setting once, at the level it applies to, and opens on the active mode's tab. Changing tabs never changes the mode.
  - Above the CameraX and RAW tabs: the preset and the buttons to the compatibility and diagnostics screens. This block scrolls away before the page does, and the tabs stay (`CollapsingHeaderLayout`).
  - In RAW, first what photo and video share: preview and camera. Then the Photo and Video buttons, which pin under the tabs once scrolled past, and below them that type's algorithms, color, output and storage location. Swiping there switches between the two, and from Photo on to CameraX.
  - Filter Incompatible Settings is only on the CameraX tab. A grayed RAW row shows no description.
- **`RawSettings`** (`camera/model/RawSettings.kt`) holds one set of camera values (RAW format, optical stabilization, autofocus, Wait to Lock AE), because photos and video share one session, and a separate `RawPipeline` for each: algorithms, color space, tone mapping and curve. `RawStep` lists the steps in pipeline order with their `RawAlgorithm` choices. A required step has no switch; turning any other off will skip it. `isBuilt` and `BUILT_RAW_CURVES` say what the engine has a shader for; the rest is grayed. The photo and video outputs are fixed and grayed until their encoders exist.
- Nothing reads these values yet. They are saved in presets under `raw`, except what can't be changed. A saved algorithm or curve that isn't built takes the default.
- White balance has no row, because the WB and TINT controls own it. Display options are the CameraX tab's own values.
- **Storage.** CameraX video, RAW photos and RAW video each have their own folder, kept in `AppPreferences` and starting at the default one, so photos can stay on the phone while video goes to an external drive. Save Storage Location puts all three in the preset. A preset without RAW folders leaves the current ones.

## Build variants and UI testbed

Main defines the `CameraRuntime` contract and `RealCameraRuntime`. Debug and release each provide `ui/camera/CameraRuntimeProvider.kt`:

- The debug provider returns `UiTestbedCameraRuntime` when the `ui_testbed` extra is true. That runtime keeps its simulated data private in the same file.
- The release provider always returns `RealCameraRuntime`.

The runtime is screen-development infrastructure, not a camera-backend interface.

```powershell
adb shell am start -n com.pilerks1.tenbitrec/.MainActivity --ez ui_testbed true
```

Launch a fresh process when changing the flag. The testbed shows layout only: record and pause change the buttons without recording anything. Validate camera behavior on the Samsung S24 / Android 17.

## Settings and compatibility policy

- A report belongs to its environment key (phone, Android build, app version, CameraX version, and scan rules version). A saved report from any other environment is outdated and is replaced by a new scan. So a scan is required on first launch and after an app or Android update. It starts after the first bind attempt, once the camera permission is granted, and `RequiredScanDialog` covers the preview until it ends. The dialog has no buttons and ignores back and outside taps. Recording can't start until the saved report is read or the required scan ends. An interrupted scan saves nothing, so the next launch starts it again. A failed scan is reported and leaves the camera usable without the filter; the next launch retries. A scan also runs when the compatibility screen opens without a current report or the user refreshes; a refresh never covers the camera.
- **Filter Incompatible Settings** (settings, on by default, saved in presets) blocks combinations the report marks unsupported. With it off, or before a report exists, every setting stays selectable and is tried as-is.
  - Settings form two groups, and a choice never changes the other group. Codec, bit depth, and encoding: the last choice wins and the other two adjust, using only combinations that work with the current resolution, ratio, frame rate, and stabilization; a choice with none is grayed and can't be picked. Resolution, ratio, frame rate, and stabilization: the RES buttons skip values that don't work, and the stabilization switch stays put and shows a Toast.
  - Green and gray (unknown) results work. Yellow works only when the combination has no green frame rate, so the 60 button skips 4K60 on the S24 while the manual FPS slider still reaches it. With manual FPS, a combination works if any scanned frame rate isn't unsupported.
  - From a combination that is already yellow or red, a control prefers one that works, then allows any that is no worse, so the user can always leave it.
  - A stabilization value that works in no combination is disabled and replaced, even with the filter off. Otherwise stabilization switches by itself only when the current settings can't bind with it but can the other way: when a report arrives, a preset loads, or the filter is turned on. During a recording this waits until it ends.
- Session setup itself tries the requested configuration as-is and rejects nothing in advance. Pipeline docs list their exceptions.
- Options the device does not report are grayed, never hidden. With the filter off, a grayed option stays selectable and is tried as-is; with it on, gray always means it can't be picked.
- Preview frame rate and dynamic range are never rejected in advance or silently replaced.
- When construction, binding, or recording actually fails, the app reports diagnostics and cleans up. Numeric input checks and the recording/lifecycle concurrency gates remain.
- An error names its cause (`IssueCause`) only from documented exception types and platform codes, never from message text. `CameraXIssueCauses` translates CameraX's; `DiagnosticFormatting.kt` recognizes general ones such as full storage. Fallback: with no known cause, the error shows the innermost exception's class and redacted message.
- When CameraX rejects a combination, the error uses the finished compatibility report (`CompatibilitySuggestions.kt`) to list up to three single-setting changes the scan confirmed, and links to the compatibility screen. Unknown results are never suggested. If the report lists the combination as working, the error says so, and suggests Auto preview options when they aren't, because the scan doesn't cover them.

## Compatibility report

What the compatibility screen reports today. The planned entries, tests and camera probe are in [plan/compatibility-report.md](plan/compatibility-report.md). When a pipeline doc adds a device requirement or device check, add its report entry here, or to the plan if the pipeline is planned, in the same change.

- **Code:** `data/compatibility/`: `CompatibilityScanner` (runs the scan), `CompatibilityRepository` (the one shared report and its state, one scan at a time, created by `TenBitRecApplication`), `CompatibilityFilter` (lookups for settings), `Camera2ReportCollector` (Camera2 tables), `EngineReportCollector` (RAW tab tables, with Vulkan's names in `VulkanFormatting`), `CompatibilityReport` (model), `CompatibilityReportCodec` (saved JSON). `ui/compatibility/`: `CompatibilityScreen`, `CompatibilityScanProgress` (shared progress and the required-scan dialog), and `CompatibilityViewModel`. `ui/camera/state/CompatibilityRules.kt` applies the filter to the camera settings.
- **What it scans:** the default back camera (logical), with capability queries only. Constructing a use case never attaches it to a camera, and no camera is opened. The report is saved with its environment key and times; the screen shows neither. Raise `SCAN_RULES_VERSION` in `CompatibilityScanner` when changed scan code could give the same phone different results or table text.
- **Tabs** are swiped or tapped. A table wider than the screen scrolls first, and the swipe changes the tab at its end.
- **CameraX tab:**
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
  - Tables: Capabilities (stabilization type: optical, digital, both, or none; AE Boost), Video Codecs, Audio Codecs, Environment.
- **Camera2 tab:** Hardware, Exposure, Ranges, Processing, Dynamic Range Profiles, Metering, and Preview (dynamic ranges and frame rates, from CameraX queries).
- **RAW tab:** Engine Support (whether the GPU meets the engine's baseline, or the first missing part), GPU, Compute Limits, Queue Families, Features, Cooperative Matrix Types (when there are any), Image Formats (what the GPU can do with each format the shaders use or an encoder takes, not what the encoders accept), Memory, GPU Memory Heaps and Types, Shader Test (every pipeline builds on this driver, the time without a cache, and the memory the engine's buffers use), and Vulkan Extensions.
  - It is separate from the scan and the saved report. The tables load when the tab is first opened (a swipe has to settle on it), stay until the app closes and are never saved, so they can't be outdated by a driver update. Refresh on this tab repeats only them.
  - Nothing in the app depends on them yet, and recording never waits for them.

## Physical-device acceptance

Desktop builds and lint cannot show whether a device honors the requested modes. Each pipeline doc lists its device checks; run them on the Samsung S24 / Android 17.
