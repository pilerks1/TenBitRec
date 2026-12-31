#pragma once

#include <cstddef>
#include <cstdint>
#include <span>

#include "core/contract/frame_descriptor.h"
#include "core/contract/sensor_profile.h"
#include "core/error.h"

namespace tenbitrec::engine {

// One photo's capture result, as Kotlin sends it. The descriptor's size is the RAW stream's.
struct FrameResult {
    std::int64_t photoId = 0;
    std::int64_t sensorTimestamp = 0;
    std::int64_t exposureNanoseconds = 0;
    std::int32_t sensitivity = 0;
    float digitalGain = 1.0F;
    FrameDescriptor descriptor;
};

// Read what FrameContractCodec.kt packs, in native byte order and without padding: a version, then every
// field in the order read here. An optional is a byte, then the value when it is 1. A changed layout raises
// the version there and here.
Result<SensorProfile> readSensorProfile(std::span<const std::byte> buffer);
Result<FrameResult> readFrameResult(std::span<const std::byte> buffer);

// Write what was read to the debug log, to compare with a DNG's tags. Release builds write nothing.
void logProfile(const SensorProfile& profile);
void logFrame(const SensorProfile& profile, const FrameResult& result);

} // namespace tenbitrec::engine
