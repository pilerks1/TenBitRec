#include "core/vulkan/device_selection.h"

#include <algorithm>
#include <array>
#include <cstring>
#include <optional>

#include "core/log.h"

namespace tenbitrec::engine {
namespace {

constexpr std::array kRequiredExtensions{VK_KHR_TIMELINE_SEMAPHORE_EXTENSION_NAME,
                                         VK_KHR_SHADER_FLOAT16_INT8_EXTENSION_NAME};
// Lets debug builds carry shader source for RenderDoc.
constexpr const char* kShaderDebugInfo = VK_KHR_SHADER_NON_SEMANTIC_INFO_EXTENSION_NAME;

bool hasExtension(const std::vector<VkExtensionProperties>& available, const char* name) {
    return std::ranges::any_of(available, [name](const VkExtensionProperties& extension) {
        return std::strcmp(static_cast<const char*>(extension.extensionName), name) == 0;
    });
}

std::optional<std::uint32_t> findComputeQueue(VkPhysicalDevice device) {
    std::uint32_t count = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(device, &count, nullptr);
    std::vector<VkQueueFamilyProperties> families(count);
    vkGetPhysicalDeviceQueueFamilyProperties(device, &count, families.data());
    for (std::uint32_t family = 0; family < count; ++family) {
        if ((families[family].queueFlags & VK_QUEUE_COMPUTE_BIT) != 0U) {
            return family;
        }
    }
    return std::nullopt;
}

// Empty when the device misses part of the baseline.
std::optional<SelectedDevice> checkBaseline(VkPhysicalDevice device) {
    VkPhysicalDeviceProperties properties{};
    vkGetPhysicalDeviceProperties(device, &properties);
    const auto queueFamily = findComputeQueue(device);
    if (properties.apiVersion < VK_API_VERSION_1_1 || !queueFamily) {
        return std::nullopt;
    }

    std::uint32_t count = 0;
    vkEnumerateDeviceExtensionProperties(device, nullptr, &count, nullptr);
    std::vector<VkExtensionProperties> available(count);
    vkEnumerateDeviceExtensionProperties(device, nullptr, &count, available.data());
    if (!std::ranges::all_of(kRequiredExtensions,
                             [&available](const char* name) { return hasExtension(available, name); })) {
        return std::nullopt;
    }

    BaselineFeatures supported;
    vkGetPhysicalDeviceFeatures2(device, &supported.features);
    if (supported.timelineSemaphore.timelineSemaphore == VK_FALSE ||
        supported.float16.shaderFloat16 == VK_FALSE ||
        supported.storage16.storageBuffer16BitAccess == VK_FALSE) {
        return std::nullopt;
    }

    SelectedDevice selected{.physicalDevice = device, .queueFamily = *queueFamily};
    selected.extensions.assign(kRequiredExtensions.begin(), kRequiredExtensions.end());
    if (hasExtension(available, kShaderDebugInfo)) {
        selected.extensions.push_back(kShaderDebugInfo);
    } else {
#ifdef ENGINE_DEBUG
        logMessage(
            "The GPU lacks VK_KHR_shader_non_semantic_info, which debug shaders use, so they may fail");
#endif
    }
    return selected;
}

bool isDiscrete(VkPhysicalDevice device) {
    VkPhysicalDeviceProperties properties{};
    vkGetPhysicalDeviceProperties(device, &properties);
    return properties.deviceType == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU;
}

} // namespace

BaselineFeatures::BaselineFeatures() {
    timelineSemaphore.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_TIMELINE_SEMAPHORE_FEATURES_KHR;
    float16.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_FLOAT16_INT8_FEATURES_KHR;
    float16.pNext = &timelineSemaphore;
    storage16.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_16BIT_STORAGE_FEATURES;
    storage16.pNext = &float16;
    features.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2;
    features.pNext = &storage16;
}

Result<SelectedDevice> selectDevice(VkInstance instance) {
    std::uint32_t count = 0;
    vkEnumeratePhysicalDevices(instance, &count, nullptr);
    std::vector<VkPhysicalDevice> devices(count);
    vkEnumeratePhysicalDevices(instance, &count, devices.data());
    devices.resize(count);
    std::ranges::stable_partition(devices, isDiscrete);
    for (VkPhysicalDevice device : devices) {
        if (auto selected = checkBaseline(device)) {
            return *selected;
        }
    }
    return fail(ErrorCode::GpuUnavailable,
                "No GPU supports Vulkan 1.1 with 16-bit storage, float16 and timeline semaphores");
}

} // namespace tenbitrec::engine
