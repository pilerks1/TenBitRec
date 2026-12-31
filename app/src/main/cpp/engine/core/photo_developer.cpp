#include "core/photo_developer.h"

#include <cstring>
#include <utility>

namespace tenbitrec::engine {

Result<std::unique_ptr<PhotoDeveloper>> PhotoDeveloper::create(const std::filesystem::path& pipelineCacheFile,
                                                               std::span<const PhotoKind> kinds) {
    auto gpu = Gpu::create();
    if (!gpu) {
        return std::unexpected(gpu.error());
    }
    const Device& device = (*gpu)->device();
    auto cache = PipelineCache::load(device, pipelineCacheFile);
    if (!cache) {
        return std::unexpected(cache.error());
    }
    auto queue = CommandQueue::create(device);
    if (!queue) {
        return std::unexpected(queue.error());
    }
    auto graph = PhotoGraph::create(device, cache->get(), kinds);
    if (!graph) {
        return std::unexpected(graph.error());
    }
    cache->save();
    return std::make_unique<PhotoDeveloper>(std::move(*gpu), std::move(*cache), std::move(*queue),
                                            std::move(*graph));
}

PhotoDeveloper::PhotoDeveloper(std::shared_ptr<const Gpu> gpu, PipelineCache cache, CommandQueue queue,
                               PhotoGraph graph)
    : gpu_(std::move(gpu)), memory_(std::make_shared<PhotoMemory>(gpu_)), cache_(std::move(cache)),
      queue_(std::move(queue)), graph_(std::move(graph)) {}

Result<DevelopedImage> PhotoDeveloper::develop(const CaptureSet& set, const DevelopRequest& request) {
    const auto parameters = buildPhotoParameters(set, request);
    if (!parameters) {
        return std::unexpected(parameters.error());
    }
    if (!workspace_ || !workspace_->fits(*parameters)) {
        workspace_.reset(); // before the next one needs its room
        auto workspace = PhotoWorkspace::create(gpu_->device(), *parameters);
        if (!workspace) {
            return std::unexpected(workspace.error());
        }
        workspace_ = std::move(*workspace);
    }
    auto output = memory_->take(parameters->outputBytes());
    if (!output) {
        return std::unexpected(output.error());
    }
    const Buffer& raw = set.frames[set.referenceFrame].pixels->buffer();
    const auto texels = std::as_bytes(std::span(parameters->shading.texels));
    std::memcpy(workspace_->shadingUpload.mapped().data(), texels.data(), texels.size());
    return raw.flush()
        .and_then([&] { return workspace_->shadingUpload.flush(); })
        .and_then([&] {
            return graph_.run(gpu_->device(), queue_, *workspace_, raw, output->buffer(), *parameters);
        })
        .and_then([&] { return output->buffer().invalidate(); })
        .transform([&] {
            return DevelopedImage{.width = parameters->width,
                                  .height = parameters->height,
                                  .rowStride = parameters->outputRowStride,
                                  .format = parameters->output.format,
                                  .pixels = std::move(*output)};
        });
}

} // namespace tenbitrec::engine
