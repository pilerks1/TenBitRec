#pragma once

#include <cstdint>
#include <expected>
#include <string>
#include <vector>

#include "core/error.h"
#include "core/vulkan/vulkan_api.h"

namespace tenbitrec::engine {

// The features of the engine's Vulkan baseline, chained for vkCreateDevice. Not movable: the structs
// point at each other.
struct BaselineFeatures {
    BaselineFeatures();
    BaselineFeatures(const BaselineFeatures&) = delete;
    BaselineFeatures& operator=(const BaselineFeatures&) = delete;
    ~BaselineFeatures() = default;

    VkPhysicalDeviceTimelineSemaphoreFeaturesKHR timelineSemaphore{};
    VkPhysicalDeviceShaderFloat16Int8FeaturesKHR float16{};
    VkPhysicalDevice16BitStorageFeatures storage16{};
    VkPhysicalDeviceFeatures2 features{};
};

struct SelectedDevice {
    VkPhysicalDevice physicalDevice = VK_NULL_HANDLE;
    std::uint32_t queueFamily = 0;
    std::vector<const char*> extensions; // to enable
};

std::vector<VkExtensionProperties> deviceExtensions(VkPhysicalDevice device);
bool hasExtension(const std::vector<VkExtensionProperties>& available, const char* name);

// Every GPU, discrete ones first.
std::vector<VkPhysicalDevice> rankedDevices(VkInstance instance);

// What to enable on this GPU, or the first part of the baseline it misses.
std::expected<SelectedDevice, std::string> checkBaseline(VkPhysicalDevice device);

// Finds a GPU with Vulkan 1.1, 16-bit storage, float16 arithmetic and timeline semaphores.
Result<SelectedDevice> selectDevice(VkInstance instance);

} // namespace tenbitrec::engine
