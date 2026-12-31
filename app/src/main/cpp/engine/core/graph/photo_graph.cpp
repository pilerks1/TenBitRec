#include "core/graph/photo_graph.h"

#include <array>
#include <span>
#include <utility>
#include <variant>
#include <vector>

#include "core/graph/photo_passes.h"
#include "core/graph/tile_batches.h"
#include "shaders/photo_develop.h"
#include "shaders/photo_develop_ycbcr.h"
#include "shaders/photo_mosaic.h"

namespace tenbitrec::engine {
namespace {

constexpr std::array kMosaicBindings{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                                     VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                                     VK_DESCRIPTOR_TYPE_STORAGE_BUFFER};
constexpr std::array kDevelopBindings{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER};
// The values of the kernels' specialization constants.
constexpr std::array<std::uint32_t, 1> kMosaicVariants{4};          // RAW packing
constexpr std::array<std::uint32_t, 1> kDevelopVariants{4};         // CFA pattern
constexpr std::array<std::uint32_t, 2> kDevelopYcbcrVariants{4, 3}; // CFA pattern, chroma location

// The order photo_mosaic.slang numbers them in.
std::uint32_t packingVariant(RawPacking packing) {
    switch (packing) {
    case RawPacking::Unpacked:
        return 0;
    case RawPacking::Raw10:
        return 1;
    case RawPacking::Raw12:
        return 2;
    case RawPacking::Raw14:
        return 3;
    }
    std::unreachable();
}

std::uint32_t developVariant(CfaPattern pattern, const OutputDescription& output) {
    const auto cfaPattern = static_cast<std::uint32_t>(pattern);
    return output.format == OutputFormat::Rgb16
               ? cfaPattern
               : cfaPattern + kDevelopYcbcrVariants[0] * static_cast<std::uint32_t>(output.chromaLocation);
}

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

Result<PhotoWorkspace> PhotoWorkspace::create(const Device& device, const PhotoParameters& parameters) {
    const VkDeviceSize pixels = VkDeviceSize{parameters.rawWidth} * parameters.rawHeight;
#ifdef ENGINE_FP32_MOSAIC
    constexpr VkDeviceSize kMosaicBytes = 4;
#else
    constexpr VkDeviceSize kMosaicBytes = 2;
#endif
    const ShadingTexture& texture = parameters.shading;
    auto upload = Buffer::create(device, std::span(texture.texels).size_bytes(),
                                 VK_BUFFER_USAGE_TRANSFER_SRC_BIT, BufferAccess::CpuWrites, "shading upload");
    if (!upload) {
        return std::unexpected(upload.error());
    }
    auto shading = SampledImage::create(device, texture.width, texture.height, "shading map");
    if (!shading) {
        return std::unexpected(shading.error());
    }
    auto mosaic = Buffer::create(device, pixels * kMosaicBytes, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                                 BufferAccess::GpuOnly, "mosaic");
    if (!mosaic) {
        return std::unexpected(mosaic.error());
    }
    return PhotoWorkspace{.rawWidth = parameters.rawWidth,
                          .rawHeight = parameters.rawHeight,
                          .shadingWidth = texture.width,
                          .shadingHeight = texture.height,
                          .shadingUpload = std::move(*upload),
                          .shading = std::move(*shading),
                          .mosaic = std::move(*mosaic)};
}

bool PhotoWorkspace::fits(const PhotoParameters& parameters) const {
    return rawWidth == parameters.rawWidth && rawHeight == parameters.rawHeight &&
           shadingWidth == parameters.shading.width && shadingHeight == parameters.shading.height;
}

Result<PhotoGraph> PhotoGraph::create(const Device& device, VkPipelineCache cache,
                                      std::span<const PhotoKind> kinds) {
    std::vector<std::uint32_t> mosaicWanted;
    std::vector<std::uint32_t> developWanted;
    std::vector<std::uint32_t> ycbcrWanted;
    for (const PhotoKind& kind : kinds) {
        mosaicWanted.push_back(packingVariant(kind.packing));
        const bool isRgb = kind.output.format == OutputFormat::Rgb16;
        (isRgb ? developWanted : ycbcrWanted).push_back(developVariant(kind.cfaPattern, kind.output));
    }
    // An empty list means every variant, so a kernel that none of the kinds uses is left out.
    const bool needsRgb = kinds.empty() || !developWanted.empty();
    const bool needsYcbcr = kinds.empty() || !ycbcrWanted.empty();
    auto mosaic = ComputeKernel::create(device, cache,
                                        {.name = "photo_mosaic",
                                         .spirv = kPhotoMosaicSpirv,
                                         .bindings = kMosaicBindings,
                                         .pushConstantSize = sizeof(MosaicPushConstants),
                                         .variantCounts = kMosaicVariants,
                                         .wanted = mosaicWanted});
    if (!mosaic) {
        return std::unexpected(mosaic.error());
    }
    Result<ComputeKernel> develop{};
    if (needsRgb) {
        develop = ComputeKernel::create(device, cache,
                                        {.name = "photo_develop",
                                         .spirv = kPhotoDevelopSpirv,
                                         .bindings = kDevelopBindings,
                                         .pushConstantSize = sizeof(DevelopPushConstants),
                                         .variantCounts = kDevelopVariants,
                                         .wanted = developWanted});
    }
    if (!develop) {
        return std::unexpected(develop.error());
    }
    Result<ComputeKernel> developYcbcr{};
    if (needsYcbcr) {
        developYcbcr = ComputeKernel::create(device, cache,
                                             {.name = "photo_develop_ycbcr",
                                              .spirv = kPhotoDevelopYcbcrSpirv,
                                              .bindings = kDevelopBindings,
                                              .pushConstantSize = sizeof(DevelopYcbcrPushConstants),
                                              .variantCounts = kDevelopYcbcrVariants,
                                              .wanted = ycbcrWanted});
    }
    if (!developYcbcr) {
        return std::unexpected(developYcbcr.error());
    }
    PhotoGraph graph(std::move(*mosaic), std::move(*develop), std::move(*developYcbcr));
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

    const std::array layouts{mosaicKernel_.setLayout(), developKernel_.isEmpty()
                                                            ? developYcbcrKernel_.setLayout()
                                                            : developKernel_.setLayout()};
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

void PhotoGraph::bindResources(const Device& device, const PhotoWorkspace& workspace, const Buffer& raw,
                               const Buffer& developed) const {
    const auto wholeBuffer = [](const Buffer& buffer) {
        return VkDescriptorBufferInfo{.buffer = buffer.get(), .range = VK_WHOLE_SIZE};
    };
    const VkDescriptorBufferInfo rawInfo = wholeBuffer(raw);
    const VkDescriptorBufferInfo mosaicInfo = wholeBuffer(workspace.mosaic);
    const VkDescriptorBufferInfo developedInfo = wholeBuffer(developed);
    const VkDescriptorImageInfo shading{.sampler = sampler_.get(),
                                        .imageView = workspace.shading.view(),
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
    const std::array writes{bufferWrite(mosaicSet_, 0, rawInfo),
                            VkWriteDescriptorSet{.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,
                                                 .dstSet = mosaicSet_,
                                                 .dstBinding = 1,
                                                 .descriptorCount = 1,
                                                 .descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                                                 .pImageInfo = &shading},
                            bufferWrite(mosaicSet_, 2, mosaicInfo), bufferWrite(developSet_, 0, mosaicInfo),
                            bufferWrite(developSet_, 1, developedInfo)};
    vkUpdateDescriptorSets(device.get(), static_cast<std::uint32_t>(writes.size()), writes.data(), 0,
                           nullptr);
}

Result<void> PhotoGraph::run(const Device& device, CommandQueue& queue, const PhotoWorkspace& workspace,
                             const Buffer& raw, const Buffer& developed, const PhotoParameters& parameters) {
    const bool isRgb = parameters.output.format == OutputFormat::Rgb16;
    const KernelRun mosaicRun{"photo_mosaic", mosaicKernel_, mosaicSet_, packingVariant(parameters.packing)};
    const KernelRun developRun{isRgb ? "photo_develop" : "photo_develop_ycbcr",
                               isRgb ? developKernel_ : developYcbcrKernel_, developSet_,
                               developVariant(parameters.cfaPattern, parameters.output)};
    if (!mosaicRun.kernel.has(mosaicRun.variant) || !developRun.kernel.has(developRun.variant)) {
        return fail(ErrorCode::Unsupported, "The engine wasn't started for this kind of photo");
    }
    bindResources(device, workspace, raw, developed);
    const auto mosaicBatches = tileBatches(parameters.rawWidth, parameters.rawHeight);
    const auto developBatches = tileBatches(parameters.width, parameters.height);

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
    for (std::size_t i = 0; i < mosaicBatches.size() && recorded; ++i) {
        submitBatch([&](VkCommandBuffer commands) {
            if (i == 0) {
                workspace.shading.recordUpload(commands, workspace.shadingUpload);
            }
            recordTiles(commands, mosaicRun, parameters.mosaic, mosaicBatches[i]);
        });
    }
    for (std::size_t i = 0; i < developBatches.size() && recorded; ++i) {
        submitBatch([&](VkCommandBuffer commands) {
            if (i == 0) {
                bufferBarrier(commands, workspace.mosaic, VK_ACCESS_SHADER_READ_BIT,
                              VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
            }
            std::visit(
                [&](const auto& constants) {
                    recordTiles(commands, developRun, constants, developBatches[i]);
                },
                parameters.develop);
            if (i + 1 == developBatches.size()) {
                bufferBarrier(commands, developed, VK_ACCESS_HOST_READ_BIT, VK_PIPELINE_STAGE_HOST_BIT);
            }
        });
    }
    // Wait even after a failure: work already submitted still uses the resources.
    const Result<void> finished = queue.finish();
    const bool deviceLost = !finished && finished.error().code == ErrorCode::DeviceLost;
    return recorded || deviceLost ? finished : recorded;
}

} // namespace tenbitrec::engine
