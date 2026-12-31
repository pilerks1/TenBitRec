#pragma once

#include <array>
#include <cstdint>
#include <span>
#include <vector>

#include "core/contract/frame_descriptor.h"
#include "core/contract/sensor_profile.h"
#include "core/error.h"

namespace tenbitrec::engine {

// Two frames of the same scene with the same settings, as 16-bit values without row padding. What differs
// between them is random noise; what they share is the scene and the sensor's fixed pattern.
struct FramePair {
    std::uint32_t width = 0; // even, like the height
    std::uint32_t height = 0;
    std::span<const std::uint16_t> first;
    std::span<const std::uint16_t> second;
};

// What the middle of a frame pair shows for one color of the filter. Signals run from 0 at black to 1 at
// white, and noise is a variance on that scale.
struct ChannelMeasurement {
    double firstMean = 0.0;
    double secondMean = 0.0;
    double noise = 0.0;        // of one photosite over time
    double patternNoise = 0.0; // of one frame's photosites, without outliers: random noise and fixed pattern
    double rowBanding = 0.0;   // variance of the row means that random noise doesn't explain
    double columnBanding = 0.0;
    double top = 0.0;   // the RAW value that 0.1% of the photosites reach
    double atTop = 0.0; // how many are at it, from 0 to 1. Many when the frame is clipped
    // Of the means of small blocks. How even the scene is.
    double darkestBlock = 0.0;
    double brightestBlock = 0.0;
    // Sums over those blocks, to fit how noise grows with the signal.
    double blocks = 0.0;
    double signalSum = 0.0;
    double signalSquareSum = 0.0;
    double noiseSum = 0.0;
    double signalNoiseSum = 0.0;
};

using FrameMeasurement = std::array<ChannelMeasurement, 4>; // quad order

Result<FrameMeasurement> measureFrames(const FramePair& pair, const SensorLevels& levels);

// Photosites more than threshold RAW values above every neighbor of their color, in both frames. Stops at
// kMaxHotPixels, which means the threshold doesn't separate them.
constexpr std::size_t kMaxHotPixels = 10'000;
Result<std::vector<PixelPosition>> findHotPixels(const FramePair& pair, double threshold);

} // namespace tenbitrec::engine
