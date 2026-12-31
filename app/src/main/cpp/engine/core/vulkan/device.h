#pragma once

#include <cstdint>
#include <span>
#include <string>
#include <string_view>
#include <vector>

#include "core/error.h"
#include "core/vulkan/vulkan_api.h"

namespace tenbitrec::engine {

// The logical device, its one queue and its memory allocator. The queue belongs to the engine's worker
// thread; memory may be allocated on any thread.
class Device {
public:
    // Picks a GPU that meets the engine's Vulkan baseline, a discrete one first.
    // The optional extensions are turned on where the GPU has them.
    static Result<Device> create(VkInstance instance, std::span<const char* const> optionalExtensions = {});

    Device(Device&& other) noexcept;
    Device& operator=(Device&& other) noexcept;
    Device(const Device&) = delete;
    Device& operator=(const Device&) = delete;
    ~Device();

    VkDevice get() const { return device_; }
    VkPhysicalDevice physicalDevice() const { return physicalDevice_; }
    bool hasOptional(std::string_view extension) const;
    VkQueue queue() const { return queue_; }
    std::uint32_t queueFamily() const { return queueFamily_; }
    VmaAllocator allocator() const { return allocator_; }
    const VkPhysicalDeviceLimits& limits() const { return properties_.limits; }
    std::string name() const { return static_cast<const char*>(properties_.deviceName); }

    // Names an object for validation messages and GPU captures. Does nothing in release builds.
    void setName(VkObjectType type, std::uint64_t handle, const char* name) const;

private:
    Device() = default;

    VkDevice device_ = VK_NULL_HANDLE;
    VkPhysicalDevice physicalDevice_ = VK_NULL_HANDLE;
    std::vector<const char*> optional_; // turned on
    VkQueue queue_ = VK_NULL_HANDLE;
    std::uint32_t queueFamily_ = 0;
    VmaAllocator allocator_ = VK_NULL_HANDLE;
    VkPhysicalDeviceProperties properties_{};
};

} // namespace tenbitrec::engine
