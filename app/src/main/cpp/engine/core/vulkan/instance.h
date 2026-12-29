#pragma once

#include "core/error.h"
#include "core/vulkan/vulkan_api.h"

namespace tenbitrec::engine {

// The Vulkan instance. Debug builds turn on the validation layer and log its messages.
class Instance {
public:
    static Result<Instance> create();

    Instance(Instance&& other) noexcept;
    Instance& operator=(Instance&& other) noexcept;
    Instance(const Instance&) = delete;
    Instance& operator=(const Instance&) = delete;
    ~Instance();

    VkInstance get() const { return instance_; }

private:
    explicit Instance(VkInstance instance) : instance_(instance) {}

    VkInstance instance_ = VK_NULL_HANDLE;
    VkDebugUtilsMessengerEXT messenger_ = VK_NULL_HANDLE;
};

} // namespace tenbitrec::engine
