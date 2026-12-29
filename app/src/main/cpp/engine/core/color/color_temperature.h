#pragma once

#include <cstdint>
#include <optional>

#include "core/color/matrix3.h"

namespace tenbitrec::engine {

struct Chromaticity {
    double x = 0.0;
    double y = 0.0;
};

constexpr Chromaticity kD50{0.3457, 0.3585};
constexpr Chromaticity kD65{0.3127, 0.3290};

// XYZ with Y = 1.
constexpr Vector3 toXyz(Chromaticity c) {
    return {c.x / c.y, 1.0, (1.0 - c.x - c.y) / c.y};
}

// Correlated color temperature in kelvin, by Robertson's method.
double correlatedColorTemperature(Chromaticity c);

// Nominal temperature of an EXIF LightSource code; empty for unknown and custom sources.
std::optional<double> lightSourceTemperature(std::uint16_t lightSource);

} // namespace tenbitrec::engine
