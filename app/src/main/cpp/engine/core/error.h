#pragma once

#include <expected>
#include <string>
#include <utility>

namespace tenbitrec::engine {

enum class ErrorCode {
    InvalidInput,   // the caller's data is damaged or out of range
    Unsupported,    // valid data the engine has no processing for
    GpuUnavailable, // no Vulkan device meets the baseline
    OutOfMemory,
    DeviceLost,
    Internal,
};

struct EngineError {
    ErrorCode code;
    std::string message;
};

template <typename T>
using Result = std::expected<T, EngineError>;

inline std::unexpected<EngineError> fail(ErrorCode code, std::string message) {
    return std::unexpected(EngineError{code, std::move(message)});
}

} // namespace tenbitrec::engine
