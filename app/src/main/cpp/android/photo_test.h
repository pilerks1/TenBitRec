#pragma once

#include <cstddef>
#include <cstdint>
#include <span>

#include "android_engine.h"
#include "core/contract/develop_request.h"
#include "core/contract/image_rect.h"
#include "core/contract/raw_packing.h"
#include "core/contract/sensor_profile.h"
#include "core/error.h"

namespace tenbitrec::engine {

// A made-up RAW frame of a sensor whose colors are BT.709's own, so that the finished image is known.
struct TestFrame {
    RawPacking packing = RawPacking::Unpacked;
    CfaPattern cfaPattern = CfaPattern::Rggb;
    std::uint32_t width = 0;
    std::uint32_t height = 0;
    std::size_t rowStride = 0;
    std::span<const std::byte> rows;
    float black = 0.0F;
    float white = 0.0F;
    ImageRect crop;
};

// Copies the frame into the engine's memory, as the frame loop does with a camera's, and develops it. The
// image is reported with reportDeveloped.
Result<void> developTestFrame(AndroidEngine& engine, std::int64_t photoId, const TestFrame& frame,
                              ChromaLocation chromaLocation);

} // namespace tenbitrec::engine
