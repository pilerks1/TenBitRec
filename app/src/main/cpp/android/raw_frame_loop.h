#pragma once

#include <chrono>
#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <list>
#include <memory>
#include <mutex>
#include <optional>
#include <thread>

#include "android_engine.h"
#include "camera_image_reader.h"
#include "core/contract/sensor_profile.h"
#include "core/error.h"
#include "frame_contract_reader.h"
#include "photo_events.h"

namespace tenbitrec::engine {

// The RAW stream of one camera session. It pairs each photo's image with its capture result by sensor
// timestamp, copies the pixels into the engine's memory, so that the camera's image is closed at once, and
// hands the photo to the engine.
//
// Every reserved photo is reported with reportFrame exactly once, on the loop's thread. What it hands on
// doesn't need the loop any more. All functions are called from one thread.
class RawFrameLoop {
public:
    // How many photos may wait for the camera at once. RawFrameLoop.kt counts on the same number.
    static constexpr std::size_t kMaxWaiting = 4;

    // The engine must outlive the loop and every photo it hands on.
    static Result<std::unique_ptr<RawFrameLoop>> create(AndroidEngine& engine, RawPacking packing,
                                                        std::int32_t width, std::int32_t height,
                                                        SensorProfile profile);
    ~RawFrameLoop();
    RawFrameLoop(const RawFrameLoop&) = delete;
    RawFrameLoop& operator=(const RawFrameLoop&) = delete;

    ANativeWindow* window() const { return reader_->window(); }
    const SensorProfile& profile() const { return profile_; }

    // Takes the memory for a photo before its request is submitted. The photo fails when a half is still
    // missing after the timeout.
    Result<void> reserve(std::int64_t photoId, std::chrono::milliseconds timeout, const PhotoPlan& plan);
    void submitResult(FrameResult result);
    void failPhoto(std::int64_t photoId);

    // Fails every photo that still misses a half and closes the reader. Call once the camera is closed.
    void end();

private:
    using Clock = std::chrono::steady_clock;

    struct Photo {
        std::int64_t id = 0;
        Clock::time_point deadline;
        PhotoPlan plan;
        std::shared_ptr<const PhotoBuffer> raw;    // as the camera stores it
        std::shared_ptr<const PhotoBuffer> sensor; // 16-bit, where that isn't the same and it was asked for
        std::optional<FrameResult> result;
        std::optional<FrameStatus> failure;
    };

    RawFrameLoop(AndroidEngine& engine, RawPacking packing, std::int32_t width, std::int32_t height,
                 SensorProfile profile);

    void wake();
    void run();
    void acceptImages();
    void finishPhotos(std::unique_lock<std::mutex>& lock);
    void finish(Photo photo, std::optional<CameraImage> image, std::unique_lock<std::mutex>& lock);
    void handOn(Photo photo);
    std::optional<CameraImage> takeImage(std::int64_t timestamp);
    void unpack(const Photo& photo) const;

    AndroidEngine& engine_;
    RawPacking packing_;
    std::int32_t width_;
    std::int32_t height_;
    SensorProfile profile_;
    std::unique_ptr<CameraImageReader> reader_;

    std::mutex mutex_; // guards everything below
    std::condition_variable wake_;
    std::list<Photo> photos_;       // waiting for a half, oldest first
    std::list<CameraImage> images_; // waiting for their result, oldest first
    bool changed_ = false;          // something above did, or an image arrived
    bool ending_ = false;

    std::thread thread_;
};

} // namespace tenbitrec::engine
