#pragma once

#include <condition_variable>
#include <cstddef>
#include <deque>
#include <filesystem>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "core/contract/capture_set.h"
#include "core/contract/develop_request.h"
#include "core/contract/developed_image.h"
#include "core/contract/photo_kind.h"
#include "core/error.h"
#include "core/photo_buffer.h"

namespace tenbitrec::engine {

class PhotoDeveloper;

struct EngineConfig {
    std::filesystem::path pipelineCacheFile;
    // The photos that will be developed, so that only their shaders are built. All kinds when empty.
    std::vector<PhotoKind> photoKinds;
    // Called on the worker thread around each photo's GPU work, with the VkInstance. For GPU capture tools.
    std::function<void(void* vulkanInstance)> beforeDevelop;
    std::function<void(void* vulkanInstance)> afterDevelop;
};

// Develops RAW frames on the GPU. One worker thread owns the Vulkan queue and takes jobs in order. Every
// function may be called from any thread.
//
// A lost device ends every buffer that was taken from it. The photos that still need one fail, and the engine
// gets a new device once all of them have been given back.
class Engine {
public:
    using Completion = std::function<void(Result<DevelopedImage>)>;

    static Result<std::unique_ptr<Engine>> create(EngineConfig config);
    Engine(EngineConfig config, std::shared_ptr<PhotoDeveloper> developer); // for create()

    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;
    Engine(Engine&&) = delete;
    Engine& operator=(Engine&&) = delete;
    // Finishes the photo being developed. Those still waiting fail.
    ~Engine();

    // Memory for a frame's pixels.
    Result<PhotoBuffer> takeBuffer(std::size_t bytes);

    // Calls completed exactly once, on the worker thread.
    void develop(CaptureSet set, DevelopRequest request, Completion completed);

    const std::string& deviceName() const { return deviceName_; }

private:
    struct Job {
        CaptureSet set;
        DevelopRequest request;
        Completion completed;
    };

    void work();
    Result<DevelopedImage> run(const Job& job);
    Result<DevelopedImage> developCaptured(PhotoDeveloper& developer, const Job& job);

    EngineConfig config_;
    std::string deviceName_;
    std::mutex mutex_; // guards everything below, except what the developer itself guards
    std::shared_ptr<PhotoDeveloper> developer_; // empty after its device was lost
    std::weak_ptr<const Gpu> lostGpu_;
    std::condition_variable wake_;
    std::deque<Job> jobs_;
    bool stopping_ = false;
    std::thread worker_;
};

} // namespace tenbitrec::engine
