package com.pilerks1.tenbitrec.camera.direct

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.view.Surface
import com.pilerks1.tenbitrec.camera.model.RawControlLimits
import com.pilerks1.tenbitrec.camera.model.UNITY_POST_RAW_SENSITIVITY_BOOST
import com.pilerks1.tenbitrec.camera.processing.RawFrameLoop

/** Sends photo results and failures to the frame loop, and the preview's results to [onPreviewResult]. */
internal class RawCaptureCallback(
    private val frames: RawFrameLoop,
    private val limits: RawControlLimits?,
    private val onPreviewResult: (TotalCaptureResult) -> Unit
) : CameraCaptureSession.CaptureCallback() {

    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
        val photo = request.tag as? RawPhotoTag ?: return onPreviewResult(result)
        val gain = photo.digitalGain ?: result[CaptureResult.SENSOR_SENSITIVITY]?.let {
            limits?.split(it, result[CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST])?.digitalGain
        } ?: UNITY_POST_RAW_SENSITIVITY_BOOST
        frames.onResult(photo.photoId, result, gain.toFloat() / UNITY_POST_RAW_SENSITIVITY_BOOST)
    }

    override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) =
        fail(request, "Capture failed (${failure.reason})")

    override fun onCaptureBufferLost(session: CameraCaptureSession, request: CaptureRequest, target: Surface, frameNumber: Long) =
        fail(request, "RAW buffer lost")

    private fun fail(request: CaptureRequest, message: String) {
        val photo = request.tag as? RawPhotoTag ?: return
        frames.fail(photo.photoId, IllegalStateException(message))
    }
}
