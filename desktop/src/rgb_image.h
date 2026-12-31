#pragma once

#include <cstdint>
#include <vector>

#include "core/contract/developed_image.h"

namespace tenbitrec::engine::desktop {

// R'G'B', three 16-bit values per pixel, without row padding.
struct RgbImage {
    std::uint32_t width = 0;
    std::uint32_t height = 0;
    std::vector<std::uint16_t> values;
};

// Nv12 is turned back into R'G'B' as a viewer would, with the color interpolated between its samples.
RgbImage toRgbImage(const DevelopedImage& image, ChromaLocation chromaLocation);

} // namespace tenbitrec::engine::desktop
