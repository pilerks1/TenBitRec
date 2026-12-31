package com.pilerks1.tenbitrec.camera.processing

import android.hardware.HardwareBuffer
import android.os.Build
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * The only native functions in the app. Call them on [RawProcessingEngine]'s thread, after [load].
 * Native code registers them by name, so proguard-rules.pro keeps this object.
 */
internal object NativeEngineLibrary {
    /** The engine is built for 64-bit Arm only; the rest of the app runs on every ABI. */
    val isSupportedAbi: Boolean get() = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"

    /** Loads the library once; later calls do nothing. Throws [UnsatisfiedLinkError]. */
    fun load() = System.loadLibrary("tenbitrec_engine")

    /** Both fill a direct buffer that [GpuDescriptionCodec] reads, and return an [EngineStatus] value. */
    external fun describeDevice(output: ByteBuffer): Int
    external fun testPipelines(output: ByteBuffer): Int

    /** Fills [output] with the names of the processor's optional math instructions. Needs no GPU. */
    external fun processorFeatures(output: ByteBuffer): Int

    /** Packs the engine's handle into [output]. Only one engine may exist, and nothing may use it when it is destroyed. */
    external fun createEngine(configuration: ByteBuffer, size: Int, output: ByteBuffer): Int
    external fun destroyEngine(engine: Long)
    /** Gives back what a callback lent. Reading the buffer afterwards reads freed memory. */
    external fun releaseBuffer(engine: Long, token: Long)

    /** Packs a frame loop's handle into [output], which the calls below take until [destroyFrameLoop]. */
    external fun createFrameLoop(engine: Long, profile: ByteBuffer, profileSize: Int, bits: Int, width: Int, height: Int, output: ByteBuffer): Int
    external fun frameLoopSurface(handle: Long): Surface
    external fun reservePhoto(handle: Long, photoId: Long, timeoutMillis: Long, request: ByteBuffer, size: Int): Int
    external fun submitPhotoResult(handle: Long, result: ByteBuffer, size: Int): Int
    external fun failPhoto(handle: Long, photoId: Long)
    external fun endFrameLoop(handle: Long)
    external fun destroyFrameLoop(handle: Long)

    /** Compare two frames of 16-bit values and fill [output] for `CalibrationCodec`. They use neither the engine nor the GPU. */
    external fun measureFrames(first: ByteBuffer, second: ByteBuffer, width: Int, height: Int, black: FloatArray, white: Float, output: ByteBuffer): Int
    external fun findHotPixels(first: ByteBuffer, second: ByteBuffer, width: Int, height: Int, threshold: Double, output: ByteBuffer): Int

    /** Try to use a buffer on the GPU in place, and fill [output] with [BufferImport]s. No engine may exist. */
    external fun testRawImport(buffer: HardwareBuffer?, rows: ByteBuffer, rowStride: Int, output: ByteBuffer): Int
    external fun testEncoderBuffer(buffer: HardwareBuffer, output: ByteBuffer): Int
    /** Develops a made-up frame, which ends in [onPhotoDeveloped]. [layout] is listed in compatibility_bridge.cpp. */
    external fun developTestPhoto(engine: Long, photoId: Long, rows: ByteBuffer, rowStride: Int, layout: IntArray, black: Float, white: Float): Int

    /** What native code says about an image, before anyone has claimed it. */
    class ImageEvent(val status: EngineStatus, val message: String?, val buffer: LentBuffer?, val size: Size, val rowStride: Int)

    /** Reserved photos whose frame hasn't arrived, by id. A frame without sensor pixels completes with null. */
    val waitingFrames = ConcurrentHashMap<Long, CompletableDeferred<LentBuffer?>>()
    /** Photos whose image isn't finished. */
    val waitingImages = ConcurrentHashMap<Long, (ImageEvent) -> Unit>()

    /** Native code calls this on the frame loop's thread, once per reserved photo. */
    @JvmStatic
    fun onPhotoFrame(photoId: Long, status: Int, token: Long, pixels: ByteBuffer?) {
        val photo = waitingFrames.remove(photoId) ?: return
        val frameStatus = RawFrameStatus.of(status)
        if (frameStatus == RawFrameStatus.READY) photo.complete(pixels?.let { LentBuffer(token, it) })
        else photo.completeExceptionally(RawFrameLostException(frameStatus))
    }

    /** Native code calls this on the engine's worker thread, once per ready frame that is developed. */
    @JvmStatic
    fun onPhotoDeveloped(photoId: Long, status: Int, token: Long, pixels: ByteBuffer?, width: Int, height: Int, rowStride: Int, message: String?) {
        val photo = waitingImages.remove(photoId) ?: return
        photo(ImageEvent(EngineStatus.of(status), message, pixels?.let { LentBuffer(token, it) }, Size(width, height), rowStride))
    }
}
