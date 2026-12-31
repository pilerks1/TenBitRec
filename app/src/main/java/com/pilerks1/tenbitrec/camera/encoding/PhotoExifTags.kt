package com.pilerks1.tenbitrec.camera.encoding

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureResult
import android.os.Build
import android.os.SystemClock
import android.util.Size
import com.pilerks1.tenbitrec.camera.processing.RawFrame
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.roundToInt

/** A photo's tags, for the DNG and for the HEIC's EXIF block. */
internal object PhotoExifTags {
    private const val FULL_FRAME_DIAGONAL_MM = 43.27f
    private const val RATIONAL_SCALE = 10_000
    private const val FLASH_OFF = 16
    private val DATE = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)

    /**
     * Stops an editor should brighten the photo by: the digital gain, which the sensor's values don't have.
     * With it, a DNG opens as bright as the preview.
     */
    fun baselineExposure(frame: RawFrame) =
        TiffTag(50730, TiffTag.Type.SIGNED_RATIONAL, listOf((log2(frame.correction.digitalGain) * RATIONAL_SCALE).roundToInt(), RATIONAL_SCALE))

    /** EXIF's code for an image that must turn clockwise by [degrees] to be upright. */
    fun orientation(degrees: Int): Int = when (degrees) {
        90 -> 6
        180 -> 3
        270 -> 8
        else -> 1
    }

    /**
     * The HEIC's main directory. The rotation is also in the file itself, where HEIF puts it, but some galleries
     * read only this one.
     */
    fun heicMain(frame: RawFrame): List<TiffTag> = buildList {
        ascii(271, Build.MANUFACTURER)
        ascii(272, Build.MODEL)
        short(274, orientation(frame.orientationDegrees))
        listOf(282, 283).forEach { add(TiffTag(it, TiffTag.Type.RATIONAL, listOf(72, 1))) } // pixels per inch, which EXIF requires
        short(296, 2)
        ascii(305, "TenBitRec")
        takenAt(frame)?.let { ascii(306, DATE.format(it)) }
    }

    /** The HEIC's EXIF directory: what the DNG has in both of its own, with the ISO the image is developed to. */
    fun heicExif(frame: RawFrame, size: Size): List<TiffTag> = exif(frame, size) + buildList {
        val result = frame.result
        result[CaptureResult.SENSOR_EXPOSURE_TIME]?.let {
            add(TiffTag(33434, TiffTag.Type.RATIONAL, listOf((it / 1_000).toInt(), 1_000_000)))
        }
        result[CaptureResult.LENS_APERTURE]?.let { add(TiffTag(33437, TiffTag.Type.RATIONAL, listOf((it * 100).roundToInt(), 100))) }
        totalIso(frame)?.let { short(34855, it.coerceAtMost(0xFFFF)) }
        result[CaptureResult.LENS_FOCAL_LENGTH]?.let { add(TiffTag(37386, TiffTag.Type.RATIONAL, listOf((it * 100).roundToInt(), 100))) }
        add(TiffTag(37121, TiffTag.Type.UNDEFINED, "\u0001\u0002\u0003\u0000")) // Y, Cb, Cr
        add(TiffTag(40960, TiffTag.Type.UNDEFINED, "0100"))
        short(40961, 1) // sRGB, whose primaries BT.709 has; the file's own color tag is the exact one
    }

    private fun totalIso(frame: RawFrame): Int? = frame.correction.run { rawIso?.let { (it * digitalGain).roundToInt() } }

    /** Calibrated noise for red, green and blue. Null leaves the profile DngCreator wrote. */
    fun noiseProfile(frame: RawFrame): TiffTag? {
        val noise = frame.correction.noise ?: return null
        val red = frame.characteristics[CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT]?.takeIf { it in 0..3 } ?: return null
        val greens = noise.filterIndexed { site, _ -> site != red && site != 3 - red }
        return TiffTag(51041, TiffTag.Type.DOUBLE, listOf(noise[red].scale, noise[red].offset,
            greens.map { it.scale }.average(), greens.map { it.offset }.average(), noise[3 - red].scale, noise[3 - red].offset))
    }

    /** The tags for the DNG's EXIF directory, besides those copied from its main one. [size] is the image's. */
    fun exif(frame: RawFrame, size: Size): List<TiffTag> = buildList {
        val result = frame.result
        val isManual = result[CaptureResult.CONTROL_AE_MODE] == CameraMetadata.CONTROL_AE_MODE_OFF
        short(34850, if (isManual) 1 else 2) // exposure program: manual or normal
        add(TiffTag(36864, TiffTag.Type.UNDEFINED, "0232")) // EXIF version
        addDate(frame)
        exposureCompensation(frame)?.let { add(TiffTag(37380, TiffTag.Type.SIGNED_RATIONAL, it)) }
        subjectDistance(frame)?.let { add(TiffTag(37382, TiffTag.Type.RATIONAL, it)) }
        short(37385, FLASH_OFF)
        add(TiffTag(37510, TiffTag.Type.UNDEFINED, "ASCII\u0000\u0000\u0000Digital gain %.2fx".format(Locale.US, frame.correction.digitalGain)))
        add(TiffTag(40962, TiffTag.Type.LONG, listOf(size.width)))
        add(TiffTag(40963, TiffTag.Type.LONG, listOf(size.height)))
        short(41986, if (isManual) 1 else 0) // exposure mode
        short(41987, if (result[CaptureResult.CONTROL_AWB_MODE] == CameraMetadata.CONTROL_AWB_MODE_OFF) 1 else 0)
        fullFrameFocalLength(frame)?.let { short(41989, it) }
        val focalLength = result[CaptureResult.LENS_FOCAL_LENGTH]
        val aperture = result[CaptureResult.LENS_APERTURE]
        if (focalLength != null && aperture != null) {
            ascii(42036, "%s back camera %.1fmm f/%.1f".format(Locale.US, Build.MODEL, focalLength, aperture))
        }
    }

    private fun MutableList<TiffTag>.short(id: Int, value: Int) = add(TiffTag(id, TiffTag.Type.SHORT, listOf(value)))
    private fun MutableList<TiffTag>.ascii(id: Int, value: String) = add(TiffTag(id, TiffTag.Type.ASCII, value + "\u0000"))

    private fun MutableList<TiffTag>.addDate(frame: RawFrame) {
        val taken = takenAt(frame) ?: return
        val offset = DateTimeFormatter.ofPattern("xxx", Locale.US).format(taken)
        listOf(36867, 36868).forEach { ascii(it, DATE.format(taken)) } // taken, digitized
        listOf(36880, 36881, 36882).forEach { ascii(it, offset) }
        listOf(37520, 37521, 37522).forEach { ascii(it, "%03d".format(Locale.US, taken.nano / 1_000_000)) }
    }

    /** When the sensor started the exposure, on the clock its timestamps use. */
    private fun takenAt(frame: RawFrame): ZonedDateTime? {
        val timestamp = frame.result[CaptureResult.SENSOR_TIMESTAMP] ?: return null
        val isRealtime = frame.characteristics[CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE] ==
            CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        val ageMillis = ((if (isRealtime) SystemClock.elapsedRealtimeNanos() else System.nanoTime()) - timestamp) / 1_000_000
        return Instant.ofEpochMilli(System.currentTimeMillis() - ageMillis).atZone(ZoneId.systemDefault())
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
