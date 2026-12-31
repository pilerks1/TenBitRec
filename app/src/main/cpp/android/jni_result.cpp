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

Status failWith(Status status, std::string_view message, std::span<std::byte> buffer) {
    return packMessage(message, buffer) ? status : Status::BufferTooSmall;
}

} // namespace tenbitrec::engine
