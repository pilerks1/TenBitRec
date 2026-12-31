package com.pilerks1.tenbitrec.camera.processing

import android.hardware.camera2.TotalCaptureResult
import android.util.Size
import android.view.Surface
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.data.calibration.SensorCalibration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** How a photo's frame ended. [nativeValue] matches `FrameStatus` in photo_events.h. */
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
 * Kotlin's side of one camera session's native frame loop, whose [surface] is the session's RAW output. Every
 * reserved photo ends exactly once, as a frame or a [RawFrameLostException]. A frame stays valid after the
 * loop is closed.
 */
class RawFrameLoop internal constructor(
    private val handle: Long,
    private val metadata: CameraMetadata,
    private val size: Size,
    private val calibration: () -> SensorCalibration?,
    private val engine: RawProcessingEngine,
    private val engineDispatcher: CoroutineDispatcher
) {
    private class Photo(
        val orientationDegrees: Int,
        val alignment: Size,
        /** Null when no image was asked for. */
        val image: CompletableDeferred<DevelopedPhoto>?
    ) {
        val pixels = CompletableDeferred<LentBuffer?>()
        @Volatile var result: TotalCaptureResult? = null
        @Volatile var correction: FrameCorrection? = null
        @Volatile var failure: Throwable? = null
    }

    val surface: Surface = NativeEngineLibrary.frameLoopSurface(handle)
    // Orders the calls that no caller waits for.
    private val scope = CoroutineScope(engineDispatcher)
    private val photos = ConcurrentHashMap<Long, Photo>()
    private var isDestroyed = false // used only on the engine's thread

    /**
     * Takes the memory for one photo, before its request is submitted, and returns the photo's id. The caller
     * must then call [await], and must not be cancelled before it.
     */
    suspend fun reserve(request: RawPhotoRequest, orientationDegrees: Int, timeoutMillis: Long): Long = withContext(engineDispatcher) {
        if (isDestroyed) throw RawFrameLostException(RawFrameStatus.SESSION_ENDED)
        val id = nextPhotoId.getAndIncrement()
        val photo = Photo(orientationDegrees, request.develop?.alignment ?: Size(2, 2),
            request.develop?.let { CompletableDeferred<DevelopedPhoto>() })
        NativeEngineLibrary.waitingFrames[id] = photo.pixels
        photo.image?.let { image -> NativeEngineLibrary.waitingImages[id] = { image.finish(it) } }
        val packed = FrameContractCodec.encodeRequest(request)
        val status = EngineStatus.of(NativeEngineLibrary.reservePhoto(handle, id, timeoutMillis, packed, packed.position()))
        if (status != EngineStatus.OK) {
            NativeEngineLibrary.waitingFrames.remove(id)
            NativeEngineLibrary.waitingImages.remove(id)
            throw RawDevelopException(status, "No room for a photo: $status")
        }
        photos[id] = photo
        engine.addUser()
        id
    }

    suspend fun await(id: Long): RawFrame {
        val photo = photos.getValue(id)
        try {
            val pixels = photo.pixels.await()
            val result = checkNotNull(photo.result)
            return RawFrame(pixels?.pixels, photo.image, size, result, metadata.characteristics, photo.orientationDegrees,
                checkNotNull(photo.correction), RawLevels.reported(result, metadata)) { giveBack(photo, pixels) }
        } catch (error: Exception) {
            // Without a frame, nothing was lent and nothing will be developed.
            NativeEngineLibrary.waitingImages.remove(id)
            scope.launch { engine.removeUser() }
            throw if (error is RawFrameLostException) RawFrameLostException(error.status, photo.failure) else error
        } finally {
            photos.remove(id)
        }
    }

    /** The photo's capture result, from the camera's thread. [requestedGain] is as in [FrameCorrection.of]. */
    fun onResult(id: Long, result: TotalCaptureResult, requestedGain: Int?) {
        val photo = photos[id] ?: return
        try {
            val correction = FrameCorrection.of(result, metadata, calibration(), requestedGain)
            photo.correction = correction
            photo.result = result
            val packed = FrameContractCodec.encodeFrame(id, result, metadata, size, correction, photo.alignment)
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

    /** Call once the camera is closed. */
    suspend fun close() = withContext(NonCancellable + engineDispatcher) {
        NativeEngineLibrary.endFrameLoop(handle)
        surface.release()
        isDestroyed = true
        NativeEngineLibrary.destroyFrameLoop(handle)
        engine.removeUser()
    }

    private fun CompletableDeferred<DevelopedPhoto>.finish(event: NativeEngineLibrary.ImageEvent) {
        val buffer = event.buffer
        if (buffer == null) completeExceptionally(RawDevelopException(event.status, event.message ?: event.status.name))
        else complete(DevelopedPhoto(buffer.pixels, event.size, event.rowStride) { scope.launch { engine.giveBack(buffer) } })
    }

    /** The engine always finishes a photo, so an image that nobody waited for is still given back. */
    private fun giveBack(photo: Photo, pixels: LentBuffer?) {
        scope.launch {
            pixels?.let(engine::giveBack)
            try {
                photo.image?.await()?.close()
            } catch (_: RawDevelopException) {
                // There is no image, and whoever waited for it has been told.
            }
            // After the image's own return, which was launched first.
            scope.launch { engine.removeUser() }
        }
    }

    /** A camera callback can come later than the loop's end. */
    private fun launchCall(call: () -> Unit) {
        scope.launch { if (!isDestroyed) call() }
    }

    companion object {
        /** How many photos may wait for their frame at once: `kMaxWaiting` in raw_frame_loop.h. */
        const val PAIRING_PLACES = 4
        /** The camera's own RAW buffers: one per place, one being copied, and the reader's spare. */
        const val READER_IMAGES = PAIRING_PLACES + 2
        /** Unique in the process, because photos of two sessions can be in progress at once. */
        internal val nextPhotoId = AtomicLong(1)
    }
}
