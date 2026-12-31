#pragma once

#include <cstddef>
#include <deque>
#include <memory>
#include <mutex>
#include <utility>

#include "core/error.h"
#include "core/photo_buffer.h"
#include "core/vulkan/buffer.h"
#include "core/vulkan/gpu.h"

namespace tenbitrec::engine {

// Lends out photo buffers and keeps returned ones for the next photo. Used from any thread.
class PhotoMemory : public std::enable_shared_from_this<PhotoMemory> {
public:
    explicit PhotoMemory(std::shared_ptr<const Gpu> gpu) : gpu_(std::move(gpu)) {}

    Result<PhotoBuffer> take(std::size_t bytes);

private:
    friend class PhotoBuffer;
    // A photo needs one for its RAW and one for its image, and the next photo may already be on its way.
    static constexpr std::size_t kMaxKept = 4;

    void giveBack(std::unique_ptr<Buffer> buffer);

    std::shared_ptr<const Gpu> gpu_; // goes after the buffers
    std::mutex mutex_;
    std::deque<std::unique_ptr<Buffer>> kept_; // guarded by mutex_, oldest first
};

} // namespace tenbitrec::engine
