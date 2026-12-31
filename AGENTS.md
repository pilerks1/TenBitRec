# Repository Guidelines

TenBitRec is a single-module Android camera app (Kotlin, Jetpack Compose, CameraX, MVVM) that records HDR video with manual Camera2 controls. RAW mode captures photos through the C++/Vulkan engine with Slang shaders in `app/src/main/cpp/engine/`. Today the Windows desktop app in `desktop/` develops photos with it; the Android app develops its RAW photos with it and saves them as HEIC and DNG.

This file is the entry point for agents: the rules here apply to every change, and the docs hold the detail. Read the doc for the area before changing it:

- Source map, runtime flow, settings and compatibility policy, and the index of every doc: [docs/app-structure.md](docs/app-structure.md). Read it before changing camera, state, or storage code.
- Camera control (requests, exposure handoffs, results) and the CameraX video pipeline: [docs/camera-control.md](docs/camera-control.md).
- RAW mode (its Camera2 session, controls and settings): [docs/raw-mode.md](docs/raw-mode.md).
- The compatibility report and its tests: [docs/compatibility.md](docs/compatibility.md).
- RAW mode's sensor calibration: [docs/calibration.md](docs/calibration.md).
- The engine, its shaders and the desktop app: [docs/engine.md](docs/engine.md). The engine in the Android app: [docs/engine-android.md](docs/engine-android.md).
- Planned work: [docs/plan/](docs/plan/), starting at [docs/plan/raw/design.md](docs/plan/raw/design.md) for the rest of RAW mode and [docs/plan/existing-code.md](docs/plan/existing-code.md) for changes to today's code.

Docs in `docs/` describe current code. Docs in `docs/plan/` describe code that doesn't exist yet: never assume a planned file or type exists; check the source.

## Project Structure

Production code lives in `app/src/main/java/com/pilerks1/tenbitrec/` under three package roots plus two root types:

- `MainActivity` (permissions, CameraX provider warm-up, Compose host) and `TenBitRecApplication` (crash handler, `StorageManager`, `ErrorReporter`, CameraX config).
- `ui/`: `AppContent.kt` (root navigation, private screen enum, permission message), shared `ChoiceDropdown.kt`, `TitledScreen.kt` (page heading) and `TabbedPages.kt` (swipeable tabs), and `style/` (theme, `UiDimensions`, `UiTextStyles`).
  - `ui/camera/`: `CameraRoute`, `CameraScreen`, window effects, and the `CameraRuntime` contract, with `state/`, `controls/` (`panels/`, `slider/`), `preview/`, `layout/`, `stats/`, and `settings/`.
  - `ui/compatibility/`, `ui/calibration/` and `ui/diagnostics/`: those screens and their presentation state.
- `camera/`:
  - `model/`: shared capability, capture, recording, control, zoom, metering, gamma, and low-light models; bitrate validation; `MeasurementFormatting` (formatting and time units).
  - `camera2/`: reusable Camera2 metadata, request compilation, overrides, and result reading. Must not import CameraX, Compose, or ViewModels.
  - `control/`: camera control shared by every pipeline: submission order, exposure handoffs, metering policy, and the backend interfaces a pipeline implements. No CameraX, Compose, or ViewModels.
  - `camerax/`: CameraX sessions, request backend, configuration, and recording.
  - `direct/`: RAW mode's own Camera2 session, preview and photo requests, and request backend. No CameraX, Compose, or ViewModels.
  - `processing/`: the native engine's Kotlin side: library loading, the engine wrapper, the RAW frame loop and its packed contract, the GPU description, whether RAW mode can run, and the photo queue with its background service. No CameraX, Compose, or ViewModels.
  - `calibration/`: RAW mode's sensor calibration: which exposures it takes and what it works out from them. No CameraX, Compose, or ViewModels.
  - `encoding/`: RAW output, from the press to the saved file: its process-wide owner, and the DNG and HEIC writers. No CameraX, Compose, or ViewModels.
- `data/`: `storage/` (private documents, recording and photo destinations, preferences; no CameraX), `presets/`, `telemetry/`, `compatibility/`, `calibration/`, `diagnostics/`. Each package owns its models and any `<Type>Codec` serialization.
- Resources and the manifest are in `app/src/main/res/` and `app/src/main/AndroidManifest.xml`.
- `app/src/main/cpp/engine/` (called `engine/` in the docs): the native code that the Android app and the desktop app share, a CMake project with `core/` (portable C++), `shaders/` (Slang) and `cmake/`.
- `app/src/main/cpp/android/`: the Android-only native code: the JNI bridge, the RAW frame loop and logging. `app/src/main/cpp/CMakeLists.txt` builds both folders into the app's `libtenbitrec_engine.so`.
- `desktop/` at the repository root: the Windows desktop app (or harness), its own CMake project that builds the engine from the folder above. It uses the engine; the engine and the Android app never refer to it, and nothing in it may enter the APK or AAB.

Keep responsibilities narrow: UI renders state, ViewModels coordinate work, and engines own platform APIs. Screen controllers in `ui/camera/state/` share the `CameraViewModel` state and scope; do not add parallel state stores, coroutine scopes, or camera writers.

## Build and Manual Validation

Run from the repository root (use Android Studio's bundled JDK if Java is not configured):

```powershell
.\gradlew.bat :app:assembleDebug       # build a debug APK, engine included
.\gradlew.bat :app:lintDebug           # run Android lint
.\desktop\build.ps1 desktop-debug      # build the desktop app (docs/engine.md)
```

minSdk is 30, target/compile SDK is 37. The reference device is a Samsung S24 on Android 17. What each build needs is in [docs/engine-android.md](docs/engine-android.md#building) and [docs/engine.md](docs/engine.md#building).

The UI testbed is a debug-only tool in `app/src/debug/java/com/pilerks1/tenbitrec/ui/camera/`: `CameraRuntimeProvider.kt` selects it and `UiTestbedCameraRuntime.kt` holds its private simulated data. It renders the real UI without camera hardware. The release provider always returns `RealCameraRuntime`. Keep simulation code out of main/release and keep the `ui_testbed` intent flag:

```powershell
adb shell am start -n com.pilerks1.tenbitrec/.MainActivity --ez ui_testbed true
```

Launch a fresh process when changing that flag; a normal launch uses hardware. Validate layout with the testbed and real camera behavior on a physical device. Report pending device checks explicitly.

## Coding Style & Naming

General, for every language in the repository (Kotlin, C++, Slang, CMake and Gradle scripts):

- Four-space indentation. Follow the formatter config where one is committed.
- Name files after their primary type, composable, shader pass, or a clearly scoped responsibility. Avoid new generic `Utils`, `Helpers`, `Shared`, or `Wrapper` files.
- Prefer immutable state, small focused functions, and descriptive names over clever abstractions. Make ownership explicit: every resource has one owner that releases it.
- Keep standard camera abbreviations and existing serialized identifiers (`storageId`, the constant name for enums persisted by name, frame-contract field order and version).
- Pin every dependency and tool version: Android libraries, plugins, NDK, CMake and Slang in `gradle/libs.versions.toml`; third-party native code at exact tags or commits in CMake.
- Do not introduce undocumented or deprecated platform APIs (Android, CameraX, Camera2, NDK, Vulkan). The only exceptions are ones the owning doc names as approved; keep those.
- Experimental APIs and language or library features (Kotlin and AndroidX `@OptIn` experimental APIs, CameraX experimental annotations, libc++ features behind `-fexperimental-library`, and similar) are allowed case by case. Before using a new one, tell the user what it is, why it's wanted, and its trade-offs, and wait for their decision. Keep existing approved uses (`ExperimentalMimeTypeApi` in `CameraXRecordingConfiguration`).

Kotlin and Compose:

- Idiomatic Kotlin. Types, composables, and files use `PascalCase`; functions and properties use `camelCase`; packages are lowercase without underscores.
- Use `Route` for ViewModel/lifecycle integration, `Screen` for rendering, `UiState`/`UiEvent` for presentation contracts, `Controller` for ViewModel-scoped helpers, and `Codec` for persisted or packed formats. Use `CameraX`/`Camera2` prefixes when backend ownership matters.
- Keep Compose styling consistent with existing controls; do not change established UI structure unless asked. Put dimensions and explicit text styles in the named groups of `UiDimensions`/`UiTextStyles`. Keep runtime measurements, insets, and density conversions beside layout code. Preserve existing values; equal numbers do not imply a shared design decision.

C++ (`engine/`, `desktop/`):

- C++23, formatted with the committed `.clang-format` and checked with the committed `.clang-tidy` config. No new warnings.
- Types `PascalCase`, functions and variables `camelCase`, constants `kPascalCase`, private members `member_`. Files `snake_case.cpp`/`.h`, one primary type per file, `#pragma once`. Namespace `tenbitrec::engine` (`detail` for internals), `tenbitrec::engine::desktop` for the desktop app; no `using namespace` in headers.
- RAII for every resource: `std::unique_ptr` for ownership, move-only wrappers for Vulkan and JNI handles, no raw `new`/`delete`, no global mutable state. `std::span`/`std::string_view` for non-owning views; fixed-width `<cstdint>` types for anything crossing JNI or shared with shaders.
- `std::expected` for expected runtime failures; exceptions only for unrecoverable or programming errors, never across JNI.
- One engine worker thread owns the Vulkan queue; no lock-free structures.
- `engine/core/` stays portable: no Android or JNI headers.

Slang shaders (`engine/shaders/`):

- One `.slang` file per pass, named after it in `snake_case`; shared code in Slang modules.
- Structs shared with C++ are defined in step and layout-checked at build time. fp32 by default; fp16 only where measured safe. Shaders compile at build time, never at runtime.

JNI and the native boundary (`app/src/main/cpp/android/`, `camera/processing/`):

- Few, coarse calls; pixels cross only as direct buffers or hardware buffers, never arrays. Every native entry point catches all C++ exceptions. All Kotlin calls into native code go through one bridge object on one dedicated thread.

Build flags, CMake, Vulkan setup and Slang flags are in [docs/engine.md](docs/engine.md#build-rules). The JNI bridge and its Kotlin side are in [docs/engine-android.md](docs/engine-android.md); the rules for what RAW mode adds are in [docs/plan/raw/native-code.md](docs/plan/raw/native-code.md).

## File and Folder Size

- These apply to code in every language. Aim for files of 50-250 lines. Review functions over 50 lines and extract named responsibilities rather than meeting a hard limit for both file and function length. Long cohesive Compose declarations and ordered camera transactions are acceptable.
- Deliberate larger-file exceptions: `CameraViewModel` wiring, `CameraControlCoordinator` serialization/recovery, and `CameraXSessionManager` lifecycle/observation. Do not scatter their coupled state just to reduce line counts.
- A folder should represent a substantial responsibility; a file should be a useful ownership or lookup boundary. Keep related companion declarations together. Avoid single-file wrapper folders. Small independent contracts may stay separate.
- Docs in `docs/` and `docs/plan/` target 5-20 KB each. Split a larger doc by subject and fold a smaller one into its closest neighbor. A doc may fall outside that range when one file name holds everything for its topic well and splitting or combining it would make it harder to read. `AGENTS.md` and `README.md` are exempt: `AGENTS.md` stays one file, loaded by every agent session, and holds only rules that apply to every change, with pointers to the docs for detail.
- `docs/manual/` is the user manual (HTML source and images; `build.ps1` makes `MANUAL.pdf` in the repository root). It is exempt from every doc rule in this file: size, format, ownership, and keeping docs current in the same change.

## Change Discipline

- Keep edits simple, concise, and on plan. Do not over-engineer or add "nice to haves."
- Clean up code replaced by a change. Maximize reuse and minimize duplication.
- If you add an unstated fallback, say exactly what it is and what it does.
- Keep docs true to the code, in the same change. If a change makes anything a doc says untrue (behavior, policy, defaults, a curve, a file's name or place, ownership, flow), update the doc that owns it; the index in `docs/app-structure.md` names the owner. The code is the truth for current behavior: when you find a doc that disagrees with the code, fix the doc rather than follow it.
- A new, moved, or removed package or root type updates both Project Structure above and the Source map in `docs/app-structure.md`.
- Keep plans current too. When a planned decision changes, or code built from a plan ends up different from it, update the plan in the same change. When planned work lands, move its description from `docs/plan/` into the current doc and delete it from the plan.

## Automated Tests

Do not add automated tests, test fixtures, or test-framework dependencies, in Kotlin or native code. Keep the production calculations the app uses and the debug UI testbed. Validate with debug builds, lint, the desktop harness for engine changes, and manual checks; do not use release builds for testing.
