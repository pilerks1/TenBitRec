#pragma once

#include <array>
#include <cstdint>
#include <optional>
#include <vector>

namespace tenbitrec::engine {

// The camera's response to neutral light. The two greens are told apart by row, not by neighbor.
struct CameraNeutral {
    double red = 0.0;
    double greenEvenRow = 0.0;
    double greenOddRow = 0.0;
    double blue = 0.0;
};

// Gains on a grid over the frame. Positions are fractions of the frame's width and height, where the
// center of the first pixel is at 0.5 / width. Outside the grid the edge gains apply.
struct LensShadingMap {
    std::uint32_t width = 0;
    std::uint32_t height = 0;
    double originX = 0.0;
    double originY = 0.0;
    double spacingX = 1.0;
    double spacingY = 1.0;
    std::vector<std::array<float, 4>> gains; // row by row, each in quad order
};

// Everything the engine knows about one frame besides its pixels. Quad order is [p00, p10, p01, p11].
struct FrameDescriptor {
    std::uint32_t width = 0; // even, like the height
    std::uint32_t height = 0;
    std::array<float, 4> blackLevel{}; // quad order
    float whiteLevel = 0.0F;
    CameraNeutral neutral;
    std::optional<LensShadingMap> shadingMap;
};

} // namespace tenbitrec::engine
