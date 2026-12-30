#pragma once

#include <cstdint>
#include <span>

#include "core/error.h"
#include "core/vulkan/device.h"

namespace tenbitrec::engine {

enum class BufferAccess {
    GpuOnly,
    CpuWrites, // mapped, written front to back
    CpuReads,  // mapped, in CPU-cached memory
};

// The kind of memory the allocator picks for buffers with this access.
struct BufferMemory {
    std::uint32_t type = 0;
    VkMemoryPropertyFlags properties = 0;
};
Result<BufferMemory> storageBufferMemory(const Device& device, BufferAccess access);

class Buffer {
public:
    static Result<Buffer> create(const Device& device, VkDeviceSize size, VkBufferUsageFlags usage,
                                 BufferAccess access, const char* name);

    Buffer(Buffer&& other) noexcept;
    Buffer& operator=(Buffer&& other) noexcept;
    Buffer(const Buffer&) = delete;
    Buffer& operator=(const Buffer&) = delete;
    ~Buffer();

    VkBuffer get() const { return buffer_; }
    VkDeviceSize size() const { return size_; }

    // The mapped memory; empty for GpuOnly.
    std::span<std::byte> mapped() const { return {static_cast<std::byte*>(mapped_), mapped_ ? size_ : 0}; }
    // Makes CPU writes visible to the GPU, and GPU writes to the CPU. No-ops on coherent memory.
    Result<void> flush() const;
    Result<void> invalidate() const;

private:
    Buffer() = default;

    VmaAllocator allocator_ = VK_NULL_HANDLE;
    VkBuffer buffer_ = VK_NULL_HANDLE;
    VmaAllocation allocation_ = VK_NULL_HANDLE;
    void* mapped_ = nullptr;
    VkDeviceSize size_ = 0;
};

} // namespace tenbitrec::engine
