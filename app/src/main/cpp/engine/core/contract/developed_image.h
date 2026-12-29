#pragma once

#include <cstdint>
#include <vector>

namespace tenbitrec::engine {

// Finished, curve-encoded R'G'B'. Three 16-bit values per pixel, no row padding.
struct DevelopedImage {
    std::uint32_t width = 0;
    std::uint32_t height = 0;
    std::vector<std::uint16_t> rgb;
};

} // namespace tenbitrec::engine
