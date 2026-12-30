package com.pilerks1.tenbitrec.data.compatibility

/** Names for the Vulkan flags and enums in a `GpuDescription`, as the report shows them. */
internal object VulkanFormatting {
    private val QUEUES = listOf(0x1 to "Graphics", 0x2 to "Compute", 0x4 to "Transfer", 0x8 to "Sparse Binding",
        0x10 to "Protected", 0x20 to "Video Decode", 0x40 to "Video Encode")
    private val MEMORY = listOf(0x1 to "Device Local", 0x2 to "Host Visible", 0x4 to "Host Coherent",
        0x8 to "Host Cached", 0x10 to "Lazily Allocated", 0x20 to "Protected")
    private val STAGES = listOf(0x1 to "Vertex", 0x2 to "Tessellation Control", 0x4 to "Tessellation Evaluation",
        0x8 to "Geometry", 0x10 to "Fragment", 0x20 to "Compute")
    private val SUBGROUP_OPERATIONS = listOf(0x1 to "Basic", 0x2 to "Vote", 0x4 to "Arithmetic", 0x8 to "Ballot",
        0x10 to "Shuffle", 0x20 to "Shuffle Relative", 0x40 to "Clustered", 0x80 to "Quad")
    private val FORMAT_USES = listOf(0x1 to "Sampled", 0x1000 to "Linear Filter", 0x2 to "Storage",
        0x80 to "Color Attachment", 0x4000 to "Copy Source", 0x8000 to "Copy Destination")
    private val DEVICE_TYPES = listOf("Other", "Integrated", "Discrete", "Virtual", "CPU")
    private val COMPONENTS = listOf("FP16", "FP32", "FP64", "INT8", "INT16", "INT32", "INT64",
        "UINT8", "UINT16", "UINT32", "UINT64")

    private const val HOST_COHERENT = 0x4

    fun queues(flags: Int) = names(flags, QUEUES)
    fun memory(flags: Int) = names(flags, MEMORY)
    fun heap(flags: Int) = if (flags and 0x1 != 0) "Device Local" else "Host"
    fun stages(flags: Int) = names(flags, STAGES)
    fun subgroupOperations(flags: Int) = names(flags, SUBGROUP_OPERATIONS)
    fun formatUses(flags: Int) = names(flags, FORMAT_USES)
    fun deviceType(type: Int) = DEVICE_TYPES.getOrElse(type) { type.toString() }
    fun component(type: Int) = COMPONENTS.getOrElse(type) { type.toString() }
    fun needsFlush(memoryFlags: Int) = memoryFlags and HOST_COHERENT == 0

    /** A packed Vulkan API version. */
    fun version(value: Int) = "${value ushr 22 and 0x7F}.${value ushr 12 and 0x3FF}.${value and 0xFFF}"

    private fun names(flags: Int, known: List<Pair<Int, String>>): String =
        known.filter { flags and it.first != 0 }.joinToString { it.second }.ifEmpty { "None" }
}
