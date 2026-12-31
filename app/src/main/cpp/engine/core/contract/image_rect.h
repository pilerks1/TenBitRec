#pragma once

#include <cstdint>

namespace tenbitrec::engine {

// In a frame's pixels.
struct ImageRect {
    std::uint32_t x = 0;
    std::uint32_t y = 0;
    std::uint32_t width = 0;
    std::uint32_t height = 0;
};

} // namespace tenbitrec::engine
