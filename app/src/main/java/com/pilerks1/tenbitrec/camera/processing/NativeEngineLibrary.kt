package com.pilerks1.tenbitrec.camera.processing

import android.os.Build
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

    /** Packs a frame loop's handle into [output], which the calls below take until [destroyFrameLoop]. */
    external fun createFrameLoop(profile: ByteBuffer, profileSize: Int, bits: Int, width: Int, height: Int, output: ByteBuffer): Int
    external fun frameLoopSurface(handle: Long): Surface
    external fun reservePhoto(handle: Long, photoId: Long, timeoutMillis: Long): Int
    external fun submitPhotoResult(handle: Long, result: ByteBuffer, size: Int): Int
    external fun failPhoto(handle: Long, photoId: Long)
    external fun releasePhoto(handle: Long, photoId: Long)
    external fun endFrameLoop(handle: Long)
    external fun destroyFrameLoop(handle: Long)

    /** Reserved photos whose frame hasn't arrived, by id. */
    val waitingPhotos = ConcurrentHashMap<Long, CompletableDeferred<ByteBuffer>>()

    /** Native code calls this on the frame loop's thread, once per reserved photo. */
    @JvmStatic
    fun onPhotoFrame(photoId: Long, status: Int, pixels: ByteBuffer?) {
        val photo = waitingPhotos.remove(photoId) ?: return
        if (pixels != null) photo.complete(pixels)
        else photo.completeExceptionally(RawFrameLostException(RawFrameStatus.of(status)))
    }
}
