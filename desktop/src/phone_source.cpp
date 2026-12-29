#include "phone_source.h"

#include <algorithm>
#include <charconv>
#include <chrono>
#include <map>
#include <optional>
#include <sstream>
#include <string_view>

#include "png_writer.h"
#include "windows_paths.h"

namespace tenbitrec::engine::desktop {
namespace {

std::string_view withoutLineEnd(std::string_view line) {
    while (!line.empty() && (line.back() == '\r' || line.back() == '\n')) {
        line.remove_suffix(1);
    }
    return line;
}

// A line is "<modified> <size> <path>".
std::optional<PhoneFile> parseFile(std::string_view line) {
    PhoneFile file;
    const char* end = line.data() + line.size();
    const auto modified = std::from_chars(line.data(), end, file.modified);
    if (modified.ec != std::errc() || modified.ptr == end) {
        return std::nullopt;
    }
    const auto size = std::from_chars(modified.ptr + 1, end, file.size);
    if (size.ec != std::errc() || size.ptr == end) {
        return std::nullopt;
    }
    file.path.assign(size.ptr + 1, end);
    return file;
}

// The DNGs that a `find` with these places and conditions gives. Names that start with a dot are photos in
// the trash or still being written. Places that don't exist only add error text, which is dropped.
Result<std::vector<PhoneFile>> findDngs(const PhoneConnection& phone, const std::string& where,
                                        const std::stop_token& stop) {
    const auto listed = phone.run({"shell", "find " + where +
                                                " -type f -iname '*.dng' ! -name '.*' "
                                                "-exec stat -c '%Y %s %n' {} + 2>/dev/null; true"},
                                  stop);
    if (!listed) {
        return std::unexpected(listed.error());
    }
    std::vector<PhoneFile> files;
    std::istringstream lines(*listed);
    for (std::string line; std::getline(lines, line);) {
        if (auto file = parseFile(withoutLineEnd(line))) {
            files.push_back(std::move(*file));
        }
    }
    std::ranges::sort(files, {}, &PhoneFile::path);
    return files;
}

// One word for the phone's shell, whatever it contains.
std::string shellQuoted(const std::string& text) {
    std::string quoted = "'";
    for (const char c : text) {
        if (c == '\'') {
            quoted += "'\\''";
        } else {
            quoted += c;
        }
    }
    return quoted + "'";
}

// adb pull -a keeps the phone's modified time, which tells apart photos of the same name and size.
bool isCopyOf(const std::filesystem::path& local, const PhoneFile& file) {
    std::error_code error;
    const auto size = std::filesystem::file_size(local, error);
    if (error || size != file.size) {
        return false;
    }
    const auto modified = std::filesystem::last_write_time(local, error);
    const auto seconds = std::chrono::floor<std::chrono::seconds>(std::chrono::file_clock::to_sys(modified));
    return !error && seconds.time_since_epoch().count() == file.modified;
}

} // namespace

Result<std::vector<PhoneFolder>> listPhoneFolders(const PhoneConnection& phone, const std::stop_token& stop) {
    // Skips hidden folders and Android/, which holds other apps' private files.
    const auto files =
        findDngs(phone, "/sdcard/ /storage/*-*/ \\( -name '.?*' -o -name Android \\) -prune -o", stop);
    if (!files) {
        return std::unexpected(files.error());
    }
    std::map<std::string, std::size_t> counts;
    for (const PhoneFile& file : *files) {
        ++counts[file.path.substr(0, file.path.rfind('/'))];
    }
    std::vector<PhoneFolder> folders;
    for (const auto& [path, photos] : counts) {
        folders.push_back({.path = path, .photos = photos});
    }
    return folders;
}

Result<std::vector<PhoneFile>> listPhonePhotos(const PhoneConnection& phone, const std::string& folder,
                                               const std::stop_token& stop) {
    // The slash at the end makes find follow a folder that is a link, as /sdcard is.
    const std::string place = shellQuoted((folder.starts_with('/') ? "" : "/sdcard/") + folder + "/");
    const auto exists = phone.run({"shell", "[ -d " + place + " ] && echo yes; true"}, stop);
    if (!exists) {
        return std::unexpected(exists.error());
    }
    if (!exists->starts_with("yes")) {
        return fail(ErrorCode::InvalidInput, "The phone has no folder " + folder);
    }
    return findDngs(phone, place + " -maxdepth 1", stop);
}

Result<std::filesystem::path> copyPhonePhoto(const PhoneConnection& phone, const PhoneFile& file,
                                             const std::filesystem::path& folder,
                                             const std::stop_token& stop) {
    std::error_code error;
    std::filesystem::create_directories(folder, error);
    if (error) {
        return fail(ErrorCode::Internal, folder.string() + " can't be created");
    }
    const auto wanted = folder / windowsFileName(file.path.substr(file.path.rfind('/') + 1));
    if (isCopyOf(wanted, file)) {
        return wanted;
    }
    auto target = unusedPath(wanted);
    // Renamed once complete, so a failed copy never looks like a photo. The process number keeps two
    // running copies of the app apart.
    auto partial = target;
    partial += "." + std::to_string(processId()) + ".part";
    const auto pulled = phone.run({"pull", "-a", file.path, partial.string()}, stop);
    if (!pulled) {
        std::filesystem::remove(partial, error);
        return std::unexpected(pulled.error());
    }
    if (std::filesystem::file_size(partial, error) != file.size) {
        std::filesystem::remove(partial, error);
        return fail(ErrorCode::Internal, "The photo changed while it was copied. Try again");
    }
    if (!renameToNew(partial, target)) {
        std::filesystem::remove(partial, error);
        return fail(ErrorCode::Internal, target.string() + " can't be saved");
    }
    return target;
}

Result<std::filesystem::path> fetchLatestFromPhone(const PhoneConnection& phone,
                                                   const std::stop_token& stop) {
    const auto files = findDngs(phone, "/sdcard/DCIM/ /storage/*-*/DCIM/", stop);
    if (!files) {
        return std::unexpected(files.error());
    }
    const auto newest = std::ranges::max_element(*files, {}, &PhoneFile::modified);
    if (newest == files->end()) {
        return fail(ErrorCode::InvalidInput, "The phone has no DNG photos in DCIM");
    }
    return copyPhonePhoto(phone, *newest, desktopPicturesFolder(), stop);
}

} // namespace tenbitrec::engine::desktop
