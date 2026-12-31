package com.pilerks1.tenbitrec.camera.encoding

import android.system.Os
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * DngCreator puts the exposure tags in the DNG's main directory only, where galleries and Android's media
 * scanner don't look. This gives a finished file the standard EXIF section.
 *
 * Nothing in the file moves: a copy of the main directory, which also points to the EXIF one, goes to the end,
 * and the header points to that copy. Unchanged tags keep using the values already in the file.
 */
internal object DngExifSection {
    private const val HEADER_BYTES = 8
    private const val ENTRY_BYTES = 12
    private const val INLINE_BYTES = 4
    private const val TAG_EXIF_DIRECTORY = 34665

    /** Copied from the main directory: exposure time, aperture, ISO, focal length. */
    private val COPIED_TAGS = setOf(33434, 33437, 34855, 37386)

    /** [mainTags] replace the main directory's own. */
    fun add(file: FileDescriptor, mainTags: List<DngTag>, exifTags: List<DngTag>) {
        val header = read(file, 0, HEADER_BYTES, ByteOrder.BIG_ENDIAN)
        val order = if (header.getShort(0).toInt() == 0x4949) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val mainOffset = header.order(order).getInt(4).toLong()
        val count = read(file, mainOffset, Short.SIZE_BYTES, order).getShort(0).toInt()
        val directory = read(file, mainOffset + Short.SIZE_BYTES, count * ENTRY_BYTES + Int.SIZE_BYTES, order)
        val main = List(count) { ByteArray(ENTRY_BYTES).also(directory::get) }
            .associateBy { ByteBuffer.wrap(it).order(order).short.toInt() and 0xFFFF }
        val nextDirectory = directory.getInt()

        // Everything new, in the order it goes to the end of the file. Offsets are even, as TIFF wants.
        val start = (Os.fstat(file).st_size + 1) / 2 * 2
        val added = ByteArrayOutputStream()
        fun entries(tags: List<DngTag>) = tags.associate { it.id to entry(it, order, start, added) }
        val exif = main.filterKeys { it in COPIED_TAGS } + entries(exifTags)
        val replaced = entries(mainTags)
        val exifOffset = (start + added.size()).toInt()
        added.write(directory(order, exif, next = 0))
        val pointer = entries(listOf(DngTag(TAG_EXIF_DIRECTORY, DngTag.Type.LONG, listOf(exifOffset))))
        val copyOffset = (start + added.size()).toInt()
        added.write(directory(order, main + replaced + pointer, nextDirectory))
        write(file, start, added.toByteArray())
        // Last, so that the file stays readable if anything above fails.
        write(file, 4, ByteBuffer.allocate(Int.SIZE_BYTES).order(order).putInt(copyOffset).array())
    }

    /** A value that doesn't fit into its entry is added to [data], which starts at [dataStart] in the file. */
    private fun entry(tag: DngTag, order: ByteOrder, dataStart: Long, data: ByteArrayOutputStream): ByteArray {
        val value = when (val value = tag.value) {
            is String -> value.toByteArray(Charsets.US_ASCII)
            else -> {
                val numbers = (value as List<*>).map { it as Int }
                ByteBuffer.allocate(numbers.size * if (tag.type == DngTag.Type.SHORT) 2 else 4).order(order).apply {
                    numbers.forEach { if (tag.type == DngTag.Type.SHORT) putShort(it.toShort()) else putInt(it) }
                }.array()
            }
        }
        val entry = ByteBuffer.allocate(ENTRY_BYTES).order(order)
            .putShort(tag.id.toShort()).putShort(tag.type.code.toShort()).putInt(value.size / tag.type.bytes)
        if (value.size <= INLINE_BYTES) return entry.put(value).array()
        entry.putInt((dataStart + data.size()).toInt())
        data.write(value)
        if (value.size % 2 != 0) data.write(0)
        return entry.array()
    }

    private fun directory(order: ByteOrder, entries: Map<Int, ByteArray>, next: Int): ByteArray =
        ByteBuffer.allocate(Short.SIZE_BYTES + entries.size * ENTRY_BYTES + Int.SIZE_BYTES).order(order).apply {
            putShort(entries.size.toShort())
            entries.toSortedMap().values.forEach { put(it) }
            putInt(next)
        }.array()

    private fun read(file: FileDescriptor, offset: Long, size: Int, order: ByteOrder): ByteBuffer {
        val buffer = ByteBuffer.allocate(size).order(order)
        while (buffer.hasRemaining()) check(Os.pread(file, buffer, offset + buffer.position()) > 0) { "Incomplete DNG" }
        return buffer.apply { flip() }
    }

    private fun write(file: FileDescriptor, offset: Long, bytes: ByteArray) {
        val buffer = ByteBuffer.wrap(bytes)
        while (buffer.hasRemaining()) Os.pwrite(file, buffer, offset + buffer.position())
    }
}
