#include "raw_packer.h"

#include <algorithm>
#include <bit>
#include <cstdint>
#include <cstring>

namespace tenbitrec::engine::desktop {
namespace {

// Android's layout: the high 8 bits of each pixel of a group, then their low bits, first pixel lowest.
void packGroup(std::span<const std::uint16_t> pixels, unsigned bits, std::span<std::byte> output) {
    const unsigned lowBits = bits - 8;
    const std::uint32_t lowMask = (1U << lowBits) - 1U;
    std::uint32_t low = 0;
    for (std::size_t i = 0; i < pixels.size(); ++i) {
        const std::uint32_t pixel = std::min<std::uint32_t>(pixels[i], (1U << bits) - 1U);
        output[i] = static_cast<std::byte>(pixel >> lowBits);
        low |= (pixel & lowMask) << (static_cast<unsigned>(i) * lowBits);
    }
    for (std::size_t i = pixels.size(); i < output.size(); ++i) {
        output[i] = static_cast<std::byte>(low);
        low >>= 8U;
    }
}

// Drops the bits that don't fit.
void reduceDepth(DngPhoto& photo, unsigned bits) {
    const auto depth = static_cast<unsigned>(std::bit_width(static_cast<unsigned>(photo.frame.whiteLevel)));
    if (depth <= bits) {
        return;
    }
    const unsigned lost = depth - bits;
    for (std::uint16_t& pixel : photo.pixels) {
        pixel = static_cast<std::uint16_t>(pixel >> lost);
    }
    const auto scale = static_cast<float>(1U << lost);
    photo.frame.whiteLevel /= scale;
    for (float& black : photo.frame.blackLevel) {
        black /= scale;
    }
}

} // namespace

void packPixels(DngPhoto& photo, RawPacking packing, std::span<std::byte> output) {
    const auto bits = static_cast<unsigned>(packing);
    reduceDepth(photo, bits);
    const std::span<const std::uint16_t> pixels(photo.pixels);
    if (packing == RawPacking::Unpacked) {
        std::memcpy(output.data(), pixels.data(), pixels.size_bytes());
        return;
    }
    const std::size_t group = packing == RawPacking::Raw12 ? 2 : 4;
    const std::size_t groupBytes = packedRowBytes(packing, group);
    for (std::size_t i = 0; i < pixels.size() / group; ++i) {
        packGroup(pixels.subspan(i * group, group), bits, output.subspan(i * groupBytes, groupBytes));
    }
}

} // namespace tenbitrec::engine::desktop
