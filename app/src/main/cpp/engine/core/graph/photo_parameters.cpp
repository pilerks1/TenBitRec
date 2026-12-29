#include "core/graph/photo_parameters.h"

#include <algorithm>
#include <cmath>
#include <cstddef>

#include "core/color/color_transform.h"

namespace tenbitrec::engine {
namespace {

// Keeps the smallest RAW steps clear of the half range's denormals. The color matrix divides it out.
constexpr double kMosaicScale = 64.0;
// The scene value of 18% grey that the BT.709 curve expects.
constexpr double kBt709SceneGrey = 0.18;

Result<void> validate(const CaptureSet& set, const DevelopRequest& request) {
    if (set.referenceFrame >= set.frames.size()) {
        return fail(ErrorCode::InvalidInput, "The capture set has no reference frame");
    }
    if (!(request.greyPoint >= DevelopRequest::kMinGreyPoint &&
          request.greyPoint <= DevelopRequest::kMaxGreyPoint)) {
        return fail(ErrorCode::InvalidInput, "The grey point is out of range");
    }
    const RawFrame& frame = set.frames[set.referenceFrame];
    const FrameDescriptor& descriptor = frame.descriptor;
    const bool usableSize = descriptor.width >= 4 && descriptor.height >= 4 && descriptor.width % 2 == 0 &&
                            descriptor.height % 2 == 0;
    if (!usableSize || frame.pixels.size() != std::size_t{descriptor.width} * descriptor.height) {
        return fail(ErrorCode::InvalidInput, "The frame's size is invalid");
    }
    // Sensors have black far below half of white. Beyond that, values below black would leave the mosaic's
    // 16-bit range.
    for (const float black : descriptor.blackLevel) {
        if (!(black >= 0.0F) || !(descriptor.whiteLevel - black >= std::max(black, 1.0F))) {
            return fail(ErrorCode::InvalidInput, "The black and white levels are invalid");
        }
    }
    return {};
}

Float4 matrixRow(const Vector3& row) {
    return {static_cast<float>(row[0]), static_cast<float>(row[1]), static_cast<float>(row[2]), 0.0F};
}

MosaicPushConstants mosaicConstants(const FrameDescriptor& frame, const ShadingTexture& shading) {
    MosaicPushConstants constants{};
    constants.blackLevel = frame.blackLevel;
    for (std::size_t site = 0; site < 4; ++site) {
        const double range = double{frame.whiteLevel} - double{frame.blackLevel[site]};
        constants.invRangeScaled[site] = static_cast<float>(kMosaicScale / range);
        constants.satNormScaled[site] = static_cast<float>(kMosaicScale); // saturation is the white level
    }
    constants.rawDims = {frame.width, frame.height, frame.width * 2, frame.width / 2};
    constants.shadingUvScaleBias = shading.uvScaleBias;
    return constants;
}

} // namespace

Result<PhotoParameters> buildPhotoParameters(const CaptureSet& set, const DevelopRequest& request) {
    if (const auto valid = validate(set, request); !valid) {
        return std::unexpected(valid.error());
    }
    const FrameDescriptor& frame = set.frames[set.referenceFrame].descriptor;
    const auto neutral = normalizeNeutral(frame.neutral);
    if (!neutral) {
        return std::unexpected(neutral.error());
    }
    auto shading = buildShadingTexture(frame, set.profile.cfaPattern, *neutral);
    if (!shading) {
        return std::unexpected(shading.error());
    }
    const auto color = cameraToBt709(set.profile, *neutral, kBt709SceneGrey / request.greyPoint);
    if (!color) {
        return std::unexpected(color.error());
    }

    PhotoParameters parameters{.cfaPattern = set.profile.cfaPattern, .shading = std::move(*shading)};
    parameters.mosaic = mosaicConstants(frame, parameters.shading);
    const Matrix3 fromMosaic = (1.0 / kMosaicScale) * *color;
    parameters.develop.colorRow0 = matrixRow(fromMosaic.rows[0]);
    parameters.develop.colorRow1 = matrixRow(fromMosaic.rows[1]);
    parameters.develop.colorRow2 = matrixRow(fromMosaic.rows[2]);
    parameters.develop.dims = {frame.width, frame.height, frame.width / 2, frame.width * kOutputPixelBytes};
    return parameters;
}

} // namespace tenbitrec::engine
