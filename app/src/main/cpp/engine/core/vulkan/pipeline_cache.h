#pragma once

#include <filesystem>

#include "core/error.h"
#include "core/vulkan/device.h"
#include "core/vulkan/device_handle.h"

namespace tenbitrec::engine {

// The driver's compiled pipelines, kept in a file between runs. A missing, damaged or outdated file
// only means the driver compiles again.
class PipelineCache {
public:
    static Result<PipelineCache> load(const Device& device, std::filesystem::path file);

    VkPipelineCache get() const { return cache_.get(); }
    void save() const;

private:
    PipelineCache() = default;

    VkDevice device_ = VK_NULL_HANDLE;
    PipelineCacheHandle cache_;
    std::filesystem::path file_;
};

} // namespace tenbitrec::engine
