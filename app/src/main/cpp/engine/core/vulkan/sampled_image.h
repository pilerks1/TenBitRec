#pragma once

#include <cstdint>

#include "core/error.h"
#include "core/vulkan/buffer.h"
#include "core/vulkan/device_handle.h"

namespace tenbitrec::engine {

// A small RGBA16F texture that shaders sample. Filled once from a buffer.
class SampledImage {
public:
    static Result<SampledImage> create(const Device& device, std::uint32_t width, std::uint32_t height,
                                       const char* name);

    SampledImage(SampledImage&& other) noexcept;
    SampledImage& operator=(SampledImage&& other) noexcept;
    SampledImage(const SampledImage&) = delete;
    SampledImage& operator=(const SampledImage&) = delete;
    ~SampledImage();

    VkImageView view() const { return view_.get(); }

    // Records the copy and leaves the image ready for compute shaders.
    void recordUpload(VkCommandBuffer commands, const Buffer& source) const;

private:
    SampledImage() = default;

    VmaAllocator allocator_ = VK_NULL_HANDLE;
    VkImage image_ = VK_NULL_HANDLE;
    VmaAllocation allocation_ = VK_NULL_HANDLE;
    ImageView view_;
    VkExtent3D extent_{};
};

} // namespace tenbitrec::engine
