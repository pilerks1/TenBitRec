#pragma once

#include <filesystem>
#include <memory>
#include <optional>
#include <span>
#include <string>

#include "core/contract/capture_set.h"
#include "core/contract/develop_request.h"
#include "core/contract/developed_image.h"
#include "core/error.h"
#include "core/graph/photo_graph.h"
#include "core/photo_memory.h"
#include "core/vulkan/command_queue.h"
#include "core/vulkan/gpu.h"
#include "core/vulkan/pipeline_cache.h"

namespace tenbitrec::engine {

// Develops photos on one Vulkan device. After a DeviceLost error it is unusable and must be replaced.
class PhotoDeveloper {
public:
    static Result<std::unique_ptr<PhotoDeveloper>> create(const std::filesystem::path& pipelineCacheFile,
                                                          std::span<const PhotoKind> kinds);
    PhotoDeveloper(std::shared_ptr<const Gpu> gpu, PipelineCache cache, CommandQueue queue,
                   PhotoGraph graph); // for create()

    // On the engine's worker thread only. The set's pixels must be from this developer's memory.
    Result<DevelopedImage> develop(const CaptureSet& set, const DevelopRequest& request);

    // From any thread.
    PhotoMemory& memory() const { return *memory_; }
    const std::shared_ptr<const Gpu>& gpu() const { return gpu_; }

private:
    // Destroyed in reverse order: everything before the device.
    std::shared_ptr<const Gpu> gpu_;
    std::shared_ptr<PhotoMemory> memory_;
    PipelineCache cache_;
    CommandQueue queue_;
    PhotoGraph graph_;
    std::optional<PhotoWorkspace> workspace_; // from the last photo, for the next one of the same size
};

} // namespace tenbitrec::engine
