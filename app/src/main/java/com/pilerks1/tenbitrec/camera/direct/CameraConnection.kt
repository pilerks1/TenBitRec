package com.pilerks1.tenbitrec.camera.direct

import android.annotation.SuppressLint
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import com.pilerks1.tenbitrec.data.diagnostics.IssueCause
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.Executor

/** The camera was taken away or failed. [canReturn] when it may simply become free again. */
internal class CameraLostException(message: String, val issueCause: IssueCause?, val canReturn: Boolean) : Exception(message)

/** One opening of one camera, from the request until Android confirms it closed. Never reused. */
internal class CameraConnection(
    private val manager: CameraManager,
    private val cameraId: String,
    private val executor: Executor
) {
    private val opened = CompletableDeferred<CameraDevice>()
    private val lost = CompletableDeferred<CameraLostException>()
    private val closed = CompletableDeferred<Unit>()
    @Volatile private var device: CameraDevice? = null
    private var isRequested = false

    private val callback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            device = camera
            opened.complete(camera)
        }

        override fun onDisconnected(camera: CameraDevice) =
            lose(camera, CameraLostException("Camera disconnected", IssueCause.CAMERA_IN_USE, canReturn = true))

        override fun onError(camera: CameraDevice, error: Int) = lose(camera, CameraLostException(
            "Camera error $error", causeOf(error),
            canReturn = error == ERROR_CAMERA_IN_USE || error == ERROR_MAX_CAMERAS_IN_USE
        ))

        override fun onClosed(camera: CameraDevice) {
            closed.complete(Unit)
        }

        private fun lose(camera: CameraDevice, reason: CameraLostException) {
            device = camera
            opened.completeExceptionally(reason)
            lost.complete(reason)
        }
    }

    // The camera screen exists only once the camera permission is granted.
    @SuppressLint("MissingPermission")
    suspend fun open(): CameraDevice {
        isRequested = true
        try {
            manager.openCamera(cameraId, executor, callback)
        } catch (error: Exception) {
            closed.complete(Unit)
            val reason = if (error is CameraAccessException) error.toLoss() else error
            opened.completeExceptionally(reason)
            throw reason
        }
        return opened.await()
    }

    val isLost: Boolean get() = lost.isCompleted

    suspend fun awaitLoss(): CameraLostException = lost.await()

    /** Returns once the camera is really closed. A camera that is still opening is closed as soon as it has. */
    suspend fun close() {
        if (!isRequested) return
        opened.join()
        device?.close()
        closed.await()
    }

    private fun CameraAccessException.toLoss() = when (reason) {
        CameraAccessException.CAMERA_IN_USE -> lost(IssueCause.CAMERA_IN_USE, canReturn = true)
        CameraAccessException.MAX_CAMERAS_IN_USE -> lost(IssueCause.TOO_MANY_CAMERAS, canReturn = true)
        CameraAccessException.CAMERA_DISABLED -> lost(IssueCause.CAMERA_DISABLED, canReturn = false)
        CameraAccessException.CAMERA_DISCONNECTED -> lost(IssueCause.CAMERA_REMOVED, canReturn = true)
        else -> lost(IssueCause.CAMERA_FATAL, canReturn = false)
    }

    private fun CameraAccessException.lost(cause: IssueCause, canReturn: Boolean) =
        CameraLostException(message ?: "Camera access error $reason", cause, canReturn).also { it.initCause(this) }

    private companion object {
        fun causeOf(error: Int): IssueCause? = when (error) {
            CameraDevice.StateCallback.ERROR_CAMERA_IN_USE -> IssueCause.CAMERA_IN_USE
            CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> IssueCause.TOO_MANY_CAMERAS
            CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> IssueCause.CAMERA_DISABLED
            CameraDevice.StateCallback.ERROR_CAMERA_DEVICE, CameraDevice.StateCallback.ERROR_CAMERA_SERVICE -> IssueCause.CAMERA_FATAL
            else -> null
        }
    }
}
