#pragma once

#include <cstddef>
#include <cstdint>
#include <filesystem>
#include <stop_token>
#include <string>
#include <vector>

#include "core/error.h"
#include "phone_connection.h"

namespace tenbitrec::engine::desktop {

struct PhoneFile {
    std::int64_t modified = 0; // seconds since 1970
    std::uintmax_t size = 0;
    std::string path;
};

struct PhoneFolder {
    std::string path;
    std::size_t photos = 0;
};

// All of these only read from the phone, block while they work, and end early on a stop request. Photos in
// the phone's trash are left out.

// Every folder on the phone that has DNGs directly in it, sorted by path.
Result<std::vector<PhoneFolder>> listPhoneFolders(const PhoneConnection& phone, const std::stop_token& stop);

// The DNGs directly in one folder, sorted by path. A path without a leading slash starts at the internal
// storage, as in "DCIM/Camera".
Result<std::vector<PhoneFile>> listPhonePhotos(const PhoneConnection& phone, const std::string& folder,
                                               const std::stop_token& stop);

// Copies one photo into a folder on this PC and returns the copy. A copy made earlier is reused.
Result<std::filesystem::path> copyPhonePhoto(const PhoneConnection& phone, const PhoneFile& file,
                                             const std::filesystem::path& folder,
                                             const std::stop_token& stop);

// Copies the newest DNG under the phone's DCIM folders to the desktop app's folder in Pictures.
Result<std::filesystem::path> fetchLatestFromPhone(const PhoneConnection& phone, const std::stop_token& stop);

} // namespace tenbitrec::engine::desktop
