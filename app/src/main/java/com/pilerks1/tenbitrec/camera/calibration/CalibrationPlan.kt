package com.pilerks1.tenbitrec.camera.calibration

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.util.Range
import com.pilerks1.tenbitrec.camera.model.NANOS_PER_SECOND
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata as ReportedCameraMetadata

/** The exposures a calibration uses on one camera. Null [read] means that its exposure can't be set. */
internal class CalibrationPlan(isoRange: Range<Int>, analogLimit: Int, private val shutterRange: Range<Long>) {
    /** The lowest ISO, each doubling, the analog limit, and the highest ISO. Doublings close to those two are left out. */
    val isoSteps: List<Int> = buildList {
        fun addDoublings(from: Int, until: Int) {
            add(from)
            var iso = from * 2L
            while (iso < until * CLOSE) {
                add(iso.toInt())
                iso *= 2
            }
        }
        if (analogLimit > isoRange.lower && analogLimit < isoRange.upper) {
            addDoublings(isoRange.lower, analogLimit)
            addDoublings(analogLimit, isoRange.upper)
        } else addDoublings(isoRange.lower, isoRange.upper)
        if (isoRange.upper > last()) add(isoRange.upper)
    }

    val darkShutter: Long = shutterRange.clamp(NANOS_PER_SECOND / 250)
    /** Longer frames would make the calibration slow without showing more. */
    val longestShutter: Long = minOf(shutterRange.upper, 2L * NANOS_PER_SECOND).coerceAtLeast(shutterRange.lower)
    val longShutters: List<Long> = listOf(longestShutter / 4, longestShutter / 2, longestShutter)

    /**
     * [shutter] as the camera can expose it. In light that flickers, [flicker] (STATISTICS_SCENE_FLICKER) says how
     * fast, and only whole pulses are equally bright in every frame. Null when even one pulse is too long.
     */
    fun lightShutter(shutter: Double, flicker: Int?): Long? {
        val pulse = when (flicker) {
            CameraMetadata.STATISTICS_SCENE_FLICKER_50HZ -> NANOS_PER_SECOND / 100
            CameraMetadata.STATISTICS_SCENE_FLICKER_60HZ -> NANOS_PER_SECOND / 120
            else -> return if (shutter < shutterRange.lower) null else shutter.toLong().coerceAtMost(longestShutter)
        }
        val pulses = (shutter.coerceAtMost(longestShutter.toDouble()) / pulse).toLong()
        return if (pulses == 0L) null else pulses * pulse
    }

    companion object {
        private const val CLOSE = 0.9

        fun read(metadata: ReportedCameraMetadata): CalibrationPlan? {
            val canSetExposure = metadata[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES]
                ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
            val isoRange = metadata[CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE]
            val shutterRange = metadata[CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE]
            if (!canSetExposure || isoRange == null || shutterRange == null) return null
            return CalibrationPlan(isoRange, metadata[CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY] ?: isoRange.upper, shutterRange)
        }
    }
}
