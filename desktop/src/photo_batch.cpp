#include "photo_batch.h"

#include <algorithm>
#include <exception>
#include <system_error>
#include <utility>

#include "dng_reader.h"
#include "photo_processor.h"
#include "windows_paths.h"

namespace tenbitrec::engine::desktop {
namespace {

// Holds the copy of one photo from the phone. The process number keeps two running copies of the app apart.
class TemporaryFolder {
public:
    TemporaryFolder() = default;
    TemporaryFolder(const TemporaryFolder&) = delete;
    TemporaryFolder& operator=(const TemporaryFolder&) = delete;
    TemporaryFolder(TemporaryFolder&&) = delete;
    TemporaryFolder& operator=(TemporaryFolder&&) = delete;
    ~TemporaryFolder() {
        std::error_code ignored;
        std::filesystem::remove_all(path_, ignored);
    }

    const std::filesystem::path& path() const { return path_; }

private:
    std::filesystem::path path_ =
        std::filesystem::temp_directory_path() / ("TenBitRec Desktop " + std::to_string(processId()));
};

Result<std::vector<std::filesystem::path>> dngsInFolder(const std::filesystem::path& folder) {
    std::vector<std::filesystem::path> photos;
    std::error_code error;
    for (std::filesystem::directory_iterator entry(folder, error), end; !error && entry != end;
         entry.increment(error)) {
        std::error_code unreadable; // skips only this entry
        if (hasDngName(entry->path()) && entry->is_regular_file(unreadable)) {
            photos.push_back(entry->path());
        }
    }
    if (error) {
        return fail(ErrorCode::InvalidInput, folder.string() + " can't be read");
    }
    std::ranges::sort(photos);
    return photos;
}

std::string nameOf(const Photo& photo) {
    if (const auto* item = std::get_if<DeviceItem>(&photo)) {
        return item->name;
    }
    if (const auto* file = std::get_if<PhoneFile>(&photo)) {
        return file->path.substr(file->path.rfind('/') + 1);
    }
    return std::get<std::filesystem::path>(photo).filename().string();
}

Result<std::filesystem::path> developFile(Engine& engine, const std::filesystem::path& dng,
                                          const std::filesystem::path& outputFolder,
                                          const BatchOptions& options, const BatchEvents& events) {
    auto photo = readDng(dng);
    if (!photo) {
        return std::unexpected(photo.error());
    }
    if (events.read) {
        events.read(*photo);
    }
    auto png = outputFolder / dng.filename();
    png.replace_extension(".png");
    return processPhoto(engine, std::move(*photo), options.request, options.packing, png);
}

Result<std::filesystem::path> developPhoto(Engine& engine, const PhotoList& list, const Photo& photo,
                                           const BatchOptions& options, const BatchEvents& events,
                                           const std::stop_token& stop) {
    try {
        if (const auto* dng = std::get_if<std::filesystem::path>(&photo)) {
            const auto folder = options.outputFolder.empty() ? dng->parent_path() : options.outputFolder;
            return developFile(engine, *dng, folder, options, events);
        }
        const TemporaryFolder temporary;
        const auto* item = std::get_if<DeviceItem>(&photo);
        const auto dng =
            item != nullptr ? copyDeviceFile(*item, temporary.path(), stop)
                            : copyPhonePhoto(*list.phone, std::get<PhoneFile>(photo), temporary.path(), stop);
        if (!dng) {
            return std::unexpected(dng.error());
        }
        const auto folder = options.outputFolder.empty() ? desktopPicturesFolder() : options.outputFolder;
        return developFile(engine, *dng, folder, options, events);
    } catch (const std::exception& error) { // so the other photos are still developed
        return fail(ErrorCode::Internal, error.what());
    }
}

// Fails when the phone with this photo is gone, so that its other photos aren't tried.
Result<void> checkReachable(const PhotoList& list, const Photo& photo, const std::stop_token& stop) {
    if (list.phone) {
        return list.phone->check(stop);
    }
    if (const auto* item = std::get_if<DeviceItem>(&photo); item != nullptr && !isDeviceConnected(*item)) {
        return fail(ErrorCode::InvalidInput, "The phone was disconnected");
    }
    return {};
}

// Puts what a folder holds into the list, or passes on why it can't be read.
template <typename File>
Result<PhotoList> toList(const Result<std::vector<File>>& files, const std::string& folder) {
    if (!files) {
        return std::unexpected(files.error());
    }
    if (files->empty()) {
        return fail(ErrorCode::InvalidInput, folder + " has no DNG files");
    }
    return PhotoList{.photos = {files->begin(), files->end()}, .phone = {}};
}

} // namespace

Result<PhotoList> listPhotos(const PhotoSource& source, const std::stop_token& stop) {
    if (const auto* chosen = std::get_if<ChosenFiles>(&source)) {
        PhotoList list;
        for (const FileLocation& file : chosen->files) {
            std::visit([&](const auto& place) { list.photos.emplace_back(place); }, file);
        }
        return list;
    }
    if (const auto* chosen = std::get_if<ChosenFolder>(&source)) {
        if (const auto* item = std::get_if<DeviceItem>(&chosen->folder)) {
            return toList(listDeviceDngs(*item, stop), item->location);
        }
        const auto& folder = std::get<std::filesystem::path>(chosen->folder);
        return toList(dngsInFolder(folder), folder.string());
    }
    const std::string& folder = std::get<AdbFolder>(source).path;
    auto phone = PhoneConnection::open(stop);
    if (!phone) {
        return std::unexpected(phone.error());
    }
    auto list = toList(listPhonePhotos(*phone, folder, stop), folder);
    if (list) {
        list->phone = std::move(*phone);
    }
    return list;
}

Result<BatchReport> developPhotos(Engine& engine, const PhotoList& list, const BatchOptions& options,
                                  const BatchEvents& events, const std::stop_token& stop) {
    const bool allOnThisPc = std::ranges::all_of(
        list.photos, [](const Photo& photo) { return std::holds_alternative<std::filesystem::path>(photo); });
    if (!options.outputFolder.empty() || !allOnThisPc) {
        const auto folder = options.outputFolder.empty() ? desktopPicturesFolder() : options.outputFolder;
        std::error_code error;
        std::filesystem::create_directories(folder, error);
        if (!std::filesystem::is_directory(folder, error)) {
            return fail(ErrorCode::InvalidInput, folder.string() + " can't be created");
        }
    }
    BatchReport report;
    for (std::size_t i = 0; i < list.photos.size() && report.endedEarly.empty(); ++i) {
        const std::string name = nameOf(list.photos[i]);
        if (events.started && !stop.stop_requested()) {
            events.started(i, name);
        }
        const auto png = stop.stop_requested()
                             ? fail(ErrorCode::Internal, "Stopped")
                             : developPhoto(engine, list, list.photos[i], options, events, stop);
        if (!png && stop.stop_requested()) {
            report.endedEarly = "Stopped";
            break;
        }
        if (events.finished) {
            events.finished(name, png);
        }
        if (png) {
            ++report.saved;
            report.lastSaved = *png;
            continue;
        }
        report.failures.push_back(name + ": " + png.error().message);
        if (const auto reachable = checkReachable(list, list.photos[i], stop); !reachable) {
            report.endedEarly = reachable.error().message;
        }
    }
    return report;
}

} // namespace tenbitrec::engine::desktop
