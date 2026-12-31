package com.pilerks1.tenbitrec.camera.encoding

import android.system.Os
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
    private const val ENTRY_BYTES = TiffWriter.ENTRY_BYTES

    /** Copied from the main directory: exposure time, aperture, ISO, focal length. */
    private val COPIED_TAGS = setOf(33434, 33437, 34855, 37386)

    /** [mainTags] replace the main directory's own. */
    fun add(file: FileDescriptor, mainTags: List<TiffTag>, exifTags: List<TiffTag>) {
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
        val added = TiffWriter(order, start)
        val exifOffset = added.addDirectory(main.filterKeys { it in COPIED_TAGS } + added.entries(exifTags))
        val copyOffset = added.addDirectory(main + added.entries(mainTags) + added.exifPointer(exifOffset), nextDirectory)
        write(file, start, added.toByteArray())
        // Last, so that the file stays readable if anything above fails.
        write(file, 4, ByteBuffer.allocate(Int.SIZE_BYTES).order(order).putInt(copyOffset).array())
    }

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
