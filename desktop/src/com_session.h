#pragma once

#include <windows.h>

#include <objbase.h>

namespace tenbitrec::engine::desktop {

// COM on the current thread, which Windows' file dialogs and Explorer items need. May be nested.
class ComSession {
public:
    ComSession() : result_(CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE)) {}
    ComSession(const ComSession&) = delete;
    ComSession& operator=(const ComSession&) = delete;
    ComSession(ComSession&&) = delete;
    ComSession& operator=(ComSession&&) = delete;
    ~ComSession() {
        if (SUCCEEDED(result_)) {
            CoUninitialize();
        }
    }

private:
    HRESULT result_;
};

} // namespace tenbitrec::engine::desktop
