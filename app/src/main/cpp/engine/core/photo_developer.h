#pragma once

#include <filesystem>
#include <memory>
#include <string>

#include "core/contract/capture_set.h"
#include "core/contract/develop_request.h"
#include "core/contract/developed_image.h"
#include "core/error.h"
#include "core/graph/photo_graph.h"
#include "core/vulkan/command_queue.h"
#include "core/vulkan/device.h"
#include "core/vulkan/instance.h"
#include "core/vulkan/pipeline_cache.h"

namespace tenbitrec::engine {

// Develops photos on one Vulkan device. Not thread-safe: the engine's worker thread owns it. After a
// DeviceLost error it is unusable and must be replaced.
class PhotoDeveloper {
public:
    static Result<std::unique_ptr<PhotoDeveloper>> create(const std::filesystem::path& pipelineCacheFile);
    PhotoDeveloper(Instance instance, Device device, PipelineCache cache, CommandQueue queue,
                   PhotoGraph graph); // for create()

    Result<DevelopedImage> develop(const CaptureSet& set, const DevelopRequest& request);

    std::string deviceName() const { return device_.name(); }
    VkInstance instance() const { return instance_.get(); }

private:
    // Destroyed in reverse order: everything before the device, the device before the instance.
    Instance instance_;
    Device device_;
    PipelineCache cache_;
    CommandQueue queue_;
    PhotoGraph graph_;
};

} // namespace tenbitrec::engine
