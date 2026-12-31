package com.pilerks1.tenbitrec.data.compatibility

import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.media.ImageWriter
import android.util.Size
import com.pilerks1.tenbitrec.camera.camera2.RawStreamCapabilities
import com.pilerks1.tenbitrec.camera.model.RawFormat
import kotlinx.coroutines.delay
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.roundToInt

/** The made-up sensor behind [PhotoTestPattern]'s colors: its values are linear, from [black] to [white]. */
internal class RawTestSensor(val colorFilter: Int, bitDepth: Int) {
    val white = (1 shl bitDepth) - 1
    val black = (white + 1) / 16

    /** A RAW value that develops to the non-linear BT.709 [level]. */
    fun code(level: Double): Int {
        val linear = if (level < 0.081) level / 4.5 else ((level + 0.099) / 1.099).pow(1 / 0.45)
        return (black + linear * (white - black)).roundToInt()
    }

    /** 0 is red, 1 green, 2 blue. */
    fun color(x: Int, y: Int): Int = when (y % 2 * 2 + x % 2) {
        colorFilter -> 0
        3 - colorFilter -> 2
        else -> 1
    }
}

/** Writes [PhotoTestPattern] as a camera would deliver it. */
internal object RawTestPattern {
    fun fill(rows: ByteBuffer, rowStride: Int, format: RawFormat, size: Size, sensor: RawTestSensor) {
        // The ramp and the bars don't change from one pair of rows to the next.
        val halves = listOf(false, true).map { isBars -> List(2) { y -> row(format, size.width) { x ->
            sensor.code(PhotoTestPattern.level(x, size.width, sensor.color(x, y), isBars))
        } } }
        for (y in 0 until size.height) {
            rows.position(y * rowStride)
            rows.put(halves[if (y < size.height / 2) 0 else 1][y % 2])
        }
        rows.rewind()
    }

    /** Android's packed layouts hold the high 8 bits of a group of pixels, then their low bits, first pixel lowest. */
    private fun row(format: RawFormat, width: Int, code: (Int) -> Int): ByteArray {
        if (format == RawFormat.UNPACKED) return ByteBuffer.allocate(width * 2).order(ByteOrder.LITTLE_ENDIAN)
            .apply { repeat(width) { putShort(code(it).toShort()) } }.array()
        val lowBits = format.bits - 8
        val group = if (format == RawFormat.RAW12) 2 else 4
        val groupBytes = group * format.bits / 8
        val row = ByteArray(width / group * groupBytes)
        for (start in 0 until width step group) {
            val offset = start / group * groupBytes
            var low = 0
            repeat(group) {
                val value = code(start + it)
                row[offset + it] = (value shr lowBits).toByte()
                low = low or ((value and ((1 shl lowBits) - 1)) shl (it * lowBits))
            }
            repeat(groupBytes - group) { row[offset + group + it] = (low shr (8 * it)).toByte() }
        }
        return row
    }
}

/** A RAW image made without a camera: a writer plays the camera's part, and a reader receives the buffer. */
internal class RawTestImage private constructor(private val reader: ImageReader, private val writer: ImageWriter, private val image: Image) : AutoCloseable {
    val rows: ByteBuffer get() = image.planes[0].buffer
    val rowStride: Int get() = image.planes[0].rowStride
    /** The caller closes it. Null when the phone doesn't share it. */
    fun hardwareBuffer(): HardwareBuffer? = image.hardwareBuffer

    override fun close() {
        image.close()
        writer.close()
        reader.close()
    }

    companion object {
        private const val WAIT_STEP_MS = 10L
        private const val WAIT_STEPS = 100

        /** Throws when the phone doesn't make such an image. [gpuUsage] is one of `HardwareBuffer.USAGE_GPU_*`. */
        suspend fun create(format: RawFormat, size: Size, sensor: RawTestSensor, gpuUsage: Long): RawTestImage {
            val imageFormat = RawStreamCapabilities.imageFormat(format)
            val reader = ImageReader.newInstance(size.width, size.height, imageFormat, 2, HardwareBuffer.USAGE_CPU_READ_OFTEN or gpuUsage)
            var writer: ImageWriter? = null
            try {
                writer = ImageWriter.newInstance(reader.surface, 2, imageFormat)
                val input = writer.dequeueInputImage()
                RawTestPattern.fill(input.planes[0].buffer, input.planes[0].rowStride, format, size, sensor)
                writer.queueInputImage(input)
                repeat(WAIT_STEPS) {
                    reader.acquireNextImage()?.let { return RawTestImage(reader, writer, it) }
                    delay(WAIT_STEP_MS)
                }
                error("The image never arrived")
            } catch (error: Exception) {
                writer?.close()
                reader.close()
                throw error
            }
        }
    }
}
