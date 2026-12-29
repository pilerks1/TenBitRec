#include "renderdoc_capture.h"

#include <windows.h>

#include "third_party/renderdoc_app.h"

namespace tenbitrec::engine::desktop {

std::optional<RenderDocCapture> RenderDocCapture::attach() {
    const HMODULE library = GetModuleHandleW(L"renderdoc.dll"); // loaded only by RenderDoc itself
    if (library == nullptr) {
        return std::nullopt;
    }
    const auto getApi = reinterpret_cast<pRENDERDOC_GetAPI>(
        reinterpret_cast<void*>(GetProcAddress(library, "RENDERDOC_GetAPI")));
    void* api = nullptr;
    if (getApi == nullptr || getApi(eRENDERDOC_API_Version_1_6_0, &api) != 1) {
        return std::nullopt;
    }
    return RenderDocCapture(static_cast<RENDERDOC_API_1_7_0*>(api));
}

// Naming the Vulkan instance keeps RenderDoc from picking the window's Direct3D device instead.
void RenderDocCapture::start(void* vulkanInstance) const {
    api_->StartFrameCapture(RENDERDOC_DEVICEPOINTER_FROM_VKINSTANCE(vulkanInstance), nullptr);
}

void RenderDocCapture::end(void* vulkanInstance) const {
    api_->EndFrameCapture(RENDERDOC_DEVICEPOINTER_FROM_VKINSTANCE(vulkanInstance), nullptr);
}

} // namespace tenbitrec::engine::desktop
