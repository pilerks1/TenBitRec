#pragma once

#include <cstdint>

#include "core/contract/develop_request.h"
#include "core/photo_buffer.h"

namespace tenbitrec::engine {

// A finished, curve-encoded image. Rgb16 has three 16-bit values per pixel. Nv12 has every row of luma, then
// half as many rows of Cb and Cr pairs, all rowStride bytes apart.
struct DevelopedImage {
    std::uint32_t width = 0;
    std::uint32_t height = 0;
    std::uint32_t rowStride = 0;
    OutputFormat format = OutputFormat::Rgb16;
    PhotoBuffer pixels;
};

} // namespace tenbitrec::engine
