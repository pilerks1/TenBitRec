package com.pilerks1.tenbitrec.camera.camera2

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import com.pilerks1.tenbitrec.camera.model.CameraCapabilities
import com.pilerks1.tenbitrec.camera.model.CameraControlValues
import com.pilerks1.tenbitrec.camera.model.ExposureMode
import com.pilerks1.tenbitrec.camera.model.NANOS_PER_SECOND
import com.pilerks1.tenbitrec.camera.model.UNITY_POST_RAW_SENSITIVITY_BOOST

/**
 * A photo's request. [digitalGain] is what the engine adds on top of the sensor's gain; null when only the
 * photo's own result can tell, because the camera's AE sets its exposure.
 */
data class RawPhotoExposure(val overrides: CameraRequestOverrides, val digitalGain: Int?) {
    companion object {
        /** Exactly this exposure, for the calibration, whatever [framing] has. */
        fun fixed(framing: CameraRequestOverrides, iso: Int, shutterNanos: Long) = RawPhotoExposure(
            framing.plus(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                .plus(CaptureRequest.SENSOR_SENSITIVITY, iso)
                .plus(CaptureRequest.SENSOR_EXPOSURE_TIME, shutterNanos)
                .plus(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(shutterNanos, NANOS_PER_SECOND / RawFrameRates.DEFAULT_FPS)),
            UNITY_POST_RAW_SENSITIVITY_BOOST
        )

        /**
         * Starts from the preview's request, [framing]. Whatever the camera's AE decides is kept as it is. In
         * full manual the preview asks for the total gain, and a photo for the sensor's gain alone.
         */
        fun compile(
            framing: CameraRequestOverrides,
            controls: CameraControlValues,
            capabilities: CameraCapabilities?
        ): RawPhotoExposure {
            val iso = controls.isoValue
            if (iso == null || ExposureMode.resolve(controls, capabilities) != ExposureMode.FULL_MANUAL) {
                return RawPhotoExposure(framing, null)
            }
            return RawPhotoExposure(framing.plus(CaptureRequest.SENSOR_SENSITIVITY, iso),
                controls.postRawSensitivityBoost ?: UNITY_POST_RAW_SENSITIVITY_BOOST)
        }
    }
}
