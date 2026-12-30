#include "core/vulkan/device_capabilities.h"

#include <algorithm>

#include "core/vulkan/device_selection.h"

namespace tenbitrec::engine {
namespace {

std::vector<CooperativeMatrixType> readCooperativeMatrixTypes(VkPhysicalDevice device) {
    if (vkGetPhysicalDeviceCooperativeMatrixPropertiesKHR == nullptr) {
        return {};
    }
    std::uint32_t count = 0;
    vkGetPhysicalDeviceCooperativeMatrixPropertiesKHR(device, &count, nullptr);
    std::vector<VkCooperativeMatrixPropertiesKHR> reported(
        count, {.sType = VK_STRUCTURE_TYPE_COOPERATIVE_MATRIX_PROPERTIES_KHR, .scope = VK_SCOPE_DEVICE_KHR});
    vkGetPhysicalDeviceCooperativeMatrixPropertiesKHR(device, &count, reported.data());
    reported.resize(count);
    std::vector<CooperativeMatrixType> types;
    types.reserve(reported.size());
    for (const auto& type : reported) {
        types.push_back(
            {.size = {type.MSize, type.NSize, type.KSize},
             .components = {static_cast<std::uint32_t>(type.AType), static_cast<std::uint32_t>(type.BType),
                            static_cast<std::uint32_t>(type.CType),
                            static_cast<std::uint32_t>(type.ResultType)}});
    }
    return types;
}

void readIntegerDotProduct(const DeviceQuery& query, GpuFeatures& features) {
    VkPhysicalDeviceShaderIntegerDotProductProperties dotProduct{};
    VkPhysicalDeviceProperties2 properties{.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};
    chain(properties.pNext, dotProduct,
          VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_INTEGER_DOT_PRODUCT_PROPERTIES);
    vkGetPhysicalDeviceProperties2(query.device, &properties);
    features.fastDotProduct8BitSigned = dotProduct.integerDotProduct8BitSignedAccelerated == VK_TRUE;
    features.fastDotProduct8BitUnsigned = dotProduct.integerDotProduct8BitUnsignedAccelerated == VK_TRUE;
    features.fastDotProduct8BitMixed = dotProduct.integerDotProduct8BitMixedSignednessAccelerated == VK_TRUE;
    features.fastDotProduct4x8BitPackedSigned =
        dotProduct.integerDotProduct4x8BitPackedSignedAccelerated == VK_TRUE;
    features.fastDotProduct4x8BitPackedUnsigned =
        dotProduct.integerDotProduct4x8BitPackedUnsignedAccelerated == VK_TRUE;
    features.fastDotProduct4x8BitPackedMixed =
        dotProduct.integerDotProduct4x8BitPackedMixedSignednessAccelerated == VK_TRUE;
}

} // namespace

bool DeviceQuery::supports(std::uint32_t coreVersion, const char* extension) const {
    return version >= coreVersion || (version >= VK_API_VERSION_1_1 && hasExtension(extensions, extension));
}

ComputeLimits readComputeLimits(const DeviceQuery& query) {
    VkPhysicalDeviceProperties2 properties{.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};
    VkPhysicalDeviceSubgroupProperties subgroup{};
    VkPhysicalDeviceMaintenance3Properties maintenance3{};
    VkPhysicalDeviceMaintenance4Properties maintenance4{};
    VkPhysicalDeviceSubgroupSizeControlProperties subgroupSizes{};
    const bool hasCore11 = query.version >= VK_API_VERSION_1_1;
    const bool hasMaintenance4 = query.supports(VK_API_VERSION_1_3, VK_KHR_MAINTENANCE_4_EXTENSION_NAME);
    const bool hasSubgroupSizes =
        query.supports(VK_API_VERSION_1_3, VK_EXT_SUBGROUP_SIZE_CONTROL_EXTENSION_NAME);
    if (hasMaintenance4) {
        chain(properties.pNext, maintenance4, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MAINTENANCE_4_PROPERTIES);
    }
    if (hasSubgroupSizes) {
        chain(properties.pNext, subgroupSizes,
              VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_SIZE_CONTROL_PROPERTIES);
    }
    if (hasCore11) {
        chain(properties.pNext, subgroup, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES);
        chain(properties.pNext, maintenance3, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MAINTENANCE_3_PROPERTIES);
        vkGetPhysicalDeviceProperties2(query.device, &properties);
    } else {
        vkGetPhysicalDeviceProperties(query.device, &properties.properties);
    }

    const VkPhysicalDeviceLimits& reported = properties.properties.limits;
    ComputeLimits limits{
        .sharedMemoryBytes = reported.maxComputeSharedMemorySize,
        .workGroupInvocations = reported.maxComputeWorkGroupInvocations,
        .pushConstantBytes = reported.maxPushConstantsSize,
        .storageBufferRange = reported.maxStorageBufferRange,
        .storageBufferAlignment = reported.minStorageBufferOffsetAlignment,
        .storageBuffersPerStage = reported.maxPerStageDescriptorStorageBuffers,
        .storageImagesPerStage = reported.maxPerStageDescriptorStorageImages,
        .sampledImagesPerStage = reported.maxPerStageDescriptorSampledImages,
        .imageDimension2D = reported.maxImageDimension2D,
        .allocationCount = reported.maxMemoryAllocationCount,
        .timestamps = reported.timestampComputeAndGraphics == VK_TRUE,
        .timestampPeriodNanos = reported.timestampPeriod,
    };
    std::ranges::copy(reported.maxComputeWorkGroupSize, limits.workGroupSize.begin());
    std::ranges::copy(reported.maxComputeWorkGroupCount, limits.workGroupCount.begin());
    if (hasCore11) {
        limits.subgroupSize = subgroup.subgroupSize;
        limits.subgroupStages = subgroup.supportedStages;
        limits.subgroupOperations = subgroup.supportedOperations;
        limits.maxAllocationBytes = maintenance3.maxMemoryAllocationSize;
    }
    if (hasSubgroupSizes) {
        limits.minSubgroupSize = subgroupSizes.minSubgroupSize;
        limits.maxSubgroupSize = subgroupSizes.maxSubgroupSize;
    }
    if (hasMaintenance4) {
        limits.maxBufferBytes = maintenance4.maxBufferSize;
    }
    return limits;
}

GpuFeatures readFeatures(const DeviceQuery& query) {
    if (query.version < VK_API_VERSION_1_1) {
        VkPhysicalDeviceFeatures core{};
        vkGetPhysicalDeviceFeatures(query.device, &core);
        return {.int16 = core.shaderInt16 == VK_TRUE};
    }
    VkPhysicalDeviceFeatures2 reported{.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};
    // Adds a struct when it may be read, and says whether it was.
    const auto request = [&](auto& added, VkStructureType type, std::uint32_t version,
                             const char* extension) {
        const bool supported = query.supports(version, extension);
        if (supported) {
            chain(reported.pNext, added, type);
        }
        return supported;
    };
    VkPhysicalDevice16BitStorageFeatures storage16{};
    VkPhysicalDeviceSamplerYcbcrConversionFeatures ycbcr{};
    VkPhysicalDeviceShaderFloat16Int8Features arithmetic{};
    VkPhysicalDeviceTimelineSemaphoreFeatures timeline{};
    VkPhysicalDevice8BitStorageFeatures storage8{};
    VkPhysicalDeviceSubgroupSizeControlFeatures subgroupSizes{};
    VkPhysicalDeviceShaderIntegerDotProductFeatures dotProduct{};
    VkPhysicalDeviceCooperativeMatrixFeaturesKHR cooperativeMatrix{};
    chain(reported.pNext, storage16, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_16BIT_STORAGE_FEATURES);
    chain(reported.pNext, ycbcr, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SAMPLER_YCBCR_CONVERSION_FEATURES);
    const bool hasArithmetic =
        request(arithmetic, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_FLOAT16_INT8_FEATURES,
                VK_API_VERSION_1_2, VK_KHR_SHADER_FLOAT16_INT8_EXTENSION_NAME);
    const bool hasTimeline = request(timeline, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_TIMELINE_SEMAPHORE_FEATURES,
                                     VK_API_VERSION_1_2, VK_KHR_TIMELINE_SEMAPHORE_EXTENSION_NAME);
    const bool hasStorage8 = request(storage8, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_8BIT_STORAGE_FEATURES,
                                     VK_API_VERSION_1_2, VK_KHR_8BIT_STORAGE_EXTENSION_NAME);
    const bool hasSubgroupSizes =
        request(subgroupSizes, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_SIZE_CONTROL_FEATURES,
                VK_API_VERSION_1_3, VK_EXT_SUBGROUP_SIZE_CONTROL_EXTENSION_NAME);
    const bool hasDotProduct =
        request(dotProduct, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_INTEGER_DOT_PRODUCT_FEATURES,
                VK_API_VERSION_1_3, VK_KHR_SHADER_INTEGER_DOT_PRODUCT_EXTENSION_NAME);
    const bool hasCooperativeMatrix =
        hasExtension(query.extensions, VK_KHR_COOPERATIVE_MATRIX_EXTENSION_NAME);
    if (hasCooperativeMatrix) {
        chain(reported.pNext, cooperativeMatrix,
              VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_COOPERATIVE_MATRIX_FEATURES_KHR);
    }
    vkGetPhysicalDeviceFeatures2(query.device, &reported);

    GpuFeatures features{
        .storageBuffer16Bit = storage16.storageBuffer16BitAccess == VK_TRUE,
        .int16 = reported.features.shaderInt16 == VK_TRUE,
        .samplerYcbcrConversion = ycbcr.samplerYcbcrConversion == VK_TRUE,
    };
    if (hasArithmetic) {
        features.float16 = arithmetic.shaderFloat16 == VK_TRUE;
        features.int8 = arithmetic.shaderInt8 == VK_TRUE;
    }
    if (hasTimeline) {
        features.timelineSemaphore = timeline.timelineSemaphore == VK_TRUE;
    }
    if (hasStorage8) {
        features.storageBuffer8Bit = storage8.storageBuffer8BitAccess == VK_TRUE;
    }
    if (hasSubgroupSizes) {
        features.subgroupSizeControl = subgroupSizes.subgroupSizeControl == VK_TRUE;
    }
    if (hasDotProduct) {
        features.integerDotProduct = dotProduct.shaderIntegerDotProduct == VK_TRUE;
        readIntegerDotProduct(query, features);
    }
    if (hasCooperativeMatrix) {
        features.cooperativeMatrix = cooperativeMatrix.cooperativeMatrix == VK_TRUE;
        features.cooperativeMatrixTypes = readCooperativeMatrixTypes(query.device);
    }
    return features;
}

} // namespace tenbitrec::engine
