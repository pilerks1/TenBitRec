#include "device_files.h"

#include <windows.h>

#include <shlobj.h>
#include <shobjidl.h>
#include <wrl/client.h>

#include <propkey.h> // needs the headers above

#include <algorithm>
#include <fstream>
#include <system_error>
#include <utility>

#include "com_session.h"
#include "dng_reader.h"
#include "windows_paths.h"

namespace tenbitrec::engine::desktop {
namespace {

using Microsoft::WRL::ComPtr;

std::string takeText(PWSTR text) {
    std::string utf8 = std::filesystem::path(text).string();
    CoTaskMemFree(text);
    return utf8;
}

// The name with its extension, also when Explorer is set to hide extensions.
std::string nameOf(IShellItem& item) {
    ComPtr<IShellItem2> properties;
    PWSTR text = nullptr;
    if (SUCCEEDED(item.QueryInterface(IID_PPV_ARGS(&properties))) &&
        SUCCEEDED(properties->GetString(PKEY_FileName, &text))) {
        return takeText(text);
    }
    return SUCCEEDED(item.GetDisplayName(SIGDN_NORMALDISPLAY, &text)) ? takeText(text) : std::string();
}

Result<DeviceItem> describe(IShellItem& item) {
    PIDLIST_ABSOLUTE list = nullptr;
    PWSTR location = nullptr;
    if (FAILED(SHGetIDListFromObject(&item, &list))) {
        return fail(ErrorCode::InvalidInput, "Windows can't open this item");
    }
    const auto* bytes = reinterpret_cast<const std::byte*>(list);
    DeviceItem result{.name = nameOf(item), .location = {}, .id = {bytes, bytes + ILGetSize(list)}};
    CoTaskMemFree(list);
    result.location = SUCCEEDED(item.GetDisplayName(SIGDN_DESKTOPABSOLUTEEDITING, &location))
                          ? takeText(location)
                          : result.name;
    return result;
}

ComPtr<IShellItem> open(const DeviceItem& item) {
    ComPtr<IShellItem> opened;
    SHCreateItemFromIDList(reinterpret_cast<PCIDLIST_ABSOLUTE>(item.id.data()), IID_PPV_ARGS(&opened));
    return opened;
}

bool isFolder(IShellItem& item) {
    SFGAOF attributes = 0;
    return item.GetAttributes(SFGAO_FOLDER, &attributes) == S_OK;
}

// Fails when reading or writing does, or on a stop request.
Result<void> copyStream(IStream& input, const std::filesystem::path& target, const std::stop_token& stop) {
    std::ofstream output(target, std::ios::binary);
    std::vector<char> chunk(1U << 20U);
    ULONG count = 0;
    do {
        if (stop.stop_requested()) {
            return fail(ErrorCode::Internal, "Stopped");
        }
        if (FAILED(input.Read(chunk.data(), static_cast<ULONG>(chunk.size()), &count))) {
            return fail(ErrorCode::Internal, "The photo can't be copied from the phone");
        }
        output.write(chunk.data(), static_cast<std::streamsize>(count));
    } while (count > 0);
    output.close();
    if (!output) {
        return fail(ErrorCode::Internal, target.string() + " can't be saved. The disk may be full");
    }
    return {};
}

} // namespace

Result<FileLocation> locate(IShellItem& item) {
    PWSTR path = nullptr;
    if (SUCCEEDED(item.GetDisplayName(SIGDN_FILESYSPATH, &path))) {
        std::filesystem::path onDisk(path);
        CoTaskMemFree(path);
        return onDisk;
    }
    return describe(item);
}

Result<std::vector<DeviceItem>> listDeviceDngs(const DeviceItem& folder, const std::stop_token& stop) {
    const ComSession com;
    const auto opened = open(folder);
    ComPtr<IEnumShellItems> entries;
    if (opened == nullptr || FAILED(opened->BindToHandler(nullptr, BHID_EnumItems, IID_PPV_ARGS(&entries)))) {
        return fail(ErrorCode::InvalidInput,
                    folder.location + " can't be read. Check that the phone is connected and unlocked");
    }
    std::vector<DeviceItem> files;
    for (ComPtr<IShellItem> entry; entries->Next(1, &entry, nullptr) == S_OK; entry.Reset()) {
        if (stop.stop_requested()) {
            return fail(ErrorCode::Internal, "Stopped");
        }
        // Names that start with a dot are photos in the trash or still being written.
        const std::string name = nameOf(*entry.Get());
        if (name.starts_with('.') || !hasDngName(name) || isFolder(*entry.Get())) {
            continue;
        }
        if (auto file = describe(*entry.Get())) {
            files.push_back(std::move(*file));
        }
    }
    std::ranges::sort(files, {}, &DeviceItem::name);
    return files;
}

Result<std::filesystem::path> copyDeviceFile(const DeviceItem& file, const std::filesystem::path& folder,
                                             const std::stop_token& stop) {
    std::error_code error;
    std::filesystem::create_directories(folder, error);
    if (error) {
        return fail(ErrorCode::Internal, folder.string() + " can't be created");
    }
    const ComSession com;
    const auto opened = open(file);
    ComPtr<IStream> input;
    STATSTG status{};
    if (opened == nullptr || FAILED(opened->BindToHandler(nullptr, BHID_Stream, IID_PPV_ARGS(&input))) ||
        FAILED(input->Stat(&status, STATFLAG_NONAME))) {
        return fail(ErrorCode::Internal, "The photo can't be opened on the phone");
    }
    const auto target = folder / windowsFileName(file.name);
    if (const auto copied = copyStream(*input.Get(), target, stop); !copied) {
        return std::unexpected(copied.error());
    }
    if (std::filesystem::file_size(target, error) != status.cbSize.QuadPart) {
        return fail(ErrorCode::Internal, "The phone sent only part of the photo. Try again");
    }
    return target;
}

bool isDeviceConnected(const DeviceItem& file) {
    const ComSession com;
    const auto opened = open(file);
    ComPtr<IShellItem> folder;
    SFGAOF attributes = 0;
    return opened != nullptr && SUCCEEDED(opened->GetParent(&folder)) &&
           SUCCEEDED(folder->GetAttributes(SFGAO_VALIDATE, &attributes));
}

} // namespace tenbitrec::engine::desktop
