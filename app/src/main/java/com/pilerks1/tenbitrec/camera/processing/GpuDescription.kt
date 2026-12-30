package com.pilerks1.tenbitrec.camera.processing

/**
 * What the GPU driver reports. Versions, flags, and enums keep their Vulkan values. Null means the driver has
 * neither the Vulkan version nor the extension that reports the value. Mirrors device_description.h.
 */
data class GpuDescription(
    /** The first part of the engine's baseline the GPU misses, or null when the engine can run. */
    val missingBaseline: String?,
    val identity: GpuIdentity,
    val limits: ComputeLimits,
    val features: GpuFeatures,
    val queueFamilies: List<QueueFamily>,
    val formats: List<FormatSupport>,
    val heaps: List<MemoryHeap>,
    val memoryTypes: List<MemoryType>,
    val extensions: List<DeviceExtension>
)

data class GpuIdentity(
    val name: String,
    val vendorId: Int,
    val deviceId: Int,
    val deviceType: Int,
    val loaderVersion: Int,
    val apiVersion: Int,
    val driverVersion: Int,
    val driverName: String?,
    val driverInfo: String?,
    val conformanceVersion: String?
)

data class ComputeLimits(
    val sharedMemoryBytes: Long,
    val workGroupInvocations: Long,
    val workGroupSize: List<Long>,
    val workGroupCount: List<Long>,
    val subgroupSize: Long?,
    val subgroupStages: Int?,
    val subgroupOperations: Int?,
    val minSubgroupSize: Long?,
    val maxSubgroupSize: Long?,
    val pushConstantBytes: Long,
    val storageBufferRange: Long,
    val storageBufferAlignment: Long,
    val storageBuffersPerStage: Long,
    val storageImagesPerStage: Long,
    val sampledImagesPerStage: Long,
    val imageDimension2D: Long,
    val maxBufferBytes: Long?,
    val maxAllocationBytes: Long?,
    val allocationCount: Long,
    val timestamps: Boolean,
    val timestampPeriodNanos: Float
)

data class GpuFeatures(
    val storageBuffer16Bit: Boolean?,
    val float16: Boolean?,
    val timelineSemaphore: Boolean?,
    val storageBuffer8Bit: Boolean?,
    val int16: Boolean,
    val int8: Boolean?,
    val subgroupSizeControl: Boolean?,
    val integerDotProduct: Boolean?,
    val fastDotProduct8BitSigned: Boolean?,
    val fastDotProduct8BitUnsigned: Boolean?,
    val fastDotProduct8BitMixed: Boolean?,
    val fastDotProduct4x8BitPackedSigned: Boolean?,
    val fastDotProduct4x8BitPackedUnsigned: Boolean?,
    val fastDotProduct4x8BitPackedMixed: Boolean?,
    val cooperativeMatrix: Boolean?,
    val cooperativeMatrixTypes: List<CooperativeMatrixType>,
    val samplerYcbcrConversion: Boolean?
)

/** [size] is M, N, K. [components] are the `VkComponentTypeKHR` of A, B, C, and the result. */
data class CooperativeMatrixType(val size: List<Long>, val components: List<Int>)

data class QueueFamily(val flags: Int, val count: Long, val timestampBits: Long)

data class FormatSupport(val name: String, val features: Int)

data class MemoryHeap(val bytes: Long, val flags: Int, val budgetBytes: Long?, val usedBytes: Long?)

data class MemoryType(val heap: Int, val properties: Int)

data class DeviceExtension(val name: String, val version: Long)

/** The result of building every shader pipeline, and the memory the engine's buffers use. */
data class PipelineTest(
    val buildMilliseconds: Long,
    val inputMemoryType: Int,
    val inputMemoryProperties: Int,
    val outputMemoryType: Int,
    val outputMemoryProperties: Int
)
