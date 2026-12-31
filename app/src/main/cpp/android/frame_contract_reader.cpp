#include "frame_contract_reader.h"

#include <array>
#include <cstring>
#include <optional>
#include <type_traits>
#include <utility>
#include <vector>

#ifndef NDEBUG
#include <format>
#include <string>

#include "core/log.h"
#endif

namespace tenbitrec::engine {
namespace {

constexpr std::uint32_t kContractVersion = 1;
constexpr std::uint32_t kMaxShadingSide = 1024;

// Reading past the end gives zeros and makes the whole read fail.
class Reader {
public:
    explicit Reader(std::span<const std::byte> buffer) : left_(buffer) {
        isValid_ = get<std::uint32_t>() == kContractVersion;
    }

    bool isComplete() const { return isValid_ && left_.empty(); }
    void reject() { isValid_ = false; }

    template <typename Value>
        requires std::is_arithmetic_v<Value>
    Value get() {
        Value value{};
        if (left_.size() < sizeof(Value)) {
            left_ = {};
            isValid_ = false;
            return value;
        }
        std::memcpy(&value, left_.data(), sizeof(Value));
        left_ = left_.subspan(sizeof(Value));
        return value;
    }

    template <typename Value, std::size_t Count>
    std::array<Value, Count> getArray() {
        std::array<Value, Count> values{};
        for (Value& value : values) {
            value = get<Value>();
        }
        return values;
    }

    bool getBool() { return get<std::uint8_t>() != 0; }

    Matrix3 getMatrix() {
        Matrix3 matrix;
        for (Vector3& row : matrix.rows) {
            row = getArray<double, 3>();
        }
        return matrix;
    }

private:
    std::span<const std::byte> left_;
    bool isValid_ = true;
};

IlluminantCalibration readCalibration(Reader& reader) {
    IlluminantCalibration calibration;
    calibration.lightSource = reader.get<std::uint16_t>();
    calibration.colorMatrix = reader.getMatrix();
    if (reader.getBool()) {
        calibration.forwardMatrix = reader.getMatrix();
    }
    calibration.cameraCalibration = reader.getMatrix();
    return calibration;
}

LensShadingMap readShadingMap(Reader& reader) {
    LensShadingMap map;
    map.width = reader.get<std::uint32_t>();
    map.height = reader.get<std::uint32_t>();
    map.originX = reader.get<double>();
    map.originY = reader.get<double>();
    map.spacingX = reader.get<double>();
    map.spacingY = reader.get<double>();
    if (map.width == 0 || map.height == 0 || map.width > kMaxShadingSide || map.height > kMaxShadingSide) {
        reader.reject();
        return map;
    }
    map.gains.resize(static_cast<std::size_t>(map.width) * map.height);
    for (auto& gains : map.gains) {
        gains = reader.getArray<float, 4>();
    }
    return map;
}

} // namespace

Result<SensorProfile> readSensorProfile(std::span<const std::byte> buffer) {
    Reader reader(buffer);
    SensorProfile profile;
    const auto pattern = reader.get<std::uint32_t>();
    if (pattern > static_cast<std::uint32_t>(CfaPattern::Bggr)) {
        return fail(ErrorCode::Unsupported, "The sensor's color filter isn't a Bayer pattern");
    }
    profile.cfaPattern = static_cast<CfaPattern>(pattern);
    profile.calibration1 = readCalibration(reader);
    if (reader.getBool()) {
        profile.calibration2 = readCalibration(reader);
    }
    if (!reader.isComplete()) {
        return fail(ErrorCode::InvalidInput, "Damaged sensor profile");
    }
    return profile;
}

Result<FrameResult> readFrameResult(std::span<const std::byte> buffer) {
    Reader reader(buffer);
    FrameResult result;
    result.photoId = reader.get<std::int64_t>();
    result.sensorTimestamp = reader.get<std::int64_t>();
    result.exposureNanoseconds = reader.get<std::int64_t>();
    result.sensitivity = reader.get<std::int32_t>();
    result.digitalGain = reader.get<float>();
    FrameDescriptor& frame = result.descriptor;
    frame.width = reader.get<std::uint32_t>();
    frame.height = reader.get<std::uint32_t>();
    frame.blackLevel = reader.getArray<float, 4>();
    frame.whiteLevel = reader.get<float>();
    const auto neutral = reader.getArray<double, 3>();
    // Camera2 reports one green, so both rows share it.
    frame.neutral = {
        .red = neutral[0], .greenEvenRow = neutral[1], .greenOddRow = neutral[1], .blue = neutral[2]};
    if (reader.getBool()) {
        frame.shadingMap = readShadingMap(reader);
    }
    if (!reader.isComplete()) {
        return fail(ErrorCode::InvalidInput, "Damaged capture result");
    }
    return result;
}

#ifdef NDEBUG
void logProfile(const SensorProfile& /*profile*/) {}
void logFrame(const SensorProfile& /*profile*/, const FrameResult& /*result*/) {}
#else
namespace {

std::string text(const Matrix3& matrix) {
    std::string result;
    for (const Vector3& row : matrix.rows) {
        result += std::format("{:.4f} {:.4f} {:.4f} ", row[0], row[1], row[2]);
    }
    return result;
}

void logCalibration(int number, const IlluminantCalibration& calibration) {
    logMessage(std::format("Calibration {}: light {}, color {}", number, calibration.lightSource,
                           text(calibration.colorMatrix)));
    logMessage(std::format("Calibration {}: camera {}, forward {}", number,
                           text(calibration.cameraCalibration),
                           calibration.forwardMatrix ? text(*calibration.forwardMatrix) : "none"));
}

} // namespace

void logProfile(const SensorProfile& profile) {
    logMessage(std::format("Sensor: CFA {}", static_cast<int>(profile.cfaPattern)));
    logCalibration(1, profile.calibration1);
    if (profile.calibration2) {
        logCalibration(2, *profile.calibration2);
    }
}

void logFrame(const SensorProfile& profile, const FrameResult& result) {
    const FrameDescriptor& frame = result.descriptor;
    const auto& black = frame.blackLevel;
    logMessage(std::format("Photo {}: {} x {}, CFA {}, {} ns, ISO {}, gain {}", result.photoId, frame.width,
                           frame.height, static_cast<int>(profile.cfaPattern), result.exposureNanoseconds,
                           result.sensitivity, result.digitalGain));
    logMessage(std::format("Photo {}: black {} {} {} {}, white {}, neutral {:.6f} {:.6f} {:.6f}",
                           result.photoId, black[0], black[1], black[2], black[3], frame.whiteLevel,
                           frame.neutral.red, frame.neutral.greenEvenRow, frame.neutral.blue));
    if (frame.shadingMap) {
        const LensShadingMap& map = *frame.shadingMap;
        const auto& corner = map.gains.front();
        const auto& last = map.gains.back();
        logMessage(std::format("Photo {}: shading {} x {}, origin {} {}, spacing {:.6f} {:.6f}, first gains "
                               "{:.4f} {:.4f} {:.4f} {:.4f}, last {:.4f} {:.4f} {:.4f} {:.4f}",
                               result.photoId, map.width, map.height, map.originX, map.originY, map.spacingX,
                               map.spacingY, corner[0], corner[1], corner[2], corner[3], last[0], last[1],
                               last[2], last[3]));
    }
}
#endif

} // namespace tenbitrec::engine
