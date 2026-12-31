#pragma once

#include <array>

#include "core/graph/pass.h"

namespace tenbitrec::engine {

// The photo graph: the passes each kernel runs, in order. A new pass is added here and called in the
// kernel's .slang file.
inline constexpr std::array kMosaicKernelPasses{
    Pass{.stage = "1.1", .shader = "unpack_normalize", .input = ImageType::Raw, .output = ImageType::Mosaic},
    Pass{.stage = "1.5-1.6",
         .shader = "lens_shading",
         .input = ImageType::Mosaic,
         .output = ImageType::Mosaic},
    Pass{.stage = "1.8", .shader = "neutral_clamp", .input = ImageType::Mosaic, .output = ImageType::Mosaic},
};

inline constexpr std::array kDevelopKernelPasses{
    Pass{.stage = "2.1",
         .shader = "demosaic_mhc",
         .input = ImageType::Mosaic,
         .output = ImageType::CameraLinear,
         .halo = 2},
    Pass{.stage = "3.1",
         .shader = "color_matrix",
         .input = ImageType::CameraLinear,
         .output = ImageType::WorkingLinear},
    Pass{.stage = "4.1",
         .shader = "gamut_pull_in",
         .input = ImageType::WorkingLinear,
         .output = ImageType::DisplayLinear},
    Pass{.stage = "5.1",
         .shader = "bt709_curve",
         .input = ImageType::DisplayLinear,
         .output = ImageType::Display},
};

inline constexpr std::array kDevelopYcbcrKernelPasses{
    Pass{.stage = "2.1",
         .shader = "demosaic_mhc",
         .input = ImageType::Mosaic,
         .output = ImageType::CameraLinear,
         .halo = 2},
    Pass{.stage = "3.1",
         .shader = "color_matrix",
         .input = ImageType::CameraLinear,
         .output = ImageType::WorkingLinear},
    Pass{.stage = "4.1",
         .shader = "gamut_pull_in",
         .input = ImageType::WorkingLinear,
         .output = ImageType::DisplayLinear},
    Pass{.stage = "5.1",
         .shader = "bt709_curve",
         .input = ImageType::DisplayLinear,
         .output = ImageType::Display},
    Pass{.stage = "6.1",
         .shader = "ycbcr_420",
         .input = ImageType::Display,
         .output = ImageType::Ycbcr,
         .halo = 1},
};

static_assert(passesConnect(kMosaicKernelPasses, ImageType::Raw, ImageType::Mosaic));
static_assert(passesConnect(kDevelopKernelPasses, ImageType::Mosaic, ImageType::Display));
static_assert(passesConnect(kDevelopYcbcrKernelPasses, ImageType::Mosaic, ImageType::Ycbcr));

} // namespace tenbitrec::engine
