#pragma once

#include <array>
#include <cstdint>
#include <vector>

#include "core/contract/frame_descriptor.h"
#include "core/contract/sensor_profile.h"
#include "core/error.h"

namespace tenbitrec::engine {

// The lens shading map with the white balance multiplied in, ready to upload as RGBA16F.
struct ShadingTexture {
    std::uint32_t width = 0;
    std::uint32_t height = 0;
    std::vector<std::array<std::uint16_t, 4>> texels; // half floats in quad order
    std::array<float, 4> uvScaleBias{};               // scale x, scale y, bias x, bias y
};

// Without a shading map, or without correctShading, the texture is 1x1 and holds only the white balance.
Result<ShadingTexture> buildShadingTexture(const FrameDescriptor& frame, CfaPattern pattern,
                                           const CameraNeutral& normalizedNeutral, bool correctShading);

} // namespace tenbitrec::engine
