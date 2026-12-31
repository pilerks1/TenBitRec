#pragma once

#include <filesystem>
#include <memory>

#include "core/contract/develop_request.h"
#include "core/engine.h"
#include "core/error.h"
#include "dng_photo.h"

namespace tenbitrec::engine::desktop {

// The engine with this PC's settings: its cache folder, and GPU captures when run from RenderDoc.
Result<std::unique_ptr<Engine>> createDesktopEngine();

// Develops a photo and saves it as a PNG, stored in the given RAW format first. A file already there is kept,
// so the result is the path written. Blocks until the file is saved.
Result<std::filesystem::path> processPhoto(Engine& engine, DngPhoto photo, const DevelopRequest& request,
                                           RawPacking packing, const std::filesystem::path& wantedPng);

} // namespace tenbitrec::engine::desktop
