#pragma once

#include <array>
#include <cstdint>
#include <optional>
#include <vector>

#include "core/contract/image_rect.h"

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

// How a photosite's noise grows with its signal, both from 0 to 1: variance = scale * signal + offset.
struct NoiseModel {
    double scale = 0.0;
    double offset = 0.0;
};

struct PixelPosition {
    std::uint32_t x = 0;
    std::uint32_t y = 0;
};

// Everything the engine knows about one frame besides its pixels. Quad order is [p00, p10, p01, p11].
struct FrameDescriptor {
    std::uint32_t width = 0; // even, like the height
    std::uint32_t height = 0;
    std::array<float, 4> blackLevel{}; // quad order
    float whiteLevel = 0.0F;
    CameraNeutral neutral;
    std::optional<LensShadingMap> shadingMap;
    std::optional<ImageRect> crop; // the part that becomes the image; all of it when empty
    double digitalGain = 1.0;      // what belongs on top of the sensor's gain
    // For passes that don't exist yet.
    std::optional<std::array<NoiseModel, 4>> noise; // quad order
    std::optional<float> greenSplit;                // how far apart the two greens are; 1 is equal
    std::vector<PixelPosition> hotPixels;
};

} // namespace tenbitrec::engine
