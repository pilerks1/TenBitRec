package com.pilerks1.tenbitrec.data.calibration

import android.graphics.Point
import com.pilerks1.tenbitrec.camera.model.RawFormat
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.sqrt

/** How a photosite's noise grows with its signal, both from 0 to 1: `variance = scale * signal + offset`. */
data class NoiseModel(val scale: Double, val offset: Double)

/** What was measured at one ISO. Lists have a value for each place in the color filter's 2×2 quad. */
data class IsoStep(
    /** As the phone reports it. */
    val iso: Int,
    /** The gain that is really in the RAW, on the same scale. */
    val rawIso: Double,
    /** What to add to the reported black level, in RAW values. */
    val blackOffset: List<Float>,
    /** Null where no usable fit was found; the phone's own profile stays in use. */
    val noise: List<NoiseModel>?,
    /** One dark frame's variance with its fixed pattern, which also hides shadow detail. */
    val darkNoise: List<Double>,
    val rowBanding: List<Double>,
    val columnBanding: List<Double>
)

/** How a dark frame changes with exposure time, at the lowest ISO: the green photosites' level and variance. */
data class DarkExposure(val shutterNanos: Long, val level: Double, val noise: Double)

/** How many stops the sensor holds at one ISO, with [aboveGrey] and [belowGrey] around middle grey. */
data class DynamicRange(val iso: Int, val total: Double, val clean: Double, val aboveGrey: Double, val belowGrey: Double)

/** What one camera's RAW frames of [format] really contain. [steps] are in order of ISO, and never empty. */
data class SensorCalibration(
    val format: RawFormat,
    val takenAtMillis: Long,
    val steps: List<IsoStep>,
    /** Where the sensor clips, when that is below the reported white level. */
    val whiteLevel: Float?,
    val darkExposures: List<DarkExposure>,
    val hotPixels: List<Point>,
    /** Whether brightness follows the shutter time. */
    val isLinear: Boolean,
    /** The direct measurements differ from the noise model by more than 10%. */
    val isRangeApproximate: Boolean
) {
    /** Values at [iso], between the measured ISOs around it. Beyond the measured ones, the nearest applies. */
    fun at(iso: Int): IsoStep {
        val next = steps.firstOrNull { it.iso >= iso } ?: return steps.last().copy(iso = iso)
        val previous = steps.lastOrNull { it.iso < iso } ?: return next.copy(iso = iso)
        val share = ln(iso.toDouble() / previous.iso) / ln(next.iso.toDouble() / previous.iso)
        fun between(from: Double, to: Double) = from + (to - from) * share
        fun onLogScale(from: Double, to: Double) =
            if (from > 0.0 && to > 0.0) exp(between(ln(from), ln(to))) else between(from, to)
        fun lists(from: List<Double>, to: List<Double>) = from.zip(to, ::onLogScale)
        return IsoStep(
            iso = iso,
            rawIso = onLogScale(previous.rawIso, next.rawIso),
            blackOffset = previous.blackOffset.zip(next.blackOffset) { from, to -> between(from.toDouble(), to.toDouble()).toFloat() },
            noise = if (previous.noise == null || next.noise == null) null else previous.noise.zip(next.noise) { from, to ->
                NoiseModel(onLogScale(from.scale, to.scale), onLogScale(from.offset, to.offset))
            },
            darkNoise = lists(previous.darkNoise, next.darkNoise),
            rowBanding = lists(previous.rowBanding, next.rowBanding),
            columnBanding = lists(previous.columnBanding, next.columnBanding)
        )
    }

    /** The highest measured ISO up to which the RAW has all the gain the phone reports. */
    val fullGainIso: Int get() = steps.takeWhile { missingGain(it.iso, it.rawIso) == 1f }.lastOrNull()?.iso ?: steps.first().iso

    /**
     * Signal and noise are equal where detail is lost ([DynamicRange.total]); shadows still look clean where the
     * signal is ten times the noise. Green carries most of the detail. Steps without a noise model are left out.
     */
    fun dynamicRanges(greenSites: List<Int>): List<DynamicRange> = steps.mapNotNull { step ->
        val scale = greenSites.map { (step.noise ?: return@mapNotNull null)[it].scale }.average()
        val offset = greenSites.map { step.darkNoise[it] }.average()
        fun range(ratio: Double): Double {
            val square = ratio * ratio
            return log2(2.0 / (square * scale + sqrt(square * square * scale * scale + 4.0 * square * offset)))
        }
        val total = range(1.0)
        val above = log2(1.0 / GREY) + log2(missingGain(step.iso, step.rawIso).toDouble())
        DynamicRange(step.iso, total, range(CLEAN_RATIO), above, total - above)
    }

    companion object {
        private const val GREY = 0.18
        private const val CLEAN_RATIO = 10.0
        private const val GAIN_TOLERANCE = 1.05

        /** What the engine must add because the phone reports it but leaves it out of the RAW. Within 5% it is none. */
        fun missingGain(iso: Int, rawIso: Double): Float = (iso / rawIso).takeIf { it > GAIN_TOLERANCE }?.toFloat() ?: 1f
    }
}
