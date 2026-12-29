#include "photo_processor.h"

#include <utility>

#include "png_writer.h"
#include "renderdoc_capture.h"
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
                                           const std::filesystem::path& wantedPng) {
    const auto image = engine.develop(std::move(photo.capture), request).get();
    if (!image) {
        return std::unexpected(image.error());
    }
    return writePng(*image, photo.crop, photo.orientation, wantedPng);
}

} // namespace tenbitrec::engine::desktop
