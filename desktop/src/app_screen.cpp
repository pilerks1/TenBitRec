#include "app_screen.h"

#include <imgui.h>

#include <algorithm>
#include <exception>
#include <format>
#include <utility>

#include "batch_text.h"
#include "file_dialogs.h"
#include "photo_processor.h"

namespace tenbitrec::engine::desktop {
template <typename Work>
void AppScreen::start(std::string status, Work work) {
    setStatus(std::move(status));
    stop_ = std::stop_source();
    running_ = std::async(std::launch::async, [this, stop = stop_.get_token(), work = std::move(work)] {
        Finish finish;
        try {
            finish = work(stop);
        } catch (const std::exception& error) {
            finish = [this, message = std::string(error.what())] { setStatus(message); };
        }
        PostMessageW(window_, kWorkFinished, 0, 0); // wakes the window, which sleeps while nothing happens
        return finish;
    });
}

void AppScreen::takeFinishedWork() {
    if (running_.valid()) {
        running_.get()();
    }
}

void AppScreen::setStatus(std::string status) {
    {
        const std::scoped_lock lock(statusMutex_);
        status_ = std::move(status);
    }
    PostMessageW(window_, kStatusChanged, 0, 0);
}

void AppScreen::setSource(PhotoSource source) {
    source_ = std::move(source);
    setStatus({});
}

void AppScreen::fetchLatest() {
    start("Copying from the phone", [this](const std::stop_token& stop) -> Finish {
        const auto phone = PhoneConnection::open(stop);
        const auto photo = phone ? fetchLatestFromPhone(*phone, stop) : std::unexpected(phone.error());
        if (!photo) {
            return [this, message = photo.error().message] { setStatus(message); };
        }
        return [this, path = *photo] { setSource(ChosenFiles{.files = {path}}); };
    });
}

void AppScreen::listFolders() {
    start("Looking for DNGs on the phone", [this](const std::stop_token& stop) -> Finish {
        const auto phone = PhoneConnection::open(stop);
        const auto folders = phone ? listPhoneFolders(*phone, stop) : std::unexpected(phone.error());
        if (!folders) {
            return [this, message = folders.error().message] { setStatus(message); };
        }
        return [this, found = *folders] {
            phoneFolders_ = found;
            setStatus(found.empty() ? "The phone has no DNG photos" : "");
        };
    });
}

void AppScreen::process() {
    // The slider's float ends can fall just outside the exact range.
    const DevelopRequest request{.greyPoint = std::clamp(static_cast<double>(greyPercent_) / 100.0,
                                                         DevelopRequest::kMinGreyPoint,
                                                         DevelopRequest::kMaxGreyPoint)};
    start("Processing", [this, source = *source_,
                         options = BatchOptions{.request = request, .outputFolder = outputFolder_}](
                            const std::stop_token& stop) { return develop(source, options, stop); });
}

AppScreen::Finish AppScreen::develop(const PhotoSource& source, const BatchOptions& options,
                                     const std::stop_token& stop) {
    const auto failed = [this](const EngineError& error) -> Finish {
        return [this, message = error.message] { setStatus(message); };
    };
    const auto list = listPhotos(source, stop);
    if (!list) {
        return failed(list.error());
    }
    if (engine_ == nullptr) {
        auto created = createDesktopEngine();
        if (!created) {
            return failed(created.error());
        }
        engine_ = std::move(*created);
    }
    const std::size_t photos = list->photos.size();
    const BatchEvents events{.started = [&](std::size_t index, const std::string& name) {
        setStatus(photos == 1 ? "Processing " + name
                              : std::format("Processing {} of {}: {}", index + 1, photos, name));
    }};
    const auto report = developPhotos(*engine_, *list, options, events, stop);
    if (!report) {
        return failed(report.error());
    }
    return [this, text = describe(*report, photos)] { setStatus(text); };
}

void AppScreen::drawSourceButtons() {
    if (ImGui::Button("Open Files")) {
        if (auto files = chooseDngs(window_); !files.empty()) {
            setSource(ChosenFiles{.files = std::move(files)});
        }
    }
    ImGui::SameLine();
    if (ImGui::Button("Open Folder")) {
        if (const auto folder = chooseDngFolder(window_)) {
            setSource(ChosenFolder{.folder = *folder});
        }
    }
    ImGui::SameLine();
    if (ImGui::Button("Get Latest From Phone")) {
        fetchLatest();
    }
    ImGui::SameLine();
    if (ImGui::Button("Open Phone Folder")) {
        listFolders();
    }
    ImGui::TextUnformatted(describe(source_).c_str());
}

void AppScreen::drawOutputFolder() {
    if (ImGui::Button("Output Folder")) {
        if (const auto folder = chooseOutputFolder(window_)) {
            outputFolder_ = *folder;
        }
    }
    if (!outputFolder_.empty()) {
        ImGui::SameLine();
        if (ImGui::Button("Use Default")) {
            outputFolder_.clear();
        }
    }
    const bool onPhone = source_ && isOnPhone(*source_);
    const std::string shown = !outputFolder_.empty() ? outputFolder_.string()
                              : onPhone              ? "Pictures\\TenBitRec Desktop"
                                                     : "Next to the DNG";
    ImGui::TextUnformatted(shown.c_str());
}

void AppScreen::drawPhoneFolders() {
    constexpr const char* kTitle = "Phone Folder";
    if (!phoneFolders_.empty() && !ImGui::IsPopupOpen(kTitle)) {
        ImGui::OpenPopup(kTitle);
    }
    const ImGuiViewport* viewport = ImGui::GetMainViewport();
    ImGui::SetNextWindowPos(viewport->GetCenter(), ImGuiCond_Always, {0.5F, 0.5F});
    ImGui::SetNextWindowSize({viewport->WorkSize.x * 0.9F, viewport->WorkSize.y * 0.9F});
    if (!ImGui::BeginPopupModal(kTitle, nullptr, ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove)) {
        return;
    }
    bool done = false;
    if (ImGui::BeginChild("Folders", {0.0F, -ImGui::GetFrameHeightWithSpacing()})) {
        for (const PhoneFolder& folder : phoneFolders_) {
            const std::string label = std::format("{} ({})", folder.path, folder.photos);
            if (ImGui::Selectable(label.c_str())) {
                setSource(AdbFolder{.path = folder.path});
                done = true;
            }
        }
    }
    ImGui::EndChild();
    done = ImGui::Button("Cancel") || done;
    if (done) {
        phoneFolders_.clear();
        ImGui::CloseCurrentPopup();
    }
    ImGui::EndPopup();
}

void AppScreen::draw() {
    const ImGuiViewport* viewport = ImGui::GetMainViewport();
    ImGui::SetNextWindowPos(viewport->WorkPos);
    ImGui::SetNextWindowSize(viewport->WorkSize);
    // Scrolls when the list of photos that failed is long.
    ImGui::Begin("Main", nullptr,
                 ImGuiWindowFlags_NoTitleBar | ImGuiWindowFlags_NoResize | ImGuiWindowFlags_NoMove |
                     ImGuiWindowFlags_NoCollapse | ImGuiWindowFlags_NoSavedSettings);
    ImGui::PushTextWrapPos(0.0F);
    const bool busy = running_.valid();
    ImGui::BeginDisabled(busy);
    drawSourceButtons();
    ImGui::Spacing();
    drawOutputFolder();
    ImGui::Spacing();
    ImGui::SliderFloat("Grey Point", &greyPercent_, static_cast<float>(DevelopRequest::kMinGreyPoint * 100.0),
                       static_cast<float>(DevelopRequest::kMaxGreyPoint * 100.0), "%.3g%%",
                       ImGuiSliderFlags_Logarithmic | ImGuiSliderFlags_AlwaysClamp);
    ImGui::BeginDisabled(!source_);
    if (ImGui::Button("Process")) {
        process();
    }
    ImGui::EndDisabled();
    ImGui::EndDisabled();
    ImGui::SameLine();
    ImGui::BeginDisabled(!busy || stop_.stop_requested());
    if (ImGui::Button("Stop")) {
        stop_.request_stop();
        setStatus("Stopping");
    }
    ImGui::EndDisabled();
    ImGui::Spacing();
    {
        const std::scoped_lock lock(statusMutex_);
        ImGui::TextUnformatted(status_.c_str());
    }
    ImGui::PopTextWrapPos();
    drawPhoneFolders();
    ImGui::End();
}

} // namespace tenbitrec::engine::desktop
