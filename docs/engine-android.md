# Engine in the Android App

Status: current. The app contains the engine and can describe the phone's GPU and build every shader on it, for the RAW tab of the compatibility screen. RAW mode uses the library's frame loop to receive photos, without Vulkan. Nothing develops them yet, and the CameraX video mode never loads the library. What comes next is in [plan/raw/design.md](plan/raw/design.md).

This doc covers how Gradle builds the engine, how Kotlin reaches it, and how to debug it on the phone. The engine itself, and the rules for all native code, are in [engine.md](engine.md).

## Building

A normal app build builds the engine. Beyond the Android SDK it needs the NDK and CMake packages from the SDK Manager, and the Vulkan SDK for `slangc`, at the versions pinned in `gradle/libs.versions.toml`. The first build downloads volk and Vulkan Memory Allocator.

- `app/src/main/cpp/CMakeLists.txt` is what `externalNativeBuild` points at. It adds `engine/` and `android/`, never `desktop/`.
- `app/src/main/cpp/android/` builds the target `engine_android`, the library `libtenbitrec_engine.so`. The shaders are inside it, so the app ships no shader files.
- **`arm64-v8a` only.** The filter is on the CMake build. `ndk.abiFilters` would also drop CameraX's libraries for the other ABIs, on which the rest of the app works.
- `ANDROID_STL=c++_shared`. The library is aligned for 16 KB pages, the NDK's default.
- **Exports.** Hidden visibility and `-Wl,--exclude-libs,ALL` leave `JNI_OnLoad` as the only exported symbol.
- **Hardening.** `-mbranch-protection=standard`, and `-fno-omit-frame-pointer` for readable crash reports. Both are set by `engine_flags` in Android builds.
- **Release builds** copy the library with its debug symbols to `release-diagnostics/`, next to the R8 mapping.

## Native side

| File in `cpp/android/` | Does |
| --- | --- |
| `jni_bridge.cpp` | `JNI_OnLoad`, and the two calls below |
| `frame_loop_bridge.*` | The frame loop's calls, and its callback into Kotlin |
| `jni_result.*` | The status values, and the guards that keep C++ exceptions out of Java |
| `raw_frame_loop.*` | Pairs each photo's image with its result and copies the pixels |
| `raw_unpacker.*` | Turns a row of RAW10, RAW12 or RAW14 into 16-bit values |
| `camera_image_reader.*` | Owners of the `AImageReader` and its images |
| `frame_contract_reader.*` | Reads Kotlin's packed sensor profile and capture results, and logs them in debug builds |
| `description_packer.*` | Writes results into Kotlin's direct buffer: a version, then every field in declared order. A failed call writes its message instead |
| `engine_log.cpp` | Sends `logMessage` to the Android log, tag `TenBitRecEngine` |

The two GPU calls:

- **`describeDevice`** (`core/vulkan/device_description.*`) reads what the driver reports. It creates no logical device, so it also works on a GPU that misses the engine's baseline, and names the first missing part. `selectDevice` uses the same check. Its instance asks for the loader's highest Vulkan version, where the engine's own stays at 1.1, so that newer properties can be read. A value needing a Vulkan version or extension the driver lacks is left empty.
- **`testPipelines`** (`core/pipeline_test.*`) creates a device, builds every pipeline without a pipeline cache, and releases everything.

**One Vulkan instance at a time.** volk's function pointers are global, and a second instance replaces them. Neither call may run while an `Engine` exists.

## Frame loop

One `RawFrameLoop` belongs to one RAW camera session. It has its own thread and no Vulkan.

- **Reserve first.** A photo takes one of two buffers before its request is submitted (about 25 MB each at 12 MP, allocated with the first photo that needs it and freed with the session). They are plain memory until the engine's own pool replaces them.
- **Pairing** is by sensor timestamp, because images and results arrive separately and in either order. The pixels are copied once, unpacked to 16 bits and without row padding, and the camera gets its image back at once.
- **Exactly one report per photo:** ready, failed by the camera, timed out, session ended, or a damaged image. An image that belongs to no waiting photo is closed.
- **Lifetime.** The loop ends after the camera has closed, which fails every photo still missing a half. Its buffers stay until Kotlin has returned each one, so a DNG can still be written then.
- **Contract.** `FrameContractCodec` packs the sensor profile once per session and one result per photo. `frame_contract_reader.cpp` reads the same order. A changed layout raises the version on both sides. The black levels and shading gains are in quad order, as the engine expects.
- **Lens shading.** The camera's map is always sent. `SENSOR_INFO_LENS_SHADING_APPLIED` is ignored, as in `DngCreator`: the S24 sets it, but the noise in its RAW shows no correction in the corners.

## Kotlin side

In `camera/processing/`:

- `NativeEngineLibrary` holds every `external fun` and the one method native code calls, `onPhotoFrame`, and loads the library. `proguard-rules.pro` keeps it, because native code finds it by name.
- `RawFrameLoop` is Kotlin's side of the frame loop. It hands out each photo as a `RawFrame`, whose pixels are native memory until `close`. `RawProcessingEngine` creates it, and its calls run on that engine's thread.
- `RawProcessingEngine` makes every other call. It is process-wide, created by `TenBitRecApplication`, and runs every native call on its one thread. The first call loads the library. A native call that has started always finishes, even when its caller is cancelled. The GPU description is read once per process.
- `EngineStatus` has the native status values, plus two of its own: a phone whose main ABI isn't `arm64-v8a`, where loading isn't tried, and a failed load.
- `GpuDescription` mirrors `device_description.h`, and `GpuDescriptionCodec` reads the buffer. A changed layout changes both sides and the version in the same change.

**Failures.** A load or driver failure is reported as `ENGINE_UNAVAILABLE`, in the history only. A GPU or processor that can't run the engine is a result, not an error. A GPU driver that crashes takes the app down, which is why nothing calls it until the RAW tab opens. The frame loop doesn't touch the driver.

What the tab shows is in [app-structure.md](app-structure.md#compatibility-report).

## Debugging on the phone

- **C++:** Android Studio's debugger on a debug build. The debugger type "Dual (Java + Native)" stops in both Kotlin and C++. Android Studio gives full code insight in `app/src/main/cpp/`, but not in `desktop/`, which isn't part of the build.
- **Slang:** import Slang's TextMate grammar for syntax highlighting (Settings › Editor › TextMate Bundles). Shader debugging happens on the PC ([engine.md](engine.md#debugging)); on the phone, use Android GPU Inspector.
- **Vulkan validation:** debug builds use the Khronos layer when it is packaged, and otherwise log that nothing is validated. To package it, download the Android binaries of the `vulkanValidationLayers` release in `gradle/libs.versions.toml` from Khronos' [Vulkan-ValidationLayers releases](https://github.com/KhronosGroup/Vulkan-ValidationLayers/releases) and put `arm64-v8a/libVkLayer_khronos_validation.so` in `app/src/debug/jniLibs/arm64-v8a/`. Git ignores that folder.
- **Memory errors:** debug builds run with GWP-ASan always on (`app/src/debug/AndroidManifest.xml`). Release keeps Android's default.
- **Native crashes** bypass the Kotlin crash handler. The next launch reads Android's exit records (`NativeCrashReader`) and reports the latest native crash once, as `CRASH`. The full trace is in logcat's crash buffer.
- **What the driver reports,** to compare with the RAW tab: `adb shell cmd gpu vkjson`.
