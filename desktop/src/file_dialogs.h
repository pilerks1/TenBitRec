#pragma once

#include <windows.h>

#include <filesystem>
#include <optional>
#include <vector>

#include "device_files.h"

namespace tenbitrec::engine::desktop {

// Windows' own dialogs. They need COM on the calling thread. Empty when the user cancels.

// One or more DNGs from one folder, on this PC or on a phone.
std::vector<FileLocation> chooseDngs(HWND owner);
// A folder with DNGs, on this PC or on a phone.
std::optional<FileLocation> chooseDngFolder(HWND owner);
// A folder on this PC.
std::optional<std::filesystem::path> chooseOutputFolder(HWND owner);

} // namespace tenbitrec::engine::desktop
