package com.pilerks1.tenbitrec.ui.camera

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pilerks1.tenbitrec.ui.calibration.CalibrationScreen
import com.pilerks1.tenbitrec.ui.camera.state.CameraActions
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiEvent
import com.pilerks1.tenbitrec.ui.camera.state.CameraViewModel
import com.pilerks1.tenbitrec.ui.camera.state.createCameraViewModel

/** Main camera surface. UI geometry and CameraX output rotation intentionally stay separate. */
@Composable
internal fun CameraRoute(
    cameraRuntime: CameraRuntime,
    onNavigateToCompatibility: () -> Unit,
    onShowDiagnostics: () -> Unit,
    settingsRequest: Boolean?,
    onSettingsRequestHandled: () -> Unit,
    calibrationRequested: Boolean,
    onCalibrationRequestHandled: () -> Unit,
    viewModel: CameraViewModel = viewModel {
        createCameraViewModel(checkNotNull(this[APPLICATION_KEY]), cameraRuntime)
    }
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val surfaceRequest by viewModel.surfaceRequest.collectAsStateWithLifecycle()
    val actions = remember(viewModel) {
        CameraActions(
            onEvent = viewModel::onEvent,
            onManualControlsChange = viewModel::updateManualControls,
            onManualControlInteractionFinished = viewModel::finishManualControlInteraction,
            stats = viewModel.stats,
            recordingDurationNanos = viewModel.recordingDurationNanos,
            sliderTelemetry = viewModel.sliderTelemetry,
            onRawPreviewSurface = viewModel::setRawPreviewSurface
        )
    }

    // Reports the initial rotation synchronously when applied, before attachCamera binds.
    DisplayRotationListener(viewModel::onDisplayRotationChanged)
    // Opens (true) or closes (false) settings as requested. Runs before attachCamera, which defers its bind
    // while settings is open. A rejected request is released at once.
    LaunchedEffect(settingsRequest) {
        if (settingsRequest == null) return@LaunchedEffect
        viewModel.onEvent(if (settingsRequest) CameraUiEvent.OpenSettings else CameraUiEvent.CloseSettings)
        if (viewModel.uiState.value.isSettingsSheetVisible != settingsRequest) onSettingsRequestHandled()
    }
    // After any settings request, which closes the sheet the calibration would otherwise be under.
    LaunchedEffect(calibrationRequested, uiState.canCalibrate, settingsRequest) {
        if (!calibrationRequested || !uiState.canCalibrate || settingsRequest != null) return@LaunchedEffect
        viewModel.onEvent(CameraUiEvent.OpenCalibration)
        onCalibrationRequestHandled()
    }
    LaunchedEffect(lifecycleOwner) {
        viewModel.attachCamera(lifecycleOwner)
    }
    // Leaving the app or this screen is the last reliable save point before the process may be killed.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.saveLastUsedSettings() }
    DisposableEffect(viewModel) { onDispose { viewModel.saveLastUsedSettings() } }

    // The request overrides the rendered state from its first frame until the collected state matches,
    // so neither the preview nor settings flashes in between.
    LaunchedEffect(settingsRequest, uiState.isSettingsSheetVisible) {
        if (uiState.isSettingsSheetVisible == settingsRequest) onSettingsRequestHandled()
    }

    SystemUiManagement()
    ScreenTimeoutManagement(staysOn = uiState.isRecording || uiState.calibration != null)
    HdrBrightnessManagement(shouldLimitBrightness = uiState.isForceDisplaySdrEnabled)
    ActivityOrientationManagement(isRecording = uiState.isRecording)

    CameraScreen(
        uiState = if (settingsRequest != null) uiState.copy(isSettingsSheetVisible = settingsRequest) else uiState,
        surfaceRequest = surfaceRequest,
        actions = actions,
        onNavigateToCompatibility = onNavigateToCompatibility,
        onShowDiagnostics = onShowDiagnostics
    )
    uiState.calibration?.let { step ->
        CalibrationScreen(step, onNext = { viewModel.onEvent(CameraUiEvent.ContinueCalibration) },
            onClose = { viewModel.onEvent(CameraUiEvent.CloseCalibration) })
    }
}
