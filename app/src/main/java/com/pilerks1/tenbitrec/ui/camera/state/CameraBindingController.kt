package com.pilerks1.tenbitrec.ui.camera.state

import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.pilerks1.tenbitrec.camera.camera2.RawFrameRates
import com.pilerks1.tenbitrec.camera.camerax.BindOutcome
import com.pilerks1.tenbitrec.camera.control.CameraControlCoordinator
import com.pilerks1.tenbitrec.camera.camerax.CameraXSessionManager
import com.pilerks1.tenbitrec.camera.control.CameraSessionManager
import com.pilerks1.tenbitrec.camera.direct.Camera2RawSessionManager
import com.pilerks1.tenbitrec.camera.model.CaptureConfiguration
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.camera.model.RawCaptureConfiguration
import com.pilerks1.tenbitrec.camera.processing.RawModeSupport
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCause
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.ui.camera.CameraRuntime
import com.pilerks1.tenbitrec.ui.camera.controls.availableControlPanels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Schedules camera attachment and deferred settings changes within the screen scope, and hands the camera
 * over when the capture mode changes. Only the active mode's manager receives anything.
 */
internal class CameraBindingController(
    private val uiState: MutableStateFlow<CameraUiState>,
    private val scope: CoroutineScope,
    private val surfaceRequests: MutableStateFlow<SurfaceRequest?>,
    private val cameraManager: CameraXSessionManager,
    private val rawManager: Camera2RawSessionManager,
    private val controlCoordinator: CameraControlCoordinator,
    private val cameraRuntime: CameraRuntime,
    private val reporter: ErrorReporter,
    private val isRecordingBusy: () -> Boolean,
    private val cancelExposureTransition: () -> Unit,
    private val applyCameraControls: () -> Unit,
    private val onBindFinished: () -> Unit,
    private val onRawReady: () -> Unit
) {
    private var pendingHardRebind = false
    private var pendingSoftRebind = false
    private var cameraLifecycleOwner: LifecycleOwner? = null
    private var lastDisplayRotation = 0
    private var cameraRebindJob: Job? = null
    // The newest bind request's configuration; null when the next request must bind regardless.
    private var requestedConfiguration: CaptureConfiguration? = null

    /** The mode whose manager may use the camera; null while it changes hands. */
    private var owner: CaptureMode? = CaptureMode.CAMERAX
    /** The previous owner, until its camera is confirmed closed. */
    private var closing: CameraSessionManager? = null
    private var switchJob: Job? = null

    val isRebindPending: Boolean
        get() = cameraRebindJob?.isActive == true || pendingHardRebind || owner == null

    /** The first owner, before anything binds. */
    fun startIn(mode: CaptureMode) {
        owner = mode
    }

    /** The app may have started in RAW mode before the camera's metadata was read. */
    fun onRawSupportRead() {
        if (owner == CaptureMode.RAW && uiState.value.rawCamera != null) activateRaw() else onRawSupportChanged()
    }

    /**
     * RAW mode may have started before knowing whether this phone can run it, and the engine can still find that
     * it can't.
     */
    private fun onRawSupportChanged() {
        val state = uiState.value
        if (state.captureMode != CaptureMode.RAW || state.rawModeSupport !is RawModeSupport.Unavailable) return
        uiState.update { it.copy(captureMode = CaptureMode.CAMERAX) }
        switchCamera()
    }

    /**
     * Moves the camera to the current capture mode. Changes during a handover are picked up when it
     * finishes, so the newest one wins. If the old camera doesn't close, nothing opens; changing the mode
     * again retries.
     */
    fun switchCamera() {
        if (!cameraRuntime.usesCameraHardware) return
        cameraRebindJob?.cancel()
        pendingHardRebind = false
        pendingSoftRebind = false
        cancelExposureTransition()
        uiState.update { it.copy(isCameraReady = false, isExposureTransitioning = false) }
        if (switchJob?.isActive == true) return
        switchJob = scope.launch {
            while (owner != uiState.value.captureMode) {
                owner?.let {
                    closing = managerOf(it)
                    owner = null
                }
                if (closing?.deactivate() == false) {
                    reporter.report(IssueCode.CAMERA_START, "switchCamera", cause = IssueCause.TIMED_OUT)
                    return@launch
                }
                closing = null
                surfaceRequests.value = null
                owner = uiState.value.captureMode
            }
            when (owner) {
                CaptureMode.RAW -> activateRaw()
                else -> {
                    requestedConfiguration = null
                    scheduleCameraRebind(debounce = false)
                }
            }
        }
    }

    private fun managerOf(mode: CaptureMode): CameraSessionManager = when (mode) {
        CaptureMode.CAMERAX -> cameraManager
        CaptureMode.RAW -> rawManager
    }

    /** At startup the activity, the presets and the RAW support arrive in any order; the last one activates. */
    private fun activateRaw() {
        val lifecycleOwner = cameraLifecycleOwner ?: return
        if (!uiState.value.arePresetsInitialized || uiState.value.rawCamera == null) return
        applyRawConfiguration()
        rawManager.activate(lifecycleOwner.lifecycle, framingRange = {
            uiState.value.let { state ->
                state.rawCamera?.capabilities?.let { caps ->
                    state.rawControls.fpsRange?.let { RawFrameRates.framingRange(it.upper, state.rawSettings.camera.previewFrameRate, caps) }
                }
            }
        }, onReady = {
            onRawReady()
            applyCameraControls()
            onBindFinished()
        }, onEngineFailed = {
            uiState.update { it.withoutRawMode(RawModeSupport.Unavailable.NO_GPU) }
            onRawSupportChanged()
        })
    }

    /** A change reopens the RAW camera, so it waits until Settings closes. */
    private fun applyRawConfiguration() {
        val state = uiState.value
        val camera = state.rawCamera ?: return
        if (!state.isSettingsSheetVisible) rawManager.configure(
            RawCaptureConfiguration(camera.stream.format, state.rawSettings.camera.previewDynamicRange))
    }

    fun bindImmediately() {
        pendingHardRebind = false
        pendingSoftRebind = false
        if (owner == CaptureMode.RAW) activateRaw() else scheduleCameraRebind(debounce = false)
    }

    fun deferSoftRebind() {
        pendingSoftRebind = true
    }

    fun onSettingsClosed() {
        uiState.update { it.copy(isSettingsSheetVisible = false) }
        applyRawConfiguration()
        val hardRebind = pendingHardRebind
        val softRebind = pendingSoftRebind
        pendingHardRebind = false
        pendingSoftRebind = false
        if (hardRebind && sessionChanged()) {
            scheduleCameraRebind(debounce = false)
        } else if (hardRebind || softRebind) {
            applyCameraControls()
        }
    }

    fun onRecordingFinalized() {
        // A rotation that arrived while capture rotation was frozen is applied now.
        if (cameraRuntime.usesCameraHardware) updateManagerRotations()
        if (pendingHardRebind && !uiState.value.isSettingsSheetVisible) {
            pendingHardRebind = false
            scheduleCameraRebind(debounce = false)
        }
    }

    /**
     * Rebinds now (debounced), or after Settings closes when it is open. A change that leaves the
     * session configuration as last requested (such as a reverted edit) only reapplies controls.
     */
    fun requestRebind() {
        if (!cameraRuntime.usesCameraHardware) return
        if (owner != CaptureMode.CAMERAX) {
            // CameraX's settings bind with the next switch to it.
            applyRawConfiguration()
            applyCameraControls()
        } else if (uiState.value.isSettingsSheetVisible) {
            pendingHardRebind = true
        } else if (sessionChanged()) {
            scheduleCameraRebind(debounce = true)
        } else {
            cameraRebindJob?.cancel()
            applyCameraControls()
        }
    }

    // Zoom is applied live and is never a reason to rebind.
    private fun sessionChanged(): Boolean = requestedConfiguration?.copy(zoomRatio = 1f) !=
        uiState.value.toCaptureConfiguration().copy(zoomRatio = 1f)

    /**
     * Keeps CameraX aligned with the rotation of the Activity's actual display.
     * The Activity itself is sensor-driven by Android (fullSensor), so this callback
     * never decides or requests a screen orientation and never rebinds the camera.
     * Capture rotation stays frozen for the duration of a recording. This listener is the
     * only source of display rotation, including the initial value used by the first bind.
     */
    fun onDisplayRotationChanged(rotation: Int) {
        if (rotation != lastDisplayRotation) controlCoordinator.cancelMetering()
        lastDisplayRotation = rotation
        if (!cameraRuntime.usesCameraHardware || uiState.value.isRecording) return
        updateManagerRotations()
    }

    private fun updateManagerRotations() = CaptureMode.entries.forEach { managerOf(it).updateRotation(lastDisplayRotation) }

    /** Attaches the current lifecycle and binds without an arbitrary delay, or once Settings closes when it is open. */
    fun attachCamera(lifecycleOwner: LifecycleOwner) {
        if (!cameraRuntime.usesCameraHardware) return
        val lifecycleChanged = cameraLifecycleOwner !== lifecycleOwner
        if (lifecycleChanged) {
            // The owner is the Activity; this ViewModel outlives it and must not retain it.
            lifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    if (cameraLifecycleOwner !== owner) return
                    cameraLifecycleOwner = null
                    cameraRebindJob?.cancel()
                }
            })
        }
        cameraLifecycleOwner = lifecycleOwner
        // A new screen needs a fresh surface request even when the configuration is unchanged.
        requestedConfiguration = null
        // RAW mode reopens by itself when its preview surface returns, unless the activity is new.
        if (owner == CaptureMode.RAW) {
            if (lifecycleChanged) activateRaw()
        } else scheduleCameraRebind(debounce = !lifecycleChanged)
    }

    /**
     * Coalesces quick changes (such as 24 -> 30 -> 60 FPS) but never waits for a guessed camera
     * startup time. CameraXSessionManager binds only after the ProcessCameraProvider is actually ready.
     * While the debounce is pending, recording cannot start; a bind that finds a recording in
     * progress is deferred until the recording finalizes. No bind starts while Settings covers the
     * preview; closing it binds.
     */
    private fun scheduleCameraRebind(debounce: Boolean) {
        if (!cameraRuntime.usesCameraHardware || !uiState.value.arePresetsInitialized || owner != CaptureMode.CAMERAX) return
        val lifecycleOwner = cameraLifecycleOwner ?: return
        if (uiState.value.isSettingsSheetVisible) {
            pendingHardRebind = true
            return
        }
        cameraRebindJob?.cancel()
        cancelExposureTransition()
        uiState.update { it.copy(isExposureTransitioning = false) }

        fun bind() {
            if (isRecordingBusy()) {
                pendingHardRebind = true
                return
            }
            uiState.update { it.copy(isCameraReady = false) }
            val configuration = uiState.value.toCaptureConfiguration()
            requestedConfiguration = configuration
            cameraManager.requestBindWhenReady(
                lifecycleOwner = lifecycleOwner,
                onSurfaceRequest = { request -> surfaceRequests.value = request },
                configuration = configuration,
                displayRotation = lastDisplayRotation,
                onResult = ::onBindResult
            )
        }

        if (debounce && uiState.value.isCameraReady) {
            cameraRebindJob = scope.launch {
                delay(CAMERA_REBIND_DEBOUNCE_MS)
                bind()
            }
        } else {
            bind()
        }
    }

    private fun onBindResult(outcome: BindOutcome) {
        if (owner != CaptureMode.CAMERAX) return
        when (outcome) {
            is BindOutcome.Bound -> {
                val caps = outcome.capabilities
                uiState.update {
                    it.copy(
                        cameraXCapabilities = caps,
                        previewOptions = outcome.previewOptions,
                        previewSettings = outcome.previewSettings,
                        camera2Settings = it.camera2Settings.reconcile(caps.camera2Modes),
                        rawSettings = it.rawSettings.reconcile(caps.camera2Modes),
                        activePanel = it.activePanel?.takeIf { panel -> panel in availableControlPanels(caps) },
                        cameraXControls = ManualControlsTransitions.normalize(
                            it.cameraXControls, caps, it.selectedFps, outcome.previewSettings.frameRate
                        ),
                        isCameraReady = true
                    )
                }
                applyCameraControls()
            }
            // The rejected settings never reached the camera; show what is actually bound.
            is BindOutcome.Retained -> {
                requestedConfiguration = outcome.configuration
                uiState.update {
                    it.withCaptureConfiguration(outcome.configuration).normalizeLowLightBoost()
                        .copy(isCameraReady = it.zoomState.isReady)
                }
                applyCameraControls()
            }
            // Nothing is bound, so the camera remains unready and the next request binds.
            BindOutcome.Failed -> requestedConfiguration = null
        }
        onBindFinished()
    }

    private companion object {
        const val CAMERA_REBIND_DEBOUNCE_MS = 300L
    }
}
