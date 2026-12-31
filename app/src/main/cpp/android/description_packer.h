#pragma once

#include <cstddef>
#include <cstdint>
#include <span>
#include <string>
#include <string_view>
#include <vector>

#include "core/calibration/frame_measurement.h"
#include "core/contract/frame_descriptor.h"
#include "core/pipeline_test.h"
#include "core/vulkan/device_description.h"
#include "hardware_buffer_import.h"

namespace tenbitrec::engine {

// Write a result into a buffer from Kotlin, in native byte order and without padding: a version, then every
// field in the order it is declared. An optional is a byte, then the value when it is 1; a list or string is
// its length, then its content. GpuDescriptionCodec.kt and CalibrationCodec.kt read the same order. A changed
// layout raises kDescriptionVersion there and here. They return false when the buffer is too small.
bool pack(const DeviceDescription& description, std::span<std::byte> buffer);
bool pack(const PipelineTest& test, std::span<std::byte> buffer);
bool pack(const FrameMeasurement& measurement, std::span<std::byte> buffer);
bool pack(const std::vector<PixelPosition>& positions, std::span<std::byte> buffer);
bool pack(const std::vector<std::string>& names, std::span<std::byte> buffer);
bool pack(const ImportResult& result, std::span<std::byte> buffer);
bool pack(const RawImportResult& result, std::span<std::byte> buffer);
bool pack(std::int64_t handle, std::span<std::byte> buffer);
bool packMessage(std::string_view message, std::span<std::byte> buffer);

} // namespace tenbitrec::engine
