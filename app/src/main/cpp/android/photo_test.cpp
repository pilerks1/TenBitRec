#include "photo_test.h"

#include <cstring>
#include <memory>
#include <utility>

#include "core/contract/capture_set.h"
#include "photo_events.h"

namespace tenbitrec::engine {
namespace {

constexpr std::uint16_t kD50 = 23; // EXIF LightSource
// Linear BT.709 to XYZ, adapted to D50, and its inverse.
constexpr Matrix3 kToXyz{{{{0.4360747, 0.3850649, 0.1430804},
                           {0.2225045, 0.7168786, 0.0606169},
                           {0.0139322, 0.0971045, 0.7141733}}}};

Result<SensorProfile> testProfile(const TestFrame& frame) {
    const auto fromXyz = inverse(kToXyz);
    if (!fromXyz) {
        return fail(ErrorCode::Internal, "The test profile's matrix is singular");
    }
    SensorProfile profile;
    profile.cfaPattern = frame.cfaPattern;
    profile.calibration1 = {.lightSource = kD50, .colorMatrix = *fromXyz, .forwardMatrix = kToXyz};
    return profile;
}

} // namespace

Result<void> developTestFrame(AndroidEngine& engine, std::int64_t photoId, const TestFrame& frame,
                              ChromaLocation chromaLocation) {
    const std::size_t rowBytes = packedRowBytes(frame.packing, frame.width);
    if (frame.height == 0 || frame.rowStride < rowBytes ||
        frame.rows.size() < (frame.height - 1) * frame.rowStride + rowBytes) {
        return fail(ErrorCode::InvalidInput, "The test frame is damaged");
    }
    auto profile = testProfile(frame);
    if (!profile) {
        return std::unexpected(profile.error());
    }
    auto pixels = engine.engine().takeBuffer(rawBufferBytes(frame.packing, frame.width, frame.height));
    if (!pixels) {
        return std::unexpected(pixels.error());
    }
    for (std::size_t row = 0; row < frame.height; ++row) {
        std::memcpy(&pixels->bytes()[row * rowBytes], &frame.rows[row * frame.rowStride], rowBytes);
    }
    CaptureSet set{.profile = std::move(*profile)};
    set.frames.push_back(
        {.descriptor = {.width = frame.width,
                        .height = frame.height,
                        .blackLevel = {frame.black, frame.black, frame.black, frame.black},
                        .whiteLevel = frame.white,
                        .neutral = {.red = 1.0, .greenEvenRow = 1.0, .greenOddRow = 1.0, .blue = 1.0},
                        .crop = frame.crop},
         .packing = frame.packing,
         .pixels = std::make_shared<const PhotoBuffer>(std::move(*pixels))});
    const DevelopRequest request{.output = {.format = OutputFormat::Nv12, .chromaLocation = chromaLocation}};
    engine.engine().develop(std::move(set), request, [&engine, photoId](Result<DevelopedImage> image) {
        reportDeveloped(engine, photoId, std::move(image));
    });
    return {};
}

} // namespace tenbitrec::engine
