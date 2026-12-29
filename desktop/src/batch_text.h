#pragma once

#include <cstddef>
#include <optional>
#include <string>

#include "photo_batch.h"

namespace tenbitrec::engine::desktop {

// What the window says about the photos chosen and about how developing them went.
std::string describe(const std::optional<PhotoSource>& source);
std::string describe(const BatchReport& report, std::size_t photos);

// Whether the photos chosen are on a phone. The file dialog lets the user choose from one folder at a time.
bool isOnPhone(const PhotoSource& source);

} // namespace tenbitrec::engine::desktop
