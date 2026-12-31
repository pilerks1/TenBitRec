package com.pilerks1.tenbitrec.ui.camera.state

import com.pilerks1.tenbitrec.camera.camera2.CameraRequestSupersededException
import com.pilerks1.tenbitrec.camera.camera2.IspRequestSettings
import com.pilerks1.tenbitrec.camera.control.CameraControlCoordinator
import com.pilerks1.tenbitrec.camera.control.DesiredCameraState
import com.pilerks1.tenbitrec.camera.model.Camera2Control
import com.pilerks1.tenbitrec.camera.model.Camera2Settings
import com.pilerks1.tenbitrec.camera.model.CameraCapabilities
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.camera.model.ExposureMode
import com.pilerks1.tenbitrec.camera.model.UNITY_POST_RAW_SENSITIVITY_BOOST
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.data.telemetry.TelemetryCoordinator
import com.pilerks1.tenbitrec.ui.camera.CameraRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Applies manual controls and owns the screen exposure-transition job. */
internal class ManualControlsController(
    private val uiState: MutableStateFlow<CameraUiState>,
    private val scope: CoroutineScope,
    private val telemetryCoordinator: TelemetryCoordinator,
    private val controlCoordinator: CameraControlCoordinator,
    private val cameraRuntime: CameraRuntime,
    private val reporter: ErrorReporter,
    private val requestRebind: () -> Unit
) {
    private var exposureTransitionJob: Job? = null
    private var exposureTransitionGeneration = 0L

    /** Supersede a handoff without changing UI state before its caller applies a new snapshot. */
    fun cancelTransition() {
        exposureTransitionJob?.cancel()
        exposureTransitionGeneration++
    }

    fun normalizeManualControls() {
        uiState.update { state ->
            fun normalized(controls: ManualControlsState, caps: CameraCapabilities?) = if (caps == null) controls
                else ManualControlsTransitions.normalize(controls, caps, state.selectedFps, state.previewSettings.frameRate)
            state.copy(
                cameraXControls = normalized(state.cameraXControls, state.cameraXCapabilities),
                rawControls = normalized(state.rawControls, state.rawCamera?.capabilities)
            )
        }
    }

    fun updateManualControls(updater: (ManualControlsState) -> ManualControlsState) {
        val currentUi = uiState.value
        if (currentUi.isExposureTransitioning || currentUi.isPresetBusy || !currentUi.arePresetsInitialized) return
        val caps = currentUi.cameraCapabilities
        val telemetry = telemetryCoordinator.currentCameraTelemetry()
        val oldControls = currentUi.manualControlsState
        val rawIso = telemetry.sensorSensitivityIso?.let { caps?.raw?.split(it, telemetry.postRawSensitivityBoost) }
        val exposureDefaults = ManualControlsTransitions.ExposureDefaults(
            isoValue = rawIso?.analogIso ?: telemetry.sensorSensitivityIso,
            shutterNanos = telemetry.shutterNanos,
            postRawSensitivityBoost = rawIso?.digitalGain ?: telemetry.postRawSensitivityBoost
                ?: UNITY_POST_RAW_SENSITIVITY_BOOST
        )
        val (newState, triggersRebind) = ManualControlsTransitions.calculateNextState(
            oldControls,
            caps,
            exposureDefaults,
            currentUi.selectedFps,
            currentUi.previewSettings.frameRate,
            updater
        )
        if (!cameraRuntime.usesCameraHardware) {
            uiState.update { it.withManualControls(newState) }
            return
        }

        if (
            caps != null &&
            ExposureMode.resolve(oldControls, caps) != ExposureMode.resolve(newState, caps)
        ) {
            beginExposureTransition(
                oldControls = oldControls,
                targetControls = newState,
                defaults = exposureDefaults,
                triggersRebind = triggersRebind
            )
            return
        }

        uiState.update { it.withManualControls(newState) }

        if (triggersRebind) requestRebind()
        applyCameraControls(coalesce = true)
    }

    private fun beginExposureTransition(
        oldControls: ManualControlsState,
        targetControls: ManualControlsState,
        defaults: ManualControlsTransitions.ExposureDefaults,
        triggersRebind: Boolean
    ) {
        exposureTransitionJob?.cancel()
        val generation = ++exposureTransitionGeneration
        uiState.update {
            it.withManualControls(it.manualControlsState.copy(isLowLightBoostEnabled = targetControls.isLowLightBoostEnabled))
                .copy(isExposureTransitioning = true)
        }

        exposureTransitionJob = scope.launch {
            var resolved: ManualControlsState? = null
            try {
                resolved = controlCoordinator.transition(
                    previous = oldControls.copy(
                        isoValue = oldControls.isoValue ?: defaults.isoValue,
                        ssValueNanos = oldControls.ssValueNanos ?: defaults.shutterNanos,
                        postRawSensitivityBoost = oldControls.postRawSensitivityBoost ?: defaults.postRawSensitivityBoost
                    ),
                    target = buildDesiredCameraState(targetControls),
                    waitToLockAe = uiState.value.let {
                        if (it.captureMode == CaptureMode.RAW) it.rawSettings.camera.isWaitToLockAeEnabled else it.isWaitToLockAeEnabled
                    }
                )
            } catch (_: CameraRequestSupersededException) {
                // A rebind or newer transition owns the camera now.
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                reporter.report(IssueCode.CAMERA_CONTROL, "exposureTransition", error)
            } finally {
                if (generation == exposureTransitionGeneration) {
                    uiState.update {
                        // A failed RAW handoff may return to auto, where fewer frame rates are allowed.
                        val controls = resolved?.let { values ->
                            it.cameraCapabilities?.takeIf { caps -> caps.raw != null }
                                ?.let { caps -> ManualControlsTransitions.withRawFrameRate(values, caps) } ?: values
                        }
                        it.withManualControls(controls ?: it.manualControlsState).copy(isExposureTransitioning = false)
                    }
                }
            }
            if (resolved == null || generation != exposureTransitionGeneration) return@launch
            if (triggersRebind) requestRebind()
        }
    }

    fun setLowLightBoostRequested(enabled: Boolean) {
        val current = uiState.value
        if (enabled && (!current.isLowLightBoostEligible || !current.isCameraReady || current.isExposureTransitioning)) return
        if (current.manualControlsState.isLowLightBoostEnabled == enabled) return
        uiState.update { it.withManualControls(it.manualControlsState.copy(isLowLightBoostEnabled = enabled)) }
        applyCameraControls()
    }

    private fun buildDesiredCameraState(controls: ManualControlsState = uiState.value.manualControlsState): DesiredCameraState {
        val state = uiState.value
        return DesiredCameraState(
            controls = controls,
            settings = if (state.captureMode == CaptureMode.RAW) rawRequestSettings(state) else IspRequestSettings(
                gamma = state.gammaSettings,
                camera2 = state.camera2Settings
            ),
            capabilities = state.cameraCapabilities,
            selectedFps = state.selectedFps,
            previewFpsRange = state.previewSettings.frameRate
        )
    }

    /** RAW mode sends no tone curve and no processing overrides, which would change only the preview. */
    private fun rawRequestSettings(state: CameraUiState): IspRequestSettings {
        val camera = state.rawSettings.camera
        return IspRequestSettings(
            camera2 = Camera2Settings(mapOf(Camera2Control.CONTROL_AF_MODE to camera.autofocus)),
            opticalStabilization = camera.isOpticalStabilizationEnabled
                .takeIf { state.cameraCapabilities?.supportsOpticalStabilization == true },
            previewFrameRate = camera.previewFrameRate
        )
    }

    fun applyCameraControls(coalesce: Boolean = false) {
        if (cameraRuntime.usesCameraHardware && !uiState.value.isExposureTransitioning) controlCoordinator.update(buildDesiredCameraState(), coalesce)
    }
}
