#include "png_writer.h"

#include <lodepng.h>

#include <fstream>
#include <string>
#include <utility>
#include <vector>

namespace tenbitrec::engine::desktop {
namespace {

// PNG stores 16-bit values high byte first.
std::vector<unsigned char> uprightPixels(const DevelopedImage& image, const CropRect& crop,
                                         Orientation orientation) {
    const std::uint32_t outputWidth = orientation.transposed ? crop.height : crop.width;
    const std::uint32_t outputHeight = orientation.transposed ? crop.width : crop.height;
    std::vector<unsigned char> bytes;
    bytes.reserve(std::size_t{outputWidth} * outputHeight * 6);
    for (std::uint32_t row = 0; row < outputHeight; ++row) {
        for (std::uint32_t column = 0; column < outputWidth; ++column) {
            std::uint32_t x = orientation.transposed ? row : column;
            std::uint32_t y = orientation.transposed ? column : row;
            x = orientation.mirroredX ? crop.width - 1 - x : x;
            y = orientation.mirroredY ? crop.height - 1 - y : y;
            const std::size_t pixel = (std::size_t{crop.y + y} * image.width + crop.x + x) * 3;
            for (std::size_t channel = 0; channel < 3; ++channel) {
                const unsigned value = image.rgb[pixel + channel];
                bytes.push_back(static_cast<unsigned char>(value >> 8U));
                bytes.push_back(static_cast<unsigned char>(value & 0xFFU));
            }
        }
    }
    return bytes;
}

} // namespace

std::filesystem::path unusedPath(const std::filesystem::path& wanted) {
    std::filesystem::path candidate = wanted;
    for (int number = 2; std::filesystem::exists(candidate); ++number) {
        candidate = wanted;
        candidate.replace_filename(wanted.stem());
        candidate += " (" + std::to_string(number) + ")";
        candidate += wanted.extension();
    }
    return candidate;
}

Result<std::filesystem::path> writePng(const DevelopedImage& image, const CropRect& crop,
                                       Orientation orientation, const std::filesystem::path& wanted) {
    const auto pixels = uprightPixels(image, crop, orientation);
    lodepng::State state;
    state.info_raw = lodepng_color_mode_make(LCT_RGB, 16);
    state.info_png.color = lodepng_color_mode_make(LCT_RGB, 16);
    state.encoder.auto_convert = 0;
    // Sensor noise barely compresses, so the faster settings cost little size.
    state.encoder.filter_strategy = LFS_FOUR;
    state.encoder.filter_palette_zero = 0;
    state.encoder.zlibsettings.windowsize = 256;
    state.encoder.zlibsettings.lazymatching = 0;
    std::vector<unsigned char> png;
    const unsigned width = orientation.transposed ? crop.height : crop.width;
    const unsigned height = orientation.transposed ? crop.width : crop.height;
    if (const unsigned error = lodepng::encode(png, pixels, width, height, state); error != 0) {
        return fail(ErrorCode::Internal,
                    std::string("The PNG can't be encoded: ") + lodepng_error_text(error));
    }

    std::filesystem::path path;
    std::ofstream output;
    do { // again only if another program just took the name
        path = unusedPath(wanted);
        output.open(path, std::ios::binary | std::ios::noreplace);
    } while (!output && std::filesystem::exists(path));
    if (!output) {
        return fail(ErrorCode::Internal, path.string() + " can't be created");
    }
    output.write(reinterpret_cast<const char*>(png.data()), static_cast<std::streamsize>(png.size()));
    output.close();
    if (!output) {
        std::error_code ignored;
        std::filesystem::remove(path, ignored);
        return fail(ErrorCode::Internal, path.string() + " can't be saved. The disk may be full");
    }
    return path;
}

} // namespace tenbitrec::engine::desktop
