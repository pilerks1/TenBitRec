#pragma once

#include <utility>

#include "core/vulkan/vulkan_api.h"

namespace tenbitrec::engine {

// Owns one Vulkan object that a device created. kDestroy points at volk's function pointer.
template <typename Handle, auto* kDestroy>
class DeviceHandle {
public:
    DeviceHandle() = default;
    DeviceHandle(VkDevice device, Handle handle) : device_(device), handle_(handle) {}
    DeviceHandle(DeviceHandle&& other) noexcept
        : device_(other.device_), handle_(std::exchange(other.handle_, VK_NULL_HANDLE)) {}
    DeviceHandle& operator=(DeviceHandle&& other) noexcept {
        std::swap(device_, other.device_);
        std::swap(handle_, other.handle_);
        return *this;
    }
    DeviceHandle(const DeviceHandle&) = delete;
    DeviceHandle& operator=(const DeviceHandle&) = delete;
    ~DeviceHandle() {
        if (handle_ != VK_NULL_HANDLE) {
            (*kDestroy)(device_, handle_, nullptr);
        }
    }

    Handle get() const { return handle_; }

private:
    VkDevice device_ = VK_NULL_HANDLE;
    Handle handle_ = VK_NULL_HANDLE;
};

using CommandPool = DeviceHandle<VkCommandPool, &vkDestroyCommandPool>;
using DescriptorPool = DeviceHandle<VkDescriptorPool, &vkDestroyDescriptorPool>;
using DescriptorSetLayout = DeviceHandle<VkDescriptorSetLayout, &vkDestroyDescriptorSetLayout>;
using ImageView = DeviceHandle<VkImageView, &vkDestroyImageView>;
using Pipeline = DeviceHandle<VkPipeline, &vkDestroyPipeline>;
using PipelineCacheHandle = DeviceHandle<VkPipelineCache, &vkDestroyPipelineCache>;
using PipelineLayout = DeviceHandle<VkPipelineLayout, &vkDestroyPipelineLayout>;
using Sampler = DeviceHandle<VkSampler, &vkDestroySampler>;
using Semaphore = DeviceHandle<VkSemaphore, &vkDestroySemaphore>;
using ShaderModule = DeviceHandle<VkShaderModule, &vkDestroyShaderModule>;

} // namespace tenbitrec::engine
