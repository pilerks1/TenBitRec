#pragma once

#include <cstddef>
#include <cstdint>
#include <span>
#include <string>

#include <android/hardware_buffer.h>

#include "core/error.h"

namespace tenbitrec::engine {

// Whether the GPU can use a buffer in place. The detail is the reason when it can't, and otherwise what the
// buffer is to Vulkan.
struct ImportResult {
    bool isUsable = false;
    std::string detail;
};

struct RawImportResult {
    ImportResult hardwareBuffer;
    ImportResult hostPointer;
};

// A RAW image as the camera would deliver it: the buffer, which may be null, and its mapped rows.
struct RawImage {
    AHardwareBuffer* buffer = nullptr;
    std::span<std::byte> rows;
    std::size_t rowStride = 0;
};

// Imports the image both ways, copies it on the GPU, and compares the copy with what the CPU sees. Each call
// makes its own Vulkan device, so no engine may exist.
Result<RawImportResult> importRawImage(const RawImage& image);

// Imports an encoder's input buffer, writes every plane on the GPU, reads it back and compares. No engine
// may exist.
Result<ImportResult> writeEncoderBuffer(AHardwareBuffer* buffer);

} // namespace tenbitrec::engine
