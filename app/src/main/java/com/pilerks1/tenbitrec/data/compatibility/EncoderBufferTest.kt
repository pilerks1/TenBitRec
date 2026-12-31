package com.pilerks1.tenbitrec.data.compatibility

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.graphics.PixelFormat
import android.hardware.HardwareBuffer
import android.media.ImageWriter
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.EncoderCapabilities
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import androidx.annotation.RequiresApi
import com.pilerks1.tenbitrec.camera.encoding.DeviceEncoder
import com.pilerks1.tenbitrec.camera.processing.EngineResult
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

/** One way to reach an encoder without a copy, and what came of it. */
internal class BufferTestResult(val status: S, val detail: String)

/** Tries to write the encoder's own input buffers on the GPU, and to hand it one of the app's. Uses no camera. */
internal class EncoderBufferTest(private val engine: RawProcessingEngine) {
    enum class BufferKind(val label: String, val format: Int, val colorFormat: Int) {
        @SuppressLint("InlinedApi") NV12("8-bit 4:2:0", ImageFormat.YUV_420_888, CodecCapabilities.COLOR_FormatYUV420Flexible),
        @SuppressLint("InlinedApi") P010("10-bit 4:2:0", HardwareBuffer.YCBCR_P010, CodecCapabilities.COLOR_FormatYUVP010),
        RGBA_8888("8-bit RGB", PixelFormat.RGBA_8888, CodecCapabilities.COLOR_Format32bitABGR8888),
        @SuppressLint("InlinedApi") RGBA_1010102("10-bit RGB", PixelFormat.RGBA_1010102, CodecCapabilities.COLOR_Format32bitABGR2101010)
    }

    /** The encoder hands out a buffer from its input surface. */
    suspend fun throughSurface(encoder: DeviceEncoder, size: Size, kind: BufferKind): BufferTestResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return BufferTestResult(S.NOT_REPORTED, "Needs Android 13")
        return attempt { MediaCodec.createByCodecName(encoder.info.name).useCodec { codec -> onSurface(codec, encoder, size, kind) } }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun onSurface(codec: MediaCodec, encoder: DeviceEncoder, size: Size, kind: BufferKind): BufferTestResult {
        codec.configure(format(encoder, size, CodecCapabilities.COLOR_FormatSurface), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        try {
            codec.start()
            val writer = ImageWriter.Builder(surface).setHardwareBufferFormat(kind.format).setUsage(USAGE).setMaxImages(2).build()
            return writer.use { it.dequeueInputImage().use { image ->
                checkNotNull(image.hardwareBuffer) { "The image has no hardware buffer" }.use { buffer -> written(buffer) }
            } }
        } finally {
            surface.release()
        }
    }

    /** The app makes the buffer, and the encoder takes it as it is. */
    suspend fun throughBlock(encoder: DeviceEncoder, size: Size, kind: BufferKind): BufferTestResult = attempt {
        if (!HardwareBuffer.isSupported(size.width, size.height, kind.format, 1, USAGE)) return@attempt BufferTestResult(S.UNSUPPORTED, "The phone can't make this buffer")
        HardwareBuffer.create(size.width, size.height, kind.format, 1, USAGE).use { buffer ->
            val written = written(buffer)
            if (written.status != S.POSSIBLE) return@attempt written
            withTimeout(ENCODE_TIMEOUT_MS) { encodeBlock(encoder, size, kind, buffer) }
            written
        }
    }

    /** Returns once the encoder has made an image from [buffer]. */
    private suspend fun encodeBlock(encoder: DeviceEncoder, size: Size, kind: BufferKind, buffer: HardwareBuffer) {
        val thread = HandlerThread("BlockTest").apply { start() }
        val finished = CompletableDeferred<Unit>()
        try {
            MediaCodec.createByCodecName(encoder.info.name).useCodec { codec ->
                codec.setCallback(object : MediaCodec.Callback() {
                    private var isSent = false

                    override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
                        if (isSent) return
                        isSent = true
                        try {
                            codec.getQueueRequest(index).setHardwareBuffer(buffer).setPresentationTimeUs(0).setFlags(MediaCodec.BUFFER_FLAG_END_OF_STREAM).queue()
                        } catch (error: Exception) {
                            finished.completeExceptionally(error)
                        }
                    }

                    override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                        val isEnd = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) finished.complete(Unit)
                        else if (isEnd) finished.completeExceptionally(IllegalStateException("The encoder returned no image"))
                    }

                    override fun onError(codec: MediaCodec, error: MediaCodec.CodecException) {
                        finished.completeExceptionally(error)
                    }

                    override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
                }, Handler(thread.looper))
                codec.configure(format(encoder, size, kind.colorFormat), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE or MediaCodec.CONFIGURE_FLAG_USE_BLOCK_MODEL)
                codec.start()
                finished.await()
            }
        } finally {
            thread.quitSafely()
        }
    }

    private suspend fun written(buffer: HardwareBuffer): BufferTestResult = when (val result = engine.testEncoderBuffer(buffer)) {
        is EngineResult.Failure -> BufferTestResult(S.UNKNOWN, result.message)
        is EngineResult.Success -> result.value.run { BufferTestResult(if (isUsable) S.POSSIBLE else S.UNSUPPORTED, detail) }
    }

    /** An encoder that refuses a buffer says so with an exception. */
    private inline fun attempt(test: () -> BufferTestResult): BufferTestResult = try {
        test()
    } catch (timeout: TimeoutCancellationException) {
        BufferTestResult(S.UNSUPPORTED, "The encoder didn't answer")
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        BufferTestResult(S.UNSUPPORTED, "The encoder refused it (${error.message?.lineSequence()?.firstOrNull() ?: error.javaClass.simpleName})")
    }

    private inline fun <T> MediaCodec.useCodec(use: (MediaCodec) -> T): T = try { use(this) } finally { release() }

    private fun format(encoder: DeviceEncoder, size: Size, colorFormat: Int) = MediaFormat.createVideoFormat(encoder.type, size.width, size.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
        setInteger(MediaFormat.KEY_FRAME_RATE, 30)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val quality = encoder.info.getCapabilitiesForType(encoder.type).encoderCapabilities
        if (quality?.isBitrateModeSupported(EncoderCapabilities.BITRATE_MODE_CQ) == true) {
            setInteger(MediaFormat.KEY_BITRATE_MODE, EncoderCapabilities.BITRATE_MODE_CQ)
            setInteger(MediaFormat.KEY_QUALITY, quality.qualityRange.upper)
        } else setInteger(MediaFormat.KEY_BIT_RATE, TEST_BITRATE)
    }

    private companion object {
        const val USAGE = HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_VIDEO_ENCODE
        const val TEST_BITRATE = 20_000_000
        const val ENCODE_TIMEOUT_MS = 2_000L
    }
}
