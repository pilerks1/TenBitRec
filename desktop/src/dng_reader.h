#pragma once

#include <filesystem>

#include "core/error.h"
#include "dng_photo.h"

namespace tenbitrec::engine::desktop {

// Reads a Bayer DNG, uncompressed or lossless. Anything the engine would develop wrongly is refused
// with the reason.
Result<DngPhoto> readDng(const std::filesystem::path& file);

// Whether a file is a DNG by its extension.
bool hasDngName(const std::filesystem::path& file);

} // namespace tenbitrec::engine::desktop
