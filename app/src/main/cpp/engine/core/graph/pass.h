#pragma once

#include <cstdint>
#include <span>
#include <string_view>

namespace tenbitrec::engine {

// What flows between passes. The linear types are signed and may exceed 1.
enum class ImageType : std::uint8_t {
    Raw,           // sensor codes as delivered
    Mosaic,        // one value per photosite after black and white level
    CameraLinear,  // white-balanced RGB in the sensor's own primaries
    WorkingLinear, // scene-linear RGB, exposure-scaled
    DisplayLinear, // RGB in the output primaries, within range
    Display,       // R'G'B' with the output curve applied
    Ycbcr,         // 4:2:0 Y'CbCr as the encoder takes it
};

enum class PassPrecision : std::uint8_t { Fp32, Fp16 };
enum class PassBackend : std::uint8_t { Vulkan };
enum class PassFrames : std::uint8_t { One, WholeSet, History };

// Everything the graph knows about a pass. The math is a function in the Slang module `shader`.
struct Pass {
    std::string_view stage; // the stage number in docs/plan/raw/color.md
    std::string_view shader;
    ImageType input = ImageType::Raw;
    ImageType output = ImageType::Raw;
    std::uint32_t halo = 0;   // neighboring pixels it reads on each side
    double outputScale = 1.0; // output size relative to the input
    PassFrames frames = PassFrames::One;
    PassPrecision precision = PassPrecision::Fp32;
    PassBackend backend = PassBackend::Vulkan;
    bool runsAtVideoRate = true;
};

// True when the passes lead from `first` to `last` and each takes what the one before it produces.
constexpr bool passesConnect(std::span<const Pass> passes, ImageType first, ImageType last) {
    ImageType current = first;
    for (const Pass& pass : passes) {
        if (pass.input != current) {
            return false;
        }
        current = pass.output;
    }
    return current == last;
}

} // namespace tenbitrec::engine
