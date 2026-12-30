#include "core/vulkan/device_description.h"

#include <algorithm>
#include <array>
#include <span>
#include <utility>

#include "core/vulkan/device_capabilities.h"
#include "core/vulkan/device_selection.h"
#include "core/vulkan/instance.h"

namespace tenbitrec::engine {
namespace {

// Image formats the passes use or may use, then the RGB ones encoders take.
constexpr std::array kFormats{
    std::pair{"RGBA16F", VK_FORMAT_R16G16B16A16_SFLOAT},
    std::pair{"R16F", VK_FORMAT_R16_SFLOAT},
    std::pair{"R16_UINT", VK_FORMAT_R16_UINT},
    std::pair{"R16_UNORM", VK_FORMAT_R16_UNORM},
    std::pair{"RGBA_1010102 (10-bit RGB)", VK_FORMAT_A2B10G10R10_UNORM_PACK32},
    std::pair{"RGBA_8888 (8-bit RGB)", VK_FORMAT_R8G8B8A8_UNORM},
};

// The Y'CbCr formats encoders take, and the formats of their planes. Vulkan 1.1 added most of them.
constexpr std::array kEncoderFormats{
    std::pair{"P010 (10-bit 4:2:0)", VK_FORMAT_G10X6_B10X6R10X6_2PLANE_420_UNORM_3PACK16},
    std::pair{"P010 Y Plane", VK_FORMAT_R10X6_UNORM_PACK16},
    std::pair{"P010 CbCr Plane", VK_FORMAT_R10X6G10X6_UNORM_2PACK16},
    std::pair{"NV12 (8-bit 4:2:0)", VK_FORMAT_G8_B8R8_2PLANE_420_UNORM},
    std::pair{"NV12 Y Plane", VK_FORMAT_R8_UNORM},
    std::pair{"NV12 CbCr Plane", VK_FORMAT_R8G8_UNORM},
};

GpuIdentity readIdentity(const DeviceQuery& query) {
    VkPhysicalDeviceProperties properties{};
    vkGetPhysicalDeviceProperties(query.device, &properties);
    GpuIdentity identity{.name = static_cast<const char*>(properties.deviceName),
                         .vendorId = properties.vendorID,
                         .deviceId = properties.deviceID,
                         .deviceType = static_cast<std::uint32_t>(properties.deviceType),
                         .loaderVersion = volkGetInstanceVersion(),
                         .apiVersion = properties.apiVersion,
                         .driverVersion = properties.driverVersion};
    if (query.supports(VK_API_VERSION_1_2, VK_KHR_DRIVER_PROPERTIES_EXTENSION_NAME)) {
        VkPhysicalDeviceDriverProperties driver{.driverID = VK_DRIVER_ID_MAX_ENUM};
        VkPhysicalDeviceProperties2 chained{.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};
        chain(chained.pNext, driver, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES);
        vkGetPhysicalDeviceProperties2(query.device, &chained);
        const VkConformanceVersion& version = driver.conformanceVersion;
        identity.driverName = static_cast<const char*>(driver.driverName);
        identity.driverInfo = static_cast<const char*>(driver.driverInfo);
        identity.conformanceVersion = std::to_string(version.major) + "." + std::to_string(version.minor) +
                                      "." + std::to_string(version.subminor) + "." +
                                      std::to_string(version.patch);
    }
    return identity;
}

std::vector<QueueFamily> readQueueFamilies(VkPhysicalDevice device) {
    std::uint32_t count = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(device, &count, nullptr);
    std::vector<VkQueueFamilyProperties> reported(count);
    vkGetPhysicalDeviceQueueFamilyProperties(device, &count, reported.data());
    std::vector<QueueFamily> families;
    families.reserve(reported.size());
    for (const auto& family : reported) {
        families.push_back({.flags = family.queueFlags,
                            .count = family.queueCount,
                            .timestampBits = family.timestampValidBits});
    }
    return families;
}

std::vector<FormatSupport> readFormats(const DeviceQuery& query) {
    std::vector<FormatSupport> formats;
    const auto read = [&](const auto& list) {
        for (const auto& [name, format] : list) {
            VkFormatProperties properties{};
            vkGetPhysicalDeviceFormatProperties(query.device, format, &properties);
            formats.push_back({.name = name, .features = properties.optimalTilingFeatures});
        }
    };
    read(kFormats);
    if (query.version >= VK_API_VERSION_1_1) {
        read(kEncoderFormats);
    }
    return formats;
}

void readMemory(const DeviceQuery& query, DeviceDescription& description) {
    VkPhysicalDeviceMemoryBudgetPropertiesEXT budget{};
    VkPhysicalDeviceMemoryProperties2 reported{.sType =
                                                   VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MEMORY_PROPERTIES_2};
    const bool hasCore11 = query.version >= VK_API_VERSION_1_1;
    const bool hasBudget = hasCore11 && hasExtension(query.extensions, VK_EXT_MEMORY_BUDGET_EXTENSION_NAME);
    if (hasBudget) {
        chain(reported.pNext, budget, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MEMORY_BUDGET_PROPERTIES_EXT);
    }
    if (hasCore11) {
        vkGetPhysicalDeviceMemoryProperties2(query.device, &reported);
    } else {
        vkGetPhysicalDeviceMemoryProperties(query.device, &reported.memoryProperties);
    }
    const VkPhysicalDeviceMemoryProperties& memory = reported.memoryProperties;
    for (std::uint32_t i = 0; i < memory.memoryHeapCount; ++i) {
        MemoryHeap heap{.bytes = memory.memoryHeaps[i].size, .flags = memory.memoryHeaps[i].flags};
        if (hasBudget) {
            heap.budgetBytes = budget.heapBudget[i];
            heap.usedBytes = budget.heapUsage[i];
        }
        description.heaps.push_back(heap);
    }
    for (const auto& type : std::span(memory.memoryTypes).first(memory.memoryTypeCount)) {
        description.memoryTypes.push_back({.heap = type.heapIndex, .properties = type.propertyFlags});
    }
}

} // namespace

Result<DeviceDescription> describeDevice() {
    const auto instance = Instance::create(InstanceVersion::Highest);
    if (!instance) {
        return std::unexpected(instance.error());
    }
    const auto devices = rankedDevices(instance->get());
    if (devices.empty()) {
        return fail(ErrorCode::GpuUnavailable, "No GPU supports Vulkan");
    }
    const auto usable = std::ranges::find_if(
        devices, [](VkPhysicalDevice device) { return checkBaseline(device).has_value(); });
    VkPhysicalDevice device = usable == devices.end() ? devices.front() : *usable;

    VkPhysicalDeviceProperties properties{};
    vkGetPhysicalDeviceProperties(device, &properties);
    const DeviceQuery query{.device = device,
                            .version = std::min(properties.apiVersion, volkGetInstanceVersion()),
                            .extensions = deviceExtensions(device)};
    DeviceDescription description{.identity = readIdentity(query),
                                  .limits = readComputeLimits(query),
                                  .features = readFeatures(query),
                                  .queueFamilies = readQueueFamilies(device),
                                  .formats = readFormats(query)};
    if (usable == devices.end()) {
        description.missingBaseline = checkBaseline(device).error();
    }
    readMemory(query, description);
    for (const auto& extension : query.extensions) {
        description.extensions.push_back(
            {.name = static_cast<const char*>(extension.extensionName), .version = extension.specVersion});
    }
    return description;
}

} // namespace tenbitrec::engine
