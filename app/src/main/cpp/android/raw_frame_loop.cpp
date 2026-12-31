#include "raw_frame_loop.h"

#include <algorithm>
#include <span>
#include <utility>

#include "core/contract/capture_set.h"
#include "raw_unpacker.h"

namespace tenbitrec::engine {

Result<std::unique_ptr<RawFrameLoop>> RawFrameLoop::create(AndroidEngine& engine, RawPacking packing,
                                                           std::int32_t width, std::int32_t height,
                                                           SensorProfile profile) {
    std::unique_ptr<RawFrameLoop> loop(new RawFrameLoop(engine, packing, width, height, std::move(profile)));
    constexpr auto kMaxHeld = static_cast<std::int32_t>(kMaxWaiting + 1); // one more is being copied
    auto reader = CameraImageReader::create(packing, width, height, kMaxHeld, [raw = loop.get()] {
        const std::scoped_lock lock(raw->mutex_);
        raw->wake();
    });
    if (!reader) {
        return std::unexpected(reader.error());
    }
    loop->reader_ = std::move(*reader);
    loop->thread_ = std::thread([raw = loop.get()] { raw->run(); });
    return loop;
}

RawFrameLoop::RawFrameLoop(AndroidEngine& engine, RawPacking packing, std::int32_t width, std::int32_t height,
                           SensorProfile profile)
    : engine_(engine), packing_(packing), width_(width), height_(height), profile_(std::move(profile)) {}

RawFrameLoop::~RawFrameLoop() {
    end();
}

void RawFrameLoop::wake() {
    changed_ = true;
    wake_.notify_one();
}

Result<void> RawFrameLoop::reserve(std::int64_t photoId, std::chrono::milliseconds timeout,
                                   const PhotoPlan& plan) {
    const auto width = static_cast<std::size_t>(width_);
    const auto height = static_cast<std::size_t>(height_);
    Photo photo{.id = photoId, .deadline = Clock::now() + timeout, .plan = plan};
    auto raw = engine_.engine().takeBuffer(rawBufferBytes(packing_, width, height));
    if (!raw) {
        return std::unexpected(raw.error());
    }
    photo.raw = std::make_shared<const PhotoBuffer>(std::move(*raw));
    if (plan.wantsSensorPixels && packing_ != RawPacking::Unpacked) {
        auto sensor = engine_.engine().takeBuffer(rawBufferBytes(RawPacking::Unpacked, width, height));
        if (!sensor) {
            return std::unexpected(sensor.error());
        }
        photo.sensor = std::make_shared<const PhotoBuffer>(std::move(*sensor));
    }
    const std::scoped_lock lock(mutex_);
    if (ending_ || photos_.size() >= kMaxWaiting) {
        return fail(ErrorCode::OutOfMemory, "Too many photos are waiting for the camera");
    }
    photos_.push_back(std::move(photo));
    wake();
    return {};
}

void RawFrameLoop::submitResult(FrameResult result) {
    const std::scoped_lock lock(mutex_);
    const auto photo = std::ranges::find(photos_, result.photoId, &Photo::id);
    if (photo != photos_.end()) {
        photo->result = std::move(result);
        wake();
    }
}

void RawFrameLoop::failPhoto(std::int64_t photoId) {
    const std::scoped_lock lock(mutex_);
    const auto photo = std::ranges::find(photos_, photoId, &Photo::id);
    if (photo != photos_.end()) {
        photo->failure = FrameStatus::CaptureFailed;
        wake();
    }
}

void RawFrameLoop::end() {
    {
        const std::scoped_lock lock(mutex_);
        ending_ = true;
        wake();
    }
    if (thread_.joinable()) {
        thread_.join();
    }
    images_.clear(); // before their reader
    reader_.reset();
}

void RawFrameLoop::run() {
    std::unique_lock lock(mutex_);
    while (true) {
        changed_ = false;
        acceptImages();
        finishPhotos(lock);
        if (changed_) {
            continue; // while a photo was being reported
        }
        if (ending_) {
            return;
        }
        const auto next = std::ranges::min_element(photos_, {}, &Photo::deadline);
        if (next == photos_.end()) {
            wake_.wait(lock, [this] { return changed_; });
        } else {
            wake_.wait_until(lock, Clock::time_point(next->deadline), [this] { return changed_; });
        }
    }
}

// Moves every image the camera has delivered into images_.
void RawFrameLoop::acceptImages() {
    while (auto image = reader_->acquireNext()) {
        images_.push_back(std::move(*image));
        // Each photo has one image, so any beyond that belong to photos that already failed.
        if (images_.size() > photos_.size()) {
            images_.pop_front();
        }
    }
}

// Reports every photo that is complete, failed or out of time.
void RawFrameLoop::finishPhotos(std::unique_lock<std::mutex>& lock) {
    for (auto photo = photos_.begin(); photo != photos_.end();) {
        std::optional<CameraImage> image;
        if (!photo->failure && photo->result) {
            image = takeImage(photo->result->sensorTimestamp);
        }
        if (!image && !photo->failure) {
            if (ending_) {
                photo->failure = FrameStatus::SessionEnded;
            } else if (Clock::now() >= photo->deadline) {
                photo->failure = FrameStatus::TimedOut;
            }
        }
        if (!image && !photo->failure) {
            ++photo;
            continue;
        }
        Photo finished = std::move(*photo);
        photos_.erase(photo);
        finish(std::move(finished), std::move(image), lock);
        photo = photos_.begin(); // the list may have changed while it was unlocked
    }
    if (photos_.empty()) {
        images_.clear();
    }
}

// Copies and reports without the lock.
void RawFrameLoop::finish(Photo photo, std::optional<CameraImage> image, std::unique_lock<std::mutex>& lock) {
    lock.unlock();
    if (image && !image->copyRows(packing_, width_, height_, photo.raw->bytes())) {
        photo.failure = FrameStatus::ImageInvalid;
    }
    image.reset();
    if (photo.failure) {
        const auto id = photo.id;
        const FrameStatus failure = *photo.failure;
        photo = {}; // its memory is free again before Kotlin hears of it
        reportFrame(id, failure, {});
    } else {
        handOn(std::move(photo));
    }
    lock.lock();
}

// Starts developing first, because the GPU can work while the DNG's pixels are unpacked.
void RawFrameLoop::handOn(Photo photo) {
    if (photo.plan.develop) {
        CaptureSet set{.profile = profile_};
        set.frames.push_back(
            {.descriptor = std::move(photo.result->descriptor), .packing = packing_, .pixels = photo.raw});
        engine_.engine().develop(std::move(set), *photo.plan.develop,
                                 [&engine = engine_, id = photo.id](Result<DevelopedImage> image) {
                                     reportDeveloped(engine, id, std::move(image));
                                 });
    }
    LentPixels sensorPixels;
    if (photo.plan.wantsSensorPixels) {
        if (photo.sensor != nullptr) {
            unpack(photo);
        }
        sensorPixels = engine_.lend(photo.sensor != nullptr ? photo.sensor : photo.raw);
    }
    reportFrame(photo.id, FrameStatus::Ready, sensorPixels);
}

// DngCreator takes 16-bit values only.
void RawFrameLoop::unpack(const Photo& photo) const {
    const auto columns = static_cast<std::size_t>(width_);
    const std::size_t rowBytes = packedRowBytes(packing_, columns);
    const auto* const packed = reinterpret_cast<const std::uint8_t*>(photo.raw->bytes().data());
    auto* const pixels = reinterpret_cast<std::uint16_t*>(photo.sensor->bytes().data());
    for (std::size_t row = 0; row < static_cast<std::size_t>(height_); ++row) {
        unpackRow(packing_, {packed + row * rowBytes, rowBytes}, {pixels + row * columns, columns});
    }
}

std::optional<CameraImage> RawFrameLoop::takeImage(std::int64_t timestamp) {
    const auto image = std::ranges::find(images_, timestamp, &CameraImage::timestamp);
    if (image == images_.end()) {
        return std::nullopt;
    }
    std::optional<CameraImage> taken(std::move(*image));
    images_.erase(image);
    return taken;
}

} // namespace tenbitrec::engine
