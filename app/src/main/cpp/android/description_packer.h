#pragma once

#include <cstddef>
#include <cstdint>
#include <span>
#include <string_view>

#include "core/pipeline_test.h"
#include "core/vulkan/device_description.h"

namespace tenbitrec::engine {

// Write a result into a buffer from Kotlin, in native byte order and without padding: a version, then every
// field in the order it is declared. An optional is a byte, then the value when it is 1; a list or string is
// its length, then its content. GpuDescriptionCodec.kt reads the same order. A changed layout raises
// kDescriptionVersion there and here. They return false when the buffer is too small.
bool pack(const DeviceDescription& description, std::span<std::byte> buffer);
bool pack(const PipelineTest& test, std::span<std::byte> buffer);
bool pack(std::int64_t handle, std::span<std::byte> buffer);
bool packMessage(std::string_view message, std::span<std::byte> buffer);

} // namespace tenbitrec::engine
