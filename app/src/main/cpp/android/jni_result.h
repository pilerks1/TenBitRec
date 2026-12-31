#pragma once

#include <jni.h>

#include <cstddef>
#include <exception>
#include <new>
#include <optional>
#include <span>
#include <string_view>

#include "core/error.h"
#include "description_packer.h"

namespace tenbitrec::engine {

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

Status statusOf(ErrorCode code);

// What Kotlin packed into a direct buffer. Empty when it isn't one, or is smaller than size.
std::optional<std::span<const std::byte>> bytesOf(JNIEnv* env, jobject buffer, jint size);

// Packs the message and returns the status, or BufferTooSmall when it doesn't fit.
Status failWith(Status status, std::string_view message, std::span<std::byte> buffer);

// Runs a call that returns a Status. No C++ exception leaves it.
template <typename Call>
jint guarded(Call call) {
    try {
        return static_cast<jint>(call());
    } catch (const std::bad_alloc&) {
        return static_cast<jint>(Status::OutOfMemory);
    } catch (...) {
        return static_cast<jint>(Status::Internal);
    }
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

} // namespace tenbitrec::engine
