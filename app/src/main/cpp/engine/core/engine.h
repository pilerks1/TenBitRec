#pragma once

#include <condition_variable>
#include <deque>
#include <filesystem>
#include <functional>
#include <future>
#include <memory>
#include <mutex>
#include <string>
#include <thread>

#include "core/contract/capture_set.h"
#include "core/contract/develop_request.h"
#include "core/contract/developed_image.h"
#include "core/error.h"

namespace tenbitrec::engine {

class PhotoDeveloper;

struct EngineConfig {
    std::filesystem::path pipelineCacheFile;
    // Called on the worker thread around each photo's GPU work, with the VkInstance. For GPU capture tools.
    std::function<void(void* vulkanInstance)> beforeDevelop;
    std::function<void(void* vulkanInstance)> afterDevelop;
};

// Develops RAW frames on the GPU. One worker thread owns the Vulkan queue and takes jobs in order.
class Engine {
public:
    static Result<std::unique_ptr<Engine>> create(EngineConfig config);
    Engine(EngineConfig config, std::unique_ptr<PhotoDeveloper> developer); // for create()

    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;
    Engine(Engine&&) = delete;
    Engine& operator=(Engine&&) = delete;
    // Finishes the photo being developed. Jobs still waiting are dropped, which breaks their futures.
    ~Engine();

    std::future<Result<DevelopedImage>> develop(CaptureSet set, DevelopRequest request);

    const std::string& deviceName() const { return deviceName_; }

private:
    struct Job {
        CaptureSet set;
        DevelopRequest request;
        std::promise<Result<DevelopedImage>> result;
    };

    void work();
    Result<DevelopedImage> run(const Job& job);
    Result<DevelopedImage> developCaptured(const Job& job);

    EngineConfig config_;
    std::string deviceName_;
    std::unique_ptr<PhotoDeveloper> developer_; // the worker's, once it runs
    std::mutex mutex_;
    std::condition_variable wake_;
    std::deque<Job> jobs_;  // guarded by mutex_
    bool stopping_ = false; // guarded by mutex_
    std::thread worker_;
};

} // namespace tenbitrec::engine
