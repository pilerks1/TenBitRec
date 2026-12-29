#pragma once

// volk loads every Vulkan function at runtime; VMA uses volk's pointers.
#include <volk.h>

#include <vk_mem_alloc.h>

#include <string>

#include "core/error.h"

namespace tenbitrec::engine {

// Turns a failed VkResult into an EngineError that names the step.
inline std::unexpected<EngineError> failVulkan(VkResult result, const char* step) {
    switch (result) {
    case VK_ERROR_DEVICE_LOST:
        return fail(ErrorCode::DeviceLost, "The GPU stopped responding");
    case VK_ERROR_OUT_OF_HOST_MEMORY:
    case VK_ERROR_OUT_OF_DEVICE_MEMORY:
        return fail(ErrorCode::OutOfMemory, std::string("Not enough memory for ") + step);
    default:
        return fail(ErrorCode::Internal,
                    std::string("Vulkan error ") + std::to_string(static_cast<int>(result)) + " in " + step);
    }
}

} // namespace tenbitrec::engine
