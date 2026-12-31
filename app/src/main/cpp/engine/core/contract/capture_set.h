#pragma once

#include <cstddef>
#include <memory>
#include <vector>

#include "core/contract/frame_descriptor.h"
#include "core/contract/raw_packing.h"
#include "core/contract/sensor_profile.h"
#include "core/photo_buffer.h"

namespace tenbitrec::engine {

struct RawFrame {
    FrameDescriptor descriptor;
    RawPacking packing = RawPacking::Unpacked;
    std::shared_ptr<const PhotoBuffer> pixels; // rows without padding, at least rawBufferBytes long
};

// The frames that make one result. A DNG is a set of one.
struct CaptureSet {
    SensorProfile profile;
    std::vector<RawFrame> frames;
    std::size_t referenceFrame = 0;
};

} // namespace tenbitrec::engine
