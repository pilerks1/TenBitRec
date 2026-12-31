#include "core/color/shading_texture.h"

#include <bit>
#include <cmath>
#include <cstddef>

namespace tenbitrec::engine {
namespace {

// Well inside the half range, also after the mosaic scale of 64.
constexpr double kMaxGain = 256.0;
constexpr double kMinGain = 1.0 / 256.0; // far smaller ones round to zero in 16 bits

std::uint16_t toHalf(float value) {
    return std::bit_cast<std::uint16_t>(static_cast<_Float16>(value));
}

std::array<double, 4> whiteBalanceGains(CfaPattern pattern, const CameraNeutral& neutral) {
    std::array<double, 4> gains{};
    const auto colors = quadColors(pattern);
    for (std::size_t site = 0; site < 4; ++site) {
        switch (colors[site]) {
        case CfaColor::Red:
            gains[site] = 1.0 / neutral.red;
            break;
        case CfaColor::Green:
            gains[site] = 1.0 / (site < 2 ? neutral.greenEvenRow : neutral.greenOddRow);
            break;
        case CfaColor::Blue:
            gains[site] = 1.0 / neutral.blue;
            break;
        }
    }
    return gains;
}

// The shader samples at the quad's middle, (x + 0.5) counted in whole pixels from the first pixel's
// center. Texel centers lie at (i + 0.5) / count.
void mapAxis(std::uint32_t pixels, std::uint32_t points, double origin, double spacing, float& scale,
             float& bias) {
    const double pointsPerPixel = 1.0 / (pixels * spacing);
    scale = static_cast<float>(pointsPerPixel / points);
    bias = static_cast<float>((0.5 * pointsPerPixel - origin / spacing + 0.5) / points);
}

bool isUsable(const LensShadingMap& map) {
    return map.width > 0 && map.height > 0 && map.gains.size() == std::size_t{map.width} * map.height &&
           map.spacingX > 0.0 && map.spacingY > 0.0 && std::isfinite(map.originX) &&
           std::isfinite(map.originY);
}

} // namespace

Result<ShadingTexture> buildShadingTexture(const FrameDescriptor& frame, CfaPattern pattern,
                                           const CameraNeutral& normalizedNeutral, bool correctShading) {
    const LensShadingMap noShading{.width = 1, .height = 1, .gains = {{1.0F, 1.0F, 1.0F, 1.0F}}};
    const LensShadingMap& map = correctShading && frame.shadingMap ? *frame.shadingMap : noShading;
    if (!isUsable(map)) {
        return fail(ErrorCode::InvalidInput, "The lens shading map is damaged");
    }

    ShadingTexture texture{.width = map.width, .height = map.height, .uvScaleBias = {0.0F, 0.0F, 0.5F, 0.5F}};
    if (map.width > 1) {
        mapAxis(frame.width, map.width, map.originX, map.spacingX, texture.uvScaleBias[0],
                texture.uvScaleBias[2]);
    }
    if (map.height > 1) {
        mapAxis(frame.height, map.height, map.originY, map.spacingY, texture.uvScaleBias[1],
                texture.uvScaleBias[3]);
    }

    const auto balance = whiteBalanceGains(pattern, normalizedNeutral);
    texture.texels.reserve(map.gains.size());
    for (const auto& gains : map.gains) {
        std::array<std::uint16_t, 4> texel{};
        for (std::size_t site = 0; site < 4; ++site) {
            const double gain = gains[site] * balance[site];
            if (!(gain >= kMinGain && gain <= kMaxGain)) {
                return fail(ErrorCode::InvalidInput,
                            "The lens shading or white balance gains are out of range");
            }
            texel[site] = toHalf(static_cast<float>(gain));
        }
        texture.texels.push_back(texel);
    }
    return texture;
}

} // namespace tenbitrec::engine
