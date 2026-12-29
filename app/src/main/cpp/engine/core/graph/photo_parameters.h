#pragma once

#include "core/color/shading_texture.h"
#include "core/contract/capture_set.h"
#include "core/contract/develop_request.h"
#include "core/error.h"
#include "core/graph/push_constants.h"

namespace tenbitrec::engine {

// Bytes per output pixel: three 16-bit values.
inline constexpr std::uint32_t kOutputPixelBytes = 6;

// Everything the photo graph's kernels need besides the pixels. The tile rectangles are left empty.
struct PhotoParameters {
    CfaPattern cfaPattern = CfaPattern::Rggb;
    ShadingTexture shading;
    MosaicPushConstants mosaic{};
    DevelopPushConstants develop{};
};

// Checks the reference frame and does all of the photo's CPU math.
Result<PhotoParameters> buildPhotoParameters(const CaptureSet& set, const DevelopRequest& request);

} // namespace tenbitrec::engine
