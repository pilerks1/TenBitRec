package com.pilerks1.tenbitrec.camera.direct

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.view.Surface
import com.pilerks1.tenbitrec.camera.camera2.RawPreviewRanges
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata as ReportedCameraMetadata

/** Builds a RAW session's streams, the preview and the RAW output, and asks the camera about them. */
internal class RawSessionFactory(
    private val executor: Executor,
    private val preview: Surface,
    private val raw: Surface,
    private val parameters: CaptureRequest
) {
    /** The dynamic ranges the preview can use beside the RAW stream, with their profiles. */
    fun previewRanges(device: CameraDevice, metadata: ReportedCameraMetadata): Map<PreviewDynamicRange, Long> {
        val unused = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) = Unit
            override fun onConfigureFailed(session: CameraCaptureSession) = Unit
        }
        return RawPreviewRanges.query(device, metadata) { configuration(it, unused) }
    }

    suspend fun create(device: CameraDevice, previewProfile: Long): CameraCaptureSession =
        suspendCancellableCoroutine { continuation ->
            device.createCaptureSession(configuration(previewProfile, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    // Closing the device, which follows a cancellation, also closes a session that arrives late.
                    if (continuation.isActive) continuation.resume(session) else session.close()
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (continuation.isActive) continuation.resumeWithException(IllegalStateException("RAW session rejected"))
                }
            }))
        }

    private fun configuration(previewProfile: Long, callback: CameraCaptureSession.StateCallback): SessionConfiguration {
        val previewOutput = OutputConfiguration(preview)
        if (Build.VERSION.SDK_INT >= 33) previewOutput.dynamicRangeProfile = previewProfile
        val outputs = listOf(previewOutput, OutputConfiguration(raw))
        return SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, callback)
            .apply { sessionParameters = parameters }
    }
}
