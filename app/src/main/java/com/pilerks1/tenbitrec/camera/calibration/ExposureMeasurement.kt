package com.pilerks1.tenbitrec.camera.calibration

import com.pilerks1.tenbitrec.camera.processing.ChannelMeasurement
import com.pilerks1.tenbitrec.camera.processing.RawLevels
import com.pilerks1.tenbitrec.data.calibration.IsoStep
import com.pilerks1.tenbitrec.data.calibration.NoiseModel
import kotlin.math.abs
import kotlin.math.sqrt

/** Two frames with the same settings, measured. Lists are in quad order; signals run from 0 to 1. */
internal class ExposureMeasurement(
    /** As the camera reports both, which can differ from what was asked for. */
    val iso: Int,
    val shutterNanos: Long,
    val levels: RawLevels,
    val channels: List<ChannelMeasurement>
) {
    /** Above the reported black level. */
    fun signal(site: Int) = channels[site].run { (firstMean + secondMean) / 2 }

    /** Less than this is still free of clipping. */
    val isUnclipped: Boolean get() = channels.all { it.atTop < 0.05 }

    /** The RAW value at which most of a color's photosites stop, or null when none does. */
    val clippingLevel: Double? get() = channels.filter { it.atTop > 0.5 }.minOfOrNull { it.top }
}

/** The dark frames of one ISO, and what they say about it. */
internal class DarkStep(val requestedIso: Int, val measurement: ExposureMeasurement) {
    val iso get() = measurement.iso

    /** The scene's signal in [light] alone. */
    fun signal(light: ExposureMeasurement, site: Int) = light.signal(site) - measurement.signal(site)

    /** Noise from the light frames' small blocks, with the dark frames' noise fixed. Null when it makes no sense. */
    fun fitNoise(light: ExposureMeasurement): List<NoiseModel>? = List(4) { site ->
        val sums = light.channels[site]
        val black = measurement.signal(site)
        val offset = measurement.channels[site].noise
        val signalSquares = sums.signalSquareSum - 2 * black * sums.signalSum + sums.blocks * black * black
        val signalNoise = sums.signalNoiseSum - black * sums.noiseSum
        val scale = (signalNoise - offset * (sums.signalSum - sums.blocks * black)) / signalSquares
        NoiseModel(scale, offset).takeIf { scale.isFinite() && scale > 0.0 && offset.isFinite() && offset >= 0.0 } ?: return null
    }

    fun result(rawIso: Double, noise: List<NoiseModel>?) = IsoStep(
        iso = iso,
        rawIso = rawIso,
        blackOffset = List(4) { site ->
            val range = measurement.levels.white - measurement.levels.black[site]
            // Smaller than what the two frames differ by, it is the measurement's own error.
            val error = abs(measurement.channels[site].run { firstMean - secondMean })
            measurement.signal(site).takeIf { abs(it) > error }?.let { (it * range).toFloat() } ?: 0f
        },
        noise = noise,
        darkNoise = measurement.channels.map { it.patternNoise },
        rowBanding = measurement.channels.map { it.rowBanding },
        columnBanding = measurement.channels.map { it.columnBanding }
    )
}

/** Whether the noise [model] predicts for [light] is within 10% of what was measured there. */
internal fun DarkStep.isPredicted(light: ExposureMeasurement, model: List<NoiseModel>): Boolean = (0..3).all { site ->
    val measured = light.channels[site].run { noiseSum / blocks }
    val predicted = model[site].scale * signal(light, site) + model[site].offset
    abs(sqrt(measured / predicted) - 1) <= 0.1
}
