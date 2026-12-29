#include "batch_text.h"

#include <filesystem>
#include <format>

namespace tenbitrec::engine::desktop {
namespace {

std::string describe(const FileLocation& place) {
    const auto* path = std::get_if<std::filesystem::path>(&place);
    return path != nullptr ? path->string() : std::get<DeviceItem>(place).location;
}

} // namespace

std::string describe(const std::optional<PhotoSource>& source) {
    if (!source) {
        return "Nothing open";
    }
    if (const auto* adb = std::get_if<AdbFolder>(&*source)) {
        return "All DNGs in " + adb->path + " on the phone";
    }
    if (const auto* chosen = std::get_if<ChosenFolder>(&*source)) {
        return "All DNGs in " + describe(chosen->folder);
    }
    const auto& files = std::get<ChosenFiles>(*source).files;
    const std::string first = describe(files.front());
    // The dialog lets the user choose from one folder at a time.
    return files.size() == 1 ? first
                             : std::format("{} DNGs in {}", files.size(), first.substr(0, first.rfind('\\')));
}

bool isOnPhone(const PhotoSource& source) {
    if (const auto* chosen = std::get_if<ChosenFiles>(&source)) {
        return std::holds_alternative<DeviceItem>(chosen->files.front());
    }
    if (const auto* chosen = std::get_if<ChosenFolder>(&source)) {
        return std::holds_alternative<DeviceItem>(chosen->folder);
    }
    return true;
}

std::string describe(const BatchReport& report, std::size_t photos) {
    if (photos == 1 && report.saved == 1) {
        return "Saved " + report.lastSaved.string();
    }
    std::string text = std::format("Saved {} of {} photos", report.saved, photos);
    if (report.saved > 0) {
        text += " in " + report.lastSaved.parent_path().string();
    }
    if (!report.endedEarly.empty()) {
        text += "\n" + report.endedEarly;
    }
    for (const std::string& failure : report.failures) {
        text += "\n" + failure;
    }
    return text;
}

} // namespace tenbitrec::engine::desktop
