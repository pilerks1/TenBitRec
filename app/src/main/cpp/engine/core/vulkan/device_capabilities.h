#pragma once

#include <cstdint>
#include <vector>

#include "core/vulkan/device_description.h"
#include "core/vulkan/vulkan_api.h"

namespace tenbitrec::engine {

// One GPU and what may be asked of it.
struct DeviceQuery {
    VkPhysicalDevice device = VK_NULL_HANDLE;
    std::uint32_t version = 0; // the lower of the instance's and the GPU's
    std::vector<VkExtensionProperties> extensions;

    // Whether structs that became core in a Vulkan version, or come with an extension, may be read.
    bool supports(std::uint32_t coreVersion, const char* extension) const;
};

// Puts a Vulkan struct at the front of a pNext chain.
template <typename Struct>
void chain(void*& next, Struct& added, VkStructureType type) {
    added.sType = type;
    added.pNext = next;
    next = &added;
}

ComputeLimits readComputeLimits(const DeviceQuery& query);
GpuFeatures readFeatures(const DeviceQuery& query);

} // namespace tenbitrec::engine
