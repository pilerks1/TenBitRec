#pragma once

#include <array>
#include <cstdint>
#include <optional>
#include <vector>

#include "core/color/matrix3.h"
#include "core/contract/image_rect.h"

namespace tenbitrec::engine {

// Bit 0 is red's column in the 2x2 quad, bit 1 its row. The shaders rely on these values.
enum class CfaPattern : std::uint32_t { Rggb = 0, Grbg = 1, Gbrg = 2, Bggr = 3 };

enum class CfaColor : std::uint8_t { Red, Green, Blue };

// The colors of a quad's photosites in quad order: [p00, p10, p01, p11], x first.
constexpr std::array<CfaColor, 4> quadColors(CfaPattern pattern) {
    std::array<CfaColor, 4> colors{CfaColor::Green, CfaColor::Green, CfaColor::Green, CfaColor::Green};
    const auto red = static_cast<std::uint32_t>(pattern);
    colors[red] = CfaColor::Red;
    colors[3 - red] = CfaColor::Blue;
    return colors;
}

// The camera's color calibration under one reference illuminant, as the DNG tags define it.
struct IlluminantCalibration {
    std::uint16_t lightSource = 0; // EXIF LightSource code
    Matrix3 colorMatrix;           // XYZ to reference camera
    std::optional<Matrix3> forwardMatrix;
    Matrix3 cameraCalibration = Matrix3::identity();
};

// The levels the sensor is specified with. A frame's own can differ, because black drifts with heat and gain.
struct SensorLevels {
    std::array<float, 4> black{}; // quad order
    float white = 0.0F;
};

// What stays the same for every frame of one camera and sensor mode.
struct SensorProfile {
    CfaPattern cfaPattern = CfaPattern::Rggb;
    IlluminantCalibration calibration1;
    std::optional<IlluminantCalibration> calibration2;
    Vector3 analogBalance{1.0, 1.0, 1.0};
    std::optional<SensorLevels> staticLevels;
    std::vector<ImageRect> opticalBlack; // photosites that see no light. For passes that don't exist yet
};

} // namespace tenbitrec::engine
