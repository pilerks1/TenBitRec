#include "core/vulkan/command_queue.h"

namespace tenbitrec::engine {
namespace {

// Far beyond any develop; reaching it means the GPU hangs.
constexpr std::uint64_t kTimeoutNanoseconds = 30'000'000'000;

} // namespace

Result<CommandQueue> CommandQueue::create(const Device& device) {
    CommandQueue queue;
    queue.device_ = device.get();
    queue.queue_ = device.queue();

    const VkCommandPoolCreateInfo poolInfo{.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
                                           .flags = VK_COMMAND_POOL_CREATE_TRANSIENT_BIT,
                                           .queueFamilyIndex = device.queueFamily()};
    VkCommandPool pool = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateCommandPool(device.get(), &poolInfo, nullptr, &pool);
        result != VK_SUCCESS) {
        return failVulkan(result, "creating the command pool");
    }
    queue.pool_ = CommandPool(device.get(), pool);

    const VkSemaphoreTypeCreateInfoKHR typeInfo{.sType = VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO_KHR,
                                                .semaphoreType = VK_SEMAPHORE_TYPE_TIMELINE_KHR};
    const VkSemaphoreCreateInfo semaphoreInfo{.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO,
                                              .pNext = &typeInfo};
    VkSemaphore timeline = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateSemaphore(device.get(), &semaphoreInfo, nullptr, &timeline);
        result != VK_SUCCESS) {
        return failVulkan(result, "creating the timeline semaphore");
    }
    queue.timeline_ = Semaphore(device.get(), timeline);
    return queue;
}

Result<VkCommandBuffer> CommandQueue::begin() {
    if (used_ == buffers_.size()) {
        const VkCommandBufferAllocateInfo allocateInfo{.sType =
                                                           VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
                                                       .commandPool = pool_.get(),
                                                       .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
                                                       .commandBufferCount = 1};
        VkCommandBuffer added = VK_NULL_HANDLE;
        if (const VkResult result = vkAllocateCommandBuffers(device_, &allocateInfo, &added);
            result != VK_SUCCESS) {
            return failVulkan(result, "allocating a command buffer");
        }
        buffers_.push_back(added);
    }
    const VkCommandBuffer commands = buffers_[used_++];
    const VkCommandBufferBeginInfo beginInfo{.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
                                             .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT};
    if (const VkResult result = vkBeginCommandBuffer(commands, &beginInfo); result != VK_SUCCESS) {
        return failVulkan(result, "starting a command buffer");
    }
    return commands;
}

Result<void> CommandQueue::submit(VkCommandBuffer commands) {
    if (const VkResult result = vkEndCommandBuffer(commands); result != VK_SUCCESS) {
        return failVulkan(result, "recording a command buffer");
    }
    const std::uint64_t value = submitted_ + 1;
    const VkSemaphore semaphore = timeline_.get();
    const VkTimelineSemaphoreSubmitInfoKHR timelineInfo{
        .sType = VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO_KHR,
        .signalSemaphoreValueCount = 1,
        .pSignalSemaphoreValues = &value};
    const VkSubmitInfo submitInfo{.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
                                  .pNext = &timelineInfo,
                                  .commandBufferCount = 1,
                                  .pCommandBuffers = &commands,
                                  .signalSemaphoreCount = 1,
                                  .pSignalSemaphores = &semaphore};
    if (const VkResult result = vkQueueSubmit(queue_, 1, &submitInfo, VK_NULL_HANDLE); result != VK_SUCCESS) {
        return failVulkan(result, "submitting work to the GPU");
    }
    submitted_ = value;
    return {};
}

Result<void> CommandQueue::finish() {
    const VkSemaphore semaphore = timeline_.get();
    const VkSemaphoreWaitInfoKHR waitInfo{.sType = VK_STRUCTURE_TYPE_SEMAPHORE_WAIT_INFO_KHR,
                                          .semaphoreCount = 1,
                                          .pSemaphores = &semaphore,
                                          .pValues = &submitted_};
    VkResult result = vkWaitSemaphoresKHR(device_, &waitInfo, kTimeoutNanoseconds);
    if (result != VK_SUCCESS && result != VK_ERROR_DEVICE_LOST) {
        // The caller frees the work's memory next, so the GPU must be done with it first.
        vkDeviceWaitIdle(device_);
    }
    if (result == VK_TIMEOUT) {
        result = VK_ERROR_DEVICE_LOST; // treated as one
    }
    if (result != VK_SUCCESS) {
        return failVulkan(result, "waiting for the GPU");
    }
    if (result = vkResetCommandPool(device_, pool_.get(), 0); result != VK_SUCCESS) {
        return failVulkan(result, "resetting the command pool");
    }
    used_ = 0;
    return {};
}

} // namespace tenbitrec::engine
