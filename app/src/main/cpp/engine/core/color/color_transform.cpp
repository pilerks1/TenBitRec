#include "core/color/color_transform.h"

#include <algorithm>
#include <cmath>

#include "core/color/color_temperature.h"

namespace tenbitrec::engine {
namespace {

constexpr Matrix3 kBradford{
    {{{0.8951, 0.2664, -0.1614}, {-0.7502, 1.7135, 0.0367}, {0.0389, -0.0685, 1.0296}}}};

// The profile's matrices blended for one color temperature.
struct BlendedCalibration {
    Matrix3 cameraCalibration; // includes the analog balance
    Matrix3 colorMatrix;
    std::optional<Matrix3> forwardMatrix;
};

// How much calibration 1 counts at this temperature. The blend is linear in 1 / T.
double calibration1Weight(const SensorProfile& profile, double temperature) {
    if (!profile.calibration2) {
        return 1.0;
    }
    const auto t1 = lightSourceTemperature(profile.calibration1.lightSource);
    const auto t2 = lightSourceTemperature(profile.calibration2->lightSource);
    if (!t1 || !t2 || *t1 == *t2) {
        return 1.0; // the two can't be placed on a temperature scale
    }
    return std::clamp((1.0 / temperature - 1.0 / *t2) / (1.0 / *t1 - 1.0 / *t2), 0.0, 1.0);
}

BlendedCalibration blendAt(const SensorProfile& profile, double temperature) {
    const double weight = calibration1Weight(profile, temperature);
    const IlluminantCalibration& a = profile.calibration1;
    const IlluminantCalibration& b = profile.calibration2 ? *profile.calibration2 : a;

    BlendedCalibration result;
    result.cameraCalibration =
        Matrix3::diagonal(profile.analogBalance) * blend(a.cameraCalibration, b.cameraCalibration, weight);
    result.colorMatrix = blend(a.colorMatrix, b.colorMatrix, weight);
    if (a.forwardMatrix && b.forwardMatrix) {
        result.forwardMatrix = blend(*a.forwardMatrix, *b.forwardMatrix, weight);
    } else {
        result.forwardMatrix = a.forwardMatrix ? a.forwardMatrix : b.forwardMatrix;
    }
    return result;
}

std::optional<Chromaticity> neutralChromaticity(const BlendedCalibration& calibration,
                                                const Vector3& neutral) {
    const auto cameraToXyz = inverse(calibration.cameraCalibration * calibration.colorMatrix);
    if (!cameraToXyz) {
        return std::nullopt;
    }
    const Vector3 xyz = *cameraToXyz * neutral;
    const double sum = xyz[0] + xyz[1] + xyz[2];
    if (!(sum > 0.0) || !(xyz[0] > 0.0) || !(xyz[1] > 0.0)) {
        return std::nullopt;
    }
    return Chromaticity{xyz[0] / sum, xyz[1] / sum};
}

// The scene's white point. It depends on the blended color matrix, and the blend on the white point's
// temperature, so it is found by iterating.
std::optional<Chromaticity> sceneWhite(const SensorProfile& profile, const Vector3& neutral) {
    constexpr int kMaxPasses = 30;
    constexpr double kConverged = 1e-7;
    Chromaticity white = kD50;
    for (int pass = 0; pass < kMaxPasses; ++pass) {
        auto next = neutralChromaticity(blendAt(profile, correlatedColorTemperature(white)), neutral);
        if (!next) {
            return std::nullopt;
        }
        if (std::abs(next->x - white.x) + std::abs(next->y - white.y) < kConverged) {
            return next;
        }
        if (pass + 1 == kMaxPasses) { // two values taking turns: settle in the middle
            next = Chromaticity{(next->x + white.x) / 2.0, (next->y + white.y) / 2.0};
        }
        white = *next;
    }
    return white;
}

Matrix3 adaptWhite(const Vector3& fromXyz, const Vector3& toXyz) {
    const Vector3 from = kBradford * fromXyz;
    const Vector3 to = kBradford * toXyz;
    return *inverse(kBradford) * Matrix3::diagonal({to[0] / from[0], to[1] / from[1], to[2] / from[2]}) *
           kBradford;
}

// Linear BT.709 from XYZ, from the standard's primaries, with D65 white mapped to exactly (1, 1, 1).
Matrix3 xyzToBt709() {
    const Vector3 red = toXyz({0.640, 0.330});
    const Vector3 green = toXyz({0.300, 0.600});
    const Vector3 blue = toXyz({0.150, 0.060});
    const Matrix3 primaries{
        {{{red[0], green[0], blue[0]}, {red[1], green[1], blue[1]}, {red[2], green[2], blue[2]}}}};
    const Vector3 amounts = *inverse(primaries) * toXyz(kD65);
    return *inverse(primaries * Matrix3::diagonal(amounts));
}

// Scales each row so that camera (1, 1, 1) maps to exactly D50, as the DNG model requires.
Matrix3 normalizeForwardMatrix(const Matrix3& forward) {
    const Vector3 sums = forward * Vector3{1.0, 1.0, 1.0};
    const Vector3 white = toXyz(kD50);
    return Matrix3::diagonal({white[0] / sums[0], white[1] / sums[1], white[2] / sums[2]}) * forward;
}

// Camera RGB (before white balance) to XYZ adapted to D65, by the forward matrix.
std::optional<Matrix3> throughForwardMatrix(const BlendedCalibration& calibration, const Vector3& neutral) {
    const auto toReference = inverse(calibration.cameraCalibration);
    if (!toReference) {
        return std::nullopt;
    }
    const Vector3 reference = *toReference * neutral;
    const Matrix3 balance = Matrix3::diagonal({1.0 / reference[0], 1.0 / reference[1], 1.0 / reference[2]});
    return adaptWhite(toXyz(kD50), toXyz(kD65)) * normalizeForwardMatrix(*calibration.forwardMatrix) *
           balance * *toReference;
}

// The same by the color matrix, for profiles without forward matrices.
std::optional<Matrix3> throughColorMatrix(const BlendedCalibration& calibration, const Vector3& neutral) {
    const auto cameraToXyz = inverse(calibration.cameraCalibration * calibration.colorMatrix);
    if (!cameraToXyz) {
        return std::nullopt;
    }
    const double whiteY = (*cameraToXyz * neutral)[1];
    const Matrix3 normalized = (1.0 / whiteY) * *cameraToXyz;
    return adaptWhite(normalized * neutral, toXyz(kD65)) * normalized;
}

bool keepsNeutral(const Matrix3& transform, double expected) {
    constexpr double kTolerance = 1e-6;
    const Vector3 white = transform * Vector3{1.0, 1.0, 1.0};
    return std::ranges::all_of(
        white, [expected](double channel) { return std::abs(channel - expected) <= kTolerance * expected; });
}

} // namespace

Result<CameraNeutral> normalizeNeutral(const CameraNeutral& neutral) {
    for (const double value : {neutral.red, neutral.greenEvenRow, neutral.greenOddRow, neutral.blue}) {
        if (!std::isfinite(value) || value <= 0.0) {
            return fail(ErrorCode::InvalidInput, "The white balance is missing or damaged");
        }
    }
    const double green = std::sqrt(neutral.greenEvenRow * neutral.greenOddRow);
    return CameraNeutral{neutral.red / green, neutral.greenEvenRow / green, neutral.greenOddRow / green,
                         neutral.blue / green};
}

Result<Matrix3> cameraToBt709(const SensorProfile& profile, const CameraNeutral& normalizedNeutral,
                              double exposureScale) {
    const Vector3 neutral{normalizedNeutral.red, 1.0, normalizedNeutral.blue};
    const auto white = sceneWhite(profile, neutral);
    if (!white) {
        return fail(ErrorCode::InvalidInput, "The color matrices don't fit the white balance");
    }
    const BlendedCalibration calibration = blendAt(profile, correlatedColorTemperature(*white));
    const auto cameraToXyz = calibration.forwardMatrix ? throughForwardMatrix(calibration, neutral)
                                                       : throughColorMatrix(calibration, neutral);
    if (!cameraToXyz) {
        return fail(ErrorCode::InvalidInput, "The color matrices can't be inverted");
    }
    // The mosaic is already white-balanced, so the balance is undone before the camera transform.
    const Matrix3 transform = exposureScale * (xyzToBt709() * *cameraToXyz * Matrix3::diagonal(neutral));
    if (!keepsNeutral(transform, exposureScale)) {
        return fail(ErrorCode::InvalidInput, "The color matrices would tint neutral colors");
    }
    return transform;
}

} // namespace tenbitrec::engine
