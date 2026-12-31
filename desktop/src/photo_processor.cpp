#include "photo_processor.h"

#include <future>
#include <memory>
#include <utility>

#include "png_writer.h"
#include "raw_packer.h"
#include "renderdoc_capture.h"
#include "rgb_image.h"
#include "windows_paths.h"

namespace tenbitrec::engine::desktop {

Result<std::unique_ptr<Engine>> createDesktopEngine() {
    EngineConfig config{.pipelineCacheFile = localDataFolder() / "TenBitRec Desktop" / "pipeline.cache"};
    if (const auto capture = RenderDocCapture::attach()) {
        config.beforeDevelop = [capture = *capture](void* instance) { capture.start(instance); };
        config.afterDevelop = [capture = *capture](void* instance) { capture.end(instance); };
    }
    return Engine::create(std::move(config));
}

Result<std::filesystem::path> processPhoto(Engine& engine, DngPhoto photo, const DevelopRequest& request,
                                           RawPacking packing, const std::filesystem::path& wantedPng) {
    auto pixels = engine.takeBuffer(rawBufferBytes(packing, photo.frame.width, photo.frame.height));
    if (!pixels) {
        return std::unexpected(pixels.error());
    }
    packPixels(photo, packing, pixels->bytes());
    CaptureSet set{.profile = photo.profile};
    set.frames.push_back({.descriptor = std::move(photo.frame),
                          .packing = packing,
                          .pixels = std::make_shared<const PhotoBuffer>(std::move(*pixels))});

    // Shared, because the engine's callback has to be copyable.
    const auto finished = std::make_shared<std::promise<Result<DevelopedImage>>>();
    engine.develop(std::move(set), request,
                   [finished](Result<DevelopedImage> image) { finished->set_value(std::move(image)); });
    const auto image = finished->get_future().get();
    if (!image) {
        return std::unexpected(image.error());
    }
    return writePng(toRgbImage(*image, request.output.chromaLocation), photo.crop, photo.orientation,
                    wantedPng);
}

} // namespace tenbitrec::engine::desktop
