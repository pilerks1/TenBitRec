package com.pilerks1.tenbitrec.camera.encoding

import android.annotation.SuppressLint
import android.media.MediaCodec
import android.media.MediaCodecInfo.EncoderCapabilities
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.util.Size
import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import java.io.FileDescriptor
import java.nio.ByteBuffer

/** How the encoder laid out its input and its tiles, and how long the whole file took, the start included. */
class HeifEncodeResult(
    val inputFormat: MediaFormat,
    val outputFormat: MediaFormat,
    /** Whether the app had to add the color tag itself. */
    val isColorTagAdded: Boolean,
    val millis: Long
)

/**
 * Writes one image as a HEIC with the phone's hardware encoder, which cuts it into tiles itself. Creating it
 * starts the encoder, which takes about as long as encoding, so a photo does that while the camera still works.
 * Must be closed. Everything blocks, so use it from an IO dispatcher. [quality] is 0 to 100, or null for the
 * encoder's own.
 */
class StillHeifEncoder(
    private val encoder: HeicEncoder,
    val size: Size,
    private val encoding: PhotoEncoding,
    private val quality: Int?
) : AutoCloseable {
    private val created = SystemClock.elapsedRealtime()
    private val codec = MediaCodec.createByCodecName(encoder.name)

    init {
        try {
            codec.configure(requestedFormat(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (error: Exception) {
            codec.release()
            throw error
        }
    }

    /**
     * Call once. [image] has this encoder's size and encoding, and can be given back once [onInputCopied] is
     * called. [exif] is the TIFF block from [StillExifBuilder]. [orientationDegrees] turns the image upright,
     * clockwise.
     */
    fun encode(
        image: YuvImage,
        orientationDegrees: Int,
        exif: ByteArray,
        output: FileDescriptor,
        onInputCopied: () -> Unit = {}
    ): HeifEncodeResult {
        // The wait for the camera doesn't count.
        val deadline = SystemClock.elapsedRealtime() + TIME_LIMIT_MS
        val inputFormat = codec.inputFormat
        queueImage(image, deadline)
        onInputCopied()
        val outputFormat = HeifFile(output, orientationDegrees, exif).use { drain(it, deadline) }
        val isColorTagAdded = HeifColorTag.addIfMissing(output, encoding)
        return HeifEncodeResult(inputFormat, outputFormat, isColorTagAdded, SystemClock.elapsedRealtime() - created)
    }

    override fun close() = codec.release()

    private fun requestedFormat(): MediaFormat {
        return MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_IMAGE_ANDROID_HEIC, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, checkNotNull(encoder.inputFormat(encoding)) { "No ${encoding.displayName} input" })
            setInteger(MediaFormat.KEY_COLOR_STANDARD, encoding.standard)
            encoding.transfer?.let { setInteger(MediaFormat.KEY_COLOR_TRANSFER, it) }
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_FULL)
            setInteger(MediaFormat.KEY_FRAME_RATE, 1)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0)
            if (encoder.hasConstantQuality) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, EncoderCapabilities.BITRATE_MODE_CQ)
                // Set even when it is the default: left out, the S24's encoder uses 100 instead of the 80 Android lists.
                (quality ?: encoder.defaultQuality)?.let { percent -> setInteger(MediaFormat.KEY_QUALITY, encoder.quality.run { lower + (upper - lower) * percent / 100 }) }
            } else {
                // Without constant quality: a quarter of the uncompressed size at full quality.
                val bits = size.width.toLong() * size.height * 3 / 2 * encoding.bitDepth
                setInteger(MediaFormat.KEY_BIT_RATE, encoder.bitrates.clamp((bits / 4 * (quality ?: encoder.defaultQuality ?: 100) / 100).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()))
            }
        }
    }

    private fun queueImage(image: YuvImage, deadline: Long) {
        val index = awaitBuffer(deadline) { codec.dequeueInputBuffer(it) }
        // Read first: asking for the image makes this buffer object invalid.
        val capacity = checkNotNull(codec.getInputBuffer(index)).capacity()
        image.copyTo(checkNotNull(codec.getInputImage(index)) { "The encoder doesn't describe its input" })
        codec.queueInputBuffer(index, 0, capacity, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
    }

    /** Moves every tile into the file. */
    private fun drain(file: HeifFile, deadline: Long): MediaFormat {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = awaitBuffer(deadline) { codec.dequeueOutputBuffer(info, it) }
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                file.start(codec.outputFormat)
                continue
            }
            val isConfiguration = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (info.size > 0 && !isConfiguration) file.write(checkNotNull(codec.getOutputBuffer(index)), info)
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return file.finish()
        }
    }

    private inline fun awaitBuffer(deadline: Long, dequeue: (timeoutMicros: Long) -> Int): Int {
        while (true) {
            val left = deadline - SystemClock.elapsedRealtime()
            check(left > 0) { "The photo encoder took too long" }
            val index = dequeue(left * 1_000)
            if (index >= 0 || index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) return index
        }
    }

    private companion object {
        const val TIME_LIMIT_MS = 10_000L
    }
}

/** One HEIC being written. Closing it before [finish] leaves an unusable file, which the caller deletes. */
private class HeifFile(output: FileDescriptor, orientationDegrees: Int, private val exif: ByteArray) : AutoCloseable {
    private val muxer = MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_HEIF).apply { setOrientationHint(orientationDegrees) }
    private var format: MediaFormat? = null
    private var track = 0
    private var hasImage = false

    fun start(outputFormat: MediaFormat) {
        check(format == null) { "The encoder changed its format" }
        outputFormat.setInteger(MediaFormat.KEY_IS_DEFAULT, 1)
        track = muxer.addTrack(outputFormat)
        muxer.start()
        format = outputFormat
    }

    fun write(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        checkNotNull(format) { "The encoder reported no format" }
        muxer.writeSampleData(track, data, info)
        hasImage = true
    }

    @SuppressLint("WrongConstant") // the approved exception below
    fun finish(): MediaFormat {
        check(hasImage) { "The encoder returned no image" }
        val block = ByteBuffer.allocateDirect(EXIF_HEADER.size + exif.size).put(EXIF_HEADER).put(exif)
        block.flip()
        val info = MediaCodec.BufferInfo().apply { set(0, block.remaining(), 0, BUFFER_FLAG_MUXER_DATA) }
        muxer.writeSampleData(track, block, info)
        muxer.stop()
        return checkNotNull(format)
    }

    override fun close() = muxer.release()

    private companion object {
        val EXIF_HEADER = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)

        /**
         * MediaCodec.BUFFER_FLAG_MUXER_DATA, a hidden constant. MediaMuxer has no other way to take EXIF, and
         * Jetpack's HeifWriter uses it too. An approved exception (docs/raw-mode.md).
         */
        const val BUFFER_FLAG_MUXER_DATA = 16
    }
}
