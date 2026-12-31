#pragma once

#include <array>
#include <cstdint>

namespace tenbitrec::engine {

// Mirrors of the structs in the .slang kernels. The build checks every offset and size against what
// Slang reports. Only 4-component members: smaller vectors have different layouts in the two languages.
using Float4 = std::array<float, 4>;
using Uint4 = std::array<std::uint32_t, 4>;

struct MosaicPushConstants {
    Float4 blackLevel;
    Float4 invRangeScaled;
    Float4 satNormScaled;
    Uint4 rawDims;
    Float4 shadingUvScaleBias;
    Uint4 tileRect;
};

struct DevelopPushConstants {
    Float4 colorRow0;
    Float4 colorRow1;
    Float4 colorRow2;
    Uint4 source;
    Uint4 dims;
    Uint4 tileRect;
};

struct DevelopYcbcrPushConstants {
    Float4 colorRow0;
    Float4 colorRow1;
    Float4 colorRow2;
    Float4 lumaWeights;
    Float4 quantization;
    Uint4 source;
    Uint4 dims;
    Uint4 tileRect;
};

// Vulkan guarantees no more than this.
static_assert(sizeof(MosaicPushConstants) <= 128 && sizeof(DevelopPushConstants) <= 128 &&
              sizeof(DevelopYcbcrPushConstants) <= 128);

} // namespace tenbitrec::engine
