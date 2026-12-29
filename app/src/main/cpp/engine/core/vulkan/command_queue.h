#pragma once

#include <cstdint>
#include <vector>

#include "core/error.h"
#include "core/vulkan/device.h"
#include "core/vulkan/device_handle.h"

namespace tenbitrec::engine {

// Records and submits command buffers in order, tracked by one timeline semaphore.
class CommandQueue {
public:
    static Result<CommandQueue> create(const Device& device);

    // Starts a command buffer. Hand it to submit() before starting the next one.
    Result<VkCommandBuffer> begin();
    Result<void> submit(VkCommandBuffer commands);
    // Waits for everything submitted, then makes the command buffers available to begin() again.
    Result<void> finish();

private:
    CommandQueue() = default;

    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue queue_ = VK_NULL_HANDLE;
    CommandPool pool_;
    Semaphore timeline_;
    std::vector<VkCommandBuffer> buffers_; // the pool's
    std::size_t used_ = 0;                 // how many of them hold work
    std::uint64_t submitted_ = 0;
};

} // namespace tenbitrec::engine
