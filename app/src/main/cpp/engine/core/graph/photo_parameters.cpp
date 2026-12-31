#include "core/graph/photo_parameters.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <utility>

#include "core/color/color_transform.h"

namespace tenbitrec::engine {
namespace {

// Keeps the smallest RAW steps clear of the half range's denormals. The color matrix divides it out.
constexpr double kMosaicScale = 64.0;
// The scene value of 18% grey that the BT.709 curve expects.
constexpr double kBt709SceneGrey = 0.18;
// Larger than any mosaic value, so nothing reaches it.
constexpr float kNoClipLevel = 1e30F;
// The demosaic mirrors this many pixels past the image's edges, so there must be that many.
constexpr std::uint32_t kMinSize = 8;

ImageRect imageRect(const FrameDescriptor& frame) {
    return frame.crop.value_or(ImageRect{.x = 0, .y = 0, .width = frame.width, .height = frame.height});
}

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
    // RAW10 and RAW14 store groups of four pixels.
    const std::uint32_t group =
        frame.packing == RawPacking::Raw10 || frame.packing == RawPacking::Raw14 ? 4 : 2;
    const bool usableSize = descriptor.width >= kMinSize && descriptor.height >= kMinSize &&
                            descriptor.width % group == 0 && descriptor.height % 2 == 0;
    if (!usableSize || frame.pixels == nullptr ||
        frame.pixels->bytes().size() < rawBufferBytes(frame.packing, descriptor.width, descriptor.height)) {
        return fail(ErrorCode::InvalidInput, "The frame's size is invalid");
    }
    const ImageRect crop = imageRect(descriptor);
    if (crop.x % 2 != 0 || crop.y % 2 != 0 || crop.width % 2 != 0 || crop.height % 2 != 0 ||
        crop.width == 0 || crop.height == 0 || crop.x > descriptor.width ||
        crop.width > descriptor.width - crop.x || crop.y > descriptor.height ||
        crop.height > descriptor.height - crop.y) {
        return fail(ErrorCode::InvalidInput, "The crop is invalid");
    }
    if (!(descriptor.digitalGain > 0.0 && std::isfinite(descriptor.digitalGain))) {
        return fail(ErrorCode::InvalidInput, "The digital gain is invalid");
    }
    return {};
}

Result<SensorLevels> chooseLevels(const CaptureSet& set, const DevelopRequest& request) {
    const FrameDescriptor& frame = set.frames[set.referenceFrame].descriptor;
    if (request.useStaticLevels && !set.profile.staticLevels) {
        return fail(ErrorCode::InvalidInput, "The sensor's static levels are unknown");
    }
    const SensorLevels levels = request.useStaticLevels
                                    ? *set.profile.staticLevels
                                    : SensorLevels{.black = frame.blackLevel, .white = frame.whiteLevel};
    // Sensors have black far below half of white. Beyond that, values below black would leave the mosaic's
    // 16-bit range.
    for (const float black : levels.black) {
        if (!(black >= 0.0F) || !(levels.white - black >= std::max(black, 1.0F))) {
            return fail(ErrorCode::InvalidInput, "The black and white levels are invalid");
        }
    }
    return levels;
}

Float4 matrixRow(const Vector3& row) {
    return {static_cast<float>(row[0]), static_cast<float>(row[1]), static_cast<float>(row[2]), 0.0F};
}

MosaicPushConstants mosaicConstants(const RawFrame& frame, const SensorLevels& levels, bool clampHighlights,
                                    const ShadingTexture& shading) {
    const std::uint32_t width = frame.descriptor.width;
    MosaicPushConstants constants{};
    constants.blackLevel = levels.black;
    for (std::size_t site = 0; site < 4; ++site) {
        const double range = double{levels.white} - double{levels.black[site]};
        constants.invRangeScaled[site] = static_cast<float>(kMosaicScale / range);
        // Saturation is the white level.
        constants.satNormScaled[site] = clampHighlights ? static_cast<float>(kMosaicScale) : kNoClipLevel;
    }
    constants.rawDims = {width, frame.descriptor.height,
                         static_cast<std::uint32_t>(packedRowBytes(frame.packing, width)), width / 2};
    constants.shadingUvScaleBias = shading.uvScaleBias;
    return constants;
}

DevelopYcbcrPushConstants ycbcrConstants(const DevelopPushConstants& rgb) {
    // BT.709 weights. Full range: luma 0 to 255, and chroma around 128.
    constexpr double kRed = 0.2126;
    constexpr double kBlue = 0.0722;
    return {.colorRow0 = rgb.colorRow0,
            .colorRow1 = rgb.colorRow1,
            .colorRow2 = rgb.colorRow2,
            .lumaWeights = {static_cast<float>(kRed), static_cast<float>(1.0 - kRed - kBlue),
                            static_cast<float>(kBlue), 0.0F},
            .quantization = {255.0F, 0.0F, 255.0F, 128.0F},
            .source = rgb.source,
            .dims = rgb.dims,
            .tileRect = {}};
}

std::uint32_t rowStride(OutputFormat format, std::uint32_t width) {
    // The NV12 kernel writes four pixels at a time.
    return format == OutputFormat::Rgb16 ? width * 6 : (width + 3) / 4 * 4;
}

} // namespace

std::uint64_t PhotoParameters::outputBytes() const {
    const std::uint64_t plane = std::uint64_t{outputRowStride} * height;
    return output.format == OutputFormat::Rgb16 ? plane : plane * 3 / 2;
}

Result<PhotoParameters> buildPhotoParameters(const CaptureSet& set, const DevelopRequest& request) {
    if (const auto valid = validate(set, request); !valid) {
        return std::unexpected(valid.error());
    }
    const auto levels = chooseLevels(set, request);
    if (!levels) {
        return std::unexpected(levels.error());
    }
    const RawFrame& raw = set.frames[set.referenceFrame];
    const FrameDescriptor& frame = raw.descriptor;
    const auto neutral = normalizeNeutral(frame.neutral);
    if (!neutral) {
        return std::unexpected(neutral.error());
    }
    auto shading = buildShadingTexture(frame, set.profile.cfaPattern, *neutral, request.correctLensShading);
    if (!shading) {
        return std::unexpected(shading.error());
    }
    const double exposure = kBt709SceneGrey / request.greyPoint * frame.digitalGain;
    const auto color = cameraToBt709(set.profile, *neutral, exposure);
    if (!color) {
        return std::unexpected(color.error());
    }

    const ImageRect crop = imageRect(frame);
    PhotoParameters parameters{.rawWidth = frame.width,
                               .rawHeight = frame.height,
                               .width = crop.width,
                               .height = crop.height,
                               .packing = raw.packing,
                               .cfaPattern = set.profile.cfaPattern,
                               .output = request.output,
                               .outputRowStride = rowStride(request.output.format, crop.width),
                               .shading = std::move(*shading)};
    parameters.mosaic = mosaicConstants(raw, *levels, request.clampHighlights, parameters.shading);
    const Matrix3 fromMosaic = (1.0 / kMosaicScale) * *color;
    const DevelopPushConstants develop{
        .colorRow0 = matrixRow(fromMosaic.rows[0]),
        .colorRow1 = matrixRow(fromMosaic.rows[1]),
        .colorRow2 = matrixRow(fromMosaic.rows[2]),
        .source = {crop.x, crop.y, frame.width, frame.height},
        .dims = {crop.width, crop.height, frame.width / 2, parameters.outputRowStride},
        .tileRect = {}};
    if (request.output.format == OutputFormat::Rgb16) {
        parameters.develop = develop;
    } else {
        parameters.develop = ycbcrConstants(develop);
    }
    return parameters;
}

} // namespace tenbitrec::engine
