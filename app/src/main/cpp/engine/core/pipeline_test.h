#pragma once

#include <cstdint>

#include "core/error.h"

namespace tenbitrec::engine {

struct PipelineTest {
    std::uint32_t buildMilliseconds = 0;
    // Vulkan memory type and its VkMemoryPropertyFlags, for buffers the CPU writes (RAW) and reads (images).
    std::uint32_t inputMemoryType = 0;
    std::uint32_t inputMemoryProperties = 0;
    std::uint32_t outputMemoryType = 0;
    std::uint32_t outputMemoryProperties = 0;
};

// Builds every shader pipeline on this GPU, without a pipeline cache, and releases everything again.
// Must not run beside an Engine: loading a second Vulkan instance replaces volk's global functions.
Result<PipelineTest> testPipelines();

} // namespace tenbitrec::engine
