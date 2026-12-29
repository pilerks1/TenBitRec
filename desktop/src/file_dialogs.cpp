#include "file_dialogs.h"

#include <shobjidl.h>
#include <wrl/client.h>

#include <utility>

namespace tenbitrec::engine::desktop {
namespace {

using Microsoft::WRL::ComPtr;

ComPtr<IFileOpenDialog> createDialog(FILEOPENDIALOGOPTIONS extraOptions) {
    ComPtr<IFileOpenDialog> dialog;
    if (FAILED(
            CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&dialog)))) {
        return nullptr;
    }
    FILEOPENDIALOGOPTIONS options = 0;
    dialog->GetOptions(&options);
    dialog->SetOptions(options | FOS_NOCHANGEDIR | extraOptions);
    return dialog;
}

std::vector<FileLocation> show(IFileOpenDialog& dialog, HWND owner) {
    std::vector<FileLocation> chosen;
    ComPtr<IShellItemArray> items;
    DWORD count = 0;
    if (FAILED(dialog.Show(owner)) || FAILED(dialog.GetResults(&items)) || FAILED(items->GetCount(&count))) {
        return chosen;
    }
    for (DWORD i = 0; i < count; ++i) {
        ComPtr<IShellItem> item;
        if (FAILED(items->GetItemAt(i, &item))) {
            continue;
        }
        if (auto location = locate(*item.Get())) {
            chosen.push_back(std::move(*location));
        }
    }
    return chosen;
}

std::optional<FileLocation> chooseFolder(HWND owner, const wchar_t* title, FILEOPENDIALOGOPTIONS options) {
    const auto dialog = createDialog(FOS_PICKFOLDERS | options);
    if (dialog == nullptr) {
        return std::nullopt;
    }
    dialog->SetTitle(title);
    auto chosen = show(*dialog.Get(), owner);
    return chosen.empty() ? std::nullopt : std::optional(std::move(chosen.front()));
}

} // namespace

std::vector<FileLocation> chooseDngs(HWND owner) {
    const auto dialog = createDialog(FOS_FILEMUSTEXIST | FOS_ALLOWMULTISELECT);
    if (dialog == nullptr) {
        return {};
    }
    const COMDLG_FILTERSPEC filter{.pszName = L"DNG photos", .pszSpec = L"*.dng"};
    dialog->SetFileTypes(1, &filter);
    return show(*dialog.Get(), owner);
}

std::optional<FileLocation> chooseDngFolder(HWND owner) {
    return chooseFolder(owner, L"Folder With DNGs", 0);
}

std::optional<std::filesystem::path> chooseOutputFolder(HWND owner) {
    const auto folder = chooseFolder(owner, L"Output Folder", FOS_FORCEFILESYSTEM);
    const auto* path = folder ? std::get_if<std::filesystem::path>(&*folder) : nullptr;
    return path != nullptr ? std::optional(*path) : std::nullopt;
}

} // namespace tenbitrec::engine::desktop
