package com.pilerks1.tenbitrec.camera.processing

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.TotalCaptureResult
import android.util.Size
import android.view.Surface
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** How a photo's frame ended. [nativeValue] matches `FrameStatus` in raw_frame_loop.h. */
enum class RawFrameStatus(val nativeValue: Int) {
    READY(0),
    CAPTURE_FAILED(1),
    TIMED_OUT(2),
    SESSION_ENDED(3),
    IMAGE_INVALID(4);

    companion object {
        fun of(value: Int): RawFrameStatus = entries.firstOrNull { it.nativeValue == value } ?: IMAGE_INVALID
    }
}

class RawFrameLostException(val status: RawFrameStatus, cause: Throwable? = null) : Exception("RAW frame lost: $status", cause)

/**
 * One captured RAW frame. [pixels] is native memory: 16 bits each, without row padding, and valid only until
 * [close], which must follow. [orientationDegrees] turns the image upright, clockwise.
 */
class RawFrame internal constructor(
    val pixels: ByteBuffer,
    val size: Size,
    val result: TotalCaptureResult,
    val characteristics: CameraCharacteristics,
    val orientationDegrees: Int,
    /** What belongs on top of the sensor's gain; 1 is none. */
    val digitalGain: Float,
    private val release: () -> Unit
) : AutoCloseable {
    override fun close() = release()
}

/**
 * Kotlin's side of one camera session's native frame loop, whose [surface] is the session's RAW output. Every
 * reserved photo ends exactly once, as a frame or a [RawFrameLostException]. The native loop is freed once it
 * is closed and every frame has been returned.
 */
class RawFrameLoop internal constructor(
    private val handle: Long,
    private val metadata: CameraMetadata,
    private val size: Size,
    private val engineDispatcher: CoroutineDispatcher
) {
    private class Photo(val orientationDegrees: Int, val pixels: CompletableDeferred<ByteBuffer>) {
        @Volatile var result: TotalCaptureResult? = null
        @Volatile var digitalGain = 1f
        @Volatile var failure: Throwable? = null
    }

    val surface: Surface = NativeEngineLibrary.frameLoopSurface(handle)
    // Orders the calls that no caller waits for.
    private val scope = CoroutineScope(engineDispatcher)
    private val photos = ConcurrentHashMap<Long, Photo>()

    // Used only on the engine's thread.
    private var unreturned = 0
    private var isClosed = false
    private var isDestroyed = false

    /**
     * Takes a buffer for one photo, before its request is submitted, and returns the photo's id. The caller
     * must then call [await], and must not be cancelled before it.
     */
    suspend fun reserve(orientationDegrees: Int, timeoutMillis: Long): Long = withContext(engineDispatcher) {
        if (isClosed) throw RawFrameLostException(RawFrameStatus.SESSION_ENDED)
        val id = nextPhotoId.getAndIncrement()
        val pixels = CompletableDeferred<ByteBuffer>()
        NativeEngineLibrary.waitingPhotos[id] = pixels
        val status = EngineStatus.of(NativeEngineLibrary.reservePhoto(handle, id, timeoutMillis))
        if (status != EngineStatus.OK) {
            NativeEngineLibrary.waitingPhotos.remove(id)
            throw IllegalStateException("No room for a photo: $status")
        }
        photos[id] = Photo(orientationDegrees, pixels)
        unreturned++
        id
    }

    suspend fun await(id: Long): RawFrame {
        val photo = photos.getValue(id)
        try {
            val pixels = photo.pixels.await()
            return RawFrame(pixels, size, checkNotNull(photo.result), metadata.characteristics,
                photo.orientationDegrees, photo.digitalGain) { giveBack(id) }
        } catch (error: Exception) {
            giveBack(id)
            throw if (error is RawFrameLostException) RawFrameLostException(error.status, photo.failure) else error
        } finally {
            photos.remove(id)
        }
    }

    /** The photo's capture result, from the camera's thread. */
    fun onResult(id: Long, result: TotalCaptureResult, digitalGain: Float) {
        val photo = photos[id] ?: return
        photo.digitalGain = digitalGain
        photo.result = result
        try {
            val packed = FrameContractCodec.encodeFrame(id, result, metadata, size, digitalGain)
            launchCall {
                val status = EngineStatus.of(NativeEngineLibrary.submitPhotoResult(handle, packed, packed.position()))
                if (status != EngineStatus.OK) fail(id, IllegalStateException("Capture result refused: $status"))
            }
        } catch (error: Exception) {
            fail(id, error)
        }
    }

    /** The camera won't deliver this photo, or it was never requested. */
    fun fail(id: Long, reason: Throwable? = null) {
        val photo = photos[id] ?: return
        photo.failure = reason
        launchCall { NativeEngineLibrary.failPhoto(handle, id) }
    }

    /** Waits until no photo needs the camera any more. */
    suspend fun awaitCaptures() = photos.values.forEach { it.pixels.join() }

    /** Call once the camera is closed. Frames that are being saved stay valid. */
    suspend fun close() = withContext(NonCancellable + engineDispatcher) {
        NativeEngineLibrary.endFrameLoop(handle)
        surface.release()
        isClosed = true
        destroyWhenUnused()
    }

    private fun giveBack(id: Long) {
        launchCall {
            NativeEngineLibrary.releasePhoto(handle, id)
            unreturned--
            destroyWhenUnused()
        }
    }

    private fun destroyWhenUnused() {
        if (!isClosed || unreturned > 0) return
        isDestroyed = true
        NativeEngineLibrary.destroyFrameLoop(handle)
    }

    /** A camera callback can come later than everything that keeps the native loop alive. */
    private fun launchCall(call: () -> Unit) {
        scope.launch { if (!isDestroyed) call() }
    }

    private companion object {
        /** Unique in the process, because photos of two sessions can be in progress at once. */
        val nextPhotoId = AtomicLong(1)
    }
}
