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
    // One pipeline per value of specialization constant 0, from 0 up. 1 when the kernel has none.
    std::uint32_t variants = 1;
};

// One compute shader with its layouts and pipelines.
class ComputeKernel {
public:
    static Result<ComputeKernel> create(const Device& device, VkPipelineCache cache,
                                        const KernelDescription& description);

    VkDescriptorSetLayout setLayout() const { return setLayout_.get(); }

    void bind(VkCommandBuffer commands, VkDescriptorSet set, std::uint32_t variant) const;
    void dispatch(VkCommandBuffer commands, std::span<const std::byte> pushConstants, std::uint32_t groupsX,
                  std::uint32_t groupsY) const;

private:
    ComputeKernel() = default;
    Result<void> createLayouts(const Device& device, const KernelDescription& description);
    Result<void> createPipelines(const Device& device, VkPipelineCache cache,
                                 const KernelDescription& description);

    DescriptorSetLayout setLayout_;
    PipelineLayout pipelineLayout_;
    std::vector<Pipeline> pipelines_;
};

} // namespace tenbitrec::engine
