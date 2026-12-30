#include "core/vulkan/instance.h"

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <utility>
#include <vector>

#include "core/log.h"

namespace tenbitrec::engine {
namespace {

#ifdef ENGINE_DEBUG
constexpr bool kDebugBuild = true;
#else
constexpr bool kDebugBuild = false;
#endif
constexpr const char* kValidationLayer = "VK_LAYER_KHRONOS_validation";

VKAPI_ATTR VkBool32 VKAPI_CALL logValidationMessage(VkDebugUtilsMessageSeverityFlagBitsEXT /*severity*/,
                                                    VkDebugUtilsMessageTypeFlagsEXT /*types*/,
                                                    const VkDebugUtilsMessengerCallbackDataEXT* data,
                                                    void* /*userData*/) {
    logMessage(std::string("Vulkan validation: ") + data->pMessage);
    return VK_FALSE;
}

bool hasValidationLayer() {
    std::uint32_t count = 0;
    vkEnumerateInstanceLayerProperties(&count, nullptr);
    std::vector<VkLayerProperties> layers(count);
    vkEnumerateInstanceLayerProperties(&count, layers.data());
    return std::ranges::any_of(layers, [](const VkLayerProperties& layer) {
        return std::strcmp(static_cast<const char*>(layer.layerName), kValidationLayer) == 0;
    });
}

} // namespace

Result<Instance> Instance::create(InstanceVersion version) {
    if (volkInitialize() != VK_SUCCESS || volkGetInstanceVersion() < VK_API_VERSION_1_1) {
        return fail(ErrorCode::GpuUnavailable, "Vulkan 1.1 is not installed. Update the graphics driver");
    }
    const VkApplicationInfo application{
        .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
        .pApplicationName = "TenBitRec",
        .pEngineName = "TenBitRec engine",
        .apiVersion = version == InstanceVersion::Highest ? volkGetInstanceVersion() : VK_API_VERSION_1_1};
    VkInstanceCreateInfo info{.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
                              .pApplicationInfo = &application};

    const char* debugUtils = VK_EXT_DEBUG_UTILS_EXTENSION_NAME;
    const bool validate = kDebugBuild && hasValidationLayer();
    if (validate) {
        info.enabledLayerCount = 1;
        info.ppEnabledLayerNames = &kValidationLayer;
        info.enabledExtensionCount = 1;
        info.ppEnabledExtensionNames = &debugUtils;
    } else if (kDebugBuild) {
        logMessage("The Vulkan validation layer is not installed, so nothing is validated");
    }

    VkInstance handle = VK_NULL_HANDLE;
    if (const VkResult result = vkCreateInstance(&info, nullptr, &handle); result != VK_SUCCESS) {
        return failVulkan(result, "creating the Vulkan instance");
    }
    volkLoadInstance(handle);
    Instance instance(handle);
    if (validate) {
        const VkDebugUtilsMessengerCreateInfoEXT messenger{
            .sType = VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CREATE_INFO_EXT,
            .messageSeverity = VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT |
                               VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT,
            .messageType =
                VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT | VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT,
            .pfnUserCallback = logValidationMessage};
        vkCreateDebugUtilsMessengerEXT(handle, &messenger, nullptr, &instance.messenger_);
    }
    return instance;
}

Instance::Instance(Instance&& other) noexcept
    : instance_(std::exchange(other.instance_, VK_NULL_HANDLE)),
      messenger_(std::exchange(other.messenger_, VK_NULL_HANDLE)) {}

Instance& Instance::operator=(Instance&& other) noexcept {
    std::swap(instance_, other.instance_);
    std::swap(messenger_, other.messenger_);
    return *this;
}

Instance::~Instance() {
    if (messenger_ != VK_NULL_HANDLE) {
        vkDestroyDebugUtilsMessengerEXT(instance_, messenger_, nullptr);
    }
    if (instance_ != VK_NULL_HANDLE) {
        vkDestroyInstance(instance_, nullptr);
    }
}

} // namespace tenbitrec::engine
