#pragma once

#include <cstdint>
#include <span>
#include <utility>

#include "core/contract/photo_kind.h"
#include "core/error.h"
#include "core/graph/photo_parameters.h"
#include "core/vulkan/buffer.h"
#include "core/vulkan/command_queue.h"
#include "core/vulkan/compute_kernel.h"
#include "core/vulkan/sampled_image.h"

namespace tenbitrec::engine {

// The GPU memory a photo needs only while it is developed. The mosaic is full size, so no tile recomputes its
// neighbors.
struct PhotoWorkspace {
    static Result<PhotoWorkspace> create(const Device& device, const PhotoParameters& parameters);
    bool fits(const PhotoParameters& parameters) const;

    std::uint32_t rawWidth = 0;
    std::uint32_t rawHeight = 0;
    std::uint32_t shadingWidth = 0;
    std::uint32_t shadingHeight = 0;
    Buffer shadingUpload;
    SampledImage shading;
    Buffer mosaic;
};

// The photo graph: every tile of the mosaic kernel, one barrier, then every tile of the develop
// kernel for the output's format.
class PhotoGraph {
public:
    // Creates the pipelines for these kinds of photo, or for all when there are none, so developing a photo
    // compiles nothing.
    static Result<PhotoGraph> create(const Device& device, VkPipelineCache cache,
                                     std::span<const PhotoKind> kinds);

    // Runs the graph from raw to developed and waits for it.
    Result<void> run(const Device& device, CommandQueue& queue, const PhotoWorkspace& workspace,
                     const Buffer& raw, const Buffer& developed, const PhotoParameters& parameters);

private:
    PhotoGraph(ComputeKernel mosaicKernel, ComputeKernel developKernel, ComputeKernel developYcbcrKernel)
        : mosaicKernel_(std::move(mosaicKernel)), developKernel_(std::move(developKernel)),
          developYcbcrKernel_(std::move(developYcbcrKernel)) {}
    Result<void> createDescriptors(const Device& device);
    void bindResources(const Device& device, const PhotoWorkspace& workspace, const Buffer& raw,
                       const Buffer& developed) const;

    ComputeKernel mosaicKernel_;
    ComputeKernel developKernel_;
    ComputeKernel developYcbcrKernel_;
    Sampler sampler_;
    DescriptorPool descriptorPool_;
    VkDescriptorSet mosaicSet_ = VK_NULL_HANDLE;  // owned by the pool
    VkDescriptorSet developSet_ = VK_NULL_HANDLE; // both develop kernels have the same bindings
};

} // namespace tenbitrec::engine
