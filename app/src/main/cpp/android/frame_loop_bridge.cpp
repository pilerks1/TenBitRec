#include "frame_loop_bridge.h"

#include <array>
#include <chrono>
#include <cstdint>
#include <memory>
#include <utility>

#include <android/native_window_jni.h>

#include "android_engine.h"
#include "core/log.h"
#include "frame_contract_reader.h"
#include "jni_result.h"
#include "raw_frame_loop.h"

namespace tenbitrec::engine {
namespace {

RawFrameLoop& loopOf(jlong handle) {
    return *reinterpret_cast<RawFrameLoop*>(handle);
}

jint createFrameLoop(JNIEnv* env, jobject /*library*/, jlong engine, jobject profileBuffer, jint profileSize,
                     jint bits, jint width, jint height, jobject output) {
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
        auto loop = RawFrameLoop::create(*reinterpret_cast<AndroidEngine*>(engine),
                                         static_cast<RawPacking>(bits), width, height, std::move(*profile));
        if (!loop) {
            return std::unexpected(loop.error());
        }
        return static_cast<std::int64_t>(reinterpret_cast<std::intptr_t>(loop->release()));
    });
}

jobject frameLoopSurface(JNIEnv* env, jobject /*library*/, jlong handle) {
    return ANativeWindow_toSurface(env, loopOf(handle).window());
}

jint reservePhoto(JNIEnv* env, jobject /*library*/, jlong handle, jlong photoId, jlong timeoutMillis,
                  jobject planBuffer, jint planSize) {
    return guarded([&] {
        const auto bytes = bytesOf(env, planBuffer, planSize);
        if (!bytes) {
            return Status::InvalidInput;
        }
        const auto plan = readPhotoPlan(*bytes);
        if (!plan) {
            return statusOf(plan.error().code);
        }
        const auto reserved =
            loopOf(handle).reserve(photoId, std::chrono::milliseconds(timeoutMillis), *plan);
        if (!reserved) {
            logMessage(reserved.error().message);
            return statusOf(reserved.error().code);
        }
        return Status::Ok;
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

void endFrameLoop(JNIEnv* /*env*/, jobject /*library*/, jlong handle) {
    loopOf(handle).end();
}

void destroyFrameLoop(JNIEnv* /*env*/, jobject /*library*/, jlong handle) {
    const std::unique_ptr<RawFrameLoop> loop(&loopOf(handle));
}

} // namespace

bool registerFrameLoop(JNIEnv* env, jclass library) {
    const std::array methods{
        JNINativeMethod{"createFrameLoop", "(JLjava/nio/ByteBuffer;IIIILjava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(createFrameLoop)},
        JNINativeMethod{"frameLoopSurface", "(J)Landroid/view/Surface;",
                        reinterpret_cast<void*>(frameLoopSurface)},
        JNINativeMethod{"reservePhoto", "(JJJLjava/nio/ByteBuffer;I)I",
                        reinterpret_cast<void*>(reservePhoto)},
        JNINativeMethod{"submitPhotoResult", "(JLjava/nio/ByteBuffer;I)I",
                        reinterpret_cast<void*>(submitPhotoResult)},
        JNINativeMethod{"failPhoto", "(JJ)V", reinterpret_cast<void*>(failPhoto)},
        JNINativeMethod{"endFrameLoop", "(J)V", reinterpret_cast<void*>(endFrameLoop)},
        JNINativeMethod{"destroyFrameLoop", "(J)V", reinterpret_cast<void*>(destroyFrameLoop)},
    };
    return env->RegisterNatives(library, methods.data(), static_cast<jint>(methods.size())) == JNI_OK;
}

} // namespace tenbitrec::engine
