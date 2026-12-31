package com.pilerks1.tenbitrec.data.compatibility

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.util.Size
import com.pilerks1.tenbitrec.camera.encoding.YuvImage
import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A synthetic photo: a grey ramp from black to white over the full width in the upper half, and six color bars
 * in the lower half. It is saved turned by [ROTATION_DEGREES], so the reading side sees the ramp from top to bottom.
 */
internal object PhotoTestPattern {
    const val ROTATION_DEGREES = 90
    private const val HIGH = 0.75
    private const val LOW = 0.25
    private const val STRIP_WIDTH = 16

    /** R'G'B': red, green, blue, cyan, magenta, yellow. */
    private val BARS = listOf(
        listOf(HIGH, LOW, LOW), listOf(LOW, HIGH, LOW), listOf(LOW, LOW, HIGH),
        listOf(LOW, HIGH, HIGH), listOf(HIGH, LOW, HIGH), listOf(HIGH, HIGH, LOW)
    )

    /** [greySteps] is how many different greys the ramp still has. [colorError] is the largest one, of 1. */
    class Decoded(val greySteps: Int, val colorError: Double)

    /** The non-linear value of one color channel, 0 to 2, at column [x]. */
    fun level(x: Int, width: Int, channel: Int, isBars: Boolean): Double =
        if (isBars) BARS[bar(x, width)][channel] else x.toDouble() / (width - 1)

    fun create(size: Size, encoding: PhotoEncoding): YuvImage {
        val rowStride = size.width * encoding.bytesPerSample
        val pixels = ByteBuffer.allocateDirect(rowStride * size.height * 3 / 2).order(ByteOrder.LITTLE_ENDIAN)
        val bars = BARS.map { yCbCr(it, encoding) }
        val grey = yCbCr(listOf(0.0, 0.0, 0.0), encoding)
        val half = size.height / 2
        val top = (1 shl encoding.bitDepth) - 1
        val ramp = row(rowStride, encoding) { (it.toDouble() / (size.width - 1) * top).roundToInt() }
        val barLuma = row(rowStride, encoding) { bars[bar(it, size.width)][0] }
        repeat(half) { pixels.put(ramp) }
        repeat(size.height - half) { pixels.put(barLuma) }
        val greyChroma = row(rowStride, encoding) { grey[1 + it % 2] }
        val barChroma = row(rowStride, encoding) { bars[bar(it, size.width)][1 + it % 2] }
        repeat(half / 2) { pixels.put(greyChroma) }
        repeat(size.height / 2 - half / 2) { pixels.put(barChroma) }
        return YuvImage(pixels, size, rowStride, encoding)
    }

    /** Decodes [file] the way other apps do, and measures what is left of the pattern of [size]. */
    fun decode(file: File, size: Size): Decoded {
        val ramp = strip(file, size.height * 7 / 8, size)
        val bars = strip(file, size.height / 4, size)
        try {
            val greys = (0 until size.width).map { ramp.getColor(STRIP_WIDTH / 2, it).green() }
            val errors = BARS.flatMapIndexed { index, expected ->
                val color = bars.getColor(STRIP_WIDTH / 2, (index * 2 + 1) * size.width / (BARS.size * 2))
                expected.zip(listOf(color.red(), color.green(), color.blue())) { wanted, found -> abs(wanted - found) }
            }
            return Decoded(greys.toSet().size, (errors + abs(greys.first().toDouble()) + abs(1.0 - greys.last())).max())
        } finally {
            ramp.recycle()
            bars.recycle()
        }
    }

    /** A few columns of the upright image, which is [size] turned on its side. */
    private fun strip(file: File, left: Int, size: Size): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            check(info.size == Size(size.height, size.width)) { "The photo isn't turned upright" }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.crop = Rect(left, 0, left + STRIP_WIDTH, size.width)
        }

    private fun bar(x: Int, width: Int) = x * BARS.size / width

    /** The full-range codes of a non-linear color. */
    private fun yCbCr(rgb: List<Double>, encoding: PhotoEncoding): List<Int> {
        val (kr, kb) = if (encoding.isoMatrix == 1) 0.2126 to 0.0722 else 0.2627 to 0.0593
        val (r, g, b) = rgb
        val y = kr * r + (1 - kr - kb) * g + kb * b
        val top = (1 shl encoding.bitDepth) - 1
        val middle = 1 shl (encoding.bitDepth - 1)
        return listOf(y * top, (b - y) / (2 * (1 - kb)) * top + middle, (r - y) / (2 * (1 - kr)) * top + middle).map { it.roundToInt() }
    }

    /** One row of samples. 10-bit codes sit in the upper bits of 16. */
    private fun row(bytes: Int, encoding: PhotoEncoding, code: (Int) -> Int): ByteArray {
        val row = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN)
        repeat(bytes / encoding.bytesPerSample) {
            if (encoding.bitDepth == 8) row.put(code(it).toByte()) else row.putShort((code(it) shl 6).toShort())
        }
        return row.array()
    }
}
