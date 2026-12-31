#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <memory>
#include <optional>
#include <span>

#include <media/NdkImage.h>
#include <media/NdkImageReader.h>

#include "core/contract/raw_packing.h"
#include "core/error.h"

namespace tenbitrec::engine {

// One image held from the camera. Destroying it gives the camera its buffer back.
class CameraImage {
public:
    explicit CameraImage(AImage* image);

    std::int64_t timestamp() const { return timestamp_; }

    // Copies the rows as they are, without their padding. False when the image isn't what the reader was made
    // for.
    bool copyRows(RawPacking packing, std::int32_t width, std::int32_t height,
                  std::span<std::byte> output) const;

private:
    struct Deleter {
        void operator()(AImage* image) const { AImage_delete(image); }
    };
    std::unique_ptr<AImage, Deleter> image_;
    std::int64_t timestamp_ = 0;
};

// The camera's RAW output. Destroy it after its images and after the camera is closed.
class CameraImageReader {
public:
    // At most maxHeld images may be held at once. onImage runs on the reader's own thread.
    static Result<std::unique_ptr<CameraImageReader>> create(RawPacking packing, std::int32_t width,
                                                             std::int32_t height, std::int32_t maxHeld,
                                                             std::function<void()> onImage);

    // Owned by the reader.
    ANativeWindow* window() const { return window_; }
    std::optional<CameraImage> acquireNext();

private:
    struct Deleter {
        void operator()(AImageReader* reader) const { AImageReader_delete(reader); }
    };

    explicit CameraImageReader(std::function<void()> onImage) : onImage_(std::move(onImage)) {}

    std::function<void()> onImage_; // outlives the reader, whose thread calls it
    std::unique_ptr<AImageReader, Deleter> reader_;
    ANativeWindow* window_ = nullptr;
};

} // namespace tenbitrec::engine
