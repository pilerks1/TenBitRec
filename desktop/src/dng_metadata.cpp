#include "dng_metadata.h"

#include <algorithm>
#include <cmath>
#include <optional>
#include <utility>

namespace tenbitrec::engine::desktop {
namespace {

// Every row of the CFA must repeat the first 2x2 quad.
std::optional<CfaPattern> readCfaPattern(LibRaw& raw) {
    constexpr int kGreen2 = 3; // LibRaw numbers the second green separately
    const auto colorAt = [&raw](int row, int column) {
        const int color = raw.COLOR(row, column);
        return color == kGreen2 ? 1 : color;
    };
    for (int row = 0; row < 8; ++row) {
        for (int column = 0; column < 8; ++column) {
            if (colorAt(row, column) != colorAt(row % 2, column % 2)) {
                return std::nullopt;
            }
        }
    }
    for (const auto pattern : {CfaPattern::Rggb, CfaPattern::Grbg, CfaPattern::Gbrg, CfaPattern::Bggr}) {
        const auto colors = quadColors(pattern);
        const bool matches = std::to_underlying(colors[0]) == colorAt(0, 0) &&
                             std::to_underlying(colors[1]) == colorAt(0, 1) &&
                             std::to_underlying(colors[2]) == colorAt(1, 0) &&
                             std::to_underlying(colors[3]) == colorAt(1, 1);
        if (matches) {
            return pattern;
        }
    }
    return std::nullopt;
}

// LibRaw leaves absent matrices at zero. `at(row, column)` reads its arrays, whose shapes differ.
template <typename At>
std::optional<Matrix3> readMatrix(const At& at) {
    Matrix3 matrix;
    bool present = false;
    for (int row = 0; row < 3; ++row) {
        for (int column = 0; column < 3; ++column) {
            const double value = at(row, column);
            matrix.rows[static_cast<std::size_t>(row)][static_cast<std::size_t>(column)] = value;
            present = present || value != 0.0;
        }
    }
    return present ? std::optional(matrix) : std::nullopt;
}

std::optional<IlluminantCalibration> readCalibration(const libraw_dng_color_t& tags) {
    const auto colorMatrix = readMatrix([&](int r, int c) { return tags.colormatrix[r][c]; });
    if (!colorMatrix) {
        return std::nullopt;
    }
    return IlluminantCalibration{
        .lightSource = tags.illuminant,
        .colorMatrix = *colorMatrix,
        .forwardMatrix = readMatrix([&](int r, int c) { return tags.forwardmatrix[r][c]; }),
        .cameraCalibration =
            readMatrix([&](int r, int c) { return tags.calibration[r][c]; }).value_or(Matrix3::identity())};
}

// One black level per photosite of the quad. The DNG pattern may be larger than the quad, in which case
// the values that fall on the same photosite are averaged. LibRaw has already averaged any per-row and
// per-column corrections into dng_fblack.
std::array<float, 4> readBlackLevels(const libraw_dng_levels_t& levels, const ActiveArea& area) {
    const unsigned rows = std::max(levels.dng_cblack[4], 1U);
    const unsigned columns = std::max(levels.dng_cblack[5], 1U);
    const bool hasPattern = levels.dng_cblack[4] > 0 && levels.dng_cblack[5] > 0;
    std::array<double, 4> sums{};
    for (unsigned row = 0; row < 2 * rows; ++row) {
        for (unsigned column = 0; column < 2 * columns; ++column) {
            const unsigned index =
                6 + ((row + area.frameY) % rows) * columns + (column + area.frameX) % columns;
            sums[(row % 2) * 2 + column % 2] += hasPattern ? double{levels.dng_fcblack[index]} : 0.0;
        }
    }
    std::array<float, 4> black{};
    for (std::size_t site = 0; site < 4; ++site) {
        black[site] = static_cast<float>(double{levels.dng_fblack} +
                                         sums[site] / (static_cast<double>(rows) * columns));
    }
    return black;
}

} // namespace

Result<SensorProfile> readSensorProfile(LibRaw& raw) {
    const auto pattern = readCfaPattern(raw);
    if (!pattern) {
        return fail(ErrorCode::Unsupported, "The sensor's color filter pattern isn't Bayer");
    }
    const libraw_colordata_t& color = raw.imgdata.color;
    auto first = readCalibration(color.dng_color[0]);
    auto second = readCalibration(color.dng_color[1]);
    if (!first) {
        first = std::exchange(second, std::nullopt);
    }
    if (!first) {
        return fail(ErrorCode::Unsupported, "The DNG has no color matrices");
    }
    SensorProfile profile{.cfaPattern = *pattern, .calibration1 = *first, .calibration2 = second};
    const auto& balance = color.dng_levels.analogbalance;
    if (balance[0] > 0.0F && balance[1] > 0.0F && balance[2] > 0.0F) {
        profile.analogBalance = {balance[0], balance[1], balance[2]};
    }
    return profile;
}

Result<FrameDescriptor> readFrameDescriptor(const LibRaw& raw, const ActiveArea& area) {
    const libraw_image_sizes_t& sizes = raw.imgdata.sizes;
    if (sizes.left_margin + sizes.width > sizes.raw_width ||
        sizes.top_margin + sizes.height > sizes.raw_height) {
        return fail(ErrorCode::InvalidInput, "The DNG's active area is larger than its image");
    }
    const libraw_dng_levels_t& levels = raw.imgdata.color.dng_levels;
    const auto& neutral = levels.asshotneutral;
    if (!(neutral[0] > 0.0F) || !(neutral[1] > 0.0F) || !(neutral[2] > 0.0F)) {
        return fail(ErrorCode::Unsupported, "The DNG has no white balance (AsShotNeutral)");
    }
    // The engine works on whole 2x2 quads: an odd last row or column is left out.
    return FrameDescriptor{
        .width = sizes.width & ~1U,
        .height = sizes.height & ~1U,
        .blackLevel = readBlackLevels(levels, area),
        .whiteLevel = static_cast<float>(levels.dng_whitelevel[0]),
        .neutral = {
            .red = neutral[0], .greenEvenRow = neutral[1], .greenOddRow = neutral[1], .blue = neutral[2]}};
}

CropRect readDefaultCrop(const libraw_dng_levels_t& levels, const ActiveArea& area,
                         const FrameDescriptor& frame) {
    // The tag itself: LibRaw's published crop leaves out crops that reach the image's edge.
    const auto& [left, top, width, height] = levels.default_crop;
    const std::uint32_t x = std::max<std::uint32_t>(left, area.frameX) - area.frameX;
    const std::uint32_t y = std::max<std::uint32_t>(top, area.frameY) - area.frameY;
    if (width == 0 || height == 0 || x >= frame.width || y >= frame.height) {
        return {.width = frame.width, .height = frame.height};
    }
    return {.x = x,
            .y = y,
            .width = std::min<std::uint32_t>(width, frame.width - x),
            .height = std::min<std::uint32_t>(height, frame.height - y)};
}

Orientation readOrientation(const LibRaw& raw) {
    const int flip = raw.imgdata.sizes.flip; // bit 2 swaps the axes, bits 0 and 1 mirror x and y
    return {.transposed = (flip & 4) != 0, .mirroredX = (flip & 1) != 0, .mirroredY = (flip & 2) != 0};
}

} // namespace tenbitrec::engine::desktop
