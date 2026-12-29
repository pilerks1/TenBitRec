#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

#include "core/contract/frame_descriptor.h"
#include "core/contract/sensor_profile.h"

namespace tenbitrec::engine {

struct RawFrame {
    FrameDescriptor descriptor;
    std::vector<std::uint16_t> pixels; // width * height, no row padding
};

// The frames that make one result. A DNG is a set of one.
struct CaptureSet {
    SensorProfile profile;
    std::vector<RawFrame> frames;
    std::size_t referenceFrame = 0;
};

} // namespace tenbitrec::engine
