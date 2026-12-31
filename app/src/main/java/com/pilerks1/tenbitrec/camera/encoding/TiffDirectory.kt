package com.pilerks1.tenbitrec.camera.encoding

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One TIFF tag. [value] holds numbers for the number types and text for the others. */
internal class TiffTag(val id: Int, val type: Type, val value: Any) {
    enum class Type(val code: Int, val bytes: Int) {
        ASCII(2, 1), SHORT(3, 2), LONG(4, 4), RATIONAL(5, 8), UNDEFINED(7, 1), SIGNED_RATIONAL(10, 8), DOUBLE(12, 8)
    }
}

/** Collects TIFF directories and their values as one block, which goes to [start] in the file or EXIF data. */
internal class TiffWriter(private val order: ByteOrder, private val start: Long) {
    private val data = ByteArrayOutputStream()

    /** Each tag's directory entry, by id. A value that doesn't fit into its entry is added to the block. */
    fun entries(tags: List<TiffTag>): Map<Int, ByteArray> = tags.associate { it.id to entry(it) }

    /** Adds a directory and returns its offset. */
    fun addDirectory(entries: Map<Int, ByteArray>, next: Int = 0): Int {
        val offset = position()
        data.write(ByteBuffer.allocate(Short.SIZE_BYTES + entries.size * ENTRY_BYTES + Int.SIZE_BYTES).order(order).apply {
            putShort(entries.size.toShort())
            entries.toSortedMap().values.forEach { put(it) }
            putInt(next)
        }.array())
        return offset
    }

    /** The entry that points from the main directory to the EXIF one at [offset]. */
    fun exifPointer(offset: Int) = entries(listOf(TiffTag(TAG_EXIF_DIRECTORY, TiffTag.Type.LONG, listOf(offset))))

    fun toByteArray(): ByteArray = data.toByteArray()

    private fun position() = (start + data.size()).toInt()

    private fun entry(tag: TiffTag): ByteArray {
        val value = when (val value = tag.value) {
            is String -> value.toByteArray(Charsets.ISO_8859_1)
            else -> {
                val numbers = (value as List<*>).map { it as Number }
                val bytes = when (tag.type) { TiffTag.Type.SHORT -> 2; TiffTag.Type.DOUBLE -> 8; else -> 4 }
                ByteBuffer.allocate(numbers.size * bytes).order(order).apply {
                    numbers.forEach {
                        when (tag.type) {
                            TiffTag.Type.SHORT -> putShort(it.toShort())
                            TiffTag.Type.DOUBLE -> putDouble(it.toDouble())
                            else -> putInt(it.toInt())
                        }
                    }
                }.array()
            }
        }
        val entry = ByteBuffer.allocate(ENTRY_BYTES).order(order)
            .putShort(tag.id.toShort()).putShort(tag.type.code.toShort()).putInt(value.size / tag.type.bytes)
        if (value.size <= INLINE_BYTES) return entry.put(value).array()
        entry.putInt(position())
        data.write(value)
        if (value.size % 2 != 0) data.write(0) // offsets are even, as TIFF wants
        return entry.array()
    }

    companion object {
        const val ENTRY_BYTES = 12
        private const val INLINE_BYTES = 4
        private const val TAG_EXIF_DIRECTORY = 34665
    }
}
