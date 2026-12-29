#include "core/photo_developer.h"

#include <cstring>
#include <memory>
#include <span>
#include <utility>

namespace tenbitrec::engine {
namespace {

Result<void> fill(const Buffer& buffer, std::span<const std::byte> data) {
    std::memcpy(buffer.mapped().data(), data.data(), data.size());
    return buffer.flush();
}

} // namespace

Result<std::unique_ptr<PhotoDeveloper>>
PhotoDeveloper::create(const std::filesystem::path& pipelineCacheFile) {
    auto instance = Instance::create();
    if (!instance) {
        return std::unexpected(instance.error());
    }
    auto device = Device::create(instance->get());
    if (!device) {
        return std::unexpected(device.error());
    }
    auto cache = PipelineCache::load(*device, pipelineCacheFile);
    if (!cache) {
        return std::unexpected(cache.error());
    }
    auto queue = CommandQueue::create(*device);
    if (!queue) {
        return std::unexpected(queue.error());
    }
    auto graph = PhotoGraph::create(*device, cache->get());
    if (!graph) {
        return std::unexpected(graph.error());
    }
    cache->save();
    return std::make_unique<PhotoDeveloper>(std::move(*instance), std::move(*device), std::move(*cache),
                                            std::move(*queue), std::move(*graph));
}

PhotoDeveloper::PhotoDeveloper(Instance instance, Device device, PipelineCache cache, CommandQueue queue,
                               PhotoGraph graph)
    : instance_(std::move(instance)), device_(std::move(device)), cache_(std::move(cache)),
      queue_(std::move(queue)), graph_(std::move(graph)) {}

Result<DevelopedImage> PhotoDeveloper::develop(const CaptureSet& set, const DevelopRequest& request) {
    const auto parameters = buildPhotoParameters(set, request);
    if (!parameters) {
        return std::unexpected(parameters.error());
    }
    const auto resources = PhotoResources::create(device_, *parameters);
    if (!resources) {
        return std::unexpected(resources.error());
    }
    const RawFrame& frame = set.frames[set.referenceFrame];
    const auto done =
        fill(resources->raw, std::as_bytes(std::span(frame.pixels)))
            .and_then([&] {
                return fill(resources->shadingUpload, std::as_bytes(std::span(parameters->shading.texels)));
            })
            .and_then([&] { return graph_.run(device_, queue_, *resources, *parameters); })
            .and_then([&] { return resources->developed.invalidate(); });
    if (!done) {
        return std::unexpected(done.error());
    }

    DevelopedImage image{.width = frame.descriptor.width, .height = frame.descriptor.height};
    image.rgb.resize(std::size_t{image.width} * image.height * 3);
    std::memcpy(image.rgb.data(), resources->developed.mapped().data(), std::span(image.rgb).size_bytes());
    return image;
}

} // namespace tenbitrec::engine
