#pragma once

#include <cstdint>
#include <string>

#include "core/error.h"
#include "core/vulkan/vulkan_api.h"

namespace tenbitrec::engine {

// The logical device, its one queue and its memory allocator. Used by the engine's worker thread only.
class Device {
public:
    // Picks a GPU that meets the engine's Vulkan baseline, a discrete one first.
    static Result<Device> create(VkInstance instance);

    Device(Device&& other) noexcept;
    Device& operator=(Device&& other) noexcept;
    Device(const Device&) = delete;
    Device& operator=(const Device&) = delete;
    ~Device();

    VkDevice get() const { return device_; }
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
    VkQueue queue_ = VK_NULL_HANDLE;
    std::uint32_t queueFamily_ = 0;
    VmaAllocator allocator_ = VK_NULL_HANDLE;
    VkPhysicalDeviceProperties properties_{};
};

} // namespace tenbitrec::engine
