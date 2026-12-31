package com.pilerks1.tenbitrec.camera.encoding

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureResult
import android.os.Build
import android.os.SystemClock
import com.pilerks1.tenbitrec.camera.processing.RawFrame
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.roundToInt

/** One TIFF tag. [value] holds numbers for the number types and text for the others. */
internal class DngTag(val id: Int, val type: Type, val value: Any) {
    enum class Type(val code: Int, val bytes: Int) {
        ASCII(2, 1), SHORT(3, 2), LONG(4, 4), RATIONAL(5, 8), UNDEFINED(7, 1), SIGNED_RATIONAL(10, 8)
    }
}

/** What DngCreator leaves out, or puts only in the DNG's main directory. */
internal object DngPhotoTags {
    private const val FULL_FRAME_DIAGONAL_MM = 43.27f
    private const val RATIONAL_SCALE = 10_000
    private const val FLASH_OFF = 16
    private val DATE = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)

    /**
     * Stops an editor should brighten the photo by: the digital gain, which the sensor's values don't have.
     * With it, a DNG opens as bright as the preview.
     */
    fun baselineExposure(frame: RawFrame) =
        DngTag(50730, DngTag.Type.SIGNED_RATIONAL, listOf((log2(frame.digitalGain) * RATIONAL_SCALE).roundToInt(), RATIONAL_SCALE))

    /** The tags for the EXIF directory, besides those copied from the main one. */
    fun exif(frame: RawFrame): List<DngTag> = buildList {
        val result = frame.result
        val isManual = result[CaptureResult.CONTROL_AE_MODE] == CameraMetadata.CONTROL_AE_MODE_OFF
        short(34850, if (isManual) 1 else 2) // exposure program: manual or normal
        add(DngTag(36864, DngTag.Type.UNDEFINED, "0232")) // EXIF version
        addDate(frame)
        exposureCompensation(frame)?.let { add(DngTag(37380, DngTag.Type.SIGNED_RATIONAL, it)) }
        subjectDistance(frame)?.let { add(DngTag(37382, DngTag.Type.RATIONAL, it)) }
        short(37385, FLASH_OFF)
        add(DngTag(37510, DngTag.Type.UNDEFINED, "ASCII\u0000\u0000\u0000Digital gain %.2fx".format(Locale.US, frame.digitalGain)))
        add(DngTag(40962, DngTag.Type.LONG, listOf(frame.size.width)))
        add(DngTag(40963, DngTag.Type.LONG, listOf(frame.size.height)))
        short(41986, if (isManual) 1 else 0) // exposure mode
        short(41987, if (result[CaptureResult.CONTROL_AWB_MODE] == CameraMetadata.CONTROL_AWB_MODE_OFF) 1 else 0)
        fullFrameFocalLength(frame)?.let { short(41989, it) }
        val focalLength = result[CaptureResult.LENS_FOCAL_LENGTH]
        val aperture = result[CaptureResult.LENS_APERTURE]
        if (focalLength != null && aperture != null) {
            ascii(42036, "%s back camera %.1fmm f/%.1f".format(Locale.US, Build.MODEL, focalLength, aperture))
        }
    }

    private fun MutableList<DngTag>.short(id: Int, value: Int) = add(DngTag(id, DngTag.Type.SHORT, listOf(value)))
    private fun MutableList<DngTag>.ascii(id: Int, value: String) = add(DngTag(id, DngTag.Type.ASCII, value + "\u0000"))

    /** When the sensor started the exposure, on the clock its timestamps use. */
    private fun MutableList<DngTag>.addDate(frame: RawFrame) {
        val timestamp = frame.result[CaptureResult.SENSOR_TIMESTAMP] ?: return
        val isRealtime = frame.characteristics[CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE] ==
            CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        val ageMillis = ((if (isRealtime) SystemClock.elapsedRealtimeNanos() else System.nanoTime()) - timestamp) / 1_000_000
        val taken = Instant.ofEpochMilli(System.currentTimeMillis() - ageMillis).atZone(ZoneId.systemDefault())
        val offset = DateTimeFormatter.ofPattern("xxx", Locale.US).format(taken)
        listOf(36867, 36868).forEach { ascii(it, DATE.format(taken)) } // taken, digitized
        listOf(36880, 36881, 36882).forEach { ascii(it, offset) }
        listOf(37520, 37521, 37522).forEach { ascii(it, "%03d".format(Locale.US, taken.nano / 1_000_000)) }
    }

    private fun exposureCompensation(frame: RawFrame): List<Int>? {
        val index = frame.result[CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION] ?: return null
        val step = frame.characteristics[CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP] ?: return null
        return listOf(index * step.numerator, step.denominator)
    }

    /** Focus is in 1/m. Left out where the camera doesn't relate it to real distances, and at infinity. */
    private fun subjectDistance(frame: RawFrame): List<Int>? {
        val calibration = frame.characteristics[CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION]
        if (calibration == null || calibration == CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED) return null
        val diopters = frame.result[CaptureResult.LENS_FOCUS_DISTANCE]?.takeIf { it > 0f } ?: return null
        return listOf((RATIONAL_SCALE / diopters).roundToInt(), RATIONAL_SCALE)
    }

    private fun fullFrameFocalLength(frame: RawFrame): Int? {
        val focalLength = frame.result[CaptureResult.LENS_FOCAL_LENGTH] ?: return null
        val sensor = frame.characteristics[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE] ?: return null
        val pixels = frame.characteristics[CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE] ?: return null
        val diagonal = hypot(sensor.width * frame.size.width / pixels.width, sensor.height * frame.size.height / pixels.height)
        return (focalLength * FULL_FRAME_DIAGONAL_MM / diagonal).roundToInt()
    }
}
