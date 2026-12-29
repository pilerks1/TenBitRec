#pragma once

#include <filesystem>

#include "core/contract/developed_image.h"
#include "core/error.h"
#include "dng_photo.h"

namespace tenbitrec::engine::desktop {

// The path itself if nothing exists there, else the first free "name (2).ext", "name (3).ext" and so on.
std::filesystem::path unusedPath(const std::filesystem::path& wanted);

// Writes the crop as an upright 16-bit RGB PNG without a color tag. Never replaces a file; the result is
// the path written.
Result<std::filesystem::path> writePng(const DevelopedImage& image, const CropRect& crop,
                                       Orientation orientation, const std::filesystem::path& wanted);

} // namespace tenbitrec::engine::desktop
