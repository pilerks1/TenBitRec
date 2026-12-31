#pragma once

#include <cstddef>
#include <span>

#include "core/contract/raw_packing.h"
#include "dng_photo.h"

namespace tenbitrec::engine::desktop {

// Writes a photo's pixels as the phone's camera would store them, to test how the engine reads each packing.
// RAW10 has room for 10 bits only, so a deeper photo loses its lowest ones and its levels follow.
void packPixels(DngPhoto& photo, RawPacking packing, std::span<std::byte> output);

} // namespace tenbitrec::engine::desktop
