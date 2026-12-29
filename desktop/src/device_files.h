#pragma once

#include <cstddef>
#include <filesystem>
#include <stop_token>
#include <string>
#include <variant>
#include <vector>

#include "core/error.h"

struct IShellItem;

namespace tenbitrec::engine::desktop {

// A file or folder that Explorer shows but that has no path on this PC, such as one on a phone. Reading it
// needs neither adb nor USB debugging.
struct DeviceItem {
    std::string name;
    std::string location;      // as Explorer shows it: "This PC\Galaxy S24\Internal storage\DCIM"
    std::vector<std::byte> id; // Windows' item ID list, the only way to open the item again
};

using FileLocation = std::variant<std::filesystem::path, DeviceItem>;

// Where an Explorer item is. Fails when Windows can't tell.
Result<FileLocation> locate(IShellItem& item);

// All of these block, and end early on a stop request.

// The DNGs directly in a folder, sorted by name. Photos in the phone's trash are left out.
Result<std::vector<DeviceItem>> listDeviceDngs(const DeviceItem& folder, const std::stop_token& stop);

// Copies a file into a folder on this PC and returns the copy. The folder has no file of that name yet.
Result<std::filesystem::path> copyDeviceFile(const DeviceItem& file, const std::filesystem::path& folder,
                                             const std::stop_token& stop);

// False when the folder a file is in can't be reached any more, as after unplugging the phone.
bool isDeviceConnected(const DeviceItem& file);

} // namespace tenbitrec::engine::desktop
