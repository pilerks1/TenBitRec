#pragma once

#include "core/error.h"
#include "core/graph/photo_parameters.h"
#include "core/vulkan/buffer.h"
#include "core/vulkan/command_queue.h"
#include "core/vulkan/compute_kernel.h"
#include "core/vulkan/sampled_image.h"

namespace tenbitrec::engine {

// One photo's GPU memory. The mosaic is full size, so no tile recomputes its neighbors.
struct PhotoResources {
    static Result<PhotoResources> create(const Device& device, const PhotoParameters& parameters);

    Buffer raw;
    Buffer shadingUpload;
    SampledImage shading;
    Buffer mosaic;
    Buffer developed;
};

// The photo graph: every tile of the mosaic kernel, one barrier, then every tile of the develop kernel.
class PhotoGraph {
public:
    // Creates all pipelines, so developing a photo compiles nothing.
    static Result<PhotoGraph> create(const Device& device, VkPipelineCache cache);

    // Runs the graph and waits for it. The result is in resources.developed.
    Result<void> run(const Device& device, CommandQueue& queue, const PhotoResources& resources,
                     const PhotoParameters& parameters);

private:
    PhotoGraph(ComputeKernel mosaicKernel, ComputeKernel developKernel)
        : mosaicKernel_(std::move(mosaicKernel)), developKernel_(std::move(developKernel)) {}
    Result<void> createDescriptors(const Device& device);
    void bindResources(const Device& device, const PhotoResources& resources) const;

    ComputeKernel mosaicKernel_;
    ComputeKernel developKernel_;
    Sampler sampler_;
    DescriptorPool descriptorPool_;
    VkDescriptorSet mosaicSet_ = VK_NULL_HANDLE; // owned by the pool
    VkDescriptorSet developSet_ = VK_NULL_HANDLE;
};

} // namespace tenbitrec::engine
