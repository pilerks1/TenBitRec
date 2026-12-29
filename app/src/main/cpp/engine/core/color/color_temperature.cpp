#include "core/color/color_temperature.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>

namespace tenbitrec::engine {
namespace {

// Lines of constant temperature in CIE 1960 uv (Wyszecki and Stiles, Color Science, table 1(3.11)).
struct Isotherm {
    double mired;
    double u;
    double v;
    double slope;
};

constexpr std::array<Isotherm, 31> kIsotherms{{
    {0, 0.18006, 0.26352, -0.24341},   {10, 0.18066, 0.26589, -0.25479},  {20, 0.18133, 0.26846, -0.26876},
    {30, 0.18208, 0.27119, -0.28539},  {40, 0.18293, 0.27407, -0.30470},  {50, 0.18388, 0.27709, -0.32675},
    {60, 0.18494, 0.28021, -0.35156},  {70, 0.18611, 0.28342, -0.37915},  {80, 0.18740, 0.28668, -0.40955},
    {90, 0.18880, 0.28997, -0.44278},  {100, 0.19032, 0.29326, -0.47888}, {125, 0.19462, 0.30141, -0.58204},
    {150, 0.19962, 0.30921, -0.70471}, {175, 0.20525, 0.31647, -0.84901}, {200, 0.21142, 0.32312, -1.0182},
    {225, 0.21807, 0.32909, -1.2168},  {250, 0.22511, 0.33439, -1.4512},  {275, 0.23247, 0.33904, -1.7298},
    {300, 0.24010, 0.34308, -2.0637},  {325, 0.24792, 0.34655, -2.4681},  {350, 0.25591, 0.34951, -2.9641},
    {375, 0.26400, 0.35200, -3.5814},  {400, 0.27218, 0.35407, -4.3633},  {425, 0.28039, 0.35577, -5.3762},
    {450, 0.28863, 0.35714, -6.7262},  {475, 0.29685, 0.35823, -8.5955},  {500, 0.30505, 0.35907, -11.324},
    {525, 0.31320, 0.35968, -15.628},  {550, 0.32129, 0.36011, -23.325},  {575, 0.32931, 0.36038, -40.770},
    {600, 0.33724, 0.36051, -116.45},
}};

// Signed distance of (u, v) from the isotherm. Positive on the hotter side.
double distanceFrom(const Isotherm& line, double u, double v) {
    return ((v - line.v) - line.slope * (u - line.u)) / std::hypot(1.0, line.slope);
}

} // namespace

double correlatedColorTemperature(Chromaticity c) {
    const double denominator = -2.0 * c.x + 12.0 * c.y + 3.0;
    const double u = 4.0 * c.x / denominator;
    const double v = 6.0 * c.y / denominator;

    double previous = distanceFrom(kIsotherms.front(), u, v);
    for (std::size_t i = 1; i < kIsotherms.size(); ++i) {
        const double current = distanceFrom(kIsotherms[i], u, v);
        if (current <= 0.0 || i + 1 == kIsotherms.size()) {
            const double span = previous - current;
            const double fraction = span > 0.0 ? std::clamp(previous / span, 0.0, 1.0) : 0.0;
            const double mired = std::lerp(kIsotherms[i - 1].mired, kIsotherms[i].mired, fraction);
            return 1.0e6 / std::max(mired, 1.0);
        }
        previous = current;
    }
    return 1.0e6 / kIsotherms.back().mired;
}

std::optional<double> lightSourceTemperature(std::uint16_t lightSource) {
    switch (lightSource) {
    case 3:  // tungsten
    case 17: // standard light A
        return 2850.0;
    case 24: // ISO studio tungsten
        return 3200.0;
    case 16: // warm white fluorescent
        return 2925.0;
    case 15: // white fluorescent
        return 3525.0;
    case 2:  // fluorescent
    case 14: // cool white fluorescent
        return 4150.0;
    case 18: // standard light B
        return 4874.0;
    case 23: // D50
        return 5000.0;
    case 13: // day white fluorescent
        return 5050.0;
    case 1:  // daylight
    case 4:  // flash
    case 9:  // fine weather
    case 20: // D55
        return 5500.0;
    case 12: // daylight fluorescent
        return 6400.0;
    case 10: // cloudy
    case 19: // standard light C
    case 21: // D65
        return 6500.0;
    case 11: // shade
    case 22: // D75
        return 7500.0;
    default:
        return std::nullopt;
    }
}

} // namespace tenbitrec::engine
