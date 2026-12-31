#include "core/engine.h"

#include <exception>
#include <new>
#include <utility>

#include "core/photo_developer.h"

namespace tenbitrec::engine {

Result<std::unique_ptr<Engine>> Engine::create(EngineConfig config) {
    auto developer = PhotoDeveloper::create(config.pipelineCacheFile, config.photoKinds);
    if (!developer) {
        return std::unexpected(developer.error());
    }
    return std::make_unique<Engine>(std::move(config), std::move(*developer));
}

Engine::Engine(EngineConfig config, std::shared_ptr<PhotoDeveloper> developer)
    : config_(std::move(config)), deviceName_(developer->gpu()->device().name()),
      developer_(std::move(developer)), worker_([this] { work(); }) {}

Engine::~Engine() {
    {
        const std::scoped_lock lock(mutex_);
        stopping_ = true;
    }
    wake_.notify_one();
    worker_.join();
}

Result<PhotoBuffer> Engine::takeBuffer(std::size_t bytes) {
    const std::scoped_lock lock(mutex_);
    if (!developer_) {
        // volk's functions belong to one instance at a time, so the old one must be gone first.
        if (!lostGpu_.expired()) {
            return fail(ErrorCode::DeviceLost, "The GPU was reset, and earlier photos still use its memory");
        }
        auto developer = PhotoDeveloper::create(config_.pipelineCacheFile, config_.photoKinds);
        if (!developer) {
            return std::unexpected(developer.error());
        }
        developer_ = std::move(*developer);
    }
    return developer_->memory().take(bytes);
}

void Engine::develop(CaptureSet set, DevelopRequest request, Completion completed) {
    {
        const std::scoped_lock lock(mutex_);
        jobs_.push_back({.set = std::move(set), .request = request, .completed = std::move(completed)});
    }
    wake_.notify_one();
}

void Engine::work() {
    while (true) {
        std::unique_lock lock(mutex_);
        wake_.wait(lock, [this] { return stopping_ || !jobs_.empty(); });
        if (stopping_) {
            break;
        }
        const Job job = std::move(jobs_.front());
        jobs_.pop_front();
        lock.unlock();
        Result<DevelopedImage> image = fail(ErrorCode::Internal, "Unknown error");
        try {
            image = run(job);
        } catch (const std::bad_alloc&) {
            image = fail(ErrorCode::OutOfMemory, "Out of memory");
        } catch (const std::exception& error) {
            image = fail(ErrorCode::Internal, error.what());
        }
        job.completed(std::move(image));
    }
    // Nothing is added any more, because the engine is being destroyed.
    for (const Job& job : jobs_) {
        job.completed(fail(ErrorCode::Internal, "The engine was closed"));
    }
}

Result<DevelopedImage> Engine::run(const Job& job) {
    std::shared_ptr<PhotoDeveloper> developer;
    {
        const std::scoped_lock lock(mutex_);
        developer = developer_;
    }
    for (const RawFrame& frame : job.set.frames) {
        if (developer == nullptr || (frame.pixels != nullptr && !frame.pixels->isOn(*developer->gpu()))) {
            return fail(ErrorCode::DeviceLost, "The GPU was reset");
        }
    }
    if (developer == nullptr) {
        return fail(ErrorCode::InvalidInput, "The capture set has no frames");
    }
    auto image = developCaptured(*developer, job);
    if (!image && image.error().code == ErrorCode::DeviceLost) {
        const std::scoped_lock lock(mutex_);
        lostGpu_ = developer->gpu();
        developer_.reset();
    }
    return image;
}

Result<DevelopedImage> Engine::developCaptured(PhotoDeveloper& developer, const Job& job) {
    // Ends the capture even when developing throws.
    struct Capture {
        const EngineConfig& config;
        void* instance;
        ~Capture() {
            if (config.afterDevelop) {
                config.afterDevelop(instance);
            }
        }
    };
    const Capture capture{.config = config_, .instance = developer.gpu()->instance()};
    if (config_.beforeDevelop) {
        config_.beforeDevelop(capture.instance);
    }
    return developer.develop(job.set, job.request);
}

} // namespace tenbitrec::engine
