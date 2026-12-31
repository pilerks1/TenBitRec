package com.pilerks1.tenbitrec.camera.processing

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.model.UNITY_POST_RAW_SENSITIVITY_BOOST
import com.pilerks1.tenbitrec.data.calibration.NoiseModel
import com.pilerks1.tenbitrec.data.calibration.SensorCalibration

/** Black for each place in the color filter's quad, and white, in RAW values. */
class RawLevels(val black: FloatArray, val white: Float) {
    companion object {
        fun reported(result: TotalCaptureResult, metadata: CameraMetadata) = RawLevels(
            black = result[CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL] ?: static(metadata),
            white = (result[CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL]
                ?: checkNotNull(metadata[CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL])).toFloat()
        )

        fun static(metadata: CameraMetadata) = FloatArray(4).also { levels ->
            val pattern = checkNotNull(metadata[CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN])
            for (index in levels.indices) levels[index] = pattern.getOffsetForIndex(index % 2, index / 2).toFloat()
        }
    }
}

/**
 * What a frame really contains, from what the phone reports and, where there is one, the sensor's calibration.
 * [digitalGain] is all the gain the engine must add.
 */
class FrameCorrection(
    val levels: RawLevels,
    /** The gain in the RAW, as an ISO. Null when the phone reports none. */
    val rawIso: Float?,
    val digitalGain: Float,
    /** In quad order. Null leaves the phone's own noise profile. */
    val noise: List<NoiseModel>?
) {
    companion object {
        /** [requestedGain] is the user's, in hundredths; null when the camera's AE set the exposure. */
        fun of(result: TotalCaptureResult, metadata: CameraMetadata, calibration: SensorCalibration?, requestedGain: Int?): FrameCorrection {
            val reported = RawLevels.reported(result, metadata)
            val gain = (requestedGain ?: result[CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST] ?: UNITY_POST_RAW_SENSITIVITY_BOOST)
                .toFloat() / UNITY_POST_RAW_SENSITIVITY_BOOST
            val iso = result[CaptureResult.SENSOR_SENSITIVITY] ?: return FrameCorrection(reported, null, gain, null)
            val measured = calibration?.at(iso)
            // Without a calibration, gain above the analog limit is taken as missing from the RAW.
            val limit = metadata[CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY] ?: iso
            val missing = SensorCalibration.missingGain(iso, measured?.rawIso ?: minOf(iso, limit).toDouble())
            return FrameCorrection(
                levels = if (measured == null) reported else RawLevels(
                    black = FloatArray(4) { reported.black[it] + measured.blackOffset[it] },
                    white = calibration.whiteLevel?.coerceAtMost(reported.white) ?: reported.white
                ),
                rawIso = iso / missing,
                digitalGain = gain * missing,
                noise = measured?.noise
            )
        }
    }
}
