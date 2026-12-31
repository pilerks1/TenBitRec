package com.pilerks1.tenbitrec.camera.camera2

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.SurfaceHolder
import com.pilerks1.tenbitrec.camera.model.CameraCapabilities
import com.pilerks1.tenbitrec.camera.model.NANOS_PER_SECOND
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange
import com.pilerks1.tenbitrec.camera.model.RawFormat

/** The one camera RAW mode uses. */
const val RAW_CAMERA_ID = "0"

/**
 * The streams of a RAW session. The preview buffer keeps the sensor's orientation, [sensorOrientation]
 * degrees from upright.
 */
data class RawStreamCapabilities(
    val format: RawFormat,
    val rawSize: Size,
    val previewSize: Size,
    val maxFps: Int,
    val sensorOrientation: Int
) {
    companion object {
        /**
         * Null when the camera has no such RAW stream or no 4:3 preview to go with it. A packed format must also
         * have the bit depth of the sensor's white level: only then are its values known to be on the scale the
         * black and white levels use.
         */
        fun read(metadata: CameraMetadata, format: RawFormat): RawStreamCapabilities? {
            val streams = metadata[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP] ?: return null
            val rawSize = streams.getOutputSizes(ImageFormat.RAW_SENSOR).orEmpty().maxByOrNull { it.pixels } ?: return null
            val whiteLevel = metadata[CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL] ?: return null
            if (format != RawFormat.UNPACKED && (Int.SIZE_BITS - whiteLevel.countLeadingZeroBits() != format.bits ||
                    rawSize !in streams.getOutputSizes(imageFormat(format)).orEmpty())) return null
            val previewSize = previewSize(streams) ?: return null
            return RawStreamCapabilities(
                format = format,
                rawSize = rawSize,
                previewSize = previewSize,
                maxFps = maxFps(streams, imageFormat(format), rawSize, previewSize),
                sensorOrientation = metadata[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0
            )
        }

        fun imageFormat(format: RawFormat): Int = when (format) {
            RawFormat.RAW10 -> ImageFormat.RAW10
            RawFormat.RAW12 -> ImageFormat.RAW12
            RawFormat.RAW14 -> RAW14
            RawFormat.UNPACKED -> ImageFormat.RAW_SENSOR
        }

        /** The fastest rate of a RAW stream, beside a [preview] when there is one. */
        fun maxFps(streams: StreamConfigurationMap, format: Int, size: Size, preview: Size?): Int = maxFps(maxOf(
            streams.getOutputMinFrameDuration(format, size),
            preview?.let { streams.getOutputMinFrameDuration(SurfaceHolder::class.java, it) } ?: 0L
        ))

        /** ImageFormat.RAW14, from Android 17. No earlier version lists a stream with it. */
        private const val RAW14 = 44

        /** Android guarantees a preview up to 1080p beside a full-size RAW stream. */
        private fun previewSize(streams: StreamConfigurationMap): Size? =
            streams.getOutputSizes(SurfaceHolder::class.java).orEmpty()
                .filter { it.width * 3 == it.height * 4 && it.width <= 1920 && it.height <= 1080 }
                .maxByOrNull { it.pixels }

        /** Durations are rounded to nanoseconds, so 33,333,334 still counts as 30. An unknown one (0) allows 30. */
        private fun maxFps(frameDurationNanos: Long): Int =
            if (frameDurationNanos <= 0L) RawFrameRates.DEFAULT_FPS
            else (NANOS_PER_SECOND.toDouble() / frameDurationNanos + 0.01).toInt().coerceAtLeast(1)

        private val Size.pixels: Long get() = width.toLong() * height
    }
}

/** How far the sensor's image must turn clockwise to be upright on a display at [displayRotation] (Surface.ROTATION_*). */
fun uprightDegrees(sensorOrientation: Int, displayRotation: Int): Int {
    val displayDegrees = when (displayRotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
    return (sensorOrientation - displayDegrees + 360) % 360
}

/** Everything RAW mode knows about its camera before opening it. */
data class RawCamera(
    val capabilities: CameraCapabilities,
    val stream: RawStreamCapabilities,
    /** The preview's dynamic ranges as the camera lists them. Opening it may rule some out. */
    val previewRanges: List<PreviewDynamicRange>,
    /** The size of a photo, and what its width and height are multiples of. The photo encoder decides both. */
    val photoSize: Size,
    val photoAlignment: Size,
    /** The photo encoder's own quality, from 0 to 100; null when Android doesn't say. */
    val defaultPhotoQuality: Int?
) {
    /** The ISO slider ends where the RAW stops following it, when the calibration found that below the analog limit. */
    fun withGainLimit(iso: Int): RawCamera {
        val range = capabilities.isoRange ?: return this
        val limit = iso.coerceIn(range.lower, range.upper)
        return copy(capabilities = capabilities.copy(isoRange = Range(range.lower, limit), raw = capabilities.raw?.copy(analogIsoLimit = limit)))
    }
}
