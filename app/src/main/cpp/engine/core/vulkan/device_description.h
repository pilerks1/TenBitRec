#pragma once

#include <array>
#include <cstdint>
#include <optional>
#include <string>
#include <vector>

#include "core/error.h"

namespace tenbitrec::engine {

// What the GPU driver reports. Versions, flags and enums keep their Vulkan values. An empty optional means
// the driver has neither the Vulkan version nor the extension that reports the value.

struct GpuIdentity {
    std::string name;
    std::uint32_t vendorId = 0;
    std::uint32_t deviceId = 0;
    std::uint32_t deviceType = 0;
    std::uint32_t loaderVersion = 0;
    std::uint32_t apiVersion = 0;
    std::uint32_t driverVersion = 0;
    std::optional<std::string> driverName;
    std::optional<std::string> driverInfo;
    std::optional<std::string> conformanceVersion;
};

struct ComputeLimits {
    std::uint32_t sharedMemoryBytes = 0;
    std::uint32_t workGroupInvocations = 0;
    std::array<std::uint32_t, 3> workGroupSize{};
    std::array<std::uint32_t, 3> workGroupCount{};
    std::optional<std::uint32_t> subgroupSize;
    std::optional<std::uint32_t> subgroupStages;
    std::optional<std::uint32_t> subgroupOperations;
    std::optional<std::uint32_t> minSubgroupSize;
    std::optional<std::uint32_t> maxSubgroupSize;
    std::uint32_t pushConstantBytes = 0;
    std::uint32_t storageBufferRange = 0;
    std::uint64_t storageBufferAlignment = 0;
    std::uint32_t storageBuffersPerStage = 0;
    std::uint32_t storageImagesPerStage = 0;
    std::uint32_t sampledImagesPerStage = 0;
    std::uint32_t imageDimension2D = 0;
    std::optional<std::uint64_t> maxBufferBytes;
    std::optional<std::uint64_t> maxAllocationBytes;
    std::uint32_t allocationCount = 0;
    bool timestamps = false;
    float timestampPeriodNanos = 0;
};

struct CooperativeMatrixType {
    std::array<std::uint32_t, 3> size{};       // M, N, K
    std::array<std::uint32_t, 4> components{}; // VkComponentTypeKHR of A, B, C and the result
};

struct GpuFeatures {
    std::optional<bool> storageBuffer16Bit;
    std::optional<bool> float16;
    std::optional<bool> timelineSemaphore;
    std::optional<bool> storageBuffer8Bit;
    bool int16 = false;
    std::optional<bool> int8;
    std::optional<bool> subgroupSizeControl;
    std::optional<bool> integerDotProduct;
    std::optional<bool> fastDotProduct8BitSigned;
    std::optional<bool> fastDotProduct8BitUnsigned;
    std::optional<bool> fastDotProduct8BitMixed;
    std::optional<bool> fastDotProduct4x8BitPackedSigned;
    std::optional<bool> fastDotProduct4x8BitPackedUnsigned;
    std::optional<bool> fastDotProduct4x8BitPackedMixed;
    std::optional<bool> cooperativeMatrix;
    std::vector<CooperativeMatrixType> cooperativeMatrixTypes;
    std::optional<bool> samplerYcbcrConversion;
};

struct QueueFamily {
    std::uint32_t flags = 0;
    std::uint32_t count = 0;
    std::uint32_t timestampBits = 0;
};

struct FormatSupport {
    std::string name;
    std::uint32_t features = 0; // for optimally tiled images
};

struct MemoryHeap {
    std::uint64_t bytes = 0;
    std::uint32_t flags = 0;
    std::optional<std::uint64_t> budgetBytes;
    std::optional<std::uint64_t> usedBytes;
};

struct MemoryType {
    std::uint32_t heap = 0;
    std::uint32_t properties = 0;
};

struct DeviceExtension {
    std::string name;
    std::uint32_t version = 0;
};

struct DeviceDescription {
    std::optional<std::string> missingBaseline; // the first missing part; empty when the engine can run
    GpuIdentity identity;
    ComputeLimits limits;
    GpuFeatures features;
    std::vector<QueueFamily> queueFamilies;
    std::vector<FormatSupport> formats;
    std::vector<MemoryHeap> heaps;
    std::vector<MemoryType> memoryTypes;
    std::vector<DeviceExtension> extensions;
};

// Describes the GPU the engine uses, or the first one when none meets the baseline. Creates no logical
// device. Must not run beside an Engine, for the same reason as testPipelines().
Result<DeviceDescription> describeDevice();

} // namespace tenbitrec::engine
