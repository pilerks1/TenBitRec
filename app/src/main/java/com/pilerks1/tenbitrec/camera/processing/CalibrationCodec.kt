package com.pilerks1.tenbitrec.camera.processing

import android.graphics.Point
import java.nio.ByteBuffer

/** `ChannelMeasurement` in frame_measurement.h, in the same order. */
class ChannelMeasurement(
    val firstMean: Double,
    val secondMean: Double,
    val noise: Double,
    val patternNoise: Double,
    val rowBanding: Double,
    val columnBanding: Double,
    val top: Double,
    val atTop: Double,
    val darkestBlock: Double,
    val brightestBlock: Double,
    val blocks: Double,
    val signalSum: Double,
    val signalSquareSum: Double,
    val noiseSum: Double,
    val signalNoiseSum: Double
)

/** Reads what description_packer.cpp writes for the calibration calls: the version [GpuDescriptionCodec] shares, then the values. */
internal object CalibrationCodec {
    /** `kMaxHotPixels` in frame_measurement.h. */
    const val MAX_HOT_PIXELS = 10_000

    fun decodeMeasurement(buffer: ByteBuffer): List<ChannelMeasurement> {
        checkVersion(buffer)
        fun next() = buffer.getDouble()
        return List(4) {
            ChannelMeasurement(next(), next(), next(), next(), next(), next(), next(), next(), next(), next(),
                next(), next(), next(), next(), next())
        }
    }

    fun decodeHotPixels(buffer: ByteBuffer): List<Point> {
        checkVersion(buffer)
        return List(buffer.getInt()) { Point(buffer.getInt(), buffer.getInt()) }
    }

    private fun checkVersion(buffer: ByteBuffer) {
        val version = buffer.getInt()
        check(version == GpuDescriptionCodec.VERSION) { "Engine data version $version, expected ${GpuDescriptionCodec.VERSION}" }
    }
}
