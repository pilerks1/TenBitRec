#pragma once

#include <memory>
#include <utility>

#include "core/error.h"
#include "core/vulkan/device.h"
#include "core/vulkan/instance.h"

namespace tenbitrec::engine {

// The Vulkan instance and its device. The developer and every photo buffer share it, so it goes last,
// whichever of them that is.
class Gpu {
public:
    static Result<std::shared_ptr<const Gpu>> create() {
        auto instance = Instance::create();
        if (!instance) {
            return std::unexpected(instance.error());
        }
        auto device = Device::create(instance->get());
        if (!device) {
            return std::unexpected(device.error());
        }
        return std::make_shared<const Gpu>(std::move(*instance), std::move(*device));
    }
    Gpu(Instance instance, Device device) // for create()
        : instance_(std::move(instance)), device_(std::move(device)) {}

    VkInstance instance() const { return instance_.get(); }
    const Device& device() const { return device_; }

private:
    Instance instance_;
    Device device_; // destroyed before the instance
};

} // namespace tenbitrec::engine
