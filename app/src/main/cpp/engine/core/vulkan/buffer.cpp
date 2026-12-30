#include "core/vulkan/buffer.h"

#include <utility>

namespace tenbitrec::engine {
namespace {

VmaAllocationCreateFlags allocationFlags(BufferAccess access) {
    switch (access) {
    case BufferAccess::GpuOnly:
        return 0;
    case BufferAccess::CpuWrites:
        return VMA_ALLOCATION_CREATE_MAPPED_BIT | VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT;
    case BufferAccess::CpuReads:
        return VMA_ALLOCATION_CREATE_MAPPED_BIT | VMA_ALLOCATION_CREATE_HOST_ACCESS_RANDOM_BIT;
    }
    return 0;
}

} // namespace

Result<BufferMemory> storageBufferMemory(const Device& device, BufferAccess access) {
    const VkBufferCreateInfo bufferInfo{.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
                                        .size = 1,
                                        .usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT};
    const VmaAllocationCreateInfo allocationInfo{.flags = allocationFlags(access),
                                                 .usage = VMA_MEMORY_USAGE_AUTO};
    BufferMemory memory;
    if (const VkResult result = vmaFindMemoryTypeIndexForBufferInfo(device.allocator(), &bufferInfo,
                                                                    &allocationInfo, &memory.type);
        result != VK_SUCCESS) {
        return failVulkan(result, "choosing buffer memory");
    }
    vmaGetMemoryTypeProperties(device.allocator(), memory.type, &memory.properties);
    return memory;
}

Result<Buffer> Buffer::create(const Device& device, VkDeviceSize size, VkBufferUsageFlags usage,
                              BufferAccess access, const char* name) {
    if ((usage & VK_BUFFER_USAGE_STORAGE_BUFFER_BIT) != 0U && size > device.limits().maxStorageBufferRange) {
        return fail(ErrorCode::OutOfMemory, "The image is larger than this GPU's buffers can be");
    }
    const VkBufferCreateInfo bufferInfo{
        .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = size, .usage = usage};
    const VmaAllocationCreateInfo allocationInfo{.flags = allocationFlags(access),
                                                 .usage = VMA_MEMORY_USAGE_AUTO};

    Buffer buffer;
    buffer.allocator_ = device.allocator();
    buffer.size_ = size;
    VmaAllocationInfo allocated{};
    if (const VkResult result = vmaCreateBuffer(buffer.allocator_, &bufferInfo, &allocationInfo,
                                                &buffer.buffer_, &buffer.allocation_, &allocated);
        result != VK_SUCCESS) {
        return failVulkan(result, name);
    }
    buffer.mapped_ = allocated.pMappedData;
    device.setName(VK_OBJECT_TYPE_BUFFER, reinterpret_cast<std::uint64_t>(buffer.buffer_), name);
    return buffer;
}

Buffer::Buffer(Buffer&& other) noexcept
    : allocator_(other.allocator_), buffer_(std::exchange(other.buffer_, VK_NULL_HANDLE)),
      allocation_(std::exchange(other.allocation_, VK_NULL_HANDLE)),
      mapped_(std::exchange(other.mapped_, nullptr)), size_(other.size_) {}

Buffer& Buffer::operator=(Buffer&& other) noexcept {
    std::swap(allocator_, other.allocator_);
    std::swap(buffer_, other.buffer_);
    std::swap(allocation_, other.allocation_);
    std::swap(mapped_, other.mapped_);
    std::swap(size_, other.size_);
    return *this;
}

Buffer::~Buffer() {
    if (buffer_ != VK_NULL_HANDLE) {
        vmaDestroyBuffer(allocator_, buffer_, allocation_);
    }
}

Result<void> Buffer::flush() const {
    if (const VkResult result = vmaFlushAllocation(allocator_, allocation_, 0, VK_WHOLE_SIZE);
        result != VK_SUCCESS) {
        return failVulkan(result, "flushing a buffer");
    }
    return {};
}

Result<void> Buffer::invalidate() const {
    if (const VkResult result = vmaInvalidateAllocation(allocator_, allocation_, 0, VK_WHOLE_SIZE);
        result != VK_SUCCESS) {
        return failVulkan(result, "reading back a buffer");
    }
    return {};
}

} // namespace tenbitrec::engine
