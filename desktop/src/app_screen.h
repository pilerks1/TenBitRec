#pragma once

#include <windows.h>

#include <filesystem>
#include <functional>
#include <future>
#include <memory>
#include <mutex>
#include <optional>
#include <stop_token>
#include <string>
#include <vector>

#include "core/contract/develop_request.h"
#include "core/engine.h"
#include "phone_source.h"
#include "photo_batch.h"

namespace tenbitrec::engine::desktop {

// The window's contents and the one task that may run behind them.
class AppScreen {
public:
    // Posted to the window when the task is done. The window answers with takeFinishedWork().
    static constexpr UINT kWorkFinished = WM_APP;

    explicit AppScreen(HWND window) : window_(window) {}
    AppScreen(const AppScreen&) = delete;
    AppScreen& operator=(const AppScreen&) = delete;
    AppScreen(AppScreen&&) = delete;
    AppScreen& operator=(AppScreen&&) = delete;
    // Stops a copy from the phone and leaves out a folder's remaining photos. The photo being developed is
    // finished and saved.
    ~AppScreen() { stop_.request_stop(); }

    void draw();
    void takeFinishedWork();

private:
    // Only wakes the window, so that a new status is drawn.
    static constexpr UINT kStatusChanged = WM_APP + 1;
    // What a task leaves to do on the window's thread.
    using Finish = std::function<void()>;

    void drawSourceButtons();
    void drawOutputFolder();
    void drawPhoneFolders();
    void setStatus(std::string status); // from any thread
    void setSource(PhotoSource source);
    void fetchLatest();
    void listFolders();
    void process();
    Finish develop(const PhotoSource& source, const BatchOptions& options, const std::stop_token& stop);
    template <typename Work>
    void start(std::string status, Work work);

    HWND window_;
    std::unique_ptr<Engine> engine_; // created by the first photo, then used only by the running task
    std::optional<PhotoSource> source_;
    std::filesystem::path outputFolder_;    // empty for the default
    std::vector<PhoneFolder> phoneFolders_; // not empty while the user picks one
    float greyPercent_ = static_cast<float>(DevelopRequest::kDefaultGreyPoint * 100.0);
    std::mutex statusMutex_;
    std::string status_; // guarded by statusMutex_
    std::stop_source stop_;
    std::future<Finish> running_; // last, so it finishes before everything it uses goes
};

} // namespace tenbitrec::engine::desktop
