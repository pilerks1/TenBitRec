#include "compatibility_bridge.h"

#include <array>
#include <cstddef>
#include <cstdint>
#include <span>

#include <android/hardware_buffer_jni.h>

#include "android_engine.h"
#include "core/log.h"
#include "hardware_buffer_import.h"
#include "jni_result.h"
#include "photo_test.h"

namespace tenbitrec::engine {
namespace {

std::span<std::byte> bytesOfBuffer(JNIEnv* env, jobject buffer) {
    auto* const address = static_cast<std::byte*>(env->GetDirectBufferAddress(buffer));
    return address == nullptr
               ? std::span<std::byte>{}
               : std::span(address, static_cast<std::size_t>(env->GetDirectBufferCapacity(buffer)));
}

jint testRawImport(JNIEnv* env, jobject /*library*/, jobject hardwareBuffer, jobject rows, jint rowStride,
                   jobject output) {
    return packResult(env, output, [&]() -> Result<RawImportResult> {
        const auto bytes = bytesOfBuffer(env, rows);
        if (bytes.empty()) {
            return fail(ErrorCode::InvalidInput, "The RAW image isn't in a direct buffer");
        }
        return importRawImage({.buffer = hardwareBuffer == nullptr
                                             ? nullptr
                                             : AHardwareBuffer_fromHardwareBuffer(env, hardwareBuffer),
                               .rows = bytes,
                               .rowStride = static_cast<std::size_t>(rowStride)});
    });
}

jint testEncoderBuffer(JNIEnv* env, jobject /*library*/, jobject hardwareBuffer, jobject output) {
    return packResult(env, output, [&] {
        return writeEncoderBuffer(AHardwareBuffer_fromHardwareBuffer(env, hardwareBuffer));
    });
}

jint developTestPhoto(JNIEnv* env, jobject /*library*/, jlong engine, jlong photoId, jobject rows,
                      jint rowStride, jintArray layout, jfloat black, jfloat white) {
    return guarded([&] {
        // Bits, color filter, RAW width and height, image width and height, chroma location.
        std::array<jint, 7> values{};
        if (env->GetArrayLength(layout) != static_cast<jsize>(values.size())) {
            return Status::InvalidInput;
        }
        env->GetIntArrayRegion(layout, 0, static_cast<jsize>(values.size()), values.data());
        const auto [bits, filter, width, height, imageWidth, imageHeight, chroma] = values;
        const TestFrame frame{.packing = static_cast<RawPacking>(bits),
                              .cfaPattern = static_cast<CfaPattern>(filter),
                              .width = static_cast<std::uint32_t>(width),
                              .height = static_cast<std::uint32_t>(height),
                              .rowStride = static_cast<std::size_t>(rowStride),
                              .rows = bytesOfBuffer(env, rows),
                              .black = black,
                              .white = white,
                              .crop = {.x = 0,
                                       .y = 0,
                                       .width = static_cast<std::uint32_t>(imageWidth),
                                       .height = static_cast<std::uint32_t>(imageHeight)}};
        const auto started = developTestFrame(*reinterpret_cast<AndroidEngine*>(engine), photoId, frame,
                                              static_cast<ChromaLocation>(chroma));
        if (!started) {
            logMessage(started.error().message);
            return statusOf(started.error().code);
        }
        return Status::Ok;
    });
}

} // namespace

bool registerCompatibility(JNIEnv* env, jclass library) {
    const std::array methods{
        JNINativeMethod{"testRawImport",
                        "(Landroid/hardware/HardwareBuffer;Ljava/nio/ByteBuffer;ILjava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(testRawImport)},
        JNINativeMethod{"testEncoderBuffer", "(Landroid/hardware/HardwareBuffer;Ljava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(testEncoderBuffer)},
        JNINativeMethod{"developTestPhoto", "(JJLjava/nio/ByteBuffer;I[IFF)I",
                        reinterpret_cast<void*>(developTestPhoto)},
    };
    return env->RegisterNatives(library, methods.data(), static_cast<jint>(methods.size())) == JNI_OK;
}

} // namespace tenbitrec::engine
