package com.pilerks1.tenbitrec.camera.encoding

import com.pilerks1.tenbitrec.camera.camera2.CameraRequestSupersededException
import com.pilerks1.tenbitrec.camera.processing.RawFrame
import com.pilerks1.tenbitrec.camera.processing.RawFrameLostException
import com.pilerks1.tenbitrec.camera.processing.RawFrameStatus
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCause
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.data.storage.MediaDestination
import com.pilerks1.tenbitrec.data.storage.MediaStorageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Owns every photo from the press until its file is saved or its failure is reported. Lives as long as the
 * process, so a photo finishes after the camera screen is gone. Call from the main thread.
 */
class RawOutputCoordinator(private val storage: MediaStorageManager, private val reporter: ErrorReporter) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _photosInProgress = MutableStateFlow(0)
    val photosInProgress = _photosInProgress.asStateFlow()

    /** Runs [capture] and saves its frame. Ignored while [MAX_PHOTOS] are in progress. */
    fun savePhoto(destination: MediaDestination, capture: suspend () -> RawFrame) {
        if (_photosInProgress.value >= MAX_PHOTOS) return
        val name = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss", Locale.US).format(LocalDateTime.now())
        _photosInProgress.update { it + 1 }
        scope.launch {
            var operation = "capturePhoto"
            try {
                capture().use { frame ->
                    operation = "writeDng"
                    withContext(Dispatchers.IO) { writeDng(frame, destination, "$name.${StillDngWriter.EXTENSION}") }
                }
            } catch (error: Exception) {
                reporter.report(IssueCode.RAW_PHOTO, operation, error, cause = causeOf(error))
            } finally {
                _photosInProgress.update { it - 1 }
            }
        }
    }

    private fun writeDng(frame: RawFrame, destination: MediaDestination, fileName: String) {
        val output = storage.createPhoto(destination, fileName, StillDngWriter.MIME_TYPE)
        try {
            BufferedOutputStream(FileOutputStream(output.fileDescriptor), WRITE_BUFFER_BYTES).run {
                StillDngWriter.write(frame, this)
                flush()
            }
            DngExifSection.add(output.fileDescriptor, listOf(DngPhotoTags.baselineExposure(frame)), DngPhotoTags.exif(frame))
            output.complete()
        } finally {
            output.abort() // Does nothing once the file is complete.
        }
    }

    private fun causeOf(error: Exception): IssueCause? = when {
        error is CameraRequestSupersededException -> IssueCause.CAMERA_CLOSED
        error !is RawFrameLostException -> null
        error.status == RawFrameStatus.SESSION_ENDED -> IssueCause.CAMERA_CLOSED
        error.status == RawFrameStatus.TIMED_OUT -> IssueCause.TIMED_OUT
        else -> null
    }

    companion object {
        /** One for each buffer of the native frame loop. */
        const val MAX_PHOTOS = 2
        private const val WRITE_BUFFER_BYTES = 256 * 1024
    }
}
