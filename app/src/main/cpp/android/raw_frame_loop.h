#pragma once

#include <chrono>
#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <functional>
#include <list>
#include <memory>
#include <mutex>
#include <optional>
#include <span>
#include <thread>
#include <vector>

#include "camera_image_reader.h"
#include "core/contract/sensor_profile.h"
#include "core/error.h"
#include "frame_contract_reader.h"

namespace tenbitrec::engine {

// How a photo's frame ended. RawFrameStatus in Kotlin has the same values.
enum class FrameStatus : std::int32_t {
    Ready = 0,
    CaptureFailed = 1, // reported by Kotlin
    TimedOut = 2,
    SessionEnded = 3,
    ImageInvalid = 4,
};

// The RAW stream of one camera session. It pairs each photo's image with its capture result by sensor
// timestamp and copies the pixels into one of its buffers, as 16-bit values, so the camera's image is closed
// at once.
//
// Every reserved photo is reported to the listener exactly once, on the loop's thread. A ready photo's
// pixels stay valid until releasePixels, also after end. All functions are called from one thread.
class RawFrameLoop {
public:
    using Listener =
        std::function<void(std::int64_t photoId, FrameStatus status, std::span<std::byte> pixels)>;

    static constexpr std::size_t kBuffers = 2;

    static Result<std::unique_ptr<RawFrameLoop>> create(RawPacking packing, std::int32_t width,
                                                        std::int32_t height, SensorProfile profile,
                                                        Listener listener);
    ~RawFrameLoop();
    RawFrameLoop(const RawFrameLoop&) = delete;
    RawFrameLoop& operator=(const RawFrameLoop&) = delete;

    ANativeWindow* window() const { return reader_->window(); }
    const SensorProfile& profile() const { return profile_; }

    // Takes a buffer for a photo before its request is submitted. False when none is free. The photo fails
    // when a half is still missing after the timeout.
    bool reserve(std::int64_t photoId, std::chrono::milliseconds timeout);
    void submitResult(FrameResult result);
    void failPhoto(std::int64_t photoId);
    void releasePixels(std::int64_t photoId);

    // Fails every photo that still misses a half and closes the reader. Call once the camera is closed.
    void end();

private:
    using Clock = std::chrono::steady_clock;

    struct Buffer {
        std::unique_ptr<std::byte[]> pixels; // allocated with its first photo
        std::optional<std::int64_t> photoId;
    };
    struct Photo {
        std::int64_t id = 0;
        Clock::time_point deadline;
        std::optional<FrameResult> result;
        std::optional<FrameStatus> failure;
    };

    RawFrameLoop(RawPacking packing, std::int32_t width, std::int32_t height, SensorProfile profile,
                 Listener listener);

    void wake();
    void run();
    void acceptImages();
    void finishPhotos(std::unique_lock<std::mutex>& lock);
    void finish(const Photo& photo, std::optional<CameraImage> image, std::unique_lock<std::mutex>& lock);
    std::optional<CameraImage> takeImage(std::int64_t timestamp);
    Buffer* bufferOf(std::int64_t photoId);
    std::size_t bufferBytes() const;

    RawPacking packing_;
    std::int32_t width_;
    std::int32_t height_;
    SensorProfile profile_;
    Listener listener_;
    std::unique_ptr<CameraImageReader> reader_;

    std::mutex mutex_; // guards everything below
    std::condition_variable wake_;
    std::vector<Buffer> buffers_;
    std::list<Photo> photos_;       // waiting for a half, oldest first
    std::list<CameraImage> images_; // waiting for their result, oldest first
    bool changed_ = false;          // something above did, or an image arrived
    bool ending_ = false;

    std::thread thread_;
};

} // namespace tenbitrec::engine
