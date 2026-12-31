package com.pilerks1.tenbitrec.camera.encoding

import android.system.Os
import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * Adds the `colr` box to a finished HEIC when MediaMuxer left it out. `meta` is the file's last box, so it can
 * grow without moving any image data.
 */
internal object HeifColorTag {
    /** Returns whether the tag had to be added. */
    fun addIfMissing(file: FileDescriptor, encoding: PhotoEncoding): Boolean {
        val meta = HeifMeta.read(file)
        val boxes = meta.boxes()
        val main = boxes.first { it.type == "pitm" }.data.duplicate().mainItem()
        val properties = HeifBox.list(boxes.first { it.type == "iprp" }.data.duplicate())
        val values = HeifBox.list(properties.first { it.type == "ipco" }.data.duplicate())
        val links = HeifPropertyLinks.parse(properties.first { it.type == "ipma" }.data.duplicate())
        if (links.of(main).any { values[it - 1].type == "colr" }) return false
        check(meta.end == Os.fstat(file).st_size) { "The HEIC's description isn't at its end" }

        val newProperties = joined(properties) { type, data ->
            when (type) {
                "ipco" -> data + box("colr", color(encoding))
                "ipma" -> links.with(main, values.size + 1).toByteArray()
                else -> data
            }
        }
        val newMeta = box("meta", meta.versionAndFlags + joined(boxes) { type, data -> if (type == "iprp") newProperties else data })
        val buffer = ByteBuffer.wrap(newMeta)
        while (buffer.hasRemaining()) Os.pwrite(file, buffer, meta.offset + buffer.position())
        return true
    }

    /** Primaries, transfer, matrix, and full range, as every photo is. */
    private fun color(encoding: PhotoEncoding): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).apply {
            writeBytes("nclx")
            writeShort(encoding.isoPrimaries)
            writeShort(encoding.isoTransfers.first())
            writeShort(encoding.isoMatrix)
            writeByte(0x80)
        }
    }.toByteArray()

    private fun joined(boxes: List<HeifBox>, change: (type: String, data: ByteArray) -> ByteArray): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            boxes.forEach { bytes.write(box(it.type, change(it.type, ByteArray(it.data.limit()).also(it.data.duplicate()::get)))) }
        }.toByteArray()

    private fun box(type: String, data: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + data.size).putInt(8 + data.size).put(type.toByteArray(Charsets.US_ASCII)).put(data).array()
}
