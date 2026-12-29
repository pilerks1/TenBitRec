#include "d3d11_surface.h"

#include <array>

namespace tenbitrec::engine::desktop {

std::unique_ptr<D3d11Surface> D3d11Surface::create(HWND window) {
    const DXGI_SWAP_CHAIN_DESC description{.BufferDesc = {.Format = DXGI_FORMAT_R8G8B8A8_UNORM},
                                           .SampleDesc = {.Count = 1},
                                           .BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT,
                                           .BufferCount = 2,
                                           .OutputWindow = window,
                                           .Windowed = TRUE,
                                           .SwapEffect = DXGI_SWAP_EFFECT_FLIP_DISCARD};
    auto surface = std::make_unique<D3d11Surface>();
    for (const D3D_DRIVER_TYPE driver : {D3D_DRIVER_TYPE_HARDWARE, D3D_DRIVER_TYPE_WARP}) {
        const HRESULT created = D3D11CreateDeviceAndSwapChain(
            nullptr, driver, nullptr, 0, nullptr, 0, D3D11_SDK_VERSION, &description, &surface->swapChain_,
            &surface->device_, nullptr, &surface->context_);
        if (SUCCEEDED(created)) {
            surface->createTarget();
            return surface;
        }
    }
    return nullptr;
}

void D3d11Surface::createTarget() {
    Microsoft::WRL::ComPtr<ID3D11Texture2D> backBuffer;
    if (SUCCEEDED(swapChain_->GetBuffer(0, IID_PPV_ARGS(&backBuffer)))) {
        device_->CreateRenderTargetView(backBuffer.Get(), nullptr, &target_);
    }
}

void D3d11Surface::resize(UINT width, UINT height) {
    target_.Reset(); // the swap chain can't resize while its buffer is in use
    swapChain_->ResizeBuffers(0, width, height, DXGI_FORMAT_UNKNOWN, 0);
    createTarget();
}

void D3d11Surface::beginFrame() {
    constexpr std::array kBlack{0.0F, 0.0F, 0.0F, 1.0F};
    context_->OMSetRenderTargets(1, target_.GetAddressOf(), nullptr);
    if (target_ != nullptr) {
        context_->ClearRenderTargetView(target_.Get(), kBlack.data());
    }
}

bool D3d11Surface::present() {
    const HRESULT result = swapChain_->Present(1, 0);
    return result != DXGI_ERROR_DEVICE_REMOVED && result != DXGI_ERROR_DEVICE_RESET;
}

} // namespace tenbitrec::engine::desktop
