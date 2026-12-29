#include "windows_paths.h"

#include <windows.h>

#include <knownfolders.h>
#include <shlobj.h>

#include <algorithm>
#include <array>
#include <cstdlib>
#include <string_view>

namespace tenbitrec::engine::desktop {
namespace {

std::filesystem::path knownFolder(const KNOWNFOLDERID& id) {
    PWSTR text = nullptr;
    std::filesystem::path folder;
    if (SUCCEEDED(SHGetKnownFolderPath(id, 0, nullptr, &text))) {
        folder = text;
    }
    CoTaskMemFree(text);
    return folder;
}

} // namespace

std::filesystem::path localDataFolder() {
    return knownFolder(FOLDERID_LocalAppData);
}

std::filesystem::path desktopPicturesFolder() {
    return knownFolder(FOLDERID_Pictures) / "TenBitRec Desktop";
}

std::optional<std::filesystem::path> findAdb() {
    std::array<wchar_t, 1024> found{};
    // With PATH given, Windows doesn't also search the current folder.
    if (const wchar_t* path = _wgetenv(L"PATH"); path != nullptr) {
        const DWORD length =
            SearchPathW(path, L"adb.exe", nullptr, static_cast<DWORD>(found.size()), found.data(), nullptr);
        if (length > 0 && length < found.size()) {
            return std::filesystem::path(found.data());
        }
    }
    std::array<std::filesystem::path, 2> sdks{L"", localDataFolder() / "Android" / "Sdk"};
    if (const wchar_t* home = _wgetenv(L"ANDROID_HOME"); home != nullptr) {
        sdks[0] = home;
    }
    for (const auto& sdk : sdks) {
        auto adb = sdk / "platform-tools" / "adb.exe";
        if (!sdk.empty() && std::filesystem::exists(adb)) {
            return adb;
        }
    }
    return std::nullopt;
}

bool renameToNew(const std::filesystem::path& from, const std::filesystem::path& to) {
    return MoveFileExW(from.c_str(), to.c_str(), 0) != 0;
}

unsigned long processId() {
    return GetCurrentProcessId();
}

std::wstring toWide(const std::string& utf8) {
    const int size = static_cast<int>(utf8.size());
    std::wstring wide(
        static_cast<std::size_t>(MultiByteToWideChar(CP_UTF8, 0, utf8.data(), size, nullptr, 0)), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, utf8.data(), size, wide.data(), static_cast<int>(wide.size()));
    return wide;
}

std::filesystem::path windowsFileName(std::string name) {
    std::ranges::replace_if(
        name, [](char c) { return (c >= 0 && c < ' ') || std::string_view("<>:\"/\\|?*").contains(c); }, '_');
    return toWide(name);
}

} // namespace tenbitrec::engine::desktop
