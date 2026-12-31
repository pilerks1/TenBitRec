#include "hardware_buffer_import.h"

#include <algorithm>
#include <array>
#include <bit>
#include <cstring>
#include <format>
#include <optional>
#include <utility>
#include <vector>

#include "core/vulkan/buffer.h"
#include "core/vulkan/command_queue.h"
#include "core/vulkan/device.h"
#include "core/vulkan/device_handle.h"
#include "core/vulkan/instance.h"
#include "core/vulkan/vulkan_api.h"

namespace tenbitrec::engine {
namespace {

using DeviceMemory = DeviceHandle<VkDeviceMemory, &vkFreeMemory>;
using ImportedBuffer = DeviceHandle<VkBuffer, &vkDestroyBuffer>;
using ImportedImage = DeviceHandle<VkImage, &vkDestroyImage>;

constexpr std::array kExtensions{VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME,
                                 VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME,
                                 VK_EXT_EXTERNAL_MEMORY_HOST_EXTENSION_NAME};

struct Vulkan {
    Instance instance;
    Device device;
    CommandQueue queue;
};

Result<Vulkan> startVulkan() {
    auto instance = Instance::create();
    if (!instance) {
        return std::unexpected(instance.error());
    }
    auto device = Device::create(instance->get(), kExtensions);
    if (!device) {
        return std::unexpected(device.error());
    }
    auto queue = CommandQueue::create(*device);
    if (!queue) {
        return std::unexpected(queue.error());
    }
    return Vulkan{.instance = std::move(*instance), .device = std::move(*device), .queue = std::move(*queue)};
}

ImportResult refused(std::string reason) {
    return {.isUsable = false, .detail = std::move(reason)};
}

std::optional<std::uint32_t> firstType(std::uint32_t bits) {
    return bits == 0 ? std::nullopt : std::optional(static_cast<std::uint32_t>(std::countr_zero(bits)));
}

template <typename Record>
Result<void> run(Vulkan& vulkan, Record record) {
    const auto commands = vulkan.queue.begin();
    if (!commands) {
        return std::unexpected(commands.error());
    }
    record(*commands);
    if (const auto submitted = vulkan.queue.submit(*commands); !submitted) {
        return submitted;
    }
    return vulkan.queue.finish();
}

void makeVisible(VkCommandBuffer commands, VkAccessFlags from, VkPipelineStageFlags toStage,
                 VkAccessFlags to) {
    const VkMemoryBarrier barrier{
        .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = from, .dstAccessMask = to};
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, toStage, 0, 1, &barrier, 0, nullptr, 0,
                         nullptr);
}

// Memory for an object that lives in someone else's buffer. import is the struct that names it.
Result<DeviceMemory> importMemory(const Device& device, VkDeviceSize size, std::uint32_t type,
                                  const void* import) {
    const VkMemoryAllocateInfo info{.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
                                    .pNext = import,
                                    .allocationSize = size,
                                    .memoryTypeIndex = type};
    VkDeviceMemory memory = VK_NULL_HANDLE;
    if (const VkResult result = vkAllocateMemory(device.get(), &info, nullptr, &memory);
        result != VK_SUCCESS) {
        return failVulkan(result, "importing the buffer");
    }
    return DeviceMemory(device.get(), memory);
}

Result<ImportedBuffer> externalBuffer(const Device& device, VkDeviceSize size,
                                      VkExternalMemoryHandleTypeFlagBits handle) {
    const VkExternalMemoryBufferCreateInfo external{
        .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO,
        .handleTypes = static_cast<VkExternalMemoryHandleTypeFlags>(handle)};
    // Storage is what the engine's shaders would read it as.
    const VkBufferCreateInfo info{.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
                                  .pNext = &external,
                                  .size = size,
                                  .usage =
                                      VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_SRC_BIT};
    VkBuffer buffer = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateBuffer(device.get(), &info, nullptr, &buffer); result != VK_SUCCESS) {
        return failVulkan(result, "creating the buffer");
    }
    return ImportedBuffer(device.get(), buffer);
}

// Whether the GPU's copy of an imported buffer has the CPU's bytes.
ImportResult compareCopy(Vulkan& vulkan, VkBuffer imported, std::span<const std::byte> expected,
                         std::string description) {
    const auto copy = Buffer::create(vulkan.device, expected.size(), VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                                     BufferAccess::CpuReads, "imported copy");
    if (!copy) {
        return refused(copy.error().message);
    }
    const auto copied = run(vulkan, [&](VkCommandBuffer commands) {
        const VkBufferCopy region{.size = expected.size()};
        vkCmdCopyBuffer(commands, imported, copy->get(), 1, &region);
        makeVisible(commands, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT,
                    VK_ACCESS_HOST_READ_BIT);
    });
    if (!copied) {
        return refused(copied.error().message);
    }
    if (const auto visible = copy->invalidate(); !visible) {
        return refused(visible.error().message);
    }
    if (std::memcmp(copy->mapped().data(), expected.data(), expected.size()) != 0) {
        return refused("The GPU reads other values than the processor");
    }
    return {.isUsable = true, .detail = std::move(description)};
}

struct AndroidProperties {
    VkDeviceSize size = 0;
    std::uint32_t memoryTypes = 0;
    VkFormat format = VK_FORMAT_UNDEFINED;
};

Result<AndroidProperties> propertiesOf(const Device& device, const AHardwareBuffer* buffer) {
    VkAndroidHardwareBufferFormatPropertiesANDROID format{
        .sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID};
    VkAndroidHardwareBufferPropertiesANDROID properties{
        .sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID, .pNext = &format};
    if (const VkResult result =
            vkGetAndroidHardwareBufferPropertiesANDROID(device.get(), buffer, &properties);
        result != VK_SUCCESS) {
        return failVulkan(result, "describing the buffer");
    }
    return AndroidProperties{
        .size = properties.allocationSize, .memoryTypes = properties.memoryTypeBits, .format = format.format};
}

Result<ImportedImage> externalImage(const Device& device, const AHardwareBuffer_Desc& description,
                                    VkFormat format) {
    const VkExternalMemoryImageCreateInfo external{
        .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO,
        .handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID};
    const VkImageCreateInfo info{.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
                                 .pNext = &external,
                                 .imageType = VK_IMAGE_TYPE_2D,
                                 .format = format,
                                 .extent = {description.width, description.height, 1},
                                 .mipLevels = 1,
                                 .arrayLayers = 1,
                                 .samples = VK_SAMPLE_COUNT_1_BIT,
                                 .tiling = VK_IMAGE_TILING_OPTIMAL,
                                 .usage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT};
    VkImage image = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateImage(device.get(), &info, nullptr, &image); result != VK_SUCCESS) {
        return failVulkan(result, "creating the image");
    }
    return ImportedImage(device.get(), image);
}

void changeLayout(VkCommandBuffer commands, VkImage image, VkImageLayout from, VkImageLayout to,
                  VkAccessFlags sourceAccess, VkAccessFlags targetAccess,
                  std::uint32_t sourceFamily = VK_QUEUE_FAMILY_IGNORED,
                  std::uint32_t targetFamily = VK_QUEUE_FAMILY_IGNORED) {
    const VkImageMemoryBarrier barrier{
        .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
        .srcAccessMask = sourceAccess,
        .dstAccessMask = targetAccess,
        .oldLayout = from,
        .newLayout = to,
        .srcQueueFamilyIndex = sourceFamily,
        .dstQueueFamilyIndex = targetFamily,
        .image = image,
        .subresourceRange = {.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT, .levelCount = 1, .layerCount = 1}};
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0,
                         nullptr, 0, nullptr, 1, &barrier);
}

// The image's memory, bound to it.
Result<DeviceMemory> bindImage(const Device& device, VkImage image, AHardwareBuffer* buffer,
                               const AndroidProperties& properties) {
    const auto type = firstType(properties.memoryTypes);
    if (!type) {
        return fail(ErrorCode::Unsupported, "No memory type fits the buffer");
    }
    const VkMemoryDedicatedAllocateInfo dedicated{.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO,
                                                  .image = image};
    const VkImportAndroidHardwareBufferInfoANDROID import{
        .sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID,
        .pNext = &dedicated,
        .buffer = buffer};
    auto memory = importMemory(device, properties.size, *type, &import);
    if (memory && vkBindImageMemory(device.get(), image, memory->get(), 0) != VK_SUCCESS) {
        return fail(ErrorCode::Unsupported, "The imported memory can't be used");
    }
    return memory;
}

// For RAW that Vulkan knows as an image of whole 16-bit values.
ImportResult compareRawImage(Vulkan& vulkan, const RawImage& raw, const AHardwareBuffer_Desc& description,
                             const AndroidProperties& properties) {
    const Device& device = vulkan.device;
    const auto image = externalImage(device, description, properties.format);
    if (!image) {
        return refused(image.error().message);
    }
    const auto memory = bindImage(device, image->get(), raw.buffer, properties);
    if (!memory) {
        return refused(memory.error().message);
    }
    const std::size_t rowBytes = std::size_t{description.width} * sizeof(std::uint16_t);
    if (raw.rowStride < rowBytes || raw.rows.size() < (description.height - 1) * raw.rowStride + rowBytes) {
        return refused("The image's size doesn't match its buffer");
    }
    const auto copy = Buffer::create(device, rowBytes * description.height, VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                                     BufferAccess::CpuReads, "RAW copy");
    if (!copy) {
        return refused(copy.error().message);
    }
    const auto copied = run(vulkan, [&](VkCommandBuffer commands) {
        // The processor wrote the image, so its content must survive the change.
        changeLayout(commands, image->get(), VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                     VK_ACCESS_HOST_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT, VK_QUEUE_FAMILY_FOREIGN_EXT,
                     device.queueFamily());
        const VkBufferImageCopy region{
            .imageSubresource = {.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT, .layerCount = 1},
            .imageExtent = {description.width, description.height, 1}};
        vkCmdCopyImageToBuffer(commands, image->get(), VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, copy->get(), 1,
                               &region);
        makeVisible(commands, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT,
                    VK_ACCESS_HOST_READ_BIT);
    });
    if (!copied) {
        return refused(copied.error().message);
    }
    if (const auto visible = copy->invalidate(); !visible) {
        return refused(visible.error().message);
    }
    for (std::size_t row = 0; row < description.height; ++row) {
        if (std::memcmp(&copy->mapped()[row * rowBytes], &raw.rows[row * raw.rowStride], rowBytes) != 0) {
            // Right in the first row and shifted after it, when the driver pads rows and the buffer doesn't.
            return refused(row == 0 ? "The GPU reads other values than the processor"
                                    : "The GPU expects another row length, so it reads shifted values");
        }
    }
    return {.isUsable = true, .detail = "16-bit image"};
}

ImportResult importHardwareBuffer(Vulkan& vulkan, const RawImage& image) {
    const Device& device = vulkan.device;
    if (!device.hasOptional(VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME)) {
        return refused("The GPU can't import hardware buffers");
    }
    if (image.buffer == nullptr) {
        return refused("The image has no hardware buffer");
    }
    AHardwareBuffer_Desc description{};
    AHardwareBuffer_describe(image.buffer, &description);
    const auto properties = propertiesOf(device, image.buffer);
    if (!properties) {
        return refused(properties.error().message);
    }
    if (properties->format == VK_FORMAT_R16_UINT || properties->format == VK_FORMAT_R16_UNORM) {
        return compareRawImage(vulkan, image, description, *properties);
    }
    if (description.format != AHARDWAREBUFFER_FORMAT_BLOB) {
        // An image has a layout of its own, so its bytes can only be read through a format that Vulkan knows.
        return refused(properties->format == VK_FORMAT_UNDEFINED
                           ? "The GPU sees only an opaque image"
                           : std::format("The GPU sees an image with format {}, which has no raw values",
                                         static_cast<int>(properties->format)));
    }
    const auto type = firstType(properties->memoryTypes);
    auto buffer = externalBuffer(device, image.rows.size(),
                                 VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID);
    if (!type || !buffer) {
        return refused(buffer ? "No memory type fits the buffer" : buffer.error().message);
    }
    const VkMemoryDedicatedAllocateInfo dedicated{.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO,
                                                  .buffer = buffer->get()};
    const VkImportAndroidHardwareBufferInfoANDROID import{
        .sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID,
        .pNext = &dedicated,
        .buffer = image.buffer};
    const auto memory = importMemory(device, properties->size, *type, &import);
    if (!memory) {
        return refused(memory.error().message);
    }
    if (vkBindBufferMemory(device.get(), buffer->get(), memory->get(), 0) != VK_SUCCESS) {
        return refused("The imported memory can't be used");
    }
    return compareCopy(vulkan, buffer->get(), image.rows, "Plain buffer");
}

ImportResult importHostPointer(Vulkan& vulkan, const RawImage& image) {
    const Device& device = vulkan.device;
    if (!device.hasOptional(VK_EXT_EXTERNAL_MEMORY_HOST_EXTENSION_NAME)) {
        return refused("The GPU can't import memory by its address");
    }
    VkPhysicalDeviceExternalMemoryHostPropertiesEXT host{
        .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_MEMORY_HOST_PROPERTIES_EXT};
    VkPhysicalDeviceProperties2 properties{.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2,
                                           .pNext = &host};
    vkGetPhysicalDeviceProperties2(device.physicalDevice(), &properties);
    const VkDeviceSize alignment = host.minImportedHostPointerAlignment;
    if (reinterpret_cast<std::uintptr_t>(image.rows.data()) % alignment != 0) {
        return refused(std::format("The image doesn't start at a multiple of {} bytes", alignment));
    }
    constexpr auto kHandle = VK_EXTERNAL_MEMORY_HANDLE_TYPE_HOST_ALLOCATION_BIT_EXT;
    VkMemoryHostPointerPropertiesEXT pointer{.sType = VK_STRUCTURE_TYPE_MEMORY_HOST_POINTER_PROPERTIES_EXT};
    if (vkGetMemoryHostPointerPropertiesEXT(device.get(), kHandle, image.rows.data(), &pointer) !=
        VK_SUCCESS) {
        return refused("The GPU refuses this kind of memory");
    }
    const auto type = firstType(pointer.memoryTypeBits);
    auto buffer = externalBuffer(device, image.rows.size(), kHandle);
    if (!type || !buffer) {
        return refused(buffer ? "No memory type fits the image" : buffer.error().message);
    }
    // Memory is mapped in whole pages, so rounding up stays inside the image's own.
    const VkImportMemoryHostPointerInfoEXT import{.sType =
                                                      VK_STRUCTURE_TYPE_IMPORT_MEMORY_HOST_POINTER_INFO_EXT,
                                                  .handleType = kHandle,
                                                  .pHostPointer = image.rows.data()};
    const auto memory =
        importMemory(device, (image.rows.size() + alignment - 1) / alignment * alignment, *type, &import);
    if (!memory) {
        return refused(memory.error().message);
    }
    if (vkBindBufferMemory(device.get(), buffer->get(), memory->get(), 0) != VK_SUCCESS) {
        return refused("The imported memory can't be used");
    }
    return compareCopy(vulkan, buffer->get(), image.rows, std::format("Aligned to {} bytes", alignment));
}

struct Plane {
    VkImageAspectFlagBits aspect;
    std::uint32_t scale;      // how many image pixels one sample covers, each way
    std::uint32_t pixelBytes; // of one sample
};

struct WritableFormat {
    const char* name;
    std::vector<Plane> planes;
};

std::optional<WritableFormat> writableFormat(VkFormat format) {
    switch (format) {
    case VK_FORMAT_G8_B8R8_2PLANE_420_UNORM:
        return WritableFormat{
            .name = "NV12",
            .planes = {{VK_IMAGE_ASPECT_PLANE_0_BIT, 1, 1}, {VK_IMAGE_ASPECT_PLANE_1_BIT, 2, 2}}};
    case VK_FORMAT_G10X6_B10X6R10X6_2PLANE_420_UNORM_3PACK16:
        return WritableFormat{
            .name = "P010",
            .planes = {{VK_IMAGE_ASPECT_PLANE_0_BIT, 1, 2}, {VK_IMAGE_ASPECT_PLANE_1_BIT, 2, 4}}};
    case VK_FORMAT_R8G8B8A8_UNORM:
        return WritableFormat{.name = "RGBA_8888", .planes = {{VK_IMAGE_ASPECT_COLOR_BIT, 1, 4}}};
    case VK_FORMAT_A2B10G10R10_UNORM_PACK32:
        return WritableFormat{.name = "RGBA_1010102", .planes = {{VK_IMAGE_ASPECT_COLOR_BIT, 1, 4}}};
    default:
        return std::nullopt;
    }
}

// Fills every plane from one buffer, reads the planes into another and compares.
ImportResult writeAndCompare(Vulkan& vulkan, VkImage image, const AHardwareBuffer_Desc& description,
                             const WritableFormat& format) {
    std::vector<VkBufferImageCopy> regions;
    VkDeviceSize size = 0;
    for (const Plane& plane : format.planes) {
        const VkExtent3D extent{description.width / plane.scale, description.height / plane.scale, 1};
        regions.push_back({.bufferOffset = size,
                           .imageSubresource = {.aspectMask = static_cast<VkImageAspectFlags>(plane.aspect),
                                                .layerCount = 1},
                           .imageExtent = extent});
        size += VkDeviceSize{extent.width} * extent.height * plane.pixelBytes;
    }
    const auto source = Buffer::create(vulkan.device, size, VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                                       BufferAccess::CpuWrites, "test color");
    const auto result = Buffer::create(vulkan.device, size, VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                                       BufferAccess::CpuReads, "read back");
    if (!source || !result) {
        return refused("Not enough memory for the test");
    }
    // The low six bits of each 16-bit P010 sample are unused, so they stay empty in every format.
    std::memset(source->mapped().data(), 0x40, source->mapped().size());
    if (const auto flushed = source->flush(); !flushed) {
        return refused(flushed.error().message);
    }
    const auto count = static_cast<std::uint32_t>(regions.size());
    const auto written = run(vulkan, [&](VkCommandBuffer commands) {
        changeLayout(commands, image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0,
                     VK_ACCESS_TRANSFER_WRITE_BIT);
        vkCmdCopyBufferToImage(commands, source->get(), image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, count,
                               regions.data());
        changeLayout(commands, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                     VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_ACCESS_TRANSFER_WRITE_BIT,
                     VK_ACCESS_TRANSFER_READ_BIT);
        vkCmdCopyImageToBuffer(commands, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, result->get(), count,
                               regions.data());
        makeVisible(commands, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT,
                    VK_ACCESS_HOST_READ_BIT);
    });
    if (!written) {
        return refused(written.error().message);
    }
    if (const auto visible = result->invalidate(); !visible) {
        return refused(visible.error().message);
    }
    // Every byte equals the one before it, and the first is right.
    const auto bytes = result->mapped();
    const bool isSame =
        bytes[0] == std::byte{0x40} && std::memcmp(bytes.data(), bytes.data() + 1, bytes.size() - 1) == 0;
    return isSame ? ImportResult{.isUsable = true, .detail = format.name}
                  : refused(std::format("{}: the GPU's writes didn't arrive", format.name));
}

} // namespace

Result<RawImportResult> importRawImage(const RawImage& image) {
    auto vulkan = startVulkan();
    if (!vulkan) {
        return std::unexpected(vulkan.error());
    }
    RawImportResult result{.hardwareBuffer = importHardwareBuffer(*vulkan, image), .hostPointer = {}};
    result.hostPointer = importHostPointer(*vulkan, image);
    return result;
}

Result<ImportResult> writeEncoderBuffer(AHardwareBuffer* buffer) {
    auto vulkan = startVulkan();
    if (!vulkan) {
        return std::unexpected(vulkan.error());
    }
    const Device& device = vulkan->device;
    if (!device.hasOptional(VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME)) {
        return refused("The GPU can't import hardware buffers");
    }
    AHardwareBuffer_Desc description{};
    AHardwareBuffer_describe(buffer, &description);
    const auto properties = propertiesOf(device, buffer);
    if (!properties) {
        return refused(properties.error().message);
    }
    const auto format = writableFormat(properties->format);
    if (!format) {
        return refused(properties->format == VK_FORMAT_UNDEFINED
                           ? "The GPU sees only an opaque image"
                           : std::format("The GPU sees format {}, which the engine doesn't write",
                                         static_cast<int>(properties->format)));
    }
    const auto image = externalImage(device, description, properties->format);
    if (!image) {
        return refused(image.error().message);
    }
    const auto memory = bindImage(device, image->get(), buffer, *properties);
    if (!memory) {
        return refused(memory.error().message);
    }
    return writeAndCompare(*vulkan, image->get(), description, *format);
}

} // namespace tenbitrec::engine
