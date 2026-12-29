#include "dng_reader.h"

#include <libraw/libraw.h>

#include <algorithm>
#include <array>
#include <cstring>
#include <fstream>
#include <memory>
#include <span>
#include <string>
#include <utility>
#include <vector>

#include "dng_metadata.h"
#include "dng_opcodes.h"

namespace tenbitrec::engine::desktop {
namespace {

// LibRaw keeps some tags as the DNG states them only in its protected list of image directories.
class DngFile : public LibRaw {
public:
    // The directory of the RAW image. Null only for damaged files.
    const tiff_ifd_t* rawDirectory() const {
        const auto* found = std::ranges::find_if(tiff_ifd, [this](const tiff_ifd_t& directory) {
            return directory.offset == libraw_internal_data.unpacker_data.data_offset;
        });
        return found == std::end(tiff_ifd) ? nullptr : found;
    }
};

ActiveArea readActiveArea(const tiff_ifd_t& directory, const libraw_image_sizes_t& sizes) {
    if (directory.t_vwidth <= 0 || directory.t_vheight <= 0) {
        return {.width = sizes.width, .height = sizes.height}; // no ActiveArea tag: the whole image
    }
    return {.width = static_cast<std::uint32_t>(directory.t_vwidth),
            .height = static_cast<std::uint32_t>(directory.t_vheight),
            .frameX = static_cast<std::uint32_t>(sizes.left_margin - directory.t_lm),
            .frameY = static_cast<std::uint32_t>(sizes.top_margin - directory.t_tm)};
}

Result<std::vector<char>> readFile(const std::filesystem::path& file) {
    std::ifstream input(file, std::ios::binary | std::ios::ate);
    if (!input) {
        return fail(ErrorCode::InvalidInput, "The file can't be opened");
    }
    std::vector<char> data(static_cast<std::size_t>(input.tellg()));
    input.seekg(0);
    if (!input.read(data.data(), static_cast<std::streamsize>(data.size()))) {
        return fail(ErrorCode::InvalidInput, "The file can't be read");
    }
    return data;
}

Result<void> checkCompression(LibRaw& raw) {
    const auto& data = raw.get_internal_data_pointer()->unpacker_data;
    constexpr unsigned kLosslessJpeg = 7;
    if (data.tiff_compress == kLosslessJpeg && data.tile_width * 2 == raw.imgdata.sizes.raw_width) {
        // LibRaw takes the usual two-component tiles for whole rows here and returns scrambled pixels.
        return fail(ErrorCode::Unsupported, "Lossless DNGs stored as two columns of tiles aren't supported");
    }
    switch (data.tiff_compress) {
    case 0: // not stated
    case 1: // uncompressed
    case kLosslessJpeg:
        return {};
    case 8:
        return fail(ErrorCode::Unsupported, "Deflate-compressed DNGs aren't supported");
    case 34892:
        return fail(ErrorCode::Unsupported, "Lossy-compressed DNGs aren't supported");
    case 52546:
        return fail(ErrorCode::Unsupported, "JPEG XL-compressed DNGs aren't supported");
    default:
        return fail(ErrorCode::Unsupported,
                    "This DNG compression isn't supported (" + std::to_string(data.tiff_compress) + ")");
    }
}

Result<void> checkSensorType(LibRaw& raw) {
    constexpr unsigned kXTransFilters = 9;
    const libraw_iparams_t& image = raw.imgdata.idata;
    if (image.filters == kXTransFilters) {
        return fail(ErrorCode::Unsupported, "X-Trans sensors aren't supported");
    }
    if (image.filters == 0) {
        return fail(ErrorCode::Unsupported, image.colors == 1 ? "Monochrome DNGs aren't supported"
                                                              : "This DNG is already demosaiced (linear)");
    }
    if (image.colors != 3 || raw.is_fuji_rotated() != 0) {
        return fail(ErrorCode::Unsupported, "The sensor's color filter pattern isn't Bayer");
    }
    if (raw.is_floating_point() != 0) {
        return fail(ErrorCode::Unsupported, "Floating-point DNGs aren't supported");
    }
    return {};
}

Result<void> openAndUnpack(LibRaw& raw, std::span<const char> data) {
    const int opened = raw.open_buffer(data.data(), data.size());
    // Compressions this LibRaw has no decoder for already fail to open, so look at them first.
    if (raw.imgdata.idata.dng_version != 0) {
        if (const auto supported = checkCompression(raw); !supported) {
            return supported;
        }
    }
    if (opened != LIBRAW_SUCCESS) {
        return fail(ErrorCode::InvalidInput,
                    std::string("The file can't be read: ") + LibRaw::strerror(opened));
    }
    if (raw.imgdata.idata.dng_version == 0) {
        return fail(ErrorCode::Unsupported, "This isn't a DNG. Convert it with Adobe DNG Converter first");
    }
    if (const auto supported = checkSensorType(raw); !supported) {
        return supported;
    }
    if (const int unpacked = raw.unpack(); unpacked != LIBRAW_SUCCESS) {
        return fail(ErrorCode::InvalidInput,
                    std::string("The image can't be read: ") + LibRaw::strerror(unpacked));
    }
    if (raw.imgdata.rawdata.raw_image == nullptr) {
        return fail(ErrorCode::Unsupported, "The DNG holds no sensor data");
    }
    if (raw.error_count() != 0) {
        return fail(ErrorCode::InvalidInput, "The image data is damaged");
    }
    return {};
}

std::vector<std::uint16_t> copyActiveArea(const LibRaw& raw, const FrameDescriptor& frame) {
    const libraw_image_sizes_t& sizes = raw.imgdata.sizes;
    const std::size_t stride = sizes.raw_pitch / sizeof(std::uint16_t);
    std::vector<std::uint16_t> pixels(std::size_t{frame.width} * frame.height);
    for (std::size_t row = 0; row < frame.height; ++row) {
        const std::uint16_t* source =
            raw.imgdata.rawdata.raw_image + (sizes.top_margin + row) * stride + sizes.left_margin;
        std::copy_n(source, frame.width, pixels.begin() + static_cast<std::ptrdiff_t>(row * frame.width));
    }
    return pixels;
}

Result<std::optional<LensShadingMap>> readCorrections(const LibRaw& raw, const tiff_ifd_t& directory,
                                                      const ActiveArea& area, const FrameDescriptor& frame) {
    constexpr std::array<unsigned, 3> kPresent{LIBRAW_DNGFM_OPCODE1, LIBRAW_DNGFM_OPCODE2,
                                               LIBRAW_DNGFM_OPCODE3};
    for (std::size_t i = 0; i < kPresent.size(); ++i) {
        const bool present = (directory.dng_levels.parsedfields & kPresent[i]) != 0;
        if (present && raw.imgdata.color.dng_levels.rawopcodes[i].data == nullptr) { // over 4 MB
            return fail(ErrorCode::Unsupported, "The DNG's list of corrections is too large");
        }
    }
    const auto list = [&raw](std::size_t index) {
        const libraw_dng_rawopcode_t& tag = raw.imgdata.color.dng_levels.rawopcodes[index];
        return std::span(static_cast<const std::byte*>(tag.data), tag.data == nullptr ? 0 : tag.len);
    };
    for (const std::size_t skipped : {std::size_t{0}, std::size_t{2}}) {
        if (const auto checked = checkSkippedOpcodes(list(skipped)); !checked) {
            return std::unexpected(checked.error());
        }
    }
    return readShadingMap(list(1), area, frame);
}

} // namespace

Result<DngPhoto> readDng(const std::filesystem::path& file) {
    const auto data = readFile(file);
    if (!data) {
        return std::unexpected(data.error());
    }
    const auto raw = std::make_unique<DngFile>(); // too large for the stack
    raw->set_dataerror_handler(nullptr, nullptr); // damage is reported below, not printed
    if (const auto opened = openAndUnpack(*raw, *data); !opened) {
        return std::unexpected(opened.error());
    }
    const tiff_ifd_t* directory = raw->rawDirectory();
    if (directory == nullptr) {
        return fail(ErrorCode::InvalidInput, "The DNG's image directory can't be found");
    }
    const ActiveArea area = readActiveArea(*directory, raw->imgdata.sizes);
    auto profile = readSensorProfile(*raw);
    if (!profile) {
        return std::unexpected(profile.error());
    }
    auto frame = readFrameDescriptor(*raw, area);
    if (!frame) {
        return std::unexpected(frame.error());
    }
    auto shading = readCorrections(*raw, *directory, area, *frame);
    if (!shading) {
        return std::unexpected(shading.error());
    }
    frame->shadingMap = std::move(*shading);

    DngPhoto photo{.crop = readDefaultCrop(directory->dng_levels, area, *frame),
                   .orientation = readOrientation(*raw),
                   .camera = std::string(static_cast<const char*>(raw->imgdata.idata.make)) + " " +
                             static_cast<const char*>(raw->imgdata.idata.model)};
    photo.capture.profile = *profile;
    auto pixels = copyActiveArea(*raw, *frame);
    photo.capture.frames.push_back({.descriptor = std::move(*frame), .pixels = std::move(pixels)});
    return photo;
}

bool hasDngName(const std::filesystem::path& file) {
    std::string extension = file.extension().string();
    std::ranges::transform(extension, extension.begin(),
                           [](char c) { return c >= 'A' && c <= 'Z' ? static_cast<char>(c + 32) : c; });
    return extension == ".dng";
}

} // namespace tenbitrec::engine::desktop
