#include "core/vulkan/sampled_image.h"

#include <string>
#include <utility>

namespace tenbitrec::engine {
namespace {

constexpr VkImageSubresourceRange kWholeImage{
    .aspectMask = VK_IMAGE_ASPECT_COLOR_BIT, .levelCount = 1, .layerCount = 1};

} // namespace

Result<SampledImage> SampledImage::create(const Device& device, std::uint32_t width, std::uint32_t height,
                                          const char* name) {
    const std::uint32_t largest = device.limits().maxImageDimension2D;
    if (width > largest || height > largest) {
        return fail(ErrorCode::InvalidInput, std::string("The ") + name + " is too large for the GPU");
    }
    SampledImage image;
    image.allocator_ = device.allocator();
    image.extent_ = {.width = width, .height = height, .depth = 1};
    const VkImageCreateInfo imageInfo{.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
                                      .imageType = VK_IMAGE_TYPE_2D,
                                      .format = VK_FORMAT_R16G16B16A16_SFLOAT,
                                      .extent = image.extent_,
                                      .mipLevels = 1,
                                      .arrayLayers = 1,
                                      .samples = VK_SAMPLE_COUNT_1_BIT,
                                      .tiling = VK_IMAGE_TILING_OPTIMAL,
                                      .usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT};
    const VmaAllocationCreateInfo allocationInfo{.usage = VMA_MEMORY_USAGE_AUTO};
    if (const VkResult result = vmaCreateImage(image.allocator_, &imageInfo, &allocationInfo, &image.image_,
                                               &image.allocation_, nullptr);
        result != VK_SUCCESS) {
        return failVulkan(result, name);
    }
    device.setName(VK_OBJECT_TYPE_IMAGE, reinterpret_cast<std::uint64_t>(image.image_), name);

    const VkImageViewCreateInfo viewInfo{.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO,
                                         .image = image.image_,
                                         .viewType = VK_IMAGE_VIEW_TYPE_2D,
                                         .format = imageInfo.format,
                                         .subresourceRange = kWholeImage};
    VkImageView view = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateImageView(device.get(), &viewInfo, nullptr, &view);
        result != VK_SUCCESS) {
        return failVulkan(result, name);
    }
    image.view_ = ImageView(device.get(), view);
    return image;
}

void SampledImage::recordUpload(VkCommandBuffer commands, const Buffer& source) const {
    VkImageMemoryBarrier barrier{.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
                                 .dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
                                 .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED,
                                 .newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                                 .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                                 .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                                 .image = image_,
                                 .subresourceRange = kWholeImage};
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0,
                         nullptr, 0, nullptr, 1, &barrier);
    const VkBufferImageCopy copy{
        .imageSubresource = {.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT, .layerCount = 1},
        .imageExtent = extent_};
    vkCmdCopyBufferToImage(commands, source.get(), image_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &copy);

    barrier.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    barrier.dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
    barrier.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    barrier.newLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, 0,
                         nullptr, 0, nullptr, 1, &barrier);
}

SampledImage::SampledImage(SampledImage&& other) noexcept
    : allocator_(other.allocator_), image_(std::exchange(other.image_, VK_NULL_HANDLE)),
      allocation_(std::exchange(other.allocation_, VK_NULL_HANDLE)), view_(std::move(other.view_)),
      extent_(other.extent_) {}

SampledImage& SampledImage::operator=(SampledImage&& other) noexcept {
    std::swap(allocator_, other.allocator_);
    std::swap(image_, other.image_);
    std::swap(allocation_, other.allocation_);
    std::swap(view_, other.view_);
    std::swap(extent_, other.extent_);
    return *this;
}

SampledImage::~SampledImage() {
    view_ = {}; // before the image it shows
    if (image_ != VK_NULL_HANDLE) {
        vmaDestroyImage(allocator_, image_, allocation_);
    }
}

} // namespace tenbitrec::engine
