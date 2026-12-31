package com.pilerks1.tenbitrec.ui.camera.state

import android.os.Build
import com.pilerks1.tenbitrec.camera.calibration.CalibrationException
import com.pilerks1.tenbitrec.camera.calibration.CalibrationProblem
import com.pilerks1.tenbitrec.camera.calibration.DarkCalibration
import com.pilerks1.tenbitrec.camera.calibration.SensorCalibrator
import com.pilerks1.tenbitrec.camera.camera2.CameraCatalog
import com.pilerks1.tenbitrec.camera.camera2.RAW_CAMERA_ID
import com.pilerks1.tenbitrec.camera.control.CameraControlCoordinator
import com.pilerks1.tenbitrec.camera.direct.Camera2RawSessionManager
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
import com.pilerks1.tenbitrec.data.calibration.CalibrationRepository
import com.pilerks1.tenbitrec.data.calibration.DynamicRange
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.data.storage.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the calibration screen shows. A problem is why the setup must be tried again. */
sealed interface CalibrationStep {
    data object Intro : CalibrationStep
    data class CoverLens(val problem: CalibrationProblem? = null) : CalibrationStep
    data class FaceWall(val problem: CalibrationProblem? = null) : CalibrationStep
    data class Measuring(val isLensCovered: Boolean, val progress: Float = 0f) : CalibrationStep
    data class Done(val ranges: List<DynamicRange>, val hotPixels: Int, val isLinear: Boolean, val isRangeApproximate: Boolean) : CalibrationStep
}

/**
 * Runs the sensor calibration for the RAW format in use. It needs RAW mode's camera, so it switches there for as
 * long as it takes.
 */
internal class CalibrationController(
    private val uiState: MutableStateFlow<CameraUiState>,
    private val scope: CoroutineScope,
    private val rawManager: Camera2RawSessionManager,
    private val catalog: CameraCatalog,
    private val engine: RawProcessingEngine,
    private val controls: CameraControlCoordinator,
    private val calibrations: CalibrationRepository,
    private val preferences: AppPreferences,
    private val reporter: ErrorReporter,
    private val switchTo: (CaptureMode) -> Unit
) {
    private var job: Job? = null
    private var dark: DarkCalibration? = null
    /** The mode to go back to. */
    private var previousMode: CaptureMode? = null

    /** Shows the screen once, and again after an Android update, which makes the saved results useless. */
    fun offer() {
        val state = uiState.value
        if (state.calibration != null || state.isRecording || !state.canCalibrate || preferences.calibrationAnsweredFor == Build.FINGERPRINT) return
        scope.launch {
            calibrations.load()
            if (state.rawCamera?.stream?.format !in calibrations.state.value) open()
        }
    }

    fun open() = uiState.update { if (it.canCalibrate && it.calibration == null) it.copy(calibration = CalibrationStep.Intro) else it }

    /** The screen's main button. */
    fun next() {
        when (uiState.value.calibration) {
            CalibrationStep.Intro -> show(CalibrationStep.CoverLens())
            is CalibrationStep.CoverLens -> run(isLensCovered = true) { calibrator, onProgress ->
                dark = calibrator.measureDark(onProgress)
                show(CalibrationStep.FaceWall())
            }
            is CalibrationStep.FaceWall -> run(isLensCovered = false) { calibrator, onProgress ->
                val calibration = calibrator.measureLight(checkNotNull(dark), onProgress)
                calibrations.save(calibration)
                show(CalibrationStep.Done(calibration.dynamicRanges(calibrator.greenSites), calibration.hotPixels.size,
                    calibration.isLinear, calibration.isRangeApproximate))
            }
            is CalibrationStep.Done -> close()
            is CalibrationStep.Measuring, null -> Unit
        }
    }

    /** Also cancels a running measurement, which keeps the previous results. */
    fun close() {
        preferences.calibrationAnsweredFor = Build.FINGERPRINT
        val running = job
        scope.launch {
            running?.cancel()
            running?.join()
            controls.holdLens(false)
            dark = null
            uiState.update { it.copy(calibration = null) }
            previousMode?.takeIf { it != uiState.value.captureMode }?.let(switchTo)
            previousMode = null
        }
    }

    private fun show(step: CalibrationStep) = uiState.update { if (it.calibration == null) it else it.copy(calibration = step) }

    private fun run(isLensCovered: Boolean, measure: suspend (SensorCalibrator, (Float) -> Unit) -> Unit) {
        if (job?.isActive == true) return
        show(CalibrationStep.Measuring(isLensCovered))
        job = scope.launch {
            val problem = try {
                val format = openCamera()
                val metadata = catalog.camera(RAW_CAMERA_ID).metadata.getOrThrow()
                controls.holdLens(true)
                val calibrator = checkNotNull(SensorCalibrator.create(metadata, format, engine, rawManager::sceneFlicker, rawManager::captureFixed))
                measure(calibrator) { show(CalibrationStep.Measuring(isLensCovered, it)) }
                return@launch
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: CalibrationException) {
                expected.problem
            } catch (error: Exception) {
                // Leaving the app closes the camera, which ends up here too.
                reporter.report(IssueCode.CALIBRATION, "calibrateSensor", error, notify = false)
                CalibrationProblem.FAILED
            }
            show(if (isLensCovered) CalibrationStep.CoverLens(problem) else CalibrationStep.FaceWall(problem))
        }
    }

    /** Waits for RAW mode's camera, and for photos that are still being saved. Returns the format it delivers. */
    private suspend fun openCamera() = checkNotNull(withTimeoutOrNull(CAMERA_TIMEOUT_MS) {
        if (uiState.value.captureMode != CaptureMode.RAW) {
            previousMode = uiState.value.captureMode
            switchTo(CaptureMode.RAW)
        }
        val state = uiState.first { it.captureMode != CaptureMode.RAW || it.isCameraReady && it.rawPhotoQueue.photos == 0 }
        state.rawCamera?.stream?.format?.takeIf { state.captureMode == CaptureMode.RAW }
    }) { "RAW mode's camera didn't open" }

    private companion object {
        const val CAMERA_TIMEOUT_MS = 20_000L
    }
}
