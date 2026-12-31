package com.pilerks1.tenbitrec.data.compatibility

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import com.pilerks1.tenbitrec.camera.camera2.RawCamera
import com.pilerks1.tenbitrec.camera.processing.ComputeLimits
import com.pilerks1.tenbitrec.camera.processing.EngineResult
import com.pilerks1.tenbitrec.camera.processing.EngineStatus
import com.pilerks1.tenbitrec.camera.processing.GpuDescription
import com.pilerks1.tenbitrec.camera.processing.GpuFeatures
import com.pilerks1.tenbitrec.camera.processing.GpuIdentity
import com.pilerks1.tenbitrec.camera.processing.PipelineTest
import com.pilerks1.tenbitrec.camera.processing.RawPhotoMemory
import com.pilerks1.tenbitrec.camera.processing.RawPhotoQueue
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import kotlinx.coroutines.CancellationException
import java.util.Locale
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

/** The report's GPU tables, from the engine. Never opens the camera. */
class EngineReportCollector(
    private val context: Context,
    private val engine: RawProcessingEngine,
    private val reporter: ErrorReporter
) {
    /** [camera] is RAW mode's, for what its photos take in memory. */
    suspend fun collect(camera: RawCamera?): List<CompatibilityTable> = try {
        readTables() + listOfNotNull(camera?.let(::photoMemory))
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        reporter.report(IssueCode.ENGINE_UNAVAILABLE, "engineReport", error, notify = false)
        listOf(fields("Engine Support", "Status" to S.UNKNOWN.label))
    }

    fun crashed() = listOf(fields("Engine Support", "Status" to S.UNKNOWN.label,
        "Reason" to "The graphics driver crashed during the last check. Refresh to try again"))

    private suspend fun readTables(): List<CompatibilityTable> {
        val described = engine.describeDevice()
        val gpu = when (described) {
            is EngineResult.Success -> described.value
            is EngineResult.Failure -> {
                report("describeDevice", described)
                val status = if (described.isUnsupportedDevice) S.UNSUPPORTED else S.UNKNOWN
                return listOf(fields("Engine Support", "Status" to status.label, "Reason" to described.message), memory())
            }
        }
        val pipelines = if (gpu.missingBaseline == null) engine.testPipelines() else null
        if (pipelines is EngineResult.Failure && pipelines.status != EngineStatus.BUSY) report("testPipelines", pipelines)
        return listOfNotNull(support(gpu), identity(gpu.identity), limits(gpu.limits), queueFamilies(gpu),
            features(gpu.features), cooperativeMatrix(gpu.features), formats(gpu), memory(), heaps(gpu), memoryTypes(gpu),
            shaderTest(pipelines), extensions(gpu))
    }

    private fun report(operation: String, failure: EngineResult.Failure) {
        if (failure.isUnsupportedDevice) return
        reporter.report(IssueCode.ENGINE_UNAVAILABLE, operation,
            IllegalStateException("${failure.status}: ${failure.message}"), notify = false)
    }

    private fun support(gpu: GpuDescription) = if (gpu.missingBaseline == null) {
        fields("Engine Support", "Status" to S.SUPPORTED.label)
    } else {
        fields("Engine Support", "Status" to S.UNSUPPORTED.label, "Missing" to gpu.missingBaseline)
    }

    private fun identity(gpu: GpuIdentity): CompatibilityTable {
        val system = context.packageManager.systemAvailableFeatures.filter { it.name != null }.associate { it.name to it.version }
        return fields("GPU",
            "Name" to gpu.name,
            "Type" to VulkanFormatting.deviceType(gpu.deviceType),
            "Vendor ID" to hex(gpu.vendorId),
            "Device ID" to hex(gpu.deviceId),
            "Vulkan, Device" to VulkanFormatting.version(gpu.apiVersion),
            "Vulkan, Loader" to VulkanFormatting.version(gpu.loaderVersion),
            "Driver" to gpu.driverName,
            "Driver Version" to Integer.toUnsignedString(gpu.driverVersion),
            "Driver Details" to gpu.driverInfo?.trim(),
            "Conformance Version" to gpu.conformanceVersion,
            "Android Vulkan Level" to system[PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL],
            "Android Vulkan Compute" to system[PackageManager.FEATURE_VULKAN_HARDWARE_COMPUTE],
            // Packed as year, month, and day.
            "Android Vulkan Tests" to system[PackageManager.FEATURE_VULKAN_DEQP_LEVEL]
                ?.let { String.format(Locale.US, "%04d-%02d-%02d", it ushr 16, it ushr 8 and 0xFF, it and 0xFF) })
    }

    private fun limits(limits: ComputeLimits) = fields("Compute Limits",
        "Shared Memory" to bytes(limits.sharedMemoryBytes),
        "Workgroup Invocations" to limits.workGroupInvocations,
        "Workgroup Size" to limits.workGroupSize.joinToString(" × "),
        "Workgroup Count" to limits.workGroupCount.joinToString(" × "),
        "Subgroup Size" to limits.subgroupSize,
        "Subgroup Size Range" to limits.minSubgroupSize?.let { "$it to ${limits.maxSubgroupSize}" },
        "Subgroup Stages" to limits.subgroupStages?.let(VulkanFormatting::stages),
        "Subgroup Operations" to limits.subgroupOperations?.let(VulkanFormatting::subgroupOperations),
        "Push Constants" to bytes(limits.pushConstantBytes),
        "Storage Buffer Range" to bytes(limits.storageBufferRange),
        "Storage Buffer Alignment" to bytes(limits.storageBufferAlignment),
        "Storage Buffers per Stage" to limits.storageBuffersPerStage,
        "Storage Images per Stage" to limits.storageImagesPerStage,
        "Sampled Images per Stage" to limits.sampledImagesPerStage,
        "Largest Image" to "${limits.imageDimension2D} × ${limits.imageDimension2D}",
        "Largest Buffer" to limits.maxBufferBytes?.let(::bytes),
        "Largest Allocation" to limits.maxAllocationBytes?.let(::bytes),
        "Allocation Count" to limits.allocationCount,
        "Timestamps" to if (limits.timestamps) "Every ${limits.timestampPeriodNanos} ns" else S.UNSUPPORTED.label)

    private fun queueFamilies(gpu: GpuDescription) = CompatibilityTable("Queue Families",
        listOf("Queues", "Timestamp Bits", "Uses"),
        gpu.queueFamilies.map { listOf(it.count.toString(), it.timestampBits.toString(), VulkanFormatting.queues(it.flags)) })

    private fun features(features: GpuFeatures) = fields("Features",
        // Every Vulkan GPU has these two, so there is nothing to query.
        "32-bit Storage Buffers (Required)" to S.SUPPORTED.label,
        "32-bit Float Math (Required)" to S.SUPPORTED.label,
        "16-bit Storage Buffers (Required)" to support(features.storageBuffer16Bit),
        "16-bit Float Math (Required)" to support(features.float16),
        "Timeline Semaphores (Required)" to support(features.timelineSemaphore),
        "8-bit Storage Buffers" to support(features.storageBuffer8Bit),
        "16-bit Integers" to support(features.int16),
        "8-bit Integers" to support(features.int8),
        "Subgroup Size Control" to support(features.subgroupSizeControl),
        "Integer Dot Product" to support(features.integerDotProduct),
        "Fast 8-bit Dot Product, Signed" to support(features.fastDotProduct8BitSigned),
        "Fast 8-bit Dot Product, Unsigned" to support(features.fastDotProduct8BitUnsigned),
        "Fast 8-bit Dot Product, Mixed" to support(features.fastDotProduct8BitMixed),
        "Fast Packed Dot Product, Signed" to support(features.fastDotProduct4x8BitPackedSigned),
        "Fast Packed Dot Product, Unsigned" to support(features.fastDotProduct4x8BitPackedUnsigned),
        "Fast Packed Dot Product, Mixed" to support(features.fastDotProduct4x8BitPackedMixed),
        "Cooperative Matrix" to support(features.cooperativeMatrix),
        "Y'CbCr Conversion in Samplers" to support(features.samplerYcbcrConversion))

    private fun cooperativeMatrix(features: GpuFeatures) = features.cooperativeMatrixTypes.takeIf { it.isNotEmpty() }?.let { types ->
        CompatibilityTable("Cooperative Matrix Types", listOf("M × N × K", "A, B, C, Result"),
            types.map { listOf(it.size.joinToString(" × "), it.components.joinToString(transform = VulkanFormatting::component)) })
    }

    private fun formats(gpu: GpuDescription) = CompatibilityTable("Image Formats", listOf("Format", "Uses"),
        gpu.formats.map { listOf(it.name, VulkanFormatting.formatUses(it.features)) })

    private fun photoMemory(camera: RawCamera): CompatibilityTable {
        val limit = RawPhotoQueue.limitBytes(context)
        fun fitting(memory: RawPhotoMemory) = ((limit - memory.shared) / memory.perPhoto).coerceIn(1, Int.MAX_VALUE.toLong())
        val plain = RawPhotoMemory.of(camera, savesDng = false)
        val withDng = RawPhotoMemory.of(camera, savesDng = true)
        return fields("Photo Memory",
            "RAW Format" to camera.stream.format.displayName,
            "Limit for All Photos" to bytes(limit),
            "Shared by All Photos" to bytes(plain.shared),
            "Per Photo" to bytes(plain.perPhoto),
            "Per Photo with a DNG" to bytes(withDng.perPhoto),
            "Photos at Once" to fitting(plain),
            "Photos at Once with a DNG" to fitting(withDng),
            "Saved Shaders" to engine.pipelineCacheBytes().let { if (it > 0) bytes(it) else "None" })
    }

    private fun memory(): CompatibilityTable {
        val manager = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        return fields("Memory",
            "Total" to bytes(info.totalMem),
            "Available" to bytes(info.availMem),
            "Low Memory Below" to bytes(info.threshold),
            "Low-RAM Device" to if (manager.isLowRamDevice) "Yes" else "No")
    }

    private fun heaps(gpu: GpuDescription) = CompatibilityTable("GPU Memory Heaps", listOf("Heap", "Size", "Kind", "Budget", "Used"),
        gpu.heaps.mapIndexed { index, heap ->
            listOf(index.toString(), bytes(heap.bytes), VulkanFormatting.heap(heap.flags),
                heap.budgetBytes?.let(::bytes) ?: S.NOT_REPORTED.label, heap.usedBytes?.let(::bytes) ?: S.NOT_REPORTED.label)
        })

    private fun memoryTypes(gpu: GpuDescription) = CompatibilityTable("GPU Memory Types", listOf("Type", "Heap", "Properties"),
        gpu.memoryTypes.mapIndexed { index, type ->
            listOf(index.toString(), type.heap.toString(), VulkanFormatting.memory(type.properties))
        })

    private fun shaderTest(result: EngineResult<PipelineTest>?) = when (result) {
        null -> fields("Shader Test", "Status" to S.UNKNOWN.label, "Reason" to "The GPU isn't supported")
        // The engine reports a pipeline the driver refuses as an internal error; the rest means the test couldn't run.
        is EngineResult.Failure -> fields("Shader Test",
            "Status" to (if (result.status == EngineStatus.INTERNAL) S.UNSUPPORTED else S.UNKNOWN).label,
            "Reason" to result.message)
        is EngineResult.Success -> result.value.let { test ->
            fields("Shader Test",
                "Status" to S.SUPPORTED.label,
                "Build Time" to "${test.buildMilliseconds} ms",
                "Photo Buffer Memory" to bufferMemory(test.pixelMemoryType, test.pixelMemoryProperties))
        }
    }

    private fun bufferMemory(type: Int, properties: Int) =
        "Type $type, ${if (VulkanFormatting.needsFlush(properties)) "needs flushing" else "no flushing"}"

    private fun extensions(gpu: GpuDescription) = CompatibilityTable("Vulkan Extensions", listOf("Extension", "Version"),
        gpu.extensions.sortedBy { it.name }.map { listOf(it.name, it.version.toString()) })

    private fun hex(value: Int) = "0x" + Integer.toHexString(value).uppercase(Locale.US)
}
