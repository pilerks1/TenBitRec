#pragma once

#include <cstddef>
#include <cstdint>
#include <span>
#include <vector>

#include "core/error.h"
#include "core/vulkan/device.h"
#include "core/vulkan/device_handle.h"

namespace tenbitrec::engine {

struct KernelDescription {
    const char* name = nullptr;
    std::span<const std::uint32_t> spirv;
    std::span<const VkDescriptorType> bindings; // set 0, binding numbers in order
    std::uint32_t pushConstantSize = 0;
    // How many values each specialization constant has, from constant 0 on. Values count from 0, and every
    // combination gets a pipeline.
    std::span<const std::uint32_t> variantCounts;
    std::span<const std::uint32_t> wanted; // the variants to build; all of them when empty
};

// One compute shader with its layouts and pipelines.
class ComputeKernel {
public:
    ComputeKernel() = default; // empty: it has no variants
    static Result<ComputeKernel> create(const Device& device, VkPipelineCache cache,
                                        const KernelDescription& description);

    VkDescriptorSetLayout setLayout() const { return setLayout_.get(); }

    bool isEmpty() const { return pipelines_.empty(); }
    bool has(std::uint32_t variant) const {
        return variant < pipelines_.size() && pipelines_[variant].get() != VK_NULL_HANDLE;
    }
    // The variant counts the first constant's values fastest.
    void bind(VkCommandBuffer commands, VkDescriptorSet set, std::uint32_t variant) const;
    void dispatch(VkCommandBuffer commands, std::span<const std::byte> pushConstants, std::uint32_t groupsX,
                  std::uint32_t groupsY) const;

private:
    Result<void> createLayouts(const Device& device, const KernelDescription& description);
    Result<void> createPipelines(const Device& device, VkPipelineCache cache,
                                 const KernelDescription& description);

    DescriptorSetLayout setLayout_;
    PipelineLayout pipelineLayout_;
    std::vector<Pipeline> pipelines_; // by variant; empty where it wasn't wanted
};

} // namespace tenbitrec::engine
