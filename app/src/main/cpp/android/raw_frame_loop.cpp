#include "raw_frame_loop.h"

#include <algorithm>
#include <utility>

namespace tenbitrec::engine {

Result<std::unique_ptr<RawFrameLoop>> RawFrameLoop::create(RawPacking packing, std::int32_t width,
                                                           std::int32_t height, SensorProfile profile,
                                                           Listener listener) {
    std::unique_ptr<RawFrameLoop> loop(
        new RawFrameLoop(packing, width, height, std::move(profile), std::move(listener)));
    auto reader = CameraImageReader::create(packing, width, height, static_cast<std::int32_t>(kBuffers),
                                            [raw = loop.get()] {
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

RawFrameLoop::RawFrameLoop(RawPacking packing, std::int32_t width, std::int32_t height, SensorProfile profile,
                           Listener listener)
    : packing_(packing), width_(width), height_(height), profile_(std::move(profile)),
      listener_(std::move(listener)), buffers_(kBuffers) {}

RawFrameLoop::~RawFrameLoop() {
    end();
}

void RawFrameLoop::wake() {
    changed_ = true;
    wake_.notify_one();
}

bool RawFrameLoop::reserve(std::int64_t photoId, std::chrono::milliseconds timeout) {
    const std::scoped_lock lock(mutex_);
    const auto buffer = std::ranges::find_if(buffers_, [](const Buffer& b) { return !b.photoId; });
    if (ending_ || buffer == buffers_.end()) {
        return false;
    }
    if (!buffer->pixels) {
        buffer->pixels = std::make_unique_for_overwrite<std::byte[]>(bufferBytes());
    }
    photos_.push_back({.id = photoId, .deadline = Clock::now() + timeout, .result = {}, .failure = {}});
    buffer->photoId = photoId;
    wake();
    return true;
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

void RawFrameLoop::releasePixels(std::int64_t photoId) {
    const std::scoped_lock lock(mutex_);
    if (Buffer* const buffer = bufferOf(photoId)) {
        buffer->photoId.reset();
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
        const Photo finished = std::move(*photo);
        photos_.erase(photo);
        finish(finished, std::move(image), lock);
        photo = photos_.begin(); // the list may have changed while it was unlocked
    }
    if (photos_.empty()) {
        images_.clear();
    }
}

// Copies and reports without the lock. The photo is off the list, so nothing else touches its buffer.
void RawFrameLoop::finish(const Photo& photo, std::optional<CameraImage> image,
                          std::unique_lock<std::mutex>& lock) {
    std::span<std::byte> pixels;
    if (const Buffer* const buffer = bufferOf(photo.id)) {
        pixels = {buffer->pixels.get(), bufferBytes()};
    }
    lock.unlock();
    FrameStatus status = photo.failure.value_or(FrameStatus::Ready);
    if (image) {
        const bool copied = image->copyPixels(packing_, width_, height_, pixels);
        status = copied ? FrameStatus::Ready : FrameStatus::ImageInvalid;
        image.reset();
    }
    const bool isReady = status == FrameStatus::Ready;
    if (!isReady) {
        releasePixels(photo.id);
    }
    listener_(photo.id, status, isReady ? pixels : std::span<std::byte>{});
    lock.lock();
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

RawFrameLoop::Buffer* RawFrameLoop::bufferOf(std::int64_t photoId) {
    const auto buffer =
        std::ranges::find_if(buffers_, [photoId](const Buffer& b) { return b.photoId == photoId; });
    return buffer == buffers_.end() ? nullptr : &*buffer;
}

std::size_t RawFrameLoop::bufferBytes() const {
    return static_cast<std::size_t>(width_) * static_cast<std::size_t>(height_) * sizeof(std::uint16_t);
}

} // namespace tenbitrec::engine
