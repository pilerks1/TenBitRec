# RAW Mode: Native Code

Status: planned, not implemented. Nothing in this doc exists in code yet; existing code it builds on is named as such and described in [../../app-structure.md](../../app-structure.md).

How the engine's native code is built and written: toolchain, compiler flags, CMake, Vulkan setup, Slang shaders, the JNI boundary, and the Kotlin code on the other side of it. General style for every language is in `AGENTS.md`; the engine's design is in [engine.md](engine.md). This doc names no tool versions: exact NDK, CMake and Slang versions are pinned in `gradle/libs.versions.toml` and the desktop presets, and updated there.

## Toolchain

- C++23 on both targets (`std::expected` is available in libc++, which both the NDK and llvm-mingw use). Experimental features follow the case-by-case rule in `AGENTS.md`. The default engine worker is a plain `std::thread` with a stop flag guarded by the job-queue mutex, joined in the engine's destructor. `std::jthread` and `std::stop_token` are a candidate to raise: they may still need `-fexperimental-library` in the NDK's libc++, which brings libc++'s unstable experimental ABI into the build.
- Android: the NDK's Clang. Desktop: [llvm-mingw](https://github.com/mstorsjo/llvm-mingw), a self-contained Clang toolchain for Windows (Clang, libc++, LLD, LLDB and the MinGW-w64 Windows headers; permissive licences). No Visual Studio or MSVC is installed or used. It uses the same compiler driver (`clang++`), the same flags and the same C++ library (libc++) as the Android build, so code behaves alike on both. The NDK's own Clang can't build a Windows program: it ships no Windows headers or libraries.
- Shaders: `slangc`, pinned with the other tools.
- ABI: `arm64-v8a` only. Native libraries use 16 KB page alignment (the NDK default from r28); release keeps `packaging.jniLibs.useLegacyPackaging = false` so libraries stay uncompressed and aligned in the APK.
- ARMv9: Android has no separate ARMv9 ABI. ARMv9 phones run `arm64-v8a` code, so one build covers them. Newer CPU features (such as SVE2, which some ARMv9 phones don't expose) can be used later through runtime detection (`getauxval`) in specific functions, which matters mainly for a future software encoder. The GPU does the pipeline's heavy work.
- Release builds archive native debug symbols next to the R8 mapping (extend `archiveReleaseMapping`).
- Native crashes bypass the Kotlin crash handler. On the next launch, `ApplicationExitInfo` is read and a native crash is reported as `CRASH`.

## Development workflow

Everything is done from Android Studio. No second IDE.

- **Editing:** Android Studio edits Kotlin, C++, CMake and Slang in one project. C++ in `engine/core/` and `engine/android/` gets full code insight (completion, navigation, refactoring) through the Android CMake build. `engine/desktop/` isn't part of that build, so it is edited with less code insight; it is small. Slang files get syntax highlighting from Slang's TextMate grammar imported into Android Studio (Settings › Editor › TextMate Bundles); there is no Slang code insight.
- **Phone build:** Gradle builds the engine through CMake as part of the normal app build.
- **Desktop build:** from Android Studio's terminal, using the CMake and Ninja that come with the Android SDK's CMake package and the llvm-mingw toolchain: `cmake --preset desktop-debug` then `cmake --build --preset desktop-debug`. The harness then runs from the same terminal.

## Debugging

- **Engine code on the phone (the main way):** Android Studio's native debugger (LLDB) on a debug build. Breakpoints in C++, step over, into and out, variables, watches and call stacks, the same as stepping through Kotlin, and in the same session: the debugger type "Dual (Java + Native)" stops in both Kotlin and C++. Shared `core/` code is debugged here, on the real device and GPU driver.
- **Desktop harness:** LLDB from llvm-mingw on the command line (`lldb build/desktop-debug/harness.exe -- input.dng`), with the same breakpoints and stepping but typed commands instead of a GUI. Android Studio can't debug a non-Android program. It's needed mainly when a bug shows only on the PC; shader iteration usually needs no CPU debugger.
- **Shaders (both platforms):** a CPU debugger can't step through GPU code. Shader work is inspected with RenderDoc on the PC (captures with per-pass labels, Slang source view from `-g` builds, pixel history) and Android GPU Inspector on the phone. The desktop harness exists so most shader debugging happens in RenderDoc on the PC.
- **Memory bugs:** HWASan builds on the phone and ASan builds of the harness (see below) report the faulting line directly in Android Studio's Logcat or the terminal.

## Compiler and linker flags

Only flags that differ from the defaults or prevent real bugs:

- **Warnings:** `-Wall -Wextra -Wpedantic -Wshadow -Wconversion` on both platforms. Warnings are errors (`-Werror`) in debug builds only, so a toolchain update can't break a release build. Because the desktop uses `clang++` and not `clang-cl`, no MSVC-style flag branch is needed (`clang-cl` would read `-Wall` as `/Wall`, every warning including Windows SDK headers).
- **Visibility (Android target only):** `-fvisibility=hidden -fvisibility-inlines-hidden` when compiling and `-Wl,--exclude-libs,ALL` when linking, so the `.so` exports only `JNI_OnLoad`. These are applied to the Android targets only (`engine_core` and `engine_android` in the Android presets), never the desktop: they control ELF shared-library exports, mean nothing for a Windows executable, and can raise warnings there that fail debug builds.
- **Stripping (both):** `-ffunction-sections -fdata-sections` when compiling and `-Wl,--gc-sections` when linking, so unused code is removed.
- **STL and RTTI:** `ANDROID_STL=c++_shared` (needed by HWASan and by any later second native library). Exceptions on. RTTI stays on by default; `-fno-rtti` is optional and only saves a little size.
- **Hardening and crash reports (Android):** `-mbranch-protection=standard` (pointer authentication and branch targets on ARMv9, no-ops on older cores). `-fno-omit-frame-pointer`, so crash reports and `ndk-stack` unwind cleanly.
- **Optimization:** release `-O2` (`-O3` or ThinLTO only if measured faster); debug `-O0 -g`.
- **Logging:** `__android_log_print` behind a small macro, compiled out below warning level in release. Never log per pixel or per tile.

## Static checks and sanitizers

- `.clang-format` at the repository root (4-space indent) and a committed `.clang-tidy` config (`bugprone-*`, `performance-*`, `modernize-*`, `cppcoreguidelines-*`, noisy checks off). Both are run by hand, like lint.
- **Android:** an HWASan debug build type for memory bugs on the phone (arm64, Android 14+, no root). That build type may need `useLegacyPackaging = true` and a `wrap.sh`; follow the NDK's current HWASan instructions when setting it up.
- **GWP-ASan:** `android:gwpAsanMode="always"` in the debug manifest only. Release keeps the system default, because the setting applies to every native allocation in the process.
- **Desktop:** ASan and UBSan builds of the harness, where llvm-mingw supports them on x86-64 (to confirm when setting up).

## CMake

- One top-level `engine/CMakeLists.txt` used by Gradle (`externalNativeBuild`) and the desktop build, with `CMakePresets.json` presets for Android and desktop, debug and release.
- Target-based only: `target_compile_features`, `target_compile_options`, `target_link_libraries`. No global `CMAKE_CXX_FLAGS` edits and no `include_directories`.
- Targets: `engine_core` (static library), `engine_shaders` (compiled SPIR-V embedded as headers), `engine_android` (shared library `libtenbitrec_engine.so`), `engine_desktop` (harness executable).
- Third-party code is pinned to exact tags or commits (`FetchContent`, or vendored with its licence file): volk, Vulkan Memory Allocator, lodepng, LibRaw and Dear ImGui (desktop only). Licences follow [encoding.md](encoding.md#licensing).

## Vulkan

- **Baseline:** Vulkan 1.1 plus `VK_KHR_16bit_storage` (`storageBuffer16BitAccess`), `VK_KHR_shader_float16_int8` (`shaderFloat16`) and `VK_KHR_timeline_semaphore` (`timelineSemaphore`, core in 1.2). A device without them doesn't get RAW mode (shown unavailable with the reason).
- **Optional, used where present:** `VK_ANDROID_external_memory_android_hardware_buffer` (input tier 1 and encoder tiers 1–3) and `VK_EXT_external_memory_host` (input tier 2). Their absence only rules out those tiers ([engine.md](engine.md#input-tiers), [encoding.md](encoding.md#encoder-input-tiers)).
- **Loader:** volk on both platforms (`VK_NO_PROTOTYPES`), so the code is identical and calls skip the loader's dispatch layer.
- **Memory:** Vulkan Memory Allocator with `VMA_STATIC_VULKAN_FUNCTIONS=0` and `VMA_DYNAMIC_VULKAN_FUNCTIONS=1`, so it uses volk's function pointers.
- **Validation (debug only):** the Khronos validation layer is on in debug builds on both platforms, with messages routed to the log. On Android, `libVkLayer_khronos_validation.so` comes from the Khronos `Vulkan-ValidationLayers` GitHub releases (the Windows Vulkan SDK has no Android libraries) and is packaged only in `app/src/debug/jniLibs/arm64-v8a/`.
- **Debug names:** `VK_EXT_debug_utils` names on objects and labels on passes, so RenderDoc (desktop) and Android GPU Inspector captures are readable.
- **Runtime:** persistent `VkPipelineCache` on disk; pipelines created at engine start, never per photo; work moves through frame slots synchronized with timeline semaphores; tiles submitted in small command-buffer batches; device loss handled as in [engine.md](engine.md). An imported hardware buffer is imported once and reused, never per frame.

## Slang

- One `.slang` file per pass, named after it (`demosaic_mhc.slang`); shared code in Slang modules (`import color;`). Entry points are named `main`.
- **Flags:** `-target spirv -profile spirv_1_3 -O2`, warnings as errors, `-g` in debug builds (for RenderDoc source view).
- **Matrix layout:** passed explicitly (`-matrix-layout-row-major`, matching the C++ side), so 3×3 color matrices never transpose silently between C++ and shaders.
- **Precision:** `fp16` (`half` / 16-bit storage buffers / `RGBA16F` sampled LSC map) for storage where safe; `fp32` (`float`) compute where needed (`1.1` normalization, LSC UV coords, `2.1` MHC arithmetic, `3.1` matrix + `s_exp`, `4.1` pull-in, `5.1` analytic curves, and push constants/UBOs since `storagePushConstant16` and `uniformAndStorageBuffer16BitAccess` are not in the baseline). Use a 16-bit storage buffer rather than an `R16F` storage image (`shaderStorageImageExtendedFormats` is not in the baseline). Keep `-fp-mode default` so fused multiply-adds stay enabled; opt into `-fp-mode precise` only if a real cross-GPU mismatch exceeds the harness tolerance. Per-stage precision choices are recorded in [color-math.md](color-math.md#per-stage-precision-matrix) and [passes.md](passes.md).
- **Shared structs:** push constants and per-pass parameters shared with C++ are checked at build time: `slangc -reflection-json` output drives `static_assert(sizeof/offsetof)` checks on the C++ structs. No 3-component vectors (`float3`) in buffers; pad to 16 bytes.
- `spirv-val` runs on every generated SPIR-V module. SPIR-V is embedded in the library; Slang never compiles at runtime.

## JNI boundary

- C++ files; `extern "C"` only on exported signatures. Native functions are registered with `RegisterNatives` in `JNI_OnLoad`, with R8 keep rules for the Kotlin `external` functions and for any callback method native code calls.
- **Cached classes and methods:** native worker threads can't find app classes (`FindClass` on an attached thread uses the system class loader). The callback `jclass` (as a global reference) and its `jmethodID`s are cached in `JNI_OnLoad`. Worker threads attach and detach through an RAII guard.
- Every entry point catches all C++ exceptions; failures become return codes or Java exceptions. `ExceptionCheck` after any call back into Java.
- RAII guards for everything acquired across the boundary (direct buffer addresses, pool buffers lent to Kotlin, and `AHardwareBuffer`s once zero-copy options arrive), so early returns can't leak.
- Few, coarse calls: one per captured frame, one per capture set, one per session for profiles, one device description for the gate and the compatibility report. Pixels cross only as direct buffers or hardware buffers, never as arrays.
- A `HardwareBuffer` from Kotlin becomes an `AHardwareBuffer` with `AHardwareBuffer_fromHardwareBuffer`; native code acquires it (`AHardwareBuffer_acquire`) for as long as it holds it, through an RAII guard, and releases it before telling Kotlin it is done.
- The RAW frame loop is native ([engine.md](engine.md#capture-input)); Kotlin's part in it is in [kotlin-integration.md](kotlin-integration.md#frame-loop). Per frame, only small calls cross JNI: Kotlin's packed capture result in; for video, the encoder buffer Kotlin lends and the frame-ready event out ([encoding.md](encoding.md#video-encoder-audio-and-muxing)). The frame loop's thread is native and owns no Vulkan queue; it hands work to the engine worker.

## Kotlin side

The Kotlin code that talks to the engine lives in `camera/processing/` (see [kotlin-integration.md](kotlin-integration.md#code-layout)). It follows the app's Kotlin rules in `AGENTS.md`, plus these:

- **One bridge object.** `NativeEngineLibrary` is an `internal object` holding every `external fun`. Nothing else declares native functions. Signatures use only primitives, `Long` handles, direct `ByteBuffer`s and `HardwareBuffer`s: no data classes, lambdas, nullable boxed types or arrays, so the JNI side never uses reflection.
- **Loading.** `System.loadLibrary` runs once, off the main thread, through `NativeEngineLibrary` only. When it runs and what happens if it fails are in [../existing-code.md](../existing-code.md#tone-curves-move-to-c). Loading the library doesn't create the engine or a Vulkan device; that waits for RAW mode. The UI testbed never loads the library.
- **Handle lifetime.** `RawProcessingEngine` owns the native handle as a `Long`, implements `AutoCloseable`, zeroes the handle on `close()`, and treats a second `close()` as a no-op. Every call checks the handle first. No finalizers; a `Cleaner` may log a leaked handle in debug builds only.
- **One dispatcher.** All Kotlin calls into native code run on one dedicated single-thread dispatcher owned by the engine (a single-thread executor as a coroutine dispatcher), never on `Dispatchers.Default` or `IO`: JNI calls block, and one thread keeps them ordered. Coroutine cancellation doesn't interrupt a native call; a queued job is cancelled with an explicit native cancel call.
- **Frame contract packing.** Profiles, descriptors and requests are packed into direct `ByteBuffer`s in native byte order (`ByteOrder.nativeOrder()`), version field first, in the same field order as the C++ structs. All packing lives in one Kotlin file (`FrameContractCodec`), following the app's `Codec` convention. A layout change bumps the version on both sides in the same change.
- **Lent buffers.** Buffers the engine lends to Kotlin (hand-off images, RAW for DNG writing) are direct `ByteBuffer` views of native memory. Kotlin returns each with the engine's release call in a `finally` block and never keeps a reference afterward; slices made for the encoder's row copies don't outlive the copy. Reading a buffer after release reads freed memory.
- **Camera images.** Kotlin never holds a RAW image. The native frame loop owns each one and closes it: right after the copy in the copy tier, and once the GPU and any DNG write have finished with it in the import tiers ([engine.md](engine.md#import-tiers-1-and-2)).
- **Callbacks.** Native code calls one Kotlin callback method on its worker thread. The method does no work: it hands the event to the engine's channel or flow (`trySend`) and returns, never touching UI, blocking, or calling back into native code. The callback class and method are kept by an R8 rule in `proguard-rules.pro`.
- **Errors.** Native status codes map to one Kotlin enum in one place. Expected failures (device loss, out of memory, a refused job) come back as status codes and go to `ErrorReporter` with the RAW-mode issue codes. Native code throws a Java exception (`IllegalStateException`) only for programming errors such as a closed handle.
- **No pixel work in Kotlin.** Kotlin only moves buffers: the encoder copy tier's row copies and the DNG write. No per-photo or per-frame `ByteArray` allocations; the per-frame capture-result buffers come from a small reused pool.
- **Curves.** `ToneCurveFunctions` calls the native curve code when curve settings change, not per frame, and caches the result for the CameraX video mode's tonemap requests.
