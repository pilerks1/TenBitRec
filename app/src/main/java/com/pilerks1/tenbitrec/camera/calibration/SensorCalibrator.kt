package com.pilerks1.tenbitrec.camera.calibration

import android.graphics.Point
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.model.NANOS_PER_SECOND
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.camera.processing.RawFrame
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
import com.pilerks1.tenbitrec.data.calibration.DarkExposure
import com.pilerks1.tenbitrec.data.calibration.NoiseModel
import com.pilerks1.tenbitrec.data.calibration.SensorCalibration
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sqrt

/** What the user can do something about. */
enum class CalibrationProblem { NOT_DARK, TOO_BRIGHT, TOO_DARK, UNEVEN, UNSTEADY, FAILED }

class CalibrationException(val problem: CalibrationProblem) : Exception(problem.name)

/** The first setup's results, which the second one needs. */
class DarkCalibration internal constructor(
    internal val steps: List<DarkStep>,
    internal val exposures: List<DarkExposure>,
    internal val hotPixels: List<Point>
)

/**
 * Measures what a camera's RAW frames really contain, in two setups: with the lens covered, then facing a plain,
 * steadily lit wall. Every exposure is two frames, so that random noise can be told from everything else.
 * Throws [CalibrationException] when a setup isn't right. Cancelling takes effect between exposures.
 */
class SensorCalibrator internal constructor(
    private val plan: CalibrationPlan,
    metadata: CameraMetadata,
    private val format: RawFormat,
    private val engine: RawProcessingEngine,
    /** Whether, and how fast, the camera sees the light flicker. */
    private val flicker: () -> Int?,
    /** Takes a frame at an ISO and a shutter time. */
    private val capture: suspend (Int, Long) -> RawFrame
) {
    /** The places in the color filter's quad that see green. */
    val greenSites = metadata[CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT].let { red -> (0..3).filter { it != red && 3 - it != red } }

    suspend fun measureDark(onProgress: (Float) -> Unit): DarkCalibration {
        val total = plan.isoSteps.size + 1 + plan.longShutters.size
        var done = 0
        fun advance() = onProgress(++done / total.toFloat())

        // The most sensitive exposure comes first, so an uncovered lens shows at once.
        val highest = darkStep(plan.isoSteps.last())
        advance()
        var hotPixels = emptyList<Point>()
        val longest = expose(plan.isoSteps.last(), plan.longestShutter) { first, second, measured ->
            val noise = measured.channels.maxOf { it.patternNoise }
            val range = measured.levels.white - measured.levels.black.min()
            hotPixels = engine.findHotPixels(first, second, maxOf(HOT_PIXEL_SIGMAS * sqrt(noise) * range, MIN_HOT_PIXEL))
        }
        val leak = (0..3).maxOf { highest.signal(longest, it) }
        if (leak > MAX_LEAK || (0..3).any { highest.measurement.signal(it) > MAX_DARK }) throw CalibrationException(CalibrationProblem.NOT_DARK)
        advance()

        val steps = plan.isoSteps.dropLast(1).map { iso -> darkStep(iso).also { advance() } } + highest
        val exposures = plan.longShutters.map { shutter ->
            expose(plan.isoSteps.first(), shutter).run {
                DarkExposure(shutterNanos, greenSites.map(::signal).average(), greenSites.map { channels[it].noise }.average())
            }.also { advance() }
        }
        return DarkCalibration(steps, exposures, hotPixels)
    }

    private suspend fun darkStep(iso: Int) = DarkStep(iso, expose(iso, plan.darkShutter))

    suspend fun measureLight(dark: DarkCalibration, onProgress: (Float) -> Unit): SensorCalibration {
        val steps = dark.steps
        val total = 2 * (steps.size - 1) + RISING_SIGNALS.size + 2
        var done = 0
        fun advance() = onProgress((++done / total.toFloat()).coerceAtMost(1f))

        delay(SETTLE_MS) // the user has just let go of the phone
        var brightness = findBrightness(steps.first())
        advance()
        var first: ExposureMeasurement? = null
        val rawIsos = mutableListOf(steps.first().iso.toDouble())
        val brightnesses = mutableListOf(brightness)
        val noises = List(steps.size) { mutableListOf<List<NoiseModel>>() }
        // Each ISO is compared with the next at one shutter time, so the whole range never has to fit into one exposure.
        for ((index, pair) in steps.zipWithNext().withIndex()) {
            val (lower, higher) = pair
            val shutter = lightShutter(COMPARED_SIGNAL / (brightness * higher.iso / lower.iso))
            val dim = exposeLight(lower, shutter).also { advance() }
            val bright = exposeLight(higher, shutter).also { advance() }
            if (first == null) {
                first = dim
                if (dim.channels.any { it.brightestBlock > MAX_UNEVENNESS * it.darkestBlock }) throw CalibrationException(CalibrationProblem.UNEVEN)
            }
            if (lower.green(dim) < MIN_SIGNAL) throw CalibrationException(CalibrationProblem.TOO_DARK)
            val gain = (higher.green(bright) / bright.shutterNanos) / (lower.green(dim) / dim.shutterNanos)
            if (!bright.isUnclipped || !gain.isFinite() || gain < MIN_GAIN) throw CalibrationException(CalibrationProblem.UNSTEADY)
            rawIsos += rawIsos.last() * gain
            brightness = higher.green(bright) / bright.shutterNanos
            brightnesses += brightness
            lower.fitNoise(dim)?.let { noises[index] += it }
            higher.fitNoise(bright)?.let { noises[index + 1] += it }
        }
        val models = chooseNoise(rawIsos, noises)

        // The lowest ISO that this light can clip.
        val index = brightnesses.indexOfFirst { it * plan.longestShutter > RISING_SIGNALS.last() }.takeIf { it >= 0 } ?: steps.lastIndex
        val rising = measureRising(steps[index], brightnesses[index], models[index], ::advance)

        first?.let { start ->
            val again = exposeLight(steps.first(), start.shutterNanos)
            val change = steps.first().green(again) / steps.first().green(start)
            if (abs(change - 1) > MAX_CHANGE) throw CalibrationException(CalibrationProblem.UNSTEADY)
        }
        onProgress(1f)
        val results = steps.mapIndexed { step, measured -> measured.result(rawIsos[step], models[step]) }
        return SensorCalibration(format, System.currentTimeMillis(), results, rising.whiteLevel, dark.exposures, dark.hotPixels,
            rising.isLinear, rising.isRangeApproximate)
    }

    /**
     * The noise of each ISO, from the exposures it was measured in. Movement between two frames can only add to it, so
     * the lowest counts. Light's noise grows exactly with the gain, so a step that stands out was still disturbed.
     */
    private fun chooseNoise(rawIsos: List<Double>, noises: List<List<List<NoiseModel>>>): List<List<NoiseModel>?> {
        fun scale(noise: List<NoiseModel>) = greenSites.map { noise[it].scale }.average()
        val chosen = noises.map { fits -> fits.minByOrNull(::scale) }
        val perGain = chosen.mapIndexedNotNull { step, noise -> noise?.let { scale(it) / rawIsos[step] } }
        val expected = perGain.minOrNull() ?: return chosen
        if (perGain.any { it > expected * MAX_NOISE_SPREAD }) throw CalibrationException(CalibrationProblem.UNSTEADY)
        return chosen
    }

    private class Rising(val whiteLevel: Float?, val isLinear: Boolean, val isRangeApproximate: Boolean)

    /** Rising shutter times, until the frame clips. */
    private suspend fun measureRising(dark: DarkStep, brightness: Double, noise: List<NoiseModel>?, advance: () -> Unit): Rising {
        val shutters = RISING_SIGNALS.mapNotNull { plan.lightShutter(it / brightness, flicker()) }.distinct()
        val measured = shutters.map { expose(dark.requestedIso, it).also { advance() } }
        val usable = measured.filter { it.isUnclipped && dark.green(it) in MIN_SIGNAL..MAX_LINEAR_SIGNAL }
        val rates = usable.map { dark.green(it) / it.shutterNanos }
        val clipping = measured.mapNotNull { it.clippingLevel }.minOrNull()?.toFloat()
        return Rising(
            whiteLevel = clipping?.takeIf { it < dark.measurement.levels.white },
            isLinear = rates.isEmpty() || rates.max() / rates.min() < MAX_NONLINEARITY,
            isRangeApproximate = noise == null || usable.any { !dark.isPredicted(it, noise) }
        )
    }

    /** The scene's signal per nanosecond at the lowest ISO. */
    private suspend fun findBrightness(dark: DarkStep): Double {
        var shutter = NANOS_PER_SECOND / 60.0
        repeat(MAX_PROBES) {
            val measured = expose(dark.requestedIso, lightShutter(shutter))
            val signal = dark.green(measured)
            when {
                !measured.isUnclipped || signal > MAX_LINEAR_SIGNAL -> shutter = measured.shutterNanos / PROBE_FACTOR
                signal >= MIN_SIGNAL -> return signal / measured.shutterNanos
                measured.shutterNanos >= plan.longestShutter * 0.9 -> throw CalibrationException(CalibrationProblem.TOO_DARK)
                else -> shutter = measured.shutterNanos * PROBE_FACTOR
            }
        }
        throw CalibrationException(CalibrationProblem.UNSTEADY)
    }

    private fun lightShutter(shutter: Double): Long =
        plan.lightShutter(shutter, flicker()) ?: throw CalibrationException(CalibrationProblem.TOO_BRIGHT)

    private fun DarkStep.green(light: ExposureMeasurement) = greenSites.map { signal(light, it) }.average()

    /** The light must be the same in both frames. */
    private suspend fun exposeLight(dark: DarkStep, shutterNanos: Long): ExposureMeasurement = expose(dark.requestedIso, shutterNanos).also {
        val change = greenSites.maxOf { site -> it.channels[site].run { abs(firstMean - secondMean) } }
        if (change > MAX_CHANGE * abs(dark.green(it)) + MIN_CHANGE) throw CalibrationException(CalibrationProblem.UNSTEADY)
    }

    private suspend fun expose(
        iso: Int,
        shutterNanos: Long,
        use: suspend (RawFrame, RawFrame, ExposureMeasurement) -> Unit = { _, _, _ -> }
    ): ExposureMeasurement {
        currentCoroutineContext().ensureActive()
        // A frame that was asked for must be received and given back.
        return withContext(NonCancellable) {
            val frames = supervisorScope { List(2) { async { capture(iso, shutterNanos) } }.map { runCatching { it.await() } } }
            try {
                val (first, second) = frames.map { it.getOrThrow() }
                ExposureMeasurement(
                    iso = first.result[CaptureResult.SENSOR_SENSITIVITY] ?: iso,
                    shutterNanos = first.result[CaptureResult.SENSOR_EXPOSURE_TIME] ?: shutterNanos,
                    levels = first.reportedLevels,
                    channels = engine.measure(first, second)
                ).also { use(first, second, it) }
            } finally {
                frames.forEach { it.getOrNull()?.close() }
            }
        }
    }

    companion object {
        /** Half of the RAW range is the most that is compared. */
        private const val COMPARED_SIGNAL = 0.4
        private val RISING_SIGNALS = listOf(0.05, 0.1, 0.2, 0.35, 0.5, 0.7, 0.85, 1.0, 1.25, 1.6)
        private const val MIN_SIGNAL = 0.01
        private const val MAX_LINEAR_SIGNAL = 0.9
        private const val MAX_NONLINEARITY = 1.05
        /** Movement or changing light. The second value is for signals close to black. */
        private const val MAX_CHANGE = 0.03
        private const val MIN_CHANGE = 0.0005
        private const val MIN_GAIN = 0.9
        private const val MAX_NOISE_SPREAD = 1.25
        private const val SETTLE_MS = 3_000L
        private const val MAX_UNEVENNESS = 3.0
        private const val MAX_LEAK = 0.02
        private const val MAX_DARK = 0.05
        private const val HOT_PIXEL_SIGMAS = 10.0
        private const val MIN_HOT_PIXEL = 8.0
        private const val MAX_PROBES = 8
        private const val PROBE_FACTOR = 8.0

        /** Null when the camera's exposure can't be set. */
        fun create(
            metadata: CameraMetadata,
            format: RawFormat,
            engine: RawProcessingEngine,
            flicker: () -> Int?,
            capture: suspend (Int, Long) -> RawFrame
        ): SensorCalibrator? = CalibrationPlan.read(metadata)?.let { SensorCalibrator(it, metadata, format, engine, flicker, capture) }
    }
}
