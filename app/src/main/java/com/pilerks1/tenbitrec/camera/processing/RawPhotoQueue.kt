package com.pilerks1.tenbitrec.camera.processing

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.pilerks1.tenbitrec.camera.camera2.RawCamera
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The memory photos need, in bytes: [perPhoto] until it is saved, and [shared] however many there are. */
data class RawPhotoMemory(val perPhoto: Long, val shared: Long) {
    companion object {
        /** Photos whose encoder runs at the same time. The others wait for one. */
        const val MAX_ENCODERS = 2

        fun of(camera: RawCamera, savesDng: Boolean): RawPhotoMemory {
            val format = camera.stream.format
            val pixels = camera.stream.rawSize.run { width.toLong() * height }
            val raw = pixels * format.bits / 8
            val image = camera.photoSize.run { width.toLong() * height } * 3 / 2
            val sixteenBit = pixels * 2
            return RawPhotoMemory(
                perPhoto = raw + image + if (savesDng && raw != sixteenBit) sixteenBit else 0L,
                // The camera's own buffers, the engine's mosaic, and each encoder's copy of its image.
                shared = raw * RawFrameLoop.READER_IMAGES + sixteenBit + image * MAX_ENCODERS
            )
        }
    }
}

/** The photos between their press and their saved files. */
data class RawPhotoQueueState(
    val photos: Int = 0,
    /** Of those, the ones whose frame hasn't come yet. */
    val waitingForCamera: Int = 0,
    val bytes: Long = 0L,
    /** What photos may use at most, with what they share. */
    val limitBytes: Long = 0L,
    val isMemoryLow: Boolean = false,
    /** Android ended the background service. Lasts until the queue is empty. */
    val isServiceTimedOut: Boolean = false
) {
    /** An empty queue always takes a photo, however little memory the phone has. */
    fun accepts(photo: RawPhotoMemory): Boolean = photos == 0 ||
        !isMemoryLow && !isServiceTimedOut && waitingForCamera < RawFrameLoop.PAIRING_PLACES &&
        photo.shared + bytes + photo.perPhoto <= limitBytes
}

/**
 * Counts photos and their memory, process-wide, and keeps [RawProcessingService] running while there are any.
 * Call from the main thread.
 */
class RawPhotoQueue(private val context: Context, private val reporter: ErrorReporter) {
    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private val _state = MutableStateFlow(RawPhotoQueueState(limitBytes = limitBytes(context)))
    val state = _state.asStateFlow()

    /** False when there is no room for the photo. Otherwise [onFrame] and [leave] must follow, once each. */
    fun enter(photo: RawPhotoMemory): Boolean {
        change { it }
        if (!_state.value.accepts(photo)) return false
        change { it.copy(photos = it.photos + 1, waitingForCamera = it.waitingForCamera + 1, bytes = it.bytes + photo.perPhoto) }
        if (_state.value.photos == 1) startService()
        return true
    }

    /** The photo doesn't need the camera any more, with or without a frame. */
    fun onFrame() = change { it.copy(waitingForCamera = it.waitingForCamera - 1) }

    fun leave(photo: RawPhotoMemory) = change {
        val left = it.photos - 1
        it.copy(photos = left, bytes = it.bytes - photo.perPhoto, isServiceTimedOut = it.isServiceTimedOut && left > 0)
    }

    /** Photos in progress go on for as long as the process lives. */
    fun onServiceTimeout() {
        change { it.copy(isServiceTimedOut = it.photos > 0) }
        reporter.report(IssueCode.RAW_BACKGROUND, "serviceTimeout")
    }

    /** Android's memory state is read with every change, because it has no event for its recovery. */
    private fun change(change: (RawPhotoQueueState) -> RawPhotoQueueState) {
        val isMemoryLow = memoryInfo().lowMemory
        _state.update { change(it).copy(isMemoryLow = isMemoryLow) }
    }

    private fun startService() {
        try {
            ContextCompat.startForegroundService(context, Intent(context, RawProcessingService::class.java))
        } catch (error: IllegalStateException) {
            // The app was left at the same moment. The photo goes on without the service.
            reporter.report(IssueCode.RAW_BACKGROUND, "startService", error)
        }
    }

    private fun memoryInfo() = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)

    companion object {
        /** Of the phone's memory. */
        private const val LIMIT_PERCENT = 5

        fun limitBytes(context: Context): Long = ActivityManager.MemoryInfo()
            .also(context.getSystemService(ActivityManager::class.java)::getMemoryInfo).totalMem * LIMIT_PERCENT / 100
    }
}
