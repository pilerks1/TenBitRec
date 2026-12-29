# RAW Mode: Native Code

Status: planned, not implemented. The desktop build, the shared compiler flags, the Vulkan setup and the Slang rules exist and are described in [../../engine.md](../../engine.md); nothing in this doc exists in code yet.

How the engine becomes part of the Android app: the NDK build, Android-only flags and sanitizers, the JNI boundary, and the Kotlin code on the other side of it. The rules for all native code are in [../../engine.md](../../engine.md#build-rules), general style for every language is in `AGENTS.md`, and the engine's planned design is in [engine.md](engine.md). This doc names no tool versions: they are pinned in `gradle/libs.versions.toml` and updated there.

## Toolchain

- The NDK's Clang, with the C++23 and libc++ rules of the desktop build. Experimental features follow the case-by-case rule in `AGENTS.md`. The engine worker is a plain `std::thread` with a stop flag guarded by the job-queue mutex, joined in the engine's destructor. `std::jthread` and `std::stop_token` are a candidate to raise: they may still need `-fexperimental-library` in the NDK's libc++, which brings libc++'s unstable experimental ABI into the build.
- Gradle builds the engine with the pinned `ndk` and `cmake`. `desktop\build.ps1 android-debug` already compiles `engine_core` and the shaders with them, but packages nothing.
- ABI: `arm64-v8a` only. Native libraries use 16 KB page alignment (the NDK default from r28); release keeps `packaging.jniLibs.useLegacyPackaging = false` so libraries stay uncompressed and aligned in the APK.
- ARMv9: Android has no separate ARMv9 ABI. ARMv9 phones run `arm64-v8a` code, so one build covers them. Newer CPU features (such as SVE2, which some ARMv9 phones don't expose) can be used later through runtime detection (`getauxval`) in specific functions, which matters mainly for a future software encoder. The GPU does the pipeline's heavy work.
- Release builds archive native debug symbols next to the R8 mapping (extend `archiveReleaseMapping`).
- Native crashes bypass the Kotlin crash handler. On the next launch, `ApplicationExitInfo` is read and a native crash is reported as `CRASH`.

## Development workflow

Everything is done from Android Studio. No second IDE.

- **Editing:** Android Studio edits Kotlin, C++, CMake and Slang in one project. C++ in `app/src/main/cpp/` gets full code insight (completion, navigation, refactoring) through the Android CMake build. `desktop/` isn't part of that build, so it is edited with less code insight. Slang files get syntax highlighting from Slang's TextMate grammar imported into Android Studio (Settings › Editor › TextMate Bundles); there is no Slang code insight.
- **Phone build:** Gradle builds the engine through CMake as part of the normal app build.
- **Desktop build:** `desktop\build.ps1` from Android Studio's terminal ([../../engine.md](../../engine.md#building)).

## Debugging

- **Engine code on the phone (the main way):** Android Studio's native debugger (LLDB) on a debug build. Breakpoints in C++, step over, into and out, variables, watches and call stacks, the same as stepping through Kotlin, and in the same session: the debugger type "Dual (Java + Native)" stops in both Kotlin and C++. Shared `core/` code is debugged here, on the real device and GPU driver.
- **Shaders:** a CPU debugger can't step through GPU code. On the phone, shader work is inspected with Android GPU Inspector. Most shader debugging happens on the PC, with the desktop app and RenderDoc ([../../engine.md](../../engine.md#debugging)).
- **Memory bugs:** HWASan builds on the phone (see below) report the faulting line directly in Android Studio's Logcat.

## Compiler and linker flags

The shared flags are in [../../engine.md](../../engine.md#c). Added for Android:

- **Visibility:** `-fvisibility=hidden -fvisibility-inlines-hidden` when compiling (already set for `engine_core` in Android builds) and `-Wl,--exclude-libs,ALL` when linking, so the `.so` exports only `JNI_OnLoad`. They are never applied to the desktop: they control ELF shared-library exports and mean nothing for a Windows executable.
- **STL and RTTI:** `ANDROID_STL=c++_shared` (needed by HWASan and by any later second native library). Exceptions on. RTTI stays on by default; `-fno-rtti` is optional and only saves a little size.
- **Hardening and crash reports** (already set in Android builds): `-mbranch-protection=standard` (pointer authentication and branch targets on ARMv9, no-ops on older cores). `-fno-omit-frame-pointer`, so crash reports and `ndk-stack` unwind cleanly.
- **Optimization:** release `-O2` (`-O3` or ThinLTO only if measured faster); debug `-O0 -g`.
- **Logging:** `__android_log_print` behind a small macro, compiled out below warning level in release. It replaces the standard-error output of `core/log.h` on Android. Never log per pixel or per tile.

## Sanitizers

- **HWASan:** a debug build type for memory bugs on the phone (arm64, Android 14+, no root). That build type may need `useLegacyPackaging = true` and a `wrap.sh`; follow the NDK's current HWASan instructions when setting it up.
- **GWP-ASan:** `android:gwpAsanMode="always"` in the debug manifest only. Release keeps the system default, because the setting applies to every native allocation in the process.

## CMake

- Gradle uses `app/src/main/cpp/CMakeLists.txt` through `externalNativeBuild`. It adds the existing `engine/` project, which never refers to `desktop/`, so the desktop app and its libraries can't reach the APK.
- New target: `engine_android`, the shared library `libtenbitrec_engine.so`, linking `engine_core`. The shaders are compiled into it, so the app ships no shader files.
- Third-party code in the APK is volk and Vulkan Memory Allocator only. Licences follow [encoding.md](encoding.md#licensing).

## Vulkan

- A phone without the engine's baseline ([../../engine.md](../../engine.md#engine-and-vulkan)) doesn't get RAW mode (shown unavailable with the reason).
- **Optional, used where present:** `VK_ANDROID_external_memory_android_hardware_buffer` (input tier 1 and encoder tiers 1–3) and `VK_EXT_external_memory_host` (input tier 2). Their absence only rules out those tiers ([engine.md](engine.md#input-tiers), [encoding.md](encoding.md#encoder-input-tiers)).
- **Validation (debug only):** `libVkLayer_khronos_validation.so` comes from the Khronos `Vulkan-ValidationLayers` GitHub releases (the Windows Vulkan SDK has no Android libraries) and is packaged only in `app/src/debug/jniLibs/arm64-v8a/`. Messages go to the Android log.
- **Runtime:** work moves through frame slots synchronized with timeline semaphores; device loss is handled as in [engine.md](engine.md#vulkan-device-loss). An imported hardware buffer is imported once and reused, never per frame.

## JNI boundary

- C++ files; `extern "C"` only on exported signatures. Native functions are registered with `RegisterNatives` in `JNI_OnLoad`, with R8 keep rules for the Kotlin `external` functions and for any callback method native code calls.
- **Cached classes and methods:** native worker threads can't find app classes (`FindClass` on an attached thread uses the system class loader). The callback `jclass` (as a global reference) and its `jmethodID`s are cached in `JNI_OnLoad`. Worker threads attach and detach through an RAII guard.
- Every entry point catches all C++ exceptions; failures become return codes or Java exceptions. `ExceptionCheck` after any call back into Java.
- RAII guards for everything acquired across the boundary (direct buffer addresses, pool buffers lent to Kotlin, and `AHardwareBuffer`s once zero-copy options arrive), so early returns can't leak.
- Few, coarse calls: one per captured frame, one per capture set, one per session for profiles, one device description for the gate and the compatibility report, one per compatibility GPU test. Pixels cross only as direct buffers or hardware buffers, never as arrays.
- A `HardwareBuffer` from Kotlin becomes an `AHardwareBuffer` with `AHardwareBuffer_fromHardwareBuffer`; native code acquires it (`AHardwareBuffer_acquire`) for as long as it holds it, through an RAII guard, and releases it before telling Kotlin it is done.
- The RAW frame loop is native ([engine.md](engine.md#capture-input)); Kotlin's part in it is in [kotlin-integration.md](kotlin-integration.md#frame-loop). Per frame, only small calls cross JNI: Kotlin's packed capture result in; for video, the encoder buffer Kotlin lends and the frame-ready event out ([encoding.md](encoding.md#video-encoder-audio-and-muxing)). The frame loop's thread is native and owns no Vulkan queue; it hands work to the engine worker.

## Kotlin side

The Kotlin code that talks to the engine lives in `camera/processing/` (see [kotlin-integration.md](kotlin-integration.md#code-layout)). It follows the app's Kotlin rules in `AGENTS.md`, plus these:

- **One bridge object.** `NativeEngineLibrary` is an `internal object` holding every `external fun`. Nothing else declares native functions. Signatures use only primitives, `Long` handles, direct `ByteBuffer`s and `HardwareBuffer`s: no data classes, lambdas, nullable boxed types or arrays, so the JNI side never uses reflection.
- **Loading.** `System.loadLibrary` runs once, off the main thread, through `NativeEngineLibrary` only. `CameraViewModel` starts it after the CameraX warm-up, only with the real camera runtime, so the UI testbed never loads the library. Only RAW mode and the compatibility report's GPU entries need it: nothing in the CameraX video mode waits for it, and if loading fails, that is reported and RAW mode is unavailable. Loading the library doesn't create the engine or a Vulkan device; that waits for RAW mode or a compatibility GPU test.
- **Handle lifetime.** `RawProcessingEngine` owns the native handle as a `Long`, implements `AutoCloseable`, zeroes the handle on `close()`, and treats a second `close()` as a no-op. Every call checks the handle first. No finalizers; a `Cleaner` may log a leaked handle in debug builds only.
- **One dispatcher.** All Kotlin calls into native code run on one dedicated single-thread dispatcher owned by the engine (a single-thread executor as a coroutine dispatcher), never on `Dispatchers.Default` or `IO`: JNI calls block, and one thread keeps them ordered. Coroutine cancellation doesn't interrupt a native call; a queued job is cancelled with an explicit native cancel call.
- **Frame contract packing.** Profiles, descriptors and requests are packed into direct `ByteBuffer`s in native byte order (`ByteOrder.nativeOrder()`), version field first, in the same field order as the C++ structs. All packing lives in one Kotlin file (`FrameContractCodec`), following the app's `Codec` convention. A layout change bumps the version on both sides in the same change.
- **Lent buffers.** Buffers the engine lends to Kotlin (hand-off images, RAW for DNG writing) are direct `ByteBuffer` views of native memory. Kotlin returns each with the engine's release call in a `finally` block and never keeps a reference afterward; slices made for the encoder's row copies don't outlive the copy. Reading a buffer after release reads freed memory.
- **Camera images.** Kotlin never holds a RAW image. The native frame loop owns each one and closes it: right after the copy in the copy tier, and once the GPU and any DNG write have finished with it in the import tiers ([engine.md](engine.md#import-tiers-1-and-2)).
- **Callbacks.** Native code calls one Kotlin callback method on its worker thread. The method does no work: it hands the event to the engine's channel or flow (`trySend`) and returns, never touching UI, blocking, or calling back into native code. The callback class and method are kept by an R8 rule in `proguard-rules.pro`.
- **Errors.** Native status codes map to one Kotlin enum in one place. Expected failures (device loss, out of memory, a refused job) come back as status codes and go to `ErrorReporter` with the RAW-mode issue codes. Native code throws a Java exception (`IllegalStateException`) only for programming errors such as a closed handle.
- **No RAW or developed pixel work in Kotlin.** Kotlin only moves buffers: the encoder copy tier's row copies and the DNG write. No per-photo or per-frame `ByteArray` allocations; the per-frame capture-result buffers come from a small reused pool.
