package com.pilerks1.tenbitrec.camera.camerax

import androidx.camera.core.CameraState
import androidx.camera.video.VideoRecordEvent
import com.pilerks1.tenbitrec.data.diagnostics.IssueCause

/** Translates CameraX's documented exceptions and error codes; null when they don't name a cause. */
internal object CameraXIssueCauses {
    /** bindToLifecycle throws IllegalArgumentException when the camera can't run the use cases together. */
    fun ofBindFailure(error: Exception): IssueCause? =
        IssueCause.SETTINGS_REJECTED.takeIf { error is IllegalArgumentException }

    fun ofCameraState(code: Int): IssueCause? = when (code) {
        CameraState.ERROR_CAMERA_IN_USE -> IssueCause.CAMERA_IN_USE
        CameraState.ERROR_MAX_CAMERAS_IN_USE -> IssueCause.TOO_MANY_CAMERAS
        CameraState.ERROR_CAMERA_DISABLED -> IssueCause.CAMERA_DISABLED
        CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> IssueCause.DO_NOT_DISTURB
        CameraState.ERROR_STREAM_CONFIG -> IssueCause.STREAM_CONFIGURATION
        CameraState.ERROR_CAMERA_FATAL_ERROR -> IssueCause.CAMERA_FATAL
        CameraState.ERROR_CAMERA_REMOVED -> IssueCause.CAMERA_REMOVED
        CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> IssueCause.CAMERA_TEMPORARY
        else -> null
    }

    fun ofFinalize(code: Int): IssueCause? = when (code) {
        VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> IssueCause.STORAGE_FULL
        VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED -> IssueCause.FILE_SIZE_LIMIT
        VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE -> IssueCause.CAMERA_STOPPED
        VideoRecordEvent.Finalize.ERROR_INVALID_OUTPUT_OPTIONS -> IssueCause.INVALID_OUTPUT
        VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED -> IssueCause.ENCODER_FAILED
        VideoRecordEvent.Finalize.ERROR_RECORDER_ERROR -> IssueCause.RECORDER_FAILED
        VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA -> IssueCause.NO_VIDEO_DATA
        else -> null
    }
}
