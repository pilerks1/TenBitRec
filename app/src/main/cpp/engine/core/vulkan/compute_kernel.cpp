#include "core/vulkan/compute_kernel.h"

#include <algorithm>

namespace tenbitrec::engine {

Result<ComputeKernel> ComputeKernel::create(const Device& device, VkPipelineCache cache,
                                            const KernelDescription& description) {
    ComputeKernel kernel;
    return kernel.createLayouts(device, description)
        .and_then([&] { return kernel.createPipelines(device, cache, description); })
        .transform([&] { return std::move(kernel); });
}

Result<void> ComputeKernel::createLayouts(const Device& device, const KernelDescription& description) {
    std::vector<VkDescriptorSetLayoutBinding> bindings;
    for (const VkDescriptorType type : description.bindings) {
        bindings.push_back({.binding = static_cast<std::uint32_t>(bindings.size()),
                            .descriptorType = type,
                            .descriptorCount = 1,
                            .stageFlags = VK_SHADER_STAGE_COMPUTE_BIT});
    }
    const VkDescriptorSetLayoutCreateInfo setInfo{.sType =
                                                      VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,
                                                  .bindingCount = static_cast<std::uint32_t>(bindings.size()),
                                                  .pBindings = bindings.data()};
    VkDescriptorSetLayout setLayout = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateDescriptorSetLayout(device.get(), &setInfo, nullptr, &setLayout);
        result != VK_SUCCESS) {
        return failVulkan(result, description.name);
    }
    setLayout_ = DescriptorSetLayout(device.get(), setLayout);

    const VkPushConstantRange pushConstants{.stageFlags = VK_SHADER_STAGE_COMPUTE_BIT,
                                            .size = description.pushConstantSize};
    const VkPipelineLayoutCreateInfo layoutInfo{.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
                                                .setLayoutCount = 1,
                                                .pSetLayouts = &setLayout,
                                                .pushConstantRangeCount = 1,
                                                .pPushConstantRanges = &pushConstants};
    VkPipelineLayout layout = VK_NULL_HANDLE;
    if (const VkResult result = vkCreatePipelineLayout(device.get(), &layoutInfo, nullptr, &layout);
        result != VK_SUCCESS) {
        return failVulkan(result, description.name);
    }
    pipelineLayout_ = PipelineLayout(device.get(), layout);
    return {};
}

Result<void> ComputeKernel::createPipelines(const Device& device, VkPipelineCache cache,
                                            const KernelDescription& description) {
    const VkShaderModuleCreateInfo moduleInfo{.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
                                              .codeSize = description.spirv.size_bytes(),
                                              .pCode = description.spirv.data()};
    VkShaderModule moduleHandle = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateShaderModule(device.get(), &moduleInfo, nullptr, &moduleHandle);
        result != VK_SUCCESS) {
        return failVulkan(result, description.name);
    }
    const ShaderModule shader(device.get(), moduleHandle);

    std::vector<VkSpecializationMapEntry> entries;
    std::uint32_t variants = 1;
    for (const std::uint32_t count : description.variantCounts) {
        const auto id = static_cast<std::uint32_t>(entries.size());
        entries.push_back({.constantID = id,
                           .offset = id * static_cast<std::uint32_t>(sizeof(std::uint32_t)),
                           .size = sizeof(std::uint32_t)});
        variants *= count;
    }
    std::vector<std::uint32_t> values(entries.size());
    pipelines_.resize(variants);
    for (std::uint32_t variant = 0; variant < variants; ++variant) {
        if (!description.wanted.empty() && !std::ranges::contains(description.wanted, variant)) {
            continue;
        }
        std::uint32_t rest = variant;
        for (std::size_t i = 0; i < values.size(); ++i) {
            values[i] = rest % description.variantCounts[i];
            rest /= description.variantCounts[i];
        }
        const VkSpecializationInfo specialization{.mapEntryCount = static_cast<std::uint32_t>(entries.size()),
                                                  .pMapEntries = entries.data(),
                                                  .dataSize = std::span(values).size_bytes(),
                                                  .pData = values.data()};
        const VkComputePipelineCreateInfo info{
            .sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
            .stage = {.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
                      .stage = VK_SHADER_STAGE_COMPUTE_BIT,
                      .module = shader.get(),
                      .pName = "main",
                      .pSpecializationInfo = &specialization},
            .layout = pipelineLayout_.get()};
        VkPipeline pipeline = VK_NULL_HANDLE;
        if (const VkResult result =
                vkCreateComputePipelines(device.get(), cache, 1, &info, nullptr, &pipeline);
            result != VK_SUCCESS) {
            return failVulkan(result, description.name);
        }
        pipelines_[variant] = Pipeline(device.get(), pipeline);
        device.setName(VK_OBJECT_TYPE_PIPELINE, reinterpret_cast<std::uint64_t>(pipeline), description.name);
    }
    return {};
}

void ComputeKernel::bind(VkCommandBuffer commands, VkDescriptorSet set, std::uint32_t variant) const {
    vkCmdBindPipeline(commands, VK_PIPELINE_BIND_POINT_COMPUTE, pipelines_.at(variant).get());
    vkCmdBindDescriptorSets(commands, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout_.get(), 0, 1, &set, 0,
                            nullptr);
}

void ComputeKernel::dispatch(VkCommandBuffer commands, std::span<const std::byte> pushConstants,
                             std::uint32_t groupsX, std::uint32_t groupsY) const {
    vkCmdPushConstants(commands, pipelineLayout_.get(), VK_SHADER_STAGE_COMPUTE_BIT, 0,
                       static_cast<std::uint32_t>(pushConstants.size()), pushConstants.data());
    vkCmdDispatch(commands, groupsX, groupsY, 1);
}

} // namespace tenbitrec::engine
