#include "raw_unpacker.h"

#include <cstring>

namespace tenbitrec::engine {
namespace {

// Android packs each group as the high 8 bits of every pixel, then their low bits one after the other,
// first pixel lowest.
template <std::size_t Bits, std::size_t Group>
void unpackGroups(std::span<const std::uint8_t> row, std::span<std::uint16_t> output) {
    constexpr std::size_t kLowBits = Bits - 8;
    constexpr std::size_t kLowBytes = Group * kLowBits / 8;
    constexpr std::uint32_t kLowMask = (1U << kLowBits) - 1;
    const std::uint8_t* in = row.data();
    for (std::size_t x = 0; x + Group <= output.size(); x += Group) {
        std::uint32_t low = 0;
        for (std::size_t i = 0; i < kLowBytes; ++i) {
            low |= static_cast<std::uint32_t>(in[Group + i]) << (8 * i);
        }
        for (std::size_t i = 0; i < Group; ++i) {
            const std::uint32_t high = static_cast<std::uint32_t>(in[i]) << kLowBits;
            output[x + i] = static_cast<std::uint16_t>(high | ((low >> (i * kLowBits)) & kLowMask));
        }
        in += Group + kLowBytes;
    }
}

} // namespace

void unpackRow(RawPacking packing, std::span<const std::uint8_t> row, std::span<std::uint16_t> output) {
    switch (packing) {
    case RawPacking::Raw10:
        unpackGroups<10, 4>(row, output);
        break;
    case RawPacking::Raw12:
        unpackGroups<12, 2>(row, output);
        break;
    case RawPacking::Raw14:
        unpackGroups<14, 4>(row, output);
        break;
    case RawPacking::Unpacked:
        std::memcpy(output.data(), row.data(), output.size_bytes());
        break;
    }
}

} // namespace tenbitrec::engine
