#include "command_line.h"

#include <array>
#include <charconv>
#include <cstdio>
#include <filesystem>
#include <format>
#include <optional>
#include <print>
#include <stop_token>
#include <string>
#include <string_view>
#include <utility>

#include "photo_batch.h"
#include "photo_processor.h"

namespace tenbitrec::engine::desktop {
namespace {

struct Options {
    PhotoSource source;
    BatchOptions batch;
};

// The grey point as a fraction, or empty when the text isn't a percentage in range.
std::optional<double> parseGrey(std::string_view text) {
    double percent = 0.0;
    const auto parsed = std::from_chars(text.data(), text.data() + text.size(), percent);
    const double grey = percent / 100.0;
    const bool valid = parsed.ec == std::errc() && parsed.ptr == text.data() + text.size() &&
                       grey >= DevelopRequest::kMinGreyPoint && grey <= DevelopRequest::kMaxGreyPoint;
    return valid ? std::optional(grey) : std::nullopt;
}

std::optional<Options> parseOptions(std::span<char* const> arguments) {
    Options options;
    bool sourceGiven = false;
    for (std::size_t i = 0; i < arguments.size(); ++i) {
        const std::string_view argument = arguments[i];
        const bool named = argument.starts_with("--");
        if (named && ++i == arguments.size()) {
            return std::nullopt; // its value is missing
        }
        const std::string_view value = arguments[i];
        if (value.empty()) {
            return std::nullopt;
        }
        if (argument == "--grey") {
            const auto grey = parseGrey(value);
            if (!grey) {
                return std::nullopt;
            }
            options.batch.request.greyPoint = *grey;
        } else if (argument == "--out") {
            options.batch.outputFolder = value;
        } else if (!sourceGiven && argument == "--phone") {
            options.source = AdbFolder{.path = std::string(value)};
            sourceGiven = true;
        } else if (!sourceGiven && !named) {
            const std::filesystem::path path(value);
            if (std::filesystem::is_directory(path)) {
                options.source = ChosenFolder{.folder = path};
            } else {
                options.source = ChosenFiles{.files = {path}};
            }
            sourceGiven = true;
        } else {
            return std::nullopt;
        }
    }
    return sourceGiven ? std::optional(options) : std::nullopt;
}

// What the DNG's tags became, for checking a file that develops wrongly.
void printPhoto(const DngPhoto& photo) {
    constexpr std::array<std::string_view, 4> kPatterns{"RGGB", "GRBG", "GBRG", "BGGR"};
    const SensorProfile& profile = photo.capture.profile;
    const FrameDescriptor& frame = photo.capture.frames.front().descriptor;
    std::println("  {}, {}x{} {}, crop {}x{} at {},{}", photo.camera, frame.width, frame.height,
                 kPatterns[std::to_underlying(profile.cfaPattern)], photo.crop.width, photo.crop.height,
                 photo.crop.x, photo.crop.y);
    std::println("  black {} {} {} {}, white {}, neutral {:.4f} {:.4f} {:.4f}", frame.blackLevel[0],
                 frame.blackLevel[1], frame.blackLevel[2], frame.blackLevel[3], frame.whiteLevel,
                 frame.neutral.red, frame.neutral.greenEvenRow, frame.neutral.blue);
    std::println("  illuminants {} {}, shading map {}", profile.calibration1.lightSource,
                 profile.calibration2 ? profile.calibration2->lightSource : 0,
                 frame.shadingMap ? std::format("{}x{}", frame.shadingMap->width, frame.shadingMap->height)
                                  : "none");
}

BatchEvents printingEvents() {
    return {.started =
                [](std::size_t /*index*/, const std::string& name) {
                    std::println("{}", name);
                    std::fflush(stdout); // keeps errors, which aren't buffered, in order
                },
            .read = printPhoto,
            .finished =
                [](const std::string& name, const Result<std::filesystem::path>& png) {
                    if (png) {
                        std::println("  saved {}", png->string());
                    } else {
                        std::println(stderr, "{}: {}", name, png.error().message);
                    }
                    std::fflush(stdout);
                }};
}

} // namespace

int runCommandLine(std::span<char* const> arguments) {
    const auto options = parseOptions(arguments);
    if (!options) {
        std::println(stderr,
                     "Usage: harness.exe <DNG file or folder> [--out <folder>] [--grey <percent, {} to {}>]\n"
                     "       harness.exe --phone <folder on the phone> [--out <folder>] [--grey <percent>]",
                     DevelopRequest::kMinGreyPoint * 100.0, DevelopRequest::kMaxGreyPoint * 100.0);
        return 2;
    }
    const std::stop_token neverStops;
    const auto list = listPhotos(options->source, neverStops);
    if (!list) {
        std::println(stderr, "{}", list.error().message);
        return 1;
    }
    const auto engine = createDesktopEngine();
    if (!engine) {
        std::println(stderr, "{}", engine.error().message);
        return 1;
    }
    std::println("Developing on {}", (*engine)->deviceName());
    const auto report = developPhotos(**engine, *list, options->batch, printingEvents(), neverStops);
    if (!report) {
        std::println(stderr, "{}", report.error().message);
        return 1;
    }
    if (!report->endedEarly.empty()) {
        std::println(stderr, "{}", report->endedEarly);
    }
    if (list->photos.size() > 1) {
        std::println("Saved {} of {} photos", report->saved, list->photos.size());
    }
    return report->saved == list->photos.size() ? 0 : 1;
}

} // namespace tenbitrec::engine::desktop
