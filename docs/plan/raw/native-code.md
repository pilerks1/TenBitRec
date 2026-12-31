# RAW Mode: Native Code

Status: planned, not implemented. The app already builds, loads and calls the engine for its compatibility report; that is described in [../../engine-android.md](../../engine-android.md). The frame loop's calls, its callback and its lent buffers follow these rules already; the rest doesn't exist in code yet.

What RAW mode adds to the native code in the app: the rules for calls that carry frames, callbacks and handles, and one more sanitizer. The rules for all native code are in [../../engine.md](../../engine.md#build-rules), general style for every language is in `AGENTS.md`, and the engine's planned design is in [engine.md](engine.md). This doc names no tool versions: they are pinned in `gradle/libs.versions.toml` and updated there.

## Toolchain

- Experimental features follow the case-by-case rule in `AGENTS.md`. The engine worker is a plain `std::thread` with a stop flag guarded by the job-queue mutex, joined in the engine's destructor. `std::jthread` and `std::stop_token` are a candidate to raise: they may still need `-fexperimental-library` in the NDK's libc++, which brings libc++'s unstable experimental ABI into the build.
- ARMv9: Android has no separate ARMv9 ABI. ARMv9 phones run `arm64-v8a` code, so one build covers them. Newer CPU features (such as SVE2, which some ARMv9 phones don't expose) can be used later through runtime detection (`getauxval`) in specific functions, which matters mainly for a future software encoder. The GPU does the pipeline's heavy work.
- Release builds stay at `-O2`; `-O3` or ThinLTO only if measured faster.
- Logging below warning level, if any is added, is compiled out in release. Never log per pixel or per tile.
- Third-party code in the APK is volk and Vulkan Memory Allocator only. Licences follow [encoding.md](encoding.md#licensing).

## HWASan

A debug build type for memory bugs on the phone (arm64, Android 14+, no root), worth adding now that native code holds camera memory; it isn't set up yet. It reports the faulting line in Android Studio's Logcat. That build type may need `useLegacyPackaging = true` and a `wrap.sh`; follow the NDK's current HWASan instructions when setting it up.

## Vulkan

- A phone without the engine's baseline ([../../engine.md](../../engine.md#engine-and-vulkan)) doesn't get RAW mode (shown unavailable with the reason).
- **Optional, used where present:** `VK_ANDROID_external_memory_android_hardware_buffer` (input tier 1 and encoder tiers 1–3) and `VK_EXT_external_memory_host` (input tier 2). Their absence only rules out those tiers ([engine.md](engine.md#input-tiers), [encoding.md](encoding.md#encoder-input-tiers)).
- **Runtime:** work moves through frame slots synchronized with timeline semaphores; device loss is handled as in [engine.md](engine.md#vulkan-device-loss). An imported hardware buffer is imported once and reused, never per frame.

## JNI boundary

- New calls join the ones in `jni_bridge.cpp` and follow their pattern. A callback method that native code calls needs its own R8 keep rule.
- **Cached classes and methods:** native worker threads can't find app classes (`FindClass` on an attached thread uses the system class loader). The callback `jclass` (as a global reference) and its `jmethodID`s are cached in `JNI_OnLoad`. Worker threads attach and detach through an RAII guard.
- `ExceptionCheck` after any call back into Java.
- RAII guards for everything acquired across the boundary (direct buffer addresses, pool buffers lent to Kotlin, and `AHardwareBuffer`s once zero-copy options arrive), so early returns can't leak.
- Few, coarse calls: one per captured frame, one per capture set, one per session for profiles, one per compatibility GPU test. Pixels cross only as direct buffers or hardware buffers, never as arrays.
- A `HardwareBuffer` from Kotlin becomes an `AHardwareBuffer` with `AHardwareBuffer_fromHardwareBuffer`; native code acquires it (`AHardwareBuffer_acquire`) for as long as it holds it, through an RAII guard, and releases it before telling Kotlin it is done.
- The RAW frame loop is native ([engine.md](engine.md#capture-input)); Kotlin's part in it is in [kotlin-integration.md](kotlin-integration.md#frame-loop). Per frame, only small calls cross JNI: Kotlin's packed capture result in; for video, the encoder buffer Kotlin lends and the frame-ready event out ([encoding.md](encoding.md#video-encoder-audio-and-muxing)). The frame loop's thread is native and owns no Vulkan queue; it hands work to the engine worker.

## Kotlin side

`camera/processing/` exists ([../../engine-android.md](../../engine-android.md#kotlin-side)) and grows with RAW mode ([kotlin-integration.md](kotlin-integration.md#code-layout)). Added rules:

- **Signatures** use only primitives, `Long` handles, direct `ByteBuffer`s and `HardwareBuffer`s: no data classes, lambdas, nullable boxed types or arrays, so the JNI side never uses reflection.
- **Loading.** RAW mode loads the library with its first engine call, like the compatibility report. Nothing in the CameraX video mode waits for it, the UI testbed never loads it, and if loading fails, RAW mode is unavailable.
- **One Vulkan instance.** The gate reads the GPU description before the engine is created. While an engine exists, the compatibility report's shader test is refused or waits, because a second instance replaces volk's global functions.
- **Handle lifetime.** `RawProcessingEngine` owns the native handle as a `Long`, implements `AutoCloseable`, zeroes the handle on `close()`, and treats a second `close()` as a no-op. Every call checks the handle first. No finalizers; a `Cleaner` may log a leaked handle in debug builds only.
- **Cancelling.** Coroutine cancellation doesn't interrupt a native call; a queued job is cancelled with an explicit native cancel call.
- **Frame contract packing.** Profiles, descriptors and requests are packed into direct `ByteBuffer`s in native byte order (`ByteOrder.nativeOrder()`), version field first, in the same field order as the C++ structs. All packing lives in one Kotlin file (`FrameContractCodec`), following the app's `Codec` convention. A layout change bumps the version on both sides in the same change.
- **Lent buffers.** Buffers the engine lends to Kotlin (hand-off images, RAW for DNG writing) are direct `ByteBuffer` views of native memory. Kotlin returns each with the engine's release call in a `finally` block and never keeps a reference afterward; slices made for the encoder's row copies don't outlive the copy. Reading a buffer after release reads freed memory.
- **Camera images.** Kotlin never holds a RAW image. The native frame loop owns each one and closes it: right after the copy in the copy tier, and once the GPU and any DNG write have finished with it in the import tiers ([engine.md](engine.md#import-tiers-1-and-2)).
- **Callbacks.** Native code calls one Kotlin callback method on its worker thread. The method does no work: it hands the event to the engine's channel or flow (`trySend`) and returns, never touching UI, blocking, or calling back into native code. The callback class and method are kept by an R8 rule in `proguard-rules.pro`.
- **Errors.** Expected failures (device loss, out of memory, a refused job) come back as status codes and go to `ErrorReporter` with the RAW-mode issue codes. Native code throws a Java exception (`IllegalStateException`) only for programming errors such as a closed handle.
- **No RAW or developed pixel work in Kotlin.** Kotlin only moves buffers: the encoder copy tier's row copies and the DNG write. No per-photo or per-frame `ByteArray` allocations; the per-frame capture-result buffers come from a small reused pool.
