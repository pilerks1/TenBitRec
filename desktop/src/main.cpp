#include <windows.h>

#include <cstdio>
#include <exception>
#include <print>
#include <span>

#include "app_window.h"
#include "command_line.h"

namespace {

// Before Windows 11 24H2 a double-click still opens a console. It's ours alone when nothing else uses it.
void closeOwnConsole() {
    DWORD process = 0;
    if (GetConsoleProcessList(&process, 1) == 1) {
        FreeConsole();
    }
}

} // namespace

int main(int argumentCount, char** arguments) {
    using namespace tenbitrec::engine::desktop;
    SetConsoleOutputCP(CP_UTF8);
    try {
        if (argumentCount > 1) {
            return runCommandLine(std::span(arguments, static_cast<std::size_t>(argumentCount)).subspan(1));
        }
        closeOwnConsole();
        return runAppWindow();
    } catch (const std::exception& error) {
        std::println(stderr, "{}", error.what());
        if (argumentCount == 1) { // the window has no console
            MessageBoxA(nullptr, error.what(), "TenBitRec Desktop", MB_ICONERROR);
        }
        return 1;
    }
}
