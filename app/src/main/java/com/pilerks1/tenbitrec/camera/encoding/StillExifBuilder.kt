package com.pilerks1.tenbitrec.camera.encoding

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Builds an EXIF block as plain TIFF bytes. Each container adds its own prefix. */
internal object StillExifBuilder {
    private const val HEADER_BYTES = 8
    private const val TIFF_MAGIC: Short = 42
    private val LITTLE_ENDIAN_MARK = "II".toByteArray(Charsets.US_ASCII)

    fun build(mainTags: List<TiffTag>, exifTags: List<TiffTag>): ByteArray {
        val order = ByteOrder.LITTLE_ENDIAN
        val body = TiffWriter(order, HEADER_BYTES.toLong())
        val exifOffset = body.addDirectory(body.entries(exifTags))
        val mainOffset = body.addDirectory(body.entries(mainTags) + body.exifPointer(exifOffset))
        val header = ByteBuffer.allocate(HEADER_BYTES).order(order)
            .put(LITTLE_ENDIAN_MARK).putShort(TIFF_MAGIC).putInt(mainOffset).array()
        return header + body.toByteArray()
    }
}
