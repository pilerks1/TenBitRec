#pragma once

#include <cstdint>
#include <variant>

#include "core/color/shading_texture.h"
#include "core/contract/capture_set.h"
#include "core/contract/develop_request.h"
#include "core/error.h"
#include "core/graph/push_constants.h"

namespace tenbitrec::engine {

// Everything the photo graph's kernels need besides the pixels. The tile rectangles are left empty.
struct PhotoParameters {
    std::uint32_t rawWidth = 0;
    std::uint32_t rawHeight = 0;
    std::uint32_t width = 0; // the image's
    std::uint32_t height = 0;
    RawPacking packing = RawPacking::Unpacked;
    CfaPattern cfaPattern = CfaPattern::Rggb;
    OutputDescription output;
    std::uint32_t outputRowStride = 0; // in bytes
    ShadingTexture shading;
    MosaicPushConstants mosaic{};
    std::variant<DevelopPushConstants, DevelopYcbcrPushConstants> develop; // for the output's kernel

    std::uint64_t outputBytes() const;
};

// Checks the reference frame and does all of the photo's CPU math.
Result<PhotoParameters> buildPhotoParameters(const CaptureSet& set, const DevelopRequest& request);

} // namespace tenbitrec::engine
