#include "core/graph/photo_graph.h"

#include <array>
#include <span>
#include <utility>

#include "core/graph/photo_passes.h"
#include "core/graph/tile_batches.h"
#include "shaders/photo_develop.h"
#include "shaders/photo_mosaic.h"

namespace tenbitrec::engine {
namespace {

constexpr std::array kMosaicBindings{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                                     VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                                     VK_DESCRIPTOR_TYPE_STORAGE_BUFFER};
constexpr std::array kDevelopBindings{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER};
constexpr std::uint32_t kCfaPatterns = 4;

// A named section in GPU captures. Does nothing in release builds.
void beginLabel(VkCommandBuffer commands, const char* name) {
    if (vkCmdBeginDebugUtilsLabelEXT != nullptr) {
        const VkDebugUtilsLabelEXT label{.sType = VK_STRUCTURE_TYPE_DEBUG_UTILS_LABEL_EXT,
                                         .pLabelName = name};
        vkCmdBeginDebugUtilsLabelEXT(commands, &label);
    }
}

void endLabel(VkCommandBuffer commands) {
    if (vkCmdEndDebugUtilsLabelEXT != nullptr) {
        vkCmdEndDebugUtilsLabelEXT(commands);
    }
}

void bufferBarrier(VkCommandBuffer commands, const Buffer& buffer, VkAccessFlags readAccess,
                   VkPipelineStageFlags readStage) {
    const VkBufferMemoryBarrier barrier{.sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER,
                                        .srcAccessMask = VK_ACCESS_SHADER_WRITE_BIT,
                                        .dstAccessMask = readAccess,
                                        .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                                        .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                                        .buffer = buffer.get(),
                                        .size = VK_WHOLE_SIZE};
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, readStage, 0, 0, nullptr, 1,
                         &barrier, 0, nullptr);
}

struct KernelRun {
    const char* label;
    const ComputeKernel& kernel;
    VkDescriptorSet set;
    std::uint32_t variant;
};

// Records one batch of tiles. PushConstants is one of the structs in push_constants.h.
template <typename PushConstants>
void recordTiles(VkCommandBuffer commands, const KernelRun& run, PushConstants constants,
                 const TileBatch& tiles) {
    beginLabel(commands, run.label);
    run.kernel.bind(commands, run.set, run.variant);
    for (const Uint4& tile : tiles) {
        constants.tileRect = tile;
        run.kernel.dispatch(commands, std::as_bytes(std::span(&constants, 1)),
                            (tile[2] + kGroupWidth - 1) / kGroupWidth,
                            (tile[3] + kGroupHeight - 1) / kGroupHeight);
    }
    endLabel(commands);
}

} // namespace

Result<PhotoResources> PhotoResources::create(const Device& device, const PhotoParameters& parameters) {
    const VkDeviceSize pixels = VkDeviceSize{parameters.develop.dims[0]} * parameters.develop.dims[1];
#ifdef ENGINE_FP32_MOSAIC
    constexpr VkDeviceSize kMosaicBytes = 4;
#else
    constexpr VkDeviceSize kMosaicBytes = 2;
#endif
    const VkBufferUsageFlags storage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
    auto raw = Buffer::create(device, pixels * 2, storage, BufferAccess::CpuWrites, "RAW input");
    auto upload = Buffer::create(device, std::span(parameters.shading.texels).size_bytes(),
                                 VK_BUFFER_USAGE_TRANSFER_SRC_BIT, BufferAccess::CpuWrites, "shading upload");
    auto shading =
        SampledImage::create(device, parameters.shading.width, parameters.shading.height, "shading map");
    auto mosaic = Buffer::create(device, pixels * kMosaicBytes, storage, BufferAccess::GpuOnly, "mosaic");
    auto developed = Buffer::create(device, pixels * kOutputPixelBytes, storage, BufferAccess::CpuReads,
                                    "developed image");
    for (const auto* buffer : {&raw, &upload, &mosaic, &developed}) {
        if (!*buffer) {
            return std::unexpected(buffer->error());
        }
    }
    if (!shading) {
        return std::unexpected(shading.error());
    }
    return PhotoResources{std::move(*raw), std::move(*upload), std::move(*shading), std::move(*mosaic),
                          std::move(*developed)};
}

Result<PhotoGraph> PhotoGraph::create(const Device& device, VkPipelineCache cache) {
    auto mosaic = ComputeKernel::create(device, cache,
                                        {.name = "photo_mosaic",
                                         .spirv = kPhotoMosaicSpirv,
                                         .bindings = kMosaicBindings,
                                         .pushConstantSize = sizeof(MosaicPushConstants)});
    if (!mosaic) {
        return std::unexpected(mosaic.error());
    }
    auto develop = ComputeKernel::create(device, cache,
                                         {.name = "photo_develop",
                                          .spirv = kPhotoDevelopSpirv,
                                          .bindings = kDevelopBindings,
                                          .pushConstantSize = sizeof(DevelopPushConstants),
                                          .variants = kCfaPatterns});
    if (!develop) {
        return std::unexpected(develop.error());
    }
    PhotoGraph graph(std::move(*mosaic), std::move(*develop));
    return graph.createDescriptors(device).transform([&graph] { return std::move(graph); });
}

Result<void> PhotoGraph::createDescriptors(const Device& device) {
    // Clamping to the edge is what the shading map needs outside its grid.
    const VkSamplerCreateInfo samplerInfo{.sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO,
                                          .magFilter = VK_FILTER_LINEAR,
                                          .minFilter = VK_FILTER_LINEAR,
                                          .addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                                          .addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                                          .addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE};
    VkSampler sampler = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateSampler(device.get(), &samplerInfo, nullptr, &sampler);
        result != VK_SUCCESS) {
        return failVulkan(result, "creating the shading sampler");
    }
    sampler_ = Sampler(device.get(), sampler);

    const std::array sizes{
        VkDescriptorPoolSize{.type = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .descriptorCount = 4},
        VkDescriptorPoolSize{.type = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, .descriptorCount = 1}};
    const VkDescriptorPoolCreateInfo poolInfo{.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,
                                              .maxSets = 2,
                                              .poolSizeCount = static_cast<std::uint32_t>(sizes.size()),
                                              .pPoolSizes = sizes.data()};
    VkDescriptorPool pool = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateDescriptorPool(device.get(), &poolInfo, nullptr, &pool);
        result != VK_SUCCESS) {
        return failVulkan(result, "creating the descriptor pool");
    }
    descriptorPool_ = DescriptorPool(device.get(), pool);

    const std::array layouts{mosaicKernel_.setLayout(), developKernel_.setLayout()};
    const VkDescriptorSetAllocateInfo allocateInfo{.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,
                                                   .descriptorPool = pool,
                                                   .descriptorSetCount =
                                                       static_cast<std::uint32_t>(layouts.size()),
                                                   .pSetLayouts = layouts.data()};
    std::array<VkDescriptorSet, 2> sets{};
    if (const VkResult result = vkAllocateDescriptorSets(device.get(), &allocateInfo, sets.data());
        result != VK_SUCCESS) {
        return failVulkan(result, "allocating descriptor sets");
    }
    mosaicSet_ = sets[0];
    developSet_ = sets[1];
    return {};
}

void PhotoGraph::bindResources(const Device& device, const PhotoResources& resources) const {
    const auto wholeBuffer = [](const Buffer& buffer) {
        return VkDescriptorBufferInfo{.buffer = buffer.get(), .range = VK_WHOLE_SIZE};
    };
    const VkDescriptorBufferInfo raw = wholeBuffer(resources.raw);
    const VkDescriptorBufferInfo mosaic = wholeBuffer(resources.mosaic);
    const VkDescriptorBufferInfo developed = wholeBuffer(resources.developed);
    const VkDescriptorImageInfo shading{.sampler = sampler_.get(),
                                        .imageView = resources.shading.view(),
                                        .imageLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};

    const auto bufferWrite = [](VkDescriptorSet set, std::uint32_t binding,
                                const VkDescriptorBufferInfo& info) {
        return VkWriteDescriptorSet{.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,
                                    .dstSet = set,
                                    .dstBinding = binding,
                                    .descriptorCount = 1,
                                    .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                                    .pBufferInfo = &info};
    };
    const std::array writes{bufferWrite(mosaicSet_, 0, raw),
                            VkWriteDescriptorSet{.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,
                                                 .dstSet = mosaicSet_,
                                                 .dstBinding = 1,
                                                 .descriptorCount = 1,
                                                 .descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                                                 .pImageInfo = &shading},
                            bufferWrite(mosaicSet_, 2, mosaic), bufferWrite(developSet_, 0, mosaic),
                            bufferWrite(developSet_, 1, developed)};
    vkUpdateDescriptorSets(device.get(), static_cast<std::uint32_t>(writes.size()), writes.data(), 0,
                           nullptr);
}

Result<void> PhotoGraph::run(const Device& device, CommandQueue& queue, const PhotoResources& resources,
                             const PhotoParameters& parameters) {
    bindResources(device, resources);
    const auto batches = tileBatches(parameters.develop.dims[0], parameters.develop.dims[1]);
    const KernelRun mosaicRun{"photo_mosaic", mosaicKernel_, mosaicSet_, 0};
    const KernelRun developRun{"photo_develop", developKernel_, developSet_,
                               static_cast<std::uint32_t>(parameters.cfaPattern)};

    Result<void> recorded{};
    const auto submitBatch = [&queue, &recorded](const auto& record) {
        auto commands = queue.begin();
        if (!commands) {
            recorded = std::unexpected(commands.error());
            return;
        }
        record(*commands);
        recorded = queue.submit(*commands);
    };
    for (std::size_t i = 0; i < batches.size() && recorded; ++i) {
        submitBatch([&](VkCommandBuffer commands) {
            if (i == 0) {
                resources.shading.recordUpload(commands, resources.shadingUpload);
            }
            recordTiles(commands, mosaicRun, parameters.mosaic, batches[i]);
        });
    }
    for (std::size_t i = 0; i < batches.size() && recorded; ++i) {
        submitBatch([&](VkCommandBuffer commands) {
            if (i == 0) {
                bufferBarrier(commands, resources.mosaic, VK_ACCESS_SHADER_READ_BIT,
                              VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
            }
            recordTiles(commands, developRun, parameters.develop, batches[i]);
            if (i + 1 == batches.size()) {
                bufferBarrier(commands, resources.developed, VK_ACCESS_HOST_READ_BIT,
                              VK_PIPELINE_STAGE_HOST_BIT);
            }
        });
    }
    // Wait even after a failure: work already submitted still uses the resources.
    const Result<void> finished = queue.finish();
    const bool deviceLost = !finished && finished.error().code == ErrorCode::DeviceLost;
    return recorded || deviceLost ? finished : recorded;
}

} // namespace tenbitrec::engine
