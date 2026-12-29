#include "core/engine.h"

#include <exception>
#include <new>
#include <utility>

#include "core/photo_developer.h"

namespace tenbitrec::engine {

Result<std::unique_ptr<Engine>> Engine::create(EngineConfig config) {
    auto developer = PhotoDeveloper::create(config.pipelineCacheFile);
    if (!developer) {
        return std::unexpected(developer.error());
    }
    return std::make_unique<Engine>(std::move(config), std::move(*developer));
}

Engine::Engine(EngineConfig config, std::unique_ptr<PhotoDeveloper> developer)
    : config_(std::move(config)), deviceName_(developer->deviceName()), developer_(std::move(developer)),
      worker_([this] { work(); }) {}

Engine::~Engine() {
    {
        const std::scoped_lock lock(mutex_);
        stopping_ = true;
    }
    wake_.notify_one();
    worker_.join();
}

std::future<Result<DevelopedImage>> Engine::develop(CaptureSet set, DevelopRequest request) {
    Job job{.set = std::move(set), .request = request, .result = {}};
    auto future = job.result.get_future();
    {
        const std::scoped_lock lock(mutex_);
        jobs_.push_back(std::move(job));
    }
    wake_.notify_one();
    return future;
}

void Engine::work() {
    while (true) {
        std::unique_lock lock(mutex_);
        wake_.wait(lock, [this] { return stopping_ || !jobs_.empty(); });
        if (stopping_) {
            return;
        }
        Job job = std::move(jobs_.front());
        jobs_.pop_front();
        lock.unlock();
        try {
            job.result.set_value(run(job));
        } catch (const std::bad_alloc&) {
            job.result.set_value(fail(ErrorCode::OutOfMemory, "Out of memory"));
        } catch (const std::exception& error) {
            job.result.set_value(fail(ErrorCode::Internal, error.what()));
        }
    }
}

Result<DevelopedImage> Engine::run(const Job& job) {
    if (!developer_) { // the last photo lost the device
        auto developer = PhotoDeveloper::create(config_.pipelineCacheFile);
        if (!developer) {
            return std::unexpected(developer.error());
        }
        developer_ = std::move(*developer);
    }
    auto image = developCaptured(job);
    if (!image && image.error().code == ErrorCode::DeviceLost) {
        developer_.reset();
    }
    return image;
}

Result<DevelopedImage> Engine::developCaptured(const Job& job) {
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
    const Capture capture{.config = config_, .instance = developer_->instance()};
    if (config_.beforeDevelop) {
        config_.beforeDevelop(capture.instance);
    }
    return developer_->develop(job.set, job.request);
}

} // namespace tenbitrec::engine
