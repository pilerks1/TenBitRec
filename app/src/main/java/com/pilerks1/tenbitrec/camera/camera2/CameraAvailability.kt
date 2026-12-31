package com.pilerks1.tenbitrec.camera.camera2

import android.hardware.camera2.CameraManager
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * Suspends until Android reports the camera as free, which it is only once every client, this app
 * included, has really closed it. Returns at once when it already is.
 */
suspend fun CameraManager.awaitAvailable(cameraId: String, executor: Executor) {
    var callback: CameraManager.AvailabilityCallback? = null
    try {
        suspendCancellableCoroutine { continuation ->
            callback = object : CameraManager.AvailabilityCallback() {
                override fun onCameraAvailable(id: String) {
                    if (id == cameraId && continuation.isActive) continuation.resume(Unit)
                }
            }.also { registerAvailabilityCallback(executor, it) }
        }
    } finally {
        callback?.let(::unregisterAvailabilityCallback)
    }
}
