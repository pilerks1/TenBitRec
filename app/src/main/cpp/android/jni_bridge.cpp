#include <jni.h>

#include <array>
#include <cstddef>
#include <exception>
#include <new>
#include <span>
#include <string_view>

#include "core/error.h"
#include "core/pipeline_test.h"
#include "core/vulkan/device_description.h"
#include "description_packer.h"

namespace tenbitrec::engine {
namespace {

// Returned to Kotlin, where EngineStatus has the same values.
enum class Status : jint {
    Ok = 0,
    BufferTooSmall = 1,
    InvalidInput = 2,
    Unsupported = 3,
    GpuUnavailable = 4,
    OutOfMemory = 5,
    DeviceLost = 6,
    Internal = 7,
};

Status statusOf(ErrorCode code) {
    switch (code) {
    case ErrorCode::InvalidInput:
        return Status::InvalidInput;
    case ErrorCode::Unsupported:
        return Status::Unsupported;
    case ErrorCode::GpuUnavailable:
        return Status::GpuUnavailable;
    case ErrorCode::OutOfMemory:
        return Status::OutOfMemory;
    case ErrorCode::DeviceLost:
        return Status::DeviceLost;
    case ErrorCode::Internal:
        return Status::Internal;
    }
    return Status::Internal;
}

Status failWith(Status status, std::string_view message, std::span<std::byte> buffer) {
    return packMessage(message, buffer) ? status : Status::BufferTooSmall;
}

// Runs one engine call and packs its result, or its error message, into the direct buffer. No C++
// exception leaves it.
template <typename Call>
jint packResult(JNIEnv* env, jobject output, Call call) {
    auto* const address = static_cast<std::byte*>(env->GetDirectBufferAddress(output));
    if (address == nullptr) {
        return static_cast<jint>(Status::BufferTooSmall);
    }
    const std::span buffer(address, static_cast<std::size_t>(env->GetDirectBufferCapacity(output)));
    Status status = Status::Ok;
    try {
        const auto result = call();
        if (!result) {
            status = failWith(statusOf(result.error().code), result.error().message, buffer);
        } else if (!pack(*result, buffer)) {
            status = Status::BufferTooSmall;
        }
    } catch (const std::bad_alloc&) {
        status = failWith(Status::OutOfMemory, "Out of memory", buffer);
    } catch (const std::exception& error) {
        status = failWith(Status::Internal, error.what(), buffer);
    } catch (...) {
        status = failWith(Status::Internal, "Unknown native error", buffer);
    }
    return static_cast<jint>(status);
}

jint describeDeviceNative(JNIEnv* env, jobject /*library*/, jobject output) {
    return packResult(env, output, describeDevice);
}

jint testPipelinesNative(JNIEnv* env, jobject /*library*/, jobject output) {
    return packResult(env, output, testPipelines);
}

} // namespace
} // namespace tenbitrec::engine

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    using namespace tenbitrec::engine;
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }
    jclass library = env->FindClass("com/pilerks1/tenbitrec/camera/processing/NativeEngineLibrary");
    if (library == nullptr) {
        return JNI_ERR;
    }
    const std::array methods{
        JNINativeMethod{"describeDevice", "(Ljava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(describeDeviceNative)},
        JNINativeMethod{"testPipelines", "(Ljava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(testPipelinesNative)},
    };
    const jint registered = env->RegisterNatives(library, methods.data(), static_cast<jint>(methods.size()));
    env->DeleteLocalRef(library);
    return registered == JNI_OK ? JNI_VERSION_1_6 : JNI_ERR;
}
