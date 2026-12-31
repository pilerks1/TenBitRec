#include "core/vulkan/device.h"

#include <algorithm>
#include <iterator>
#include <utility>

#include "core/vulkan/device_selection.h"

namespace tenbitrec::engine {

namespace {

std::vector<const char*> availableOf(VkPhysicalDevice device, std::span<const char* const> wanted) {
    const auto extensions = deviceExtensions(device);
    std::vector<const char*> available;
    std::ranges::copy_if(wanted, std::back_inserter(available),
                         [&](const char* name) { return hasExtension(extensions, name); });
    return available;
}

} // namespace

Result<Device> Device::create(VkInstance instance, std::span<const char* const> optionalExtensions) {
    const auto selected = selectDevice(instance);
    if (!selected) {
        return std::unexpected(selected.error());
    }

    const auto optional = availableOf(selected->physicalDevice, optionalExtensions);
    std::vector<const char*> extensions(selected->extensions.begin(), selected->extensions.end());
    extensions.insert(extensions.end(), optional.begin(), optional.end());

    // Only the baseline is enabled, so a shader that needs more fails validation on the PC too.
    BaselineFeatures enabled;
    enabled.timelineSemaphore.timelineSemaphore = VK_TRUE;
    enabled.float16.shaderFloat16 = VK_TRUE;
    enabled.storage16.storageBuffer16BitAccess = VK_TRUE;
    const float priority = 1.0F;
    const VkDeviceQueueCreateInfo queueInfo{.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
                                            .queueFamilyIndex = selected->queueFamily,
                                            .queueCount = 1,
                                            .pQueuePriorities = &priority};
    const VkDeviceCreateInfo deviceInfo{.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,
                                        .pNext = &enabled.features,
                                        .queueCreateInfoCount = 1,
                                        .pQueueCreateInfos = &queueInfo,
                                        .enabledExtensionCount =
                                            static_cast<std::uint32_t>(extensions.size()),
                                        .ppEnabledExtensionNames = extensions.data()};

    Device device;
    if (const VkResult result =
            vkCreateDevice(selected->physicalDevice, &deviceInfo, nullptr, &device.device_);
        result != VK_SUCCESS) {
        return failVulkan(result, "creating the Vulkan device");
    }
    volkLoadDevice(device.device_);
    device.physicalDevice_ = selected->physicalDevice;
    device.optional_ = optional;
    device.queueFamily_ = selected->queueFamily;
    vkGetDeviceQueue(device.device_, device.queueFamily_, 0, &device.queue_);
    vkGetPhysicalDeviceProperties(selected->physicalDevice, &device.properties_);

    const VmaVulkanFunctions functions{.vkGetInstanceProcAddr = vkGetInstanceProcAddr,
                                       .vkGetDeviceProcAddr = vkGetDeviceProcAddr};
    const VmaAllocatorCreateInfo allocatorInfo{.physicalDevice = selected->physicalDevice,
                                               .device = device.device_,
                                               .pVulkanFunctions = &functions,
                                               .instance = instance,
                                               .vulkanApiVersion = VK_API_VERSION_1_1};
    if (const VkResult result = vmaCreateAllocator(&allocatorInfo, &device.allocator_);
        result != VK_SUCCESS) {
        return failVulkan(result, "creating the memory allocator");
    }
    return device;
}

Device::Device(Device&& other) noexcept
    : device_(std::exchange(other.device_, VK_NULL_HANDLE)), physicalDevice_(other.physicalDevice_),
      optional_(std::move(other.optional_)), queue_(other.queue_), queueFamily_(other.queueFamily_),
      allocator_(std::exchange(other.allocator_, VK_NULL_HANDLE)), properties_(other.properties_) {}

Device& Device::operator=(Device&& other) noexcept {
    std::swap(device_, other.device_);
    std::swap(physicalDevice_, other.physicalDevice_);
    std::swap(optional_, other.optional_);
    std::swap(queue_, other.queue_);
    std::swap(queueFamily_, other.queueFamily_);
    std::swap(allocator_, other.allocator_);
    std::swap(properties_, other.properties_);
    return *this;
}

bool Device::hasOptional(std::string_view extension) const {
    return std::ranges::contains(optional_, extension,
                                 [](const char* name) { return std::string_view(name); });
}

Device::~Device() {
    if (allocator_ != VK_NULL_HANDLE) {
        vmaDestroyAllocator(allocator_);
    }
    if (device_ != VK_NULL_HANDLE) {
        vkDestroyDevice(device_, nullptr);
    }
}

void Device::setName(VkObjectType type, std::uint64_t handle, const char* name) const {
    if (vkSetDebugUtilsObjectNameEXT == nullptr) {
        return;
    }
    const VkDebugUtilsObjectNameInfoEXT info{.sType = VK_STRUCTURE_TYPE_DEBUG_UTILS_OBJECT_NAME_INFO_EXT,
                                             .objectType = type,
                                             .objectHandle = handle,
                                             .pObjectName = name};
    vkSetDebugUtilsObjectNameEXT(device_, &info);
}

} // namespace tenbitrec::engine
