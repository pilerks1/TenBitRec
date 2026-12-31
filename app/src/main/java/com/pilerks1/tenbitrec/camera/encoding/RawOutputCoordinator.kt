package com.pilerks1.tenbitrec.camera.encoding

import com.pilerks1.tenbitrec.camera.camera2.CameraRequestSupersededException
import com.pilerks1.tenbitrec.camera.processing.EngineStatus
import com.pilerks1.tenbitrec.camera.processing.RawDevelopException
import com.pilerks1.tenbitrec.camera.processing.RawFrame
import com.pilerks1.tenbitrec.camera.processing.RawFrameLostException
import com.pilerks1.tenbitrec.camera.processing.RawFrameStatus
import com.pilerks1.tenbitrec.camera.processing.RawPhotoMemory
import com.pilerks1.tenbitrec.camera.processing.RawPhotoQueue
import com.pilerks1.tenbitrec.camera.processing.RawPhotoRequest
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCause
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.data.storage.MediaStorageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Owns every photo from the press until its files are saved or their failure is reported. Lives as long as
 * the process, so a photo finishes after the camera screen is gone. Call from the main thread.
 */
class RawOutputCoordinator(
    storage: MediaStorageManager,
    private val queue: RawPhotoQueue,
    private val reporter: ErrorReporter
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writer = RawPhotoWriter(storage)
    val queueState = queue.state
    /** A phone runs only so many encoders at once, so later photos wait for one, in order. */
    private val encoderPlaces = Semaphore(RawPhotoMemory.MAX_ENCODERS)
    private var lastTime = ""
    private var photosAtLastTime = 0

    /** Runs [capture] and saves what [job] asks for. Returns false, and does nothing, when there is no room for it. */
    fun savePhoto(job: RawPhotoJob, capture: suspend (RawPhotoRequest) -> RawFrame): Boolean {
        if (!queue.enter(job.memory)) return false
        val name = nextName()
        // Starting it takes a while, so it runs beside the camera. A failure shows when the photo needs it.
        val encoder = scope.async(Dispatchers.IO) { startEncoder(job) }
        scope.launch {
            try {
                val taken = try {
                    capture(RawPhotoRequest(job.develop, wantsSensorPixels = job.savesDng))
                } finally {
                    queue.onFrame()
                }
                taken.use { frame ->
                    // Separate files: one can fail without losing the other.
                    coroutineScope {
                        launch { reporting("writeHeic") { saveHeic(frame, encoder, job, name) } }
                        if (job.savesDng) launch {
                            reporting("writeDng") { withContext(Dispatchers.IO) { writer.writeDng(frame, job.destination, name) } }
                        }
                    }
                }
            } catch (error: Exception) {
                report("capturePhoto", error)
            } finally {
                close(encoder)
                queue.leave(job.memory)
            }
        }
        return true
    }

    /** Holds one of [encoderPlaces] until [close], unless it fails. */
    private suspend fun startEncoder(job: RawPhotoJob): StillHeifEncoder {
        encoderPlaces.acquire()
        try {
            return writer.startEncoder(job)
        } catch (error: Exception) {
            encoderPlaces.release()
            throw error
        }
    }

    private suspend fun saveHeic(frame: RawFrame, encoder: Deferred<StillHeifEncoder>, job: RawPhotoJob, name: String) =
        frame.awaitImage().use { image ->
            val started = encoder.await()
            withContext(Dispatchers.IO) { writer.writeHeic(frame, image, started, job, name) }
        }

    /** Also when no photo came for it. */
    private suspend fun close(encoder: Deferred<StillHeifEncoder>) {
        val started = try {
            encoder.await()
        } catch (_: Exception) {
            return // It never started, which saveHeic has reported if there was a photo.
        }
        try {
            withContext(Dispatchers.IO) { started.close() }
        } catch (_: Exception) {
            // The photo itself is saved or reported by now.
        } finally {
            encoderPlaces.release()
        }
    }

    private suspend fun reporting(operation: String, action: suspend () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            report(operation, error)
        }
    }

    private fun report(operation: String, error: Exception) = reporter.report(codeOf(error), operation, error, cause = causeOf(error))

    private fun codeOf(error: Exception): IssueCode = when {
        error !is RawDevelopException -> IssueCode.RAW_PHOTO
        error.status == EngineStatus.DEVICE_LOST -> IssueCode.GPU_DEVICE_LOST
        else -> IssueCode.RAW_PROCESSING
    }

    private fun causeOf(error: Exception): IssueCause? = when {
        error is CameraRequestSupersededException -> IssueCause.CAMERA_CLOSED
        error !is RawFrameLostException -> null
        error.status == RawFrameStatus.SESSION_ENDED -> IssueCause.CAMERA_CLOSED
        error.status == RawFrameStatus.TIMED_OUT -> IssueCause.TIMED_OUT
        else -> null
    }

    /** The time of the press. A second photo in the same second gets a number, so its HEIC and DNG keep one name. */
    private fun nextName(): String {
        val time = TIME.format(LocalDateTime.now())
        photosAtLastTime = if (time == lastTime) photosAtLastTime + 1 else 1
        lastTime = time
        return if (photosAtLastTime == 1) time else "$time-$photosAtLastTime"
    }

    private companion object {
        val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss", Locale.US)
    }
}
