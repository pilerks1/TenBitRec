#pragma once

#include <cstddef>
#include <filesystem>
#include <functional>
#include <optional>
#include <stop_token>
#include <string>
#include <variant>
#include <vector>

#include "core/contract/develop_request.h"
#include "core/engine.h"
#include "core/error.h"
#include "device_files.h"
#include "dng_photo.h"
#include "phone_source.h"

namespace tenbitrec::engine::desktop {

// What the user chose to develop: some DNGs, or every DNG directly in a folder.
struct ChosenFiles {
    std::vector<FileLocation> files;
};
struct ChosenFolder {
    FileLocation folder;
};
struct AdbFolder {
    std::string path; // on the phone
};
using PhotoSource = std::variant<ChosenFiles, ChosenFolder, AdbFolder>;

// On this PC, on a phone as Explorer shows it, or on a phone through adb.
using Photo = std::variant<std::filesystem::path, DeviceItem, PhoneFile>;

struct PhotoList {
    std::vector<Photo> photos;
    std::optional<PhoneConnection> phone; // set when the photos come through adb
};

// Fails when there is nothing to develop.
Result<PhotoList> listPhotos(const PhotoSource& source, const std::stop_token& stop);

struct BatchOptions {
    DevelopRequest request;
    RawPacking packing = RawPacking::Unpacked; // how the pixels are handed to the engine
    // Where the PNGs go; created when missing. Empty means next to each DNG, or the desktop app's folder in
    // Pictures for photos on the phone.
    std::filesystem::path outputFolder;
};

// Called while photos are developed, on the thread that develops them. Any of them may be empty.
struct BatchEvents {
    std::function<void(std::size_t index, const std::string& name)> started;
    std::function<void(const DngPhoto& photo)> read;
    std::function<void(const std::string& name, const Result<std::filesystem::path>& png)> finished;
};

struct BatchReport {
    std::size_t saved = 0;
    std::filesystem::path lastSaved;
    std::vector<std::string> failures; // "name: reason"
    std::string endedEarly;            // why photos were left out; empty when all were tried
};

// Develops the photos one after another. One that fails doesn't stop the rest. A photo on the phone is
// copied to a temporary folder and the copy deleted once developed. Ends early on a stop request, after the
// photo being developed, and when the phone is unplugged.
Result<BatchReport> developPhotos(Engine& engine, const PhotoList& list, const BatchOptions& options,
                                  const BatchEvents& events, const std::stop_token& stop);

} // namespace tenbitrec::engine::desktop
