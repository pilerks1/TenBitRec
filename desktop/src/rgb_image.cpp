#include "rgb_image.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstring>
#include <span>

namespace tenbitrec::engine::desktop {
namespace {

// The color planes of an NV12 image, read at any position.
class ChromaPlane {
public:
    ChromaPlane(const DevelopedImage& image, ChromaLocation location)
        : samples_(image.pixels.bytes().data() + std::size_t{image.rowStride} * image.height),
          stride_(image.rowStride), columns_(static_cast<int>(image.width / 2)),
          rows_(static_cast<int>(image.height / 2)), offsetX_(location == ChromaLocation::Center ? 0.5 : 0.0),
          offsetY_(location == ChromaLocation::TopLeft ? 0.0 : 0.5) {}

    // Cb (0) or Cr (1) at a pixel, around 0.
    double at(std::uint32_t x, std::uint32_t y, std::size_t channel) const {
        const double column = (x - offsetX_) / 2.0;
        const double row = (y - offsetY_) / 2.0;
        const int left = static_cast<int>(std::floor(column));
        const int top = static_cast<int>(std::floor(row));
        const double right = column - left;
        const double bottom = row - top;
        return (sample(left, top, channel) * (1.0 - right) + sample(left + 1, top, channel) * right) *
                   (1.0 - bottom) +
               (sample(left, top + 1, channel) * (1.0 - right) + sample(left + 1, top + 1, channel) * right) *
                   bottom;
    }

private:
    double sample(int column, int row, std::size_t channel) const {
        const auto x = static_cast<std::size_t>(std::clamp(column, 0, columns_ - 1));
        const auto y = static_cast<std::size_t>(std::clamp(row, 0, rows_ - 1));
        return (std::to_integer<int>(samples_[y * stride_ + x * 2 + channel]) - 128) / 255.0;
    }

    const std::byte* samples_;
    std::size_t stride_;
    int columns_;
    int rows_;
    double offsetX_; // of a sample from its quad's top left pixel
    double offsetY_;
};

std::uint16_t code(double value) {
    return static_cast<std::uint16_t>(std::lround(std::clamp(value, 0.0, 1.0) * 65535.0));
}

} // namespace

RgbImage toRgbImage(const DevelopedImage& image, ChromaLocation chromaLocation) {
    RgbImage rgb{.width = image.width, .height = image.height, .values = {}};
    rgb.values.resize(std::size_t{image.width} * image.height * 3);
    if (image.format == OutputFormat::Rgb16) {
        std::memcpy(rgb.values.data(), image.pixels.bytes().data(), std::span(rgb.values).size_bytes());
        return rgb;
    }
    const auto luma8 = image.pixels.bytes();
    const ChromaPlane chroma(image, chromaLocation);
    auto output = rgb.values.begin();
    for (std::uint32_t y = 0; y < image.height; ++y) {
        for (std::uint32_t x = 0; x < image.width; ++x) {
            const double luma = std::to_integer<int>(luma8[std::size_t{y} * image.rowStride + x]) / 255.0;
            const double red = luma + 1.5748 * chroma.at(x, y, 1);
            const double blue = luma + 1.8556 * chroma.at(x, y, 0);
            *output++ = code(red);
            *output++ = code((luma - 0.2126 * red - 0.0722 * blue) / 0.7152);
            *output++ = code(blue);
        }
    }
    return rgb;
}

} // namespace tenbitrec::engine::desktop
