package com.pilerks1.tenbitrec.camera.encoding

import android.media.Image
import android.util.Size
import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import java.nio.ByteBuffer

/**
 * A finished 4:2:0 image as the engine writes it, NV12 or P010: every row of luma, then every row of Cb and Cr
 * pairs. Each row takes [rowStride] bytes. [pixels] is a direct buffer.
 */
class YuvImage(val pixels: ByteBuffer, val size: Size, val rowStride: Int, val encoding: PhotoEncoding) {
    /** Copies into an encoder's input image, whose rows are padded in its own way. Its buffers must be new. */
    fun copyTo(target: Image) {
        val sample = encoding.bytesPerSample
        val (luma, cb, cr) = target.planes
        check(luma.pixelStride == sample) { "The encoder's luma has gaps" }
        copyRows(0, luma.buffer, luma.rowStride, size.height, size.width * sample)
        val chroma = rowStride * size.height
        val rowBytes = size.width * sample
        if (cb.pixelStride == 2 * sample && cr.pixelStride == 2 * sample && isCrAfterCb(cb.buffer, cr.buffer, sample)) {
            // The Cb plane's view ends before the last Cr, so that one is written through its own plane.
            copyRows(chroma, cb.buffer, cb.rowStride, size.height / 2, rowBytes, missingAtEnd = sample)
            copySamples(chroma + sample, cr, fromRow = size.height / 2 - 1)
        } else {
            copySamples(chroma, cb)
            copySamples(chroma + sample, cr)
        }
    }

    private fun copyRows(offset: Int, output: ByteBuffer, outputStride: Int, rows: Int, rowBytes: Int, missingAtEnd: Int = 0) {
        val input = pixels.duplicate()
        for (row in 0 until rows) {
            val start = offset + row * rowStride
            val bytes = if (row == rows - 1) rowBytes - missingAtEnd else rowBytes
            input.limit(start + bytes).position(start)
            output.position(row * outputStride)
            output.put(input)
        }
    }

    /** One value at a time, for encoders whose Cb and Cr aren't in the engine's order. */
    private fun copySamples(offset: Int, plane: Image.Plane, fromRow: Int = 0) {
        val sample = encoding.bytesPerSample
        val output = plane.buffer
        for (row in fromRow until size.height / 2) for (column in 0 until size.width / 2) {
            val from = offset + row * rowStride + column * 2 * sample
            val to = row * plane.rowStride + column * plane.pixelStride
            for (byte in 0 until sample) output.put(to + byte, pixels.get(from + byte))
        }
    }

    /** Whether the planes are views of one buffer with each Cr right after its Cb: what is written to one shows in the other. */
    private fun isCrAfterCb(cb: ByteBuffer, cr: ByteBuffer, sample: Int): Boolean = byteArrayOf(0x5A, 0x25).all { probe ->
        cr.put(0, probe)
        cb.get(sample) == probe
    }
}
