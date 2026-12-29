#pragma once

#include <optional>

struct RENDERDOC_API_1_7_0;

namespace tenbitrec::engine::desktop {

// Captures one photo's GPU work. RenderDoc normally captures from one presented frame to the next, but
// the engine never presents one.
class RenderDocCapture {
public:
    // Empty unless the app was launched from RenderDoc.
    static std::optional<RenderDocCapture> attach();

    void start(void* vulkanInstance) const;
    void end(void* vulkanInstance) const;

private:
    explicit RenderDocCapture(RENDERDOC_API_1_7_0* api) : api_(api) {}

    RENDERDOC_API_1_7_0* api_; // owned by RenderDoc
};

} // namespace tenbitrec::engine::desktop
