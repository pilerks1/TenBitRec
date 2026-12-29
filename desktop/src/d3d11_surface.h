#pragma once

#include <windows.h>

#include <d3d11.h>
#include <wrl/client.h>

#include <memory>

namespace tenbitrec::engine::desktop {

// What Dear ImGui draws on. It is separate from the engine's Vulkan device, so the window can't affect
// how photos are developed.
class D3d11Surface {
public:
    // Draws in software when the PC has no Direct3D 11 GPU. Null when that fails too.
    static std::unique_ptr<D3d11Surface> create(HWND window);

    ID3D11Device* device() const { return device_.Get(); }
    ID3D11DeviceContext* context() const { return context_.Get(); }

    void resize(UINT width, UINT height);
    void beginFrame();
    // False when the driver was reset or removed. Nothing can be drawn on this surface any more.
    bool present();

private:
    void createTarget();

    Microsoft::WRL::ComPtr<ID3D11Device> device_;
    Microsoft::WRL::ComPtr<ID3D11DeviceContext> context_;
    Microsoft::WRL::ComPtr<IDXGISwapChain> swapChain_;
    Microsoft::WRL::ComPtr<ID3D11RenderTargetView> target_;
};

} // namespace tenbitrec::engine::desktop
