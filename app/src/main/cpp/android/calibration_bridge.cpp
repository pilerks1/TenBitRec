#include "calibration_bridge.h"

#include <array>
#include <cstdint>
#include <span>

#include "core/calibration/frame_measurement.h"
#include "jni_result.h"

namespace tenbitrec::engine {
namespace {

std::span<const std::uint16_t> pixelsOf(JNIEnv* env, jobject buffer) {
    const auto* const address = static_cast<const std::uint16_t*>(env->GetDirectBufferAddress(buffer));
    if (address == nullptr) {
        return {};
    }
    return {address, static_cast<std::size_t>(env->GetDirectBufferCapacity(buffer)) / sizeof(std::uint16_t)};
}

FramePair pairOf(JNIEnv* env, jobject first, jobject second, jint width, jint height) {
    return {.width = static_cast<std::uint32_t>(width),
            .height = static_cast<std::uint32_t>(height),
            .first = pixelsOf(env, first),
            .second = pixelsOf(env, second)};
}

jint measureFramesNative(JNIEnv* env, jobject /*library*/, jobject first, jobject second, jint width,
                         jint height, jfloatArray black, jfloat white, jobject output) {
    return packResult(env, output, [&]() -> Result<FrameMeasurement> {
        SensorLevels levels{.black = {}, .white = white};
        if (env->GetArrayLength(black) != static_cast<jsize>(levels.black.size())) {
            return fail(ErrorCode::InvalidInput, "Four black levels are needed");
        }
        env->GetFloatArrayRegion(black, 0, static_cast<jsize>(levels.black.size()), levels.black.data());
        return measureFrames(pairOf(env, first, second, width, height), levels);
    });
}

jint findHotPixelsNative(JNIEnv* env, jobject /*library*/, jobject first, jobject second, jint width,
                         jint height, jdouble threshold, jobject output) {
    return packResult(env, output,
                      [&] { return findHotPixels(pairOf(env, first, second, width, height), threshold); });
}

} // namespace

bool registerCalibration(JNIEnv* env, jclass library) {
    const std::array methods{
        JNINativeMethod{"measureFrames",
                        "(Ljava/nio/ByteBuffer;Ljava/nio/ByteBuffer;II[FFLjava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(measureFramesNative)},
        JNINativeMethod{"findHotPixels",
                        "(Ljava/nio/ByteBuffer;Ljava/nio/ByteBuffer;IIDLjava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(findHotPixelsNative)},
    };
    return env->RegisterNatives(library, methods.data(), static_cast<jint>(methods.size())) == JNI_OK;
}

} // namespace tenbitrec::engine
