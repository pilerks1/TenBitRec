#include "frame_loop_bridge.h"

#include <array>
#include <chrono>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <optional>
#include <span>
#include <utility>

#include <android/native_window_jni.h>

#include "core/log.h"
#include "frame_contract_reader.h"
#include "jni_result.h"
#include "raw_frame_loop.h"

namespace tenbitrec::engine {
namespace {

// NativeEngineLibrary.onPhotoFrame. Set once in JNI_OnLoad and never changed.
struct PhotoCallback {
    JavaVM* vm = nullptr;
    jclass library = nullptr;
    jmethodID method = nullptr;
};
PhotoCallback photoCallback;

// Attaches the current native thread to the VM while it calls into Kotlin.
class AttachedThread {
public:
    AttachedThread() {
        if (photoCallback.vm->AttachCurrentThread(&env_, nullptr) != JNI_OK) {
            env_ = nullptr;
        }
    }
    ~AttachedThread() {
        if (env_ != nullptr) {
            photoCallback.vm->DetachCurrentThread();
        }
    }
    AttachedThread(const AttachedThread&) = delete;
    AttachedThread& operator=(const AttachedThread&) = delete;

    JNIEnv* env() const { return env_; }

private:
    JNIEnv* env_ = nullptr;
};

void reportPhoto(std::int64_t photoId, FrameStatus status, std::span<std::byte> pixels) {
    const AttachedThread thread;
    JNIEnv* const env = thread.env();
    if (env == nullptr) {
        logMessage("The RAW frame loop can't reach Kotlin");
        return;
    }
    // Detaching frees the local reference.
    jobject buffer =
        pixels.empty() ? nullptr : env->NewDirectByteBuffer(pixels.data(), static_cast<jlong>(pixels.size()));
    env->CallStaticVoidMethod(photoCallback.library, photoCallback.method, static_cast<jlong>(photoId),
                              static_cast<jint>(status), buffer);
    if (env->ExceptionCheck() == JNI_TRUE) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
}

RawFrameLoop& loopOf(jlong handle) {
    return *reinterpret_cast<RawFrameLoop*>(handle);
}

std::optional<std::span<const std::byte>> bytesOf(JNIEnv* env, jobject buffer, jint size) {
    const auto* const address = static_cast<const std::byte*>(env->GetDirectBufferAddress(buffer));
    if (address == nullptr || size < 0 || size > env->GetDirectBufferCapacity(buffer)) {
        return std::nullopt;
    }
    return std::span(address, static_cast<std::size_t>(size));
}

jint createFrameLoop(JNIEnv* env, jobject /*library*/, jobject profileBuffer, jint profileSize, jint bits,
                     jint width, jint height, jobject output) {
    return packResult(env, output, [&]() -> Result<std::int64_t> {
        const auto bytes = bytesOf(env, profileBuffer, profileSize);
        if (!bytes) {
            return fail(ErrorCode::InvalidInput, "The sensor profile isn't in a direct buffer");
        }
        auto profile = readSensorProfile(*bytes);
        if (!profile) {
            return std::unexpected(profile.error());
        }
        logProfile(*profile);
        auto loop = RawFrameLoop::create(static_cast<RawPacking>(bits), width, height, std::move(*profile),
                                         reportPhoto);
        if (!loop) {
            return std::unexpected(loop.error());
        }
        return static_cast<std::int64_t>(reinterpret_cast<std::intptr_t>(loop->release()));
    });
}

jobject frameLoopSurface(JNIEnv* env, jobject /*library*/, jlong handle) {
    return ANativeWindow_toSurface(env, loopOf(handle).window());
}

jint reservePhoto(JNIEnv* /*env*/, jobject /*library*/, jlong handle, jlong photoId, jlong timeoutMillis) {
    return guarded([&] {
        const bool reserved = loopOf(handle).reserve(photoId, std::chrono::milliseconds(timeoutMillis));
        return reserved ? Status::Ok : Status::OutOfMemory;
    });
}

jint submitPhotoResult(JNIEnv* env, jobject /*library*/, jlong handle, jobject buffer, jint size) {
    return guarded([&] {
        const auto bytes = bytesOf(env, buffer, size);
        if (!bytes) {
            return Status::InvalidInput;
        }
        auto result = readFrameResult(*bytes);
        if (!result) {
            return statusOf(result.error().code);
        }
        RawFrameLoop& loop = loopOf(handle);
        logFrame(loop.profile(), *result);
        loop.submitResult(std::move(*result));
        return Status::Ok;
    });
}

void failPhoto(JNIEnv* /*env*/, jobject /*library*/, jlong handle, jlong photoId) {
    loopOf(handle).failPhoto(photoId);
}

void releasePhoto(JNIEnv* /*env*/, jobject /*library*/, jlong handle, jlong photoId) {
    loopOf(handle).releasePixels(photoId);
}

void endFrameLoop(JNIEnv* /*env*/, jobject /*library*/, jlong handle) {
    loopOf(handle).end();
}

void destroyFrameLoop(JNIEnv* /*env*/, jobject /*library*/, jlong handle) {
    const std::unique_ptr<RawFrameLoop> loop(&loopOf(handle));
}

} // namespace

bool registerFrameLoop(JavaVM* vm, JNIEnv* env, jclass library) {
    const std::array methods{
        JNINativeMethod{"createFrameLoop", "(Ljava/nio/ByteBuffer;IIIILjava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(createFrameLoop)},
        JNINativeMethod{"frameLoopSurface", "(J)Landroid/view/Surface;",
                        reinterpret_cast<void*>(frameLoopSurface)},
        JNINativeMethod{"reservePhoto", "(JJJ)I", reinterpret_cast<void*>(reservePhoto)},
        JNINativeMethod{"submitPhotoResult", "(JLjava/nio/ByteBuffer;I)I",
                        reinterpret_cast<void*>(submitPhotoResult)},
        JNINativeMethod{"failPhoto", "(JJ)V", reinterpret_cast<void*>(failPhoto)},
        JNINativeMethod{"releasePhoto", "(JJ)V", reinterpret_cast<void*>(releasePhoto)},
        JNINativeMethod{"endFrameLoop", "(J)V", reinterpret_cast<void*>(endFrameLoop)},
        JNINativeMethod{"destroyFrameLoop", "(J)V", reinterpret_cast<void*>(destroyFrameLoop)},
    };
    if (env->RegisterNatives(library, methods.data(), static_cast<jint>(methods.size())) != JNI_OK) {
        return false;
    }
    jmethodID method = env->GetStaticMethodID(library, "onPhotoFrame", "(JILjava/nio/ByteBuffer;)V");
    if (method == nullptr) {
        return false;
    }
    photoCallback = {.vm = vm, .library = static_cast<jclass>(env->NewGlobalRef(library)), .method = method};
    return photoCallback.library != nullptr;
}

} // namespace tenbitrec::engine
