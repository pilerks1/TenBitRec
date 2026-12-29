#pragma once

#include <algorithm>
#include <cstdint>
#include <vector>

#include "core/graph/push_constants.h"

namespace tenbitrec::engine {

// The pixels one thread group covers: 16x8 threads, one 2x2 quad each. Tile sizes are multiples of it.
inline constexpr std::uint32_t kGroupWidth = 32;
inline constexpr std::uint32_t kGroupHeight = 16;
inline constexpr std::uint32_t kTileSize = 512;
// Few enough that no single submission runs into the driver's GPU timeout.
inline constexpr std::size_t kTilesPerSubmission = 8;

using TileBatch = std::vector<Uint4>; // x, y, width, height in pixels

// Cuts the image into tiles and groups them by submission.
inline std::vector<TileBatch> tileBatches(std::uint32_t width, std::uint32_t height) {
    std::vector<TileBatch> batches;
    for (std::uint32_t y = 0; y < height; y += kTileSize) {
        for (std::uint32_t x = 0; x < width; x += kTileSize) {
            if (batches.empty() || batches.back().size() == kTilesPerSubmission) {
                batches.emplace_back();
            }
            batches.back().push_back({x, y, std::min(kTileSize, width - x), std::min(kTileSize, height - y)});
        }
    }
    return batches;
}

} // namespace tenbitrec::engine
