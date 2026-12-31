package com.pilerks1.tenbitrec.camera.encoding

import android.system.Os
import java.io.FileDescriptor
import java.nio.ByteBuffer

/** One box of a HEIC (ISO/IEC 14496-12), without its size and type. */
internal class HeifBox(val type: String, val data: ByteBuffer) {
    companion object {
        /** The boxes from the buffer's position on. Those inside `meta` always have 32-bit sizes. */
        fun list(data: ByteBuffer): List<HeifBox> = buildList {
            while (data.remaining() >= 8) {
                val end = data.position() + data.getInt()
                val type = ByteArray(4).also(data::get).toString(Charsets.US_ASCII)
                add(HeifBox(type, data.duplicate().apply { limit(end) }.slice()))
                data.position(end)
            }
        }
    }
}

/** The `meta` box, which describes every image in the file. [offset] and [end] are its place in the file. */
internal class HeifMeta(val offset: Long, val end: Long, private val payload: ByteArray) {
    /** Its boxes, after the version and flags. */
    fun boxes(): List<HeifBox> = HeifBox.list(ByteBuffer.wrap(payload).apply { position(FULL_BOX_BYTES) })

    val versionAndFlags: ByteArray get() = payload.copyOf(FULL_BOX_BYTES)

    companion object {
        const val FULL_BOX_BYTES = 4

        fun read(file: FileDescriptor): HeifMeta {
            val length = Os.fstat(file).st_size
            var offset = 0L
            while (offset + 8 <= length) {
                val header = read(file, offset, minOf(16L, length - offset).toInt())
                val size = header.getInt().toLong() and 0xFFFFFFFFL
                val type = ByteArray(4).also(header::get).toString(Charsets.US_ASCII)
                val headerBytes = if (size == 1L) 16 else 8
                val bytes = when (size) { 0L -> length - offset; 1L -> header.getLong(); else -> size }
                check(bytes >= headerBytes && offset + bytes <= length) { "The HEIC is damaged" }
                if (type == "meta") return HeifMeta(offset, offset + bytes,
                    read(file, offset + headerBytes, (bytes - headerBytes).toInt()).array())
                offset += bytes
            }
            error("The HEIC has no image")
        }

        private fun read(file: FileDescriptor, offset: Long, size: Int): ByteBuffer {
            val buffer = ByteBuffer.allocate(size)
            while (buffer.hasRemaining()) check(Os.pread(file, buffer, offset + buffer.position()) > 0) { "The HEIC is damaged" }
            return buffer.apply { flip() }
        }
    }
}

internal fun ByteBuffer.fullBoxVersion(): Int = getInt() ushr 24
internal fun ByteBuffer.unsignedShort(): Int = getShort().toInt() and 0xFFFF
internal fun ByteBuffer.unsignedByte(): Int = get().toInt() and 0xFF

/** The `pitm` box's item number: the image that viewers show. */
internal fun ByteBuffer.mainItem(): Int = if (fullBoxVersion() == 0) unsignedShort() else getInt()
