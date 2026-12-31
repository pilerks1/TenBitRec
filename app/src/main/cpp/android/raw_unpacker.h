#pragma once

#include <cstddef>
#include <cstdint>
#include <span>

namespace tenbitrec::engine {

// How the camera stores one photosite. The value is its bits. Kotlin's RawFormat has the same values.
enum class RawPacking : std::int32_t { Raw10 = 10, Raw12 = 12, Raw14 = 14, Unpacked = 16 };

constexpr std::size_t packedRowBytes(RawPacking packing, std::size_t width) {
    return width * static_cast<std::size_t>(packing) / 8;
}

// Writes one row as 16-bit values. The width is a multiple of 4, and the values keep the format's own scale.
void unpackRow(RawPacking packing, std::span<const std::uint8_t> row, std::span<std::uint16_t> output);

} // namespace tenbitrec::engine
