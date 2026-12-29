#pragma once

#include <filesystem>
#include <optional>
#include <string>

namespace tenbitrec::engine::desktop {

std::filesystem::path localDataFolder();       // %LOCALAPPDATA%
std::filesystem::path desktopPicturesFolder(); // "TenBitRec Desktop" in the user's Pictures

// adb.exe from PATH, or from the Android SDK. Empty when neither has it.
std::optional<std::filesystem::path> findAdb();

// Renames a file. False when that fails, also when the new name is taken.
bool renameToNew(const std::filesystem::path& from, const std::filesystem::path& to);

unsigned long processId();

std::wstring toWide(const std::string& utf8);

// A phone's file name with everything replaced that Windows doesn't allow.
std::filesystem::path windowsFileName(std::string name);

} // namespace tenbitrec::engine::desktop
