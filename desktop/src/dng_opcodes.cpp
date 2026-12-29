#include "dng_opcodes.h"

#include <array>
#include <bit>
#include <concepts>
#include <cstring>
#include <string>
#include <vector>

namespace tenbitrec::engine::desktop {
namespace {

constexpr std::uint32_t kGainMap = 9;
constexpr std::uint32_t kOptionalFlag = 1;

// Opcode lists are big-endian whatever the file's byte order. Reading past the end sets failed().
class BigEndianReader {
public:
    explicit BigEndianReader(std::span<const std::byte> data) : data_(data) {}

    std::uint32_t u32() { return read<std::uint32_t>(); }
    double f64() { return std::bit_cast<double>(read<std::uint64_t>()); }
    float f32() { return std::bit_cast<float>(read<std::uint32_t>()); }

    std::span<const std::byte> bytes(std::size_t count) {
        if (count > data_.size()) {
            failed_ = true;
            data_ = {};
            return {};
        }
        const auto taken = data_.first(count);
        data_ = data_.subspan(count);
        return taken;
    }
    std::size_t remaining() const { return data_.size(); }
    bool failed() const { return failed_; }

private:
    template <std::unsigned_integral T>
    T read() {
        const auto source = bytes(sizeof(T));
        T value = 0;
        for (const std::byte b : source) {
            value = static_cast<T>((value << 8U) | std::to_integer<T>(b));
        }
        return value;
    }

    std::span<const std::byte> data_;
    bool failed_ = false;
};

struct Opcode {
    std::uint32_t id = 0;
    bool optional = false;
    std::span<const std::byte> parameters;
};

Result<std::vector<Opcode>> parseList(std::span<const std::byte> list) {
    std::vector<Opcode> opcodes;
    if (list.empty()) {
        return opcodes;
    }
    BigEndianReader reader(list);
    const std::uint32_t count = reader.u32();
    for (std::uint32_t i = 0; i < count && !reader.failed(); ++i) {
        Opcode opcode{.id = reader.u32()};
        reader.u32(); // DNG version that introduced it
        opcode.optional = (reader.u32() & kOptionalFlag) != 0;
        opcode.parameters = reader.bytes(reader.u32());
        opcodes.push_back(opcode);
    }
    if (reader.failed()) {
        return fail(ErrorCode::InvalidInput, "The DNG's list of corrections is damaged");
    }
    return opcodes;
}

std::string opcodeName(std::uint32_t id) {
    constexpr std::array kNames{"",
                                "WarpRectilinear",
                                "WarpFisheye",
                                "FixVignetteRadial",
                                "FixBadPixelsConstant",
                                "FixBadPixelsList",
                                "TrimBounds",
                                "MapTable",
                                "MapPolynomial",
                                "GainMap",
                                "DeltaPerRow",
                                "DeltaPerColumn",
                                "ScalePerRow",
                                "ScalePerColumn",
                                "WarpRectilinear2"};
    return id > 0 && id < kNames.size() ? kNames[id] : "opcode " + std::to_string(id);
}

std::unexpected<EngineError> failMandatory(std::uint32_t id) {
    return fail(ErrorCode::Unsupported,
                "The DNG requires a correction the engine doesn't have: " + opcodeName(id));
}

struct GainMap {
    std::uint32_t top = 0;
    std::uint32_t left = 0;
    std::uint32_t bottom = 0;
    std::uint32_t right = 0;
    std::uint32_t rowPitch = 0;
    std::uint32_t columnPitch = 0;
    std::uint32_t planes = 0;
    LensShadingMap grid;      // without gains
    std::vector<float> gains; // row by row
};

GainMap parseGainMap(BigEndianReader& reader) {
    GainMap map{.top = reader.u32(), .left = reader.u32(), .bottom = reader.u32(), .right = reader.u32()};
    const std::uint32_t firstPlane = reader.u32();
    const std::uint32_t planeCount = reader.u32();
    map.rowPitch = reader.u32();
    map.columnPitch = reader.u32();
    map.grid.height = reader.u32();
    map.grid.width = reader.u32();
    map.grid.spacingY = reader.f64();
    map.grid.spacingX = reader.f64();
    map.grid.originY = reader.f64();
    map.grid.originX = reader.f64();
    const std::uint32_t mapPlanes = reader.u32();
    map.planes = firstPlane == 0 && planeCount == 1 ? mapPlanes : 0;
    const std::uint64_t points = std::uint64_t{map.grid.width} * map.grid.height;
    if (map.planes == 1 && points <= reader.remaining() / sizeof(float)) {
        map.gains.resize(points);
        for (float& gain : map.gains) {
            gain = reader.f32();
        }
    }
    return map;
}

// The engine takes maps that cover the whole active area, for all photosites or for one of each quad.
bool isUsable(const GainMap& map, const ActiveArea& area) {
    const auto spansAxis = [](std::uint32_t start, std::uint32_t end, std::uint32_t pitch,
                              std::uint32_t size) {
        return pitch >= 1 && pitch <= 2 && start < pitch && end + pitch > size;
    };
    return !map.gains.empty() && spansAxis(map.top, map.bottom, map.rowPitch, area.height) &&
           spansAxis(map.left, map.right, map.columnPitch, area.width);
}

bool sameGrid(const LensShadingMap& a, const LensShadingMap& b) {
    return a.width == b.width && a.height == b.height && a.originX == b.originX && a.originY == b.originY &&
           a.spacingX == b.spacingX && a.spacingY == b.spacingY;
}

void applyGains(LensShadingMap& shading, const GainMap& map, const ActiveArea& area) {
    for (std::size_t site = 0; site < 4; ++site) {
        const std::size_t row = site / 2 + area.frameY;
        const std::size_t column = site % 2 + area.frameX;
        const bool covered = row % map.rowPitch == map.top && column % map.columnPitch == map.left;
        if (!covered) {
            continue;
        }
        for (std::size_t point = 0; point < map.gains.size(); ++point) {
            shading.gains[point][site] *= map.gains[point];
        }
    }
}

// Positions are fractions of the area's size; the frame starts later and can be smaller.
void moveToFrame(LensShadingMap& shading, const ActiveArea& area, const FrameDescriptor& frame) {
    const double width = frame.width;
    const double height = frame.height;
    shading.originX = (shading.originX * area.width - area.frameX) / width;
    shading.originY = (shading.originY * area.height - area.frameY) / height;
    shading.spacingX *= area.width / width;
    shading.spacingY *= area.height / height;
}

} // namespace

Result<void> checkSkippedOpcodes(std::span<const std::byte> list) {
    const auto opcodes = parseList(list);
    if (!opcodes) {
        return std::unexpected(opcodes.error());
    }
    for (const Opcode& opcode : *opcodes) {
        if (!opcode.optional) {
            return failMandatory(opcode.id);
        }
    }
    return {};
}

Result<std::optional<LensShadingMap>> readShadingMap(std::span<const std::byte> list, const ActiveArea& area,
                                                     const FrameDescriptor& frame) {
    const auto opcodes = parseList(list);
    if (!opcodes) {
        return std::unexpected(opcodes.error());
    }
    std::optional<LensShadingMap> shading;
    for (const Opcode& opcode : *opcodes) {
        bool applied = false;
        if (opcode.id == kGainMap) {
            BigEndianReader reader(opcode.parameters);
            const GainMap map = parseGainMap(reader);
            if (!reader.failed() && isUsable(map, area) && (!shading || sameGrid(*shading, map.grid))) {
                if (!shading) {
                    shading = map.grid;
                    shading->gains.assign(map.gains.size(), {1.0F, 1.0F, 1.0F, 1.0F});
                }
                applyGains(*shading, map, area);
                applied = true;
            }
        }
        if (!applied && !opcode.optional) {
            return failMandatory(opcode.id);
        }
    }
    if (shading) {
        moveToFrame(*shading, area, frame);
    }
    return shading;
}

} // namespace tenbitrec::engine::desktop
