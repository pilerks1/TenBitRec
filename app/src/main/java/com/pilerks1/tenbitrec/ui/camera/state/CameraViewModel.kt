package com.pilerks1.tenbitrec.ui.camera.state

import android.view.Surface
import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pilerks1.tenbitrec.camera.control.CameraControlCoordinator
import com.pilerks1.tenbitrec.camera.camera2.CameraCatalog
import com.pilerks1.tenbitrec.camera.camerax.CameraXRecordingConfiguration
import com.pilerks1.tenbitrec.camera.camerax.CameraXRecordingManager
import com.pilerks1.tenbitrec.camera.camerax.CameraXSessionManager
import com.pilerks1.tenbitrec.camera.direct.Camera2RawSessionManager
import com.pilerks1.tenbitrec.camera.encoding.RawEncoderCapabilities
import com.pilerks1.tenbitrec.camera.encoding.RawOutputCoordinator
import com.pilerks1.tenbitrec.camera.model.Bitrate
import com.pilerks1.tenbitrec.camera.model.CameraCapabilities
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.camera.model.ChromaLocation
import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import com.pilerks1.tenbitrec.camera.model.PreviewOptions
import com.pilerks1.tenbitrec.camera.processing.RawModeSupport
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
import com.pilerks1.tenbitrec.data.calibration.CalibrationRepository
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityFilter
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityRepository
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.presets.PresetManager
import com.pilerks1.tenbitrec.data.storage.AppPreferences
import com.pilerks1.tenbitrec.data.storage.MediaDestination
import com.pilerks1.tenbitrec.data.storage.MediaStorageManager
import com.pilerks1.tenbitrec.data.telemetry.StatsManager
import com.pilerks1.tenbitrec.data.telemetry.TelemetryCoordinator
import com.pilerks1.tenbitrec.ui.camera.CameraRuntime
import com.pilerks1.tenbitrec.ui.camera.CameraRuntimeEventResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns camera screen state, event gates, recording actions, and state collection.
 * createCameraViewModel supplies platform dependencies; controllers share this screen scope.
 */
internal class CameraViewModel(
    private val statsManager: StatsManager,
    private val telemetryCoordinator: TelemetryCoordinator,
    private val preferencesManager: AppPreferences,
    presetManager: PresetManager,
    private val cameraManager: CameraXSessionManager,
    private val rawManager: Camera2RawSessionManager,
    private val cameraCatalog: CameraCatalog,
    private val recordingManager: CameraXRecordingManager,
    mediaStorage: MediaStorageManager,
    private val photos: RawOutputCoordinator,
    private val controlCoordinator: CameraControlCoordinator,
    private val cameraRuntime: CameraRuntime,
    private val compatibility: CompatibilityRepository,
    engine: RawProcessingEngine,
    private val calibrations: CalibrationRepository,
    private val reporter: ErrorReporter
) : ViewModel() {

    private var recordingStartJob: Job? = null
    private var compatibilityJob: Job? = null
    /** As the phone reports it, before the calibration. */
    private var reportedRawSupport: RawModeSupport? = null

    // --- UI State ---
    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val _surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)
    val surfaceRequest: StateFlow<SurfaceRequest?> = _surfaceRequest.asStateFlow()
    val stats = telemetryCoordinator.statsState
    val recordingDurationNanos = telemetryCoordinator.recordingDurationNanos
    val sliderTelemetry = telemetryCoordinator.sliderTelemetry

    private val manualControls: ManualControlsController = ManualControlsController(
        uiState = _uiState,
        scope = viewModelScope,
        telemetryCoordinator = telemetryCoordinator,
        controlCoordinator = controlCoordinator,
        cameraRuntime = cameraRuntime,
        reporter = reporter,
        requestRebind = { binding.requestRebind() }
    )
    private val binding: CameraBindingController = CameraBindingController(
        uiState = _uiState,
        scope = viewModelScope,
        surfaceRequests = _surfaceRequest,
        cameraManager = cameraManager,
        rawManager = rawManager,
        controlCoordinator = controlCoordinator,
        cameraRuntime = cameraRuntime,
        reporter = reporter,
        isRecordingBusy = ::isRecordingBusy,
        cancelExposureTransition = manualControls::cancelTransition,
        applyCameraControls = { manualControls.applyCameraControls() },
        onBindFinished = ::loadCompatibility,
        // Not at the switch: a phone whose engine can't start would otherwise start in RAW mode every time.
        onRawReady = { preferencesManager.captureMode = CaptureMode.RAW }
    )
    private val rawCapture = RawCaptureController(_uiState, rawManager, photos)
    private val calibration = CalibrationController(_uiState, viewModelScope, rawManager, cameraCatalog, engine,
        controlCoordinator, calibrations, preferencesManager, reporter,
        switchTo = { mode -> switchCaptureMode { it.withCaptureMode(mode) } })
    private val presets = CameraPresetController(
        uiState = _uiState,
        scope = viewModelScope,
        presetManager = presetManager,
        preferencesManager = preferencesManager,
        mediaStorage = mediaStorage,
        statsManager = statsManager,
        controlCoordinator = controlCoordinator,
        cameraRuntime = cameraRuntime,
        reporter = reporter,
        isRecordingBusy = ::isRecordingBusy,
        bindImmediately = binding::bindImmediately,
        requestRebind = binding::requestRebind,
        resetCaptureMode = { switchCaptureMode { it.withCaptureMode(CaptureMode.CAMERAX) } },
        setZoomRatio = cameraManager::setZoomRatio,
        cancelExposureTransition = manualControls::cancelTransition,
        normalizeManualControls = manualControls::normalizeManualControls
    )
    private val settings = CameraSettingsController(
        uiState = _uiState,
        preferencesManager = preferencesManager,
        mediaStorage = mediaStorage,
        statsManager = statsManager,
        cameraRuntime = cameraRuntime,
        reporter = reporter,
        binding = binding,
        isRecordingBusy = ::isRecordingBusy,
        applyCameraControls = { manualControls.applyCameraControls() }
    )

    init {
        // Overlaps CameraX startup with preset loading; the first bind waits for presets.
        val startMode = if (cameraRuntime.usesCameraHardware && cameraRuntime.offersRawMode) preferencesManager.captureMode
            else CaptureMode.CAMERAX
        binding.startIn(startMode)
        if (cameraRuntime.usesCameraHardware) cameraManager.warmUp(
            onOptions = if (startMode == CaptureMode.RAW) ::showUnboundCameraXOptions else null)
        _uiState.value = (cameraRuntime.initialUiState() ?: CameraUiState()).copy(
            captureMode = startMode,
            isRawModeOffered = cameraRuntime.offersRawMode,
            storageUri = preferencesManager.storageUri,
            rawStorageUris = preferencesManager.rawStorageUris,
            isRespectDisplayCutoutsEnabled = preferencesManager.respectDisplayCutouts,
            isForceDisplaySdrEnabled = preferencesManager.forceDisplaySdr,
            useDynamicColor = preferencesManager.useDynamicColor.value
        )
        reporter.contextProvider = {
            val state = _uiState.value
            CameraXRecordingConfiguration.diagnosticContext(state.toCaptureConfiguration()) +
                mapOf("cameraId" to (state.zoomState.inventory?.defaultCameraId ?: "unavailable"),
                "recording" to state.isRecording.toString(),
                "destination" to if (state.storageUri == null) "default" else "custom")
        }
        presets.initializePresets()

        if (cameraRuntime.usesCameraHardware) collectCompatibility()

        // The recording-state collector also delivers the initial stats state.
        collectRecordingState()
        collectState(cameraManager.lowLightBoostState) { state, boost -> state.copy(lowLightBoostState = boost) }
        collectState(controlCoordinator.lowLightBoostRequest) { state, request -> state.copy(lowLightBoostRequest = request) }
        if (cameraRuntime.usesCameraHardware) collectState(cameraManager.recordingOptions) { state, options -> state.copy(recordingOptions = options) }
        collectState(controlCoordinator.meteringState) { state, metering -> state.copy(meteringState = metering) }
        if (cameraRuntime.usesCameraHardware) collectState(cameraManager.zoomState) { state, zoom ->
            state.copy(zoomState = zoom, isCameraReady = if (state.captureMode == CaptureMode.CAMERAX) zoom.isReady else state.isCameraReady)
        }
        if (cameraRuntime.usesCameraHardware && cameraRuntime.offersRawMode) {
            readRawModeSupport()
            collectState(rawManager.isReady) { state, ready ->
                if (state.captureMode == CaptureMode.RAW) state.copy(isCameraReady = ready) else state
            }
            collectState(rawManager.previewRanges) { state, ranges -> state.copy(rawPreviewRanges = ranges.keys.toList()) }
            collectState(photos.queueState) { state, queue -> state.copy(rawPhotoQueue = queue) }
        }
    }

    private fun readRawModeSupport() {
        viewModelScope.launch {
            val support = withContext(Dispatchers.Default) { RawModeSupport.read(cameraCatalog, RawEncoderCapabilities.heicEncoder()) }
            calibrations.load()
            // RAW mode's camera opens once this is known. A scan must finish first, because it tests the GPU too.
            if (_uiState.value.captureMode == CaptureMode.RAW) {
                loadCompatibility()
                compatibilityJob?.join()
            }
            reportedRawSupport = support
            _uiState.update { it.copy(rawModeSupport = support).withCalibrations() }
            manualControls.normalizeManualControls()
            binding.onRawSupportRead()
            offerCalibration()
            calibrations.state.collect {
                _uiState.update { state -> state.withCalibrations() }
                manualControls.normalizeManualControls()
            }
        }
    }

    private fun CameraUiState.withCalibrations(): CameraUiState {
        val reported = reportedRawSupport as? RawModeSupport.Available ?: return this
        val taken = calibrations.state.value
        // A reason found later stays.
        return if (rawModeSupport !is RawModeSupport.Available) this else copy(rawModeSupport = RawModeSupport.Available(
            reported.cameras.mapValues { (format, camera) -> taken[format]?.let { camera.withGainLimit(it.fullGainIso) } ?: camera }))
    }

    /** After the compatibility check, so its popup and this screen never overlap. */
    private fun offerCalibration() {
        if (compatibility.state.value.ready) calibration.offer()
    }

    /** What the CameraX settings can choose from when the app starts in RAW mode. The first bind replaces it. */
    private fun showUnboundCameraXOptions(capabilities: CameraCapabilities, options: PreviewOptions) = _uiState.update {
        if (it.cameraXCapabilities != null) it else it.copy(
            cameraXCapabilities = capabilities,
            previewOptions = options,
            camera2Settings = it.camera2Settings.reconcile(capabilities.camera2Modes)
        )
    }

    private fun switchCaptureMode(change: (CameraUiState) -> CameraUiState) {
        val previous = _uiState.value.captureMode
        _uiState.update(change)
        if (_uiState.value.captureMode == previous) return
        if (cameraRuntime.usesCameraHardware && _uiState.value.captureMode == CaptureMode.CAMERAX) {
            preferencesManager.captureMode = CaptureMode.CAMERAX
        }
        binding.switchCamera()
    }

    /** True from the moment a recording start is requested until its finalization completes. */
    private fun isRecordingBusy(): Boolean =
        recordingManager.isRecording.value || recordingStartJob?.isActive == true

    fun onEvent(event: CameraUiEvent) {
        // Panel selection is presentation state only; it never touches camera settings.
        if (event is CameraUiEvent.TogglePanel) {
            _uiState.update { it.copy(activePanel = if (it.activePanel == event.panel) null else event.panel) }
            return
        }
        if (event is CameraUiEvent.SetSettingsTab) {
            _uiState.update { it.copy(settingsTab = event.tab) }
            return
        }
        if (event is CameraUiEvent.SetRawSettingsType) {
            _uiState.update { it.copy(rawSettingsType = event.type) }
            return
        }
        if (_uiState.value.isPresetBusy) return
        if (!_uiState.value.arePresetsInitialized && event != CameraUiEvent.RetryPresets &&
            event != CameraUiEvent.OpenSettings && event != CameraUiEvent.CloseSettings) return
        // isRecording stays true until Finalize, including after stop was requested.
        if (isRecordingBusy() && event is CameraUiEvent.BlockedWhileRecording) return
        when (val runtimeResult = cameraRuntime.handleEvent(event, _uiState.value)) {
            CameraRuntimeEventResult.NotHandled -> Unit
            is CameraRuntimeEventResult.Handled -> {
                runtimeResult.uiState?.let { _uiState.value = it }
                return
            }
        }

        when (event) {
            is CameraUiEvent.PresetEvent -> presets.onEvent(event)
            is CameraUiEvent.SettingsEvent -> settings.onEvent(event)

            // Camera Toggles
            is CameraUiEvent.ToggleRecording -> toggleRecording()
            is CameraUiEvent.TogglePause -> togglePause()
            is CameraUiEvent.ToggleCaptureMode -> switchCaptureMode { it.withNextCaptureMode() }
            is CameraUiEvent.TakePhoto -> rawCapture.takePhoto()
            is CameraUiEvent.OpenCalibration -> {
                binding.onSettingsClosed()
                calibration.open()
            }
            is CameraUiEvent.ContinueCalibration -> calibration.next()
            is CameraUiEvent.CloseCalibration -> calibration.close()

            is CameraUiEvent.SetLowLightBoost -> manualControls.setLowLightBoostRequested(event.enabled)
            is CameraUiEvent.SetZoomRatio -> {
                if (cameraRuntime.usesCameraHardware) cameraManager.setZoomRatio(event.ratio)
            }
            is CameraUiEvent.SelectZoomLens -> selectZoomLens(event.cameraId)

            is CameraUiEvent.StartMetering -> controlCoordinator.startMetering(
                event.target, event.anchor, event.mode, event.generation
            )
            is CameraUiEvent.RemapMetering -> controlCoordinator.remapMetering(
                event.target, event.generation, event.requestId
            )
            is CameraUiEvent.CancelMetering -> controlCoordinator.cancelMetering(event.generation)
            is CameraUiEvent.OpenSettings -> _uiState.update { it.withSettingsOpened() }
            is CameraUiEvent.CloseSettings -> binding.onSettingsClosed()
            is CameraUiEvent.TogglePanel, is CameraUiEvent.SetSettingsTab,
            is CameraUiEvent.SetRawSettingsType -> Unit // Handled before the preset and recording gates.
        }
    }

    private fun toggleRecording() {
        if (!cameraRuntime.usesCameraHardware) return
        if (_uiState.value.isRecording) {
            recordingManager.stopRecording()
            return
        }
        // A scheduled or deferred rebind would interrupt the recording, so it must finish first.
        if (isRecordingBusy() || binding.isRebindPending) return
        val state = _uiState.value
        if (!state.isCameraReady || state.isSettingsSheetVisible || state.captureMode == CaptureMode.RAW) return
        // Until the saved report is read, a required scan may still start, and its popup would cover the stop button.
        if (compatibility.state.value.let { (it.loading && !it.isRefresh) || it.isRequiredScan }) return
        val videoCapture = cameraManager.videoCapture ?: return
        recordingStartJob = viewModelScope.launch {
            var started = false
            try {
                started = recordingManager.startRecording(
                    videoCapture, MediaDestination.fromStorageUri(state.storageUri), state.toCaptureConfiguration()
                ) { destination ->
                    // Stats switch to the actual destination before CameraX starts writing.
                    updateRecordingStats(true, destination.toStorageUri())
                }
                if (started) telemetryCoordinator.startFpsCalculation()
            } finally {
                if (!started) updateRecordingStats(false, state.storageUri)
            }
        }
    }

    private fun togglePause() {
        if (!cameraRuntime.usesCameraHardware) return
        val changed = if (_uiState.value.isPaused) {
            recordingManager.resumeRecording()
        } else {
            recordingManager.pauseRecording()
        }
        if (changed) _uiState.update { it.copy(isPaused = !it.isPaused) }
    }

    private fun selectZoomLens(cameraId: String) {
        val lens = _uiState.value.zoomState.shortcuts
            .firstOrNull { it.cameraId == cameraId } ?: return
        cameraManager.setZoomRatio(lens.zoomRatio)
    }

    private fun requestedFpsForStats(): Int? = _uiState.value.selectedFps
        .takeUnless { _uiState.value.cameraXControls.isManualFps }

    fun attachCamera(lifecycleOwner: LifecycleOwner) = binding.attachCamera(lifecycleOwner)

    fun setRawPreviewSurface(surface: Surface?) = rawManager.setPreviewSurface(surface)

    fun onDisplayRotationChanged(rotation: Int) = binding.onDisplayRotationChanged(rotation)

    /** Called when the screen stops; the UI testbed's simulated state never replaces the saved settings. */
    fun saveLastUsedSettings() {
        if (cameraRuntime.usesCameraHardware) presets.saveLastUsedSettings()
    }

    fun updateManualControls(updater: (ManualControlsState) -> ManualControlsState) =
        manualControls.updateManualControls(updater)

    fun finishManualControlInteraction() = manualControls.applyCameraControls()

    /** Runs once, after the first bind attempt, so a required scan shows its popup over the preview, or before RAW mode opens. A failure is reported and leaves the filter inactive. */
    private fun loadCompatibility() {
        if (compatibilityJob != null) return
        compatibilityJob = viewModelScope.launch { compatibility.load() }
    }

    // --- State Collection ---
    /** Progress and failed refreshes leave the previous filter in place. */
    private fun collectCompatibility() {
        viewModelScope.launch {
            compatibility.state.mapNotNull { state -> state.report.takeIf { state.ready } }.collect { report ->
                val photo = report.photoChecks.firstOrNull { it.encoding == PhotoEncoding.SDR_8 }
                _uiState.update { it.copy(compatibilityFilter = CompatibilityFilter(report),
                    photoChromaLocation = photo?.chromaLocation ?: ChromaLocation.LEFT) }
                offerCalibration()
                settings.correctStabilization()
            }
        }
    }

    private fun collectRecordingState() {
        viewModelScope.launch {
            var wasRecording = false
            recordingManager.isRecording.collect { isRecording ->
                _uiState.update { it.copy(isRecording = isRecording, isPaused = if (!isRecording) false else it.isPaused) }
                val finished = wasRecording && !isRecording
                wasRecording = isRecording
                if (finished) {
                    telemetryCoordinator.stopFpsCalculation()
                    updateRecordingStats(false, _uiState.value.storageUri)
                    // Apply a rebind that was deferred so it would not interrupt the recording.
                    binding.onRecordingFinalized()
                    // A scan that finished during the recording may have found a needed change.
                    settings.correctStabilization()
                }
            }
        }
        // Keep the idle remaining-time estimate on the current bitrate setting.
        viewModelScope.launch {
            _uiState.map { Bitrate.parse(it.bitrate) ?: 0 }.distinctUntilChanged().collect { bitrate ->
                if (!_uiState.value.isRecording) statsManager.setTargetBitrate(bitrate)
            }
        }
    }

    private suspend fun updateRecordingStats(recording: Boolean, storageUri: String?) {
        statsManager.setRecordingState(recording, requestedFpsForStats(),
            Bitrate.parse(_uiState.value.bitrate) ?: 0, storageUri)
    }

    private fun <T> collectState(flow: StateFlow<T>, update: (CameraUiState, T) -> CameraUiState) {
        viewModelScope.launch { flow.collect { value -> _uiState.update { update(it, value) } } }
    }

    override fun onCleared() {
        reporter.contextProvider = null
        recordingManager.close()
        cameraManager.release()
        rawManager.release()
        controlCoordinator.close()
        telemetryCoordinator.cleanup()
        statsManager.cleanup()
    }

}
