#include "jni_result.h"

namespace tenbitrec::engine {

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

std::optional<std::span<const std::byte>> bytesOf(JNIEnv* env, jobject buffer, jint size) {
    const auto* const address = static_cast<const std::byte*>(env->GetDirectBufferAddress(buffer));
    if (address == nullptr || size < 0 || size > env->GetDirectBufferCapacity(buffer)) {
        return std::nullopt;
    }
    return std::span(address, static_cast<std::size_t>(size));
}

Status failWith(Status status, std::string_view message, std::span<std::byte> buffer) {
    return packMessage(message, buffer) ? status : Status::BufferTooSmall;
}

} // namespace tenbitrec::engine
