#pragma once

#include <cstdint>
#include <string>
#include <vector>

#include "core/contract/frame_descriptor.h"
#include "core/contract/sensor_profile.h"

namespace tenbitrec::engine::desktop {

// The DNG's active area, which its black levels, corrections and crop count from. The frame starts at a
// whole Bayer quad, so it can begin one pixel further in and be a pixel smaller.
struct ActiveArea {
    std::uint32_t width = 0;
    std::uint32_t height = 0;
    std::uint32_t frameX = 0; // where the frame starts in the area
    std::uint32_t frameY = 0;
};

struct CropRect {
    std::uint32_t x = 0;
    std::uint32_t y = 0;
    std::uint32_t width = 0;
    std::uint32_t height = 0;
};

// Where an upright pixel comes from: swap its x and y if transposed, then mirror within the stored image.
struct Orientation {
    bool transposed = false;
    bool mirroredX = false;
    bool mirroredY = false;
};

// A DNG as the engine takes it, plus what only the output file needs.
struct DngPhoto {
    SensorProfile profile;
    FrameDescriptor frame; // the sensor's active area
    std::vector<std::uint16_t> pixels;
    CropRect crop; // the DNG's default crop, in the frame's pixels
    Orientation orientation;
    std::string camera;
};

} // namespace tenbitrec::engine::desktop
