#include "camera_image_reader.h"

#include <format>
#include <utility>

#include "core/log.h"

namespace tenbitrec::engine {
namespace {

std::int32_t imageFormat(RawPacking packing) {
    switch (packing) {
    case RawPacking::Raw10:
        return AIMAGE_FORMAT_RAW10;
    case RawPacking::Raw12:
        return AIMAGE_FORMAT_RAW12;
    case RawPacking::Raw14:
        return AIMAGE_FORMAT_RAW14;
    case RawPacking::Unpacked:
        break;
    }
    return AIMAGE_FORMAT_RAW16;
}

} // namespace

CameraImage::CameraImage(AImage* image) : image_(image) {
    AImage_getTimestamp(image, &timestamp_);
}

bool CameraImage::copyPixels(RawPacking packing, std::int32_t width, std::int32_t height,
                             std::span<std::byte> output) const {
    std::int32_t imageWidth = 0;
    std::int32_t imageHeight = 0;
    std::int32_t rowStride = 0;
    std::uint8_t* data = nullptr;
    std::int32_t length = 0;
    if (AImage_getWidth(image_.get(), &imageWidth) != AMEDIA_OK ||
        AImage_getHeight(image_.get(), &imageHeight) != AMEDIA_OK ||
        AImage_getPlaneRowStride(image_.get(), 0, &rowStride) != AMEDIA_OK ||
        AImage_getPlaneData(image_.get(), 0, &data, &length) != AMEDIA_OK) {
        return false;
    }
    const std::size_t rowBytes = packedRowBytes(packing, static_cast<std::size_t>(width));
    const auto columns = static_cast<std::size_t>(width);
    const auto rows = static_cast<std::size_t>(height);
    const auto stride = static_cast<std::size_t>(rowStride);
    // The last row may have no padding.
    if (imageWidth != width || imageHeight != height || columns % 4 != 0 || stride < rowBytes ||
        output.size() < rows * columns * sizeof(std::uint16_t) ||
        static_cast<std::size_t>(length) < (rows - 1) * stride + rowBytes) {
        return false;
    }
    auto* const pixels = reinterpret_cast<std::uint16_t*>(output.data());
    for (std::size_t row = 0; row < rows; ++row) {
        unpackRow(packing, {data + row * stride, rowBytes}, {pixels + row * columns, columns});
    }
    return true;
}

Result<std::unique_ptr<CameraImageReader>> CameraImageReader::create(RawPacking packing, std::int32_t width,
                                                                     std::int32_t height,
                                                                     std::int32_t maxHeld,
                                                                     std::function<void()> onImage) {
    std::unique_ptr<CameraImageReader> result(new CameraImageReader(std::move(onImage)));
    AImageReader* reader = nullptr;
    // One more than may be held, because a reader at its limit can't even hand out an image to drop it.
    const media_status_t status = AImageReader_new(width, height, imageFormat(packing), maxHeld + 1, &reader);
    if (status != AMEDIA_OK) {
        return fail(ErrorCode::Unsupported,
                    std::format("No {} x {} RAW reader with {} bits ({})", width, height,
                                static_cast<int>(packing), static_cast<int>(status)));
    }
    result->reader_.reset(reader);
    AImageReader_ImageListener listener{
        .context = result.get(),
        .onImageAvailable = [](void* context,
                               AImageReader*) { static_cast<CameraImageReader*>(context)->onImage_(); },
    };
    if (AImageReader_setImageListener(reader, &listener) != AMEDIA_OK ||
        AImageReader_getWindow(reader, &result->window_) != AMEDIA_OK) {
        return fail(ErrorCode::Internal, "The RAW reader has no surface");
    }
    return result;
}

std::optional<CameraImage> CameraImageReader::acquireNext() {
    AImage* image = nullptr;
    const media_status_t status = AImageReader_acquireNextImage(reader_.get(), &image);
    if (status == AMEDIA_OK) {
        return CameraImage(image);
    }
    if (status != AMEDIA_IMGREADER_NO_BUFFER_AVAILABLE) {
        logMessage(std::format("Could not acquire a RAW image ({})", static_cast<int>(status)));
    }
    return std::nullopt;
}

} // namespace tenbitrec::engine
