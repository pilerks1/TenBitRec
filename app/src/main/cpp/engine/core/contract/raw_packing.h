#pragma once

#include <cstddef>
#include <cstdint>

namespace tenbitrec::engine {

// How a frame stores one photosite, as Android's formats of the same names do. The value is its bits.
// Kotlin's RawFormat has the same values.
enum class RawPacking : std::int32_t { Raw10 = 10, Raw12 = 12, Raw14 = 14, Unpacked = 16 };

constexpr std::size_t packedRowBytes(RawPacking packing, std::size_t width) {
    return width * static_cast<std::size_t>(packing) / 8;
}

// The buffer a frame's rows go into, without padding. The shader loads whole 32-bit words around packed
// pixels, so it needs some bytes past the last one.
constexpr std::size_t rawBufferBytes(RawPacking packing, std::size_t width, std::size_t height) {
    constexpr std::size_t kReadAhead = 12;
    return (packedRowBytes(packing, width) * height + kReadAhead) / 4 * 4;
}

} // namespace tenbitrec::engine
