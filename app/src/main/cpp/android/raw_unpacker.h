#pragma once

#include <cstdint>
#include <span>

#include "core/contract/raw_packing.h"

namespace tenbitrec::engine {

// Writes one row as 16-bit values. The width is a multiple of 4, and the values keep the format's own scale.
void unpackRow(RawPacking packing, std::span<const std::uint8_t> row, std::span<std::uint16_t> output);

} // namespace tenbitrec::engine
