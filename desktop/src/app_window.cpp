#include "app_window.h"

#include <windows.h>

#include <imgui.h>
#include <imgui_impl_dx11.h>
#include <imgui_impl_win32.h>

#include <array>
#include <filesystem>
#include <string>

#include "app_screen.h"
#include "com_session.h"
#include "d3d11_surface.h"

// Declared by the application, as imgui_impl_win32.h asks.
extern IMGUI_IMPL_API LRESULT ImGui_ImplWin32_WndProcHandler(HWND window, UINT message, WPARAM wParam,
                                                             LPARAM lParam);

namespace tenbitrec::engine::desktop {
namespace {

constexpr wchar_t kWindowClass[] = L"TenBitRecDesktop";

// What messages act on. The window holds a pointer to it.
struct WindowState {
    D3d11Surface& surface;
    AppScreen& screen;
};

void scaleStyle(float scale) {
    ImGuiStyle style;
    ImGui::StyleColorsDark(&style);
    style.ScaleAllSizes(scale);
    style.FontScaleDpi = scale;
    ImGui::GetStyle() = style;
}

// The window moved to a screen with another scale. Windows suggests its new place and size.
void changeDpi(HWND window, UINT dpi, const RECT& suggested) {
    SetWindowPos(window, nullptr, suggested.left, suggested.top, suggested.right - suggested.left,
                 suggested.bottom - suggested.top, SWP_NOZORDER | SWP_NOACTIVATE);
    scaleStyle(static_cast<float>(dpi) / USER_DEFAULT_SCREEN_DPI);
}

// Everything is handled here and not in the app's own loop, because Windows runs a loop of its own while
// the user drags or resizes the window.
LRESULT CALLBACK handleMessage(HWND window, UINT message, WPARAM wParam, LPARAM lParam) {
    const auto* state = reinterpret_cast<const WindowState*>(GetWindowLongPtrW(window, GWLP_USERDATA));
    if (state == nullptr) {
        return DefWindowProcW(window, message, wParam, lParam);
    }
    if (ImGui_ImplWin32_WndProcHandler(window, message, wParam, lParam) != 0) {
        return 1;
    }
    switch (message) {
    case WM_SIZE:
        if (wParam != SIZE_MINIMIZED) {
            state->surface.resize(LOWORD(lParam), HIWORD(lParam));
        }
        return 0;
    case WM_DPICHANGED:
        changeDpi(window, HIWORD(wParam), *reinterpret_cast<const RECT*>(lParam));
        return 0;
    case AppScreen::kWorkFinished:
        state->screen.takeFinishedWork();
        return 0;
    case WM_DESTROY:
        PostQuitMessage(0);
        return 0;
    default:
        return DefWindowProcW(window, message, wParam, lParam);
    }
}

HWND createWindow() {
    const HINSTANCE instance = GetModuleHandleW(nullptr);
    const WNDCLASSEXW windowClass{.cbSize = sizeof(WNDCLASSEXW),
                                  .lpfnWndProc = handleMessage,
                                  .hInstance = instance,
                                  .hCursor = LoadCursorW(nullptr, IDC_ARROW),
                                  .lpszClassName = kWindowClass};
    RegisterClassExW(&windowClass);
    const int dpi = static_cast<int>(GetDpiForSystem());
    return CreateWindowExW(0, kWindowClass, L"TenBitRec Desktop", WS_OVERLAPPEDWINDOW, CW_USEDEFAULT,
                           CW_USEDEFAULT, MulDiv(720, dpi, USER_DEFAULT_SCREEN_DPI),
                           MulDiv(360, dpi, USER_DEFAULT_SCREEN_DPI), nullptr, nullptr, instance, nullptr);
}

// Dear ImGui with its two backends, for as long as the window exists.
class ImGuiSession {
public:
    ImGuiSession(HWND window, const D3d11Surface& surface) {
        ImGui::CreateContext();
        ImGui::GetIO().IniFilename = nullptr; // no settings file beside the program
        scaleStyle(ImGui_ImplWin32_GetDpiScaleForHwnd(window));
        // Segoe UI has more letters than the built-in font, for file names. It ships with every Windows.
        std::array<wchar_t, MAX_PATH> windows{};
        GetWindowsDirectoryW(windows.data(), static_cast<UINT>(windows.size()));
        const auto font = std::filesystem::path(windows.data()) / "Fonts" / "segoeui.ttf";
        if (std::filesystem::exists(font)) {
            ImGui::GetIO().Fonts->AddFontFromFileTTF(font.string().c_str(), 17.0F);
        }
        ImGui_ImplWin32_Init(window);
        ImGui_ImplDX11_Init(surface.device(), surface.context());
    }
    ImGuiSession(const ImGuiSession&) = delete;
    ImGuiSession& operator=(const ImGuiSession&) = delete;
    ImGuiSession(ImGuiSession&&) = delete;
    ImGuiSession& operator=(ImGuiSession&&) = delete;
    ~ImGuiSession() {
        ImGui_ImplDX11_Shutdown();
        ImGui_ImplWin32_Shutdown();
        ImGui::DestroyContext();
    }
};

// False when Direct3D stopped working.
bool drawFrame(D3d11Surface& surface, AppScreen& screen) {
    ImGui_ImplDX11_NewFrame();
    ImGui_ImplWin32_NewFrame();
    ImGui::NewFrame();
    screen.draw();
    ImGui::Render();
    surface.beginFrame();
    ImGui_ImplDX11_RenderDrawData(ImGui::GetDrawData());
    return surface.present();
}

enum class Messages { None, Handled, Quit };

Messages handleMessages() {
    auto result = Messages::None;
    MSG message{};
    while (PeekMessageW(&message, nullptr, 0, 0, PM_REMOVE) != 0) {
        if (message.message == WM_QUIT) {
            return Messages::Quit;
        }
        TranslateMessage(&message);
        DispatchMessageW(&message);
        result = Messages::Handled;
    }
    return result;
}

// Draws until the window closes. False when Direct3D stopped working.
bool runLoop(D3d11Surface& surface, AppScreen& screen) {
    // Dear ImGui needs a few frames to settle after each event. Between events the app sleeps.
    constexpr int kFramesPerEvent = 3;
    int framesLeft = kFramesPerEvent;
    while (true) {
        if (framesLeft == 0) {
            WaitMessage();
        }
        const Messages messages = handleMessages();
        if (messages == Messages::Quit) {
            return true;
        }
        if (messages == Messages::Handled) {
            framesLeft = kFramesPerEvent;
        }
        if (framesLeft > 0) {
            if (!drawFrame(surface, screen)) {
                return false;
            }
            --framesLeft;
        }
    }
}

int failWindow(const wchar_t* message) {
    MessageBoxW(nullptr, message, L"TenBitRec Desktop", MB_ICONERROR);
    return 1;
}

} // namespace

int runAppWindow() {
    const ComSession com;
    const HWND window = createWindow();
    if (window == nullptr) {
        return failWindow(L"The window can't be created");
    }
    const auto surface = D3d11Surface::create(window);
    if (surface == nullptr) {
        return failWindow(L"The window can't be shown because Direct3D 11 isn't available");
    }
    const ImGuiSession session(window, *surface);
    AppScreen screen(window);
    WindowState state{.surface = *surface, .screen = screen};
    SetWindowLongPtrW(window, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(&state));
    ShowWindow(window, SW_SHOWDEFAULT);
    const bool closed = runLoop(*surface, screen);
    SetWindowLongPtrW(window, GWLP_USERDATA, 0); // the state ends here, before the window may
    return closed ? 0 : failWindow(L"The graphics driver was reset. Start the app again");
}

} // namespace tenbitrec::engine::desktop
