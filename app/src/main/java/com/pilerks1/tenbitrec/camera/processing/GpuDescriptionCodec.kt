package com.pilerks1.tenbitrec.camera.processing

import java.nio.ByteBuffer

/**
 * Reads what description_packer.cpp writes: a version, then every field in declared order, without padding.
 * Constructor arguments are evaluated in order, so their order here is the layout.
 */
internal object GpuDescriptionCodec {
    /** `kDescriptionVersion` in description_packer.cpp. */
    const val VERSION = 3

    fun decodeDescription(buffer: ByteBuffer): GpuDescription = Reader(buffer).run {
        GpuDescription(
            missingBaseline = optional { text() },
            identity = identity(),
            limits = limits(),
            features = features(),
            queueFamilies = list { QueueFamily(int(), uint(), uint()) },
            formats = list { FormatSupport(text(), int()) },
            heaps = list { MemoryHeap(long(), int(), optional { long() }, optional { long() }) },
            memoryTypes = list { MemoryType(int(), int()) },
            extensions = list { DeviceExtension(text(), uint()) }
        )
    }

    fun decodePipelineTest(buffer: ByteBuffer): PipelineTest = Reader(buffer).run {
        PipelineTest(uint(), int(), int())
    }

    fun decodeHandle(buffer: ByteBuffer): Long = Reader(buffer).long()

    fun decodeNames(buffer: ByteBuffer): List<String> = Reader(buffer).run { list { text() } }

    fun decodeImport(buffer: ByteBuffer): BufferImport = Reader(buffer).run { BufferImport(bool(), text()) }

    /** As a hardware buffer, then by its address. */
    fun decodeRawImport(buffer: ByteBuffer): Pair<BufferImport, BufferImport> = Reader(buffer).run { BufferImport(bool(), text()) to BufferImport(bool(), text()) }

    fun decodeMessage(buffer: ByteBuffer): String = Reader(buffer).text()

    private fun Reader.identity() = GpuIdentity(
        name = text(),
        vendorId = int(),
        deviceId = int(),
        deviceType = int(),
        loaderVersion = int(),
        apiVersion = int(),
        driverVersion = int(),
        driverName = optional { text() },
        driverInfo = optional { text() },
        conformanceVersion = optional { text() }
    )

    private fun Reader.limits() = ComputeLimits(
        sharedMemoryBytes = uint(),
        workGroupInvocations = uint(),
        workGroupSize = List(3) { uint() },
        workGroupCount = List(3) { uint() },
        subgroupSize = optional { uint() },
        subgroupStages = optional { int() },
        subgroupOperations = optional { int() },
        minSubgroupSize = optional { uint() },
        maxSubgroupSize = optional { uint() },
        pushConstantBytes = uint(),
        storageBufferRange = uint(),
        storageBufferAlignment = long(),
        storageBuffersPerStage = uint(),
        storageImagesPerStage = uint(),
        sampledImagesPerStage = uint(),
        imageDimension2D = uint(),
        maxBufferBytes = optional { long() },
        maxAllocationBytes = optional { long() },
        allocationCount = uint(),
        timestamps = bool(),
        timestampPeriodNanos = float()
    )

    private fun Reader.features() = GpuFeatures(
        storageBuffer16Bit = optional { bool() },
        float16 = optional { bool() },
        timelineSemaphore = optional { bool() },
        storageBuffer8Bit = optional { bool() },
        int16 = bool(),
        int8 = optional { bool() },
        subgroupSizeControl = optional { bool() },
        integerDotProduct = optional { bool() },
        fastDotProduct8BitSigned = optional { bool() },
        fastDotProduct8BitUnsigned = optional { bool() },
        fastDotProduct8BitMixed = optional { bool() },
        fastDotProduct4x8BitPackedSigned = optional { bool() },
        fastDotProduct4x8BitPackedUnsigned = optional { bool() },
        fastDotProduct4x8BitPackedMixed = optional { bool() },
        cooperativeMatrix = optional { bool() },
        cooperativeMatrixTypes = list { CooperativeMatrixType(List(3) { uint() }, List(4) { int() }) },
        samplerYcbcrConversion = optional { bool() }
    )

    private class Reader(private val buffer: ByteBuffer) {
        init {
            val version = int()
            check(version == VERSION) { "Engine data version $version, expected $VERSION" }
        }

        fun int(): Int = buffer.getInt()
        fun uint(): Long = buffer.getInt().toLong() and 0xFFFFFFFFL
        fun long(): Long = buffer.getLong()
        fun float(): Float = buffer.getFloat()
        fun bool(): Boolean = buffer.get().toInt() != 0
        fun text(): String = ByteArray(int()).also { buffer.get(it) }.toString(Charsets.UTF_8)
        inline fun <T> optional(read: () -> T): T? = if (bool()) read() else null
        inline fun <T> list(read: () -> T): List<T> = List(int()) { read() }
    }
}
