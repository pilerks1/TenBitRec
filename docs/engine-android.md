# Engine in the Android App

Status: current. The app contains the engine and can describe the phone's GPU and build every shader on it, for the RAW tab of the compatibility screen. RAW mode starts it with each camera session, receives photos through its frame loop, and develops them. The CameraX video mode never loads the library. What comes next is in [plan/raw/design.md](plan/raw/design.md).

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
| `jni_bridge.cpp` | `JNI_OnLoad`, and the two GPU calls below |
| `engine_bridge.*` | Creates and ends the engine, and takes back the buffers it lent |
| `android_engine.*` | The engine, and the photo buffers that Kotlin holds, each under a token |
| `calibration_bridge.*` | Measures two frames for the [calibration](calibration.md), on the CPU |
| `compatibility_bridge.*`, `hardware_buffer_import.*`, `photo_test.*` | The compatibility report's [tests](compatibility.md#tests): using a buffer on the GPU in place, and developing a made-up frame |
| `frame_loop_bridge.*` | The frame loop's calls |
| `photo_events.*` | The two callbacks into Kotlin: a photo's frame arrived, and its image is finished |
| `jni_result.*` | The status values, and the guards that keep C++ exceptions out of Java |
| `raw_frame_loop.*` | Pairs each photo's image with its result, copies the pixels, and hands the photo to the engine |
| `raw_unpacker.*` | Turns a row of RAW10, RAW12 or RAW14 into 16-bit values, for the DNG |
| `camera_image_reader.*` | Owners of the `AImageReader` and its images |
| `frame_contract_reader.*` | Reads what Kotlin packs: engine settings, sensor profile, photo requests and capture results. Logs the profile and results in debug builds |
| `description_packer.*` | Writes results into Kotlin's direct buffer: a version, then every field in declared order. A failed call writes its message instead |
| `engine_log.cpp` | Sends `logMessage` to the Android log, tag `TenBitRecEngine` |

The two GPU calls:

- **`describeDevice`** (`core/vulkan/device_description.*`) reads what the driver reports. It creates no logical device, so it also works on a GPU that misses the engine's baseline, and names the first missing part. `selectDevice` uses the same check. Its instance asks for the loader's highest Vulkan version, where the engine's own stays at 1.1, so that newer properties can be read. A value needing a Vulkan version or extension the driver lacks is left empty.
- **`testPipelines`** (`core/pipeline_test.*`) creates a device, builds every pipeline without a pipeline cache, and releases everything.

**One Vulkan instance at a time.** volk's function pointers are global, and a second instance replaces them. Neither call runs while an `Engine` exists: the GPU description is read before the first one is created and kept, and the shader test releases an idle engine first, or fails as busy.

## Frame loop

One `RawFrameLoop` belongs to one RAW camera session. It has its own thread and no Vulkan work of its own.

- **Reserve first.** A photo takes its memory from the engine before its request is submitted. With it comes the photo's request: how to develop it, if at all, and whether a DNG or the calibration needs its pixels. Four photos may wait for the camera at once (`kMaxWaiting`, and `PAIRING_PLACES` in Kotlin). The reader holds two images more: one being copied, and one spare.
- **Pairing** is by sensor timestamp, because images and results arrive separately and in either order. The rows are copied once, as the camera packs them and without row padding, and the camera gets its image back at once.
- **Handing on.** The loop gives the photo to the engine itself. The shader reads the packed pixels. `DngCreator` takes only 16-bit values, so with a packed format and a DNG wanted, the loop also unpacks a copy for it. Without a DNG, nothing is unpacked on the CPU.
- **Exactly one frame report per photo:** ready, failed by the camera, timed out, session ended, or a damaged image. A ready photo gets one more report, with the image or the reason there is none. An image that belongs to no waiting photo is closed.
- **Lifetime.** The loop ends after the camera has closed, which fails every photo still missing a half. Photos it has handed on don't need it.
- **Contract.** `FrameContractCodec` packs the sensor profile once per session, and one request and one result per photo. `frame_contract_reader.cpp` reads the same order. A changed layout raises the version on both sides. The black levels and shading gains are in quad order, as the engine expects.
- **Lens shading.** The camera's map is always sent. `SENSOR_INFO_LENS_SHADING_APPLIED` is ignored, as in `DngCreator`: the S24 sets it, but the noise in its RAW shows no correction in the corners.

## Kotlin side

In `camera/processing/`:

- `NativeEngineLibrary` holds every `external fun` and the two methods native code calls, and loads the library. `proguard-rules.pro` keeps it, because native code finds it by name.
- `RawFrameLoop` is Kotlin's side of the frame loop. It hands out each photo as a `RawFrame`, with the DNG's pixels when they were asked for, and `awaitImage` for the developed one. Both are native memory until they are closed. `RawProcessingEngine` creates the loop, and its calls run on that engine's thread.
- `RawProcessingEngine` makes every other call. It is process-wide, created by `TenBitRecApplication`, and runs every native call on its one thread. The first call loads the library. A native call that has started always finishes, even when its caller is cancelled. The GPU description is read once per process.
  - `start` creates the Vulkan engine, for the RAW formats the camera has and every place an encoder can have for its color samples, because the session opens before the encoder's own is known. It stays until `releaseWhenIdle` or the shader test releases it, which needs every frame loop closed and every photo given back. `TenBitRecApplication` asks for the release when the app goes out of sight, so the GPU memory is free once the last photo is saved. The next RAW session starts the engine again. Its compiled shaders are kept in the app's code cache, which Android clears after an update.
- `RawPhotoQueue` and `RawProcessingService` limit the photos in progress and keep the process alive for them ([raw-mode.md](raw-mode.md#photo-queue)).
- `EngineStatus` has the native status values, plus two of its own: a phone whose main ABI isn't `arm64-v8a`, where loading isn't tried, and a failed load.
- `GpuDescription` mirrors `device_description.h`, and `GpuDescriptionCodec` reads the buffer. A changed layout changes both sides and the version in the same change.

**Failures.** A load or driver failure is reported as `ENGINE_UNAVAILABLE`; from the RAW tab, in the history only. A GPU or processor that can't run the engine is a result, not an error. A GPU driver that crashes takes the app down, which is why nothing calls it until RAW mode or the RAW tab opens.

What the tab shows is in [compatibility.md](compatibility.md).

## Debugging on the phone

- **C++:** Android Studio's debugger on a debug build. The debugger type "Dual (Java + Native)" stops in both Kotlin and C++. Android Studio gives full code insight in `app/src/main/cpp/`, but not in `desktop/`, which isn't part of the build.
- **Slang:** import Slang's TextMate grammar for syntax highlighting (Settings › Editor › TextMate Bundles). Shader debugging happens on the PC ([engine.md](engine.md#debugging)); on the phone, use Android GPU Inspector.
- **Vulkan validation:** debug builds use the Khronos layer when it is packaged, and otherwise log that nothing is validated. To package it, download the Android binaries of the `vulkanValidationLayers` release in `gradle/libs.versions.toml` from Khronos' [Vulkan-ValidationLayers releases](https://github.com/KhronosGroup/Vulkan-ValidationLayers/releases) and put `arm64-v8a/libVkLayer_khronos_validation.so` in `app/src/debug/jniLibs/arm64-v8a/`. Git ignores that folder.
- **Memory errors:** debug builds run with GWP-ASan always on (`app/src/debug/AndroidManifest.xml`). Release keeps Android's default.
- **Native crashes** bypass the Kotlin crash handler. The next launch reads Android's exit records (`NativeCrashReader`) and reports the latest native crash once, as `CRASH`. The full trace is in logcat's crash buffer.
- **What the driver reports,** to compare with the RAW tab: `adb shell cmd gpu vkjson`.
