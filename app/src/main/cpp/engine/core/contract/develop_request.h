#pragma once

#include <cstdint>

namespace tenbitrec::engine {

enum class OutputFormat : std::uint8_t {
    Rgb16, // 16-bit R'G'B', for the desktop app's PNG
    Nv12,  // 8-bit full-range BT.709 Y'CbCr 4:2:0, for encoders
};

// Where a 4:2:0 color sample lies among its four pixels. The values are HEVC's chroma_sample_loc_type.
enum class ChromaLocation : std::uint32_t { Left = 0, Center = 1, TopLeft = 2 };

struct OutputDescription {
    OutputFormat format = OutputFormat::Rgb16;
    ChromaLocation chromaLocation = ChromaLocation::Left; // Nv12 only
};

// The user's settings for one photo. The output is BT.709 SDR.
struct DevelopRequest {
    // Same meaning and range as GammaSettings.aeGreyPoint in the app: where 18% grey sits on the
    // sensor, as a fraction of clipping. Lower values give a brighter image.
    static constexpr double kMinGreyPoint = 0.00553;
    static constexpr double kMaxGreyPoint = 0.36;
    static constexpr double kDefaultGreyPoint = 0.18;

    double greyPoint = kDefaultGreyPoint;
    bool useStaticLevels = false; // the sensor profile's levels instead of the frame's
    bool correctLensShading = true;
    bool clampHighlights = true; // off: highlights where only some channels clipped may turn magenta
    OutputDescription output;
};

} // namespace tenbitrec::engine
