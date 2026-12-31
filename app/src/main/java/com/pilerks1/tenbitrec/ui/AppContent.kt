package com.pilerks1.tenbitrec.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.ui.camera.CameraRoute
import com.pilerks1.tenbitrec.ui.camera.CameraRuntime
import com.pilerks1.tenbitrec.ui.compatibility.CompatibilityScreen
import com.pilerks1.tenbitrec.ui.compatibility.CompatibilityViewModel
import com.pilerks1.tenbitrec.ui.compatibility.RequiredScanDialog
import com.pilerks1.tenbitrec.ui.diagnostics.ErrorReportingHost
import com.pilerks1.tenbitrec.ui.style.PermissionDimensions

/** Navigation destinations; an enum is saveable across configuration changes without Parcelize. */
private enum class AppScreen { Camera, Compatibility }

/** Root navigation and diagnostics presentation; permissions remain activity-owned. */
@Composable
internal fun AppContent(
    cameraRuntime: CameraRuntime,
    hasCameraPermission: Boolean,
    compatibilityViewModel: CompatibilityViewModel,
    reporter: ErrorReporter
) {
    var currentScreen by rememberSaveable { mutableStateOf(AppScreen.Camera) }
    // Diagnostics history visibility is screen state, shared by every screen that opens it.
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    // Settings stays open beneath screens it opens, so its edits bind only once the preview is entered.
    // In-app back buttons return to settings; system back closes it and returns to the camera.
    var diagnosticsFromSettings by rememberSaveable { mutableStateOf(false) }
    var settingsRequest by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var calibrationRequested by rememberSaveable { mutableStateOf(false) }
    val openDiagnostics = { showDiagnostics = true }
    val closeDiagnostics = { showSettings: Boolean ->
        if (diagnosticsFromSettings) settingsRequest = showSettings
        showDiagnostics = false
        diagnosticsFromSettings = false
    }
    LaunchedEffect(currentScreen, cameraRuntime) {
        if (currentScreen == AppScreen.Compatibility && cameraRuntime.usesCameraHardware) {
            compatibilityViewModel.initialize()
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (hasCameraPermission) {
            when (currentScreen) {
                AppScreen.Camera -> {
                    CameraRoute(
                        cameraRuntime = cameraRuntime,
                        onNavigateToCompatibility = {
                            currentScreen = AppScreen.Compatibility
                        },
                        onShowDiagnostics = { diagnosticsFromSettings = true; openDiagnostics() },
                        settingsRequest = settingsRequest,
                        onSettingsRequestHandled = { settingsRequest = null },
                        calibrationRequested = calibrationRequested,
                        onCalibrationRequestHandled = { calibrationRequested = false }
                    )
                    RequiredScanDialog(compatibilityViewModel.state)
                }
                AppScreen.Compatibility -> CompatibilityRoute(
                    viewModel = compatibilityViewModel,
                    onNavigateBack = { settingsRequest = false; currentScreen = AppScreen.Camera },
                    onNavigateUp = { settingsRequest = true; currentScreen = AppScreen.Camera },
                    onShowDiagnostics = openDiagnostics,
                    onCalibrate = { settingsRequest = false; calibrationRequested = true; currentScreen = AppScreen.Camera },
                    hardwareEnabled = cameraRuntime.usesCameraHardware
                )
            }
        } else {
            PermissionRequiredScreen(onShowDiagnostics = openDiagnostics)
        }
        ErrorReportingHost(
            reporter = reporter,
            showHistory = showDiagnostics,
            onShowHistoryChange = { if (it) openDiagnostics() else closeDiagnostics(false) },
            onNavigateUp = { closeDiagnostics(true) },
            compatibility = compatibilityViewModel.state,
            onOpenCompatibility = if (!hasCameraPermission || currentScreen == AppScreen.Compatibility) null else {
                {
                    showDiagnostics = false
                    diagnosticsFromSettings = false
                    currentScreen = AppScreen.Compatibility
                }
            }
        )
    }
}

/** Collects scan progress here so its updates recompose only the compatibility screen. */
@Composable
private fun CompatibilityRoute(
    viewModel: CompatibilityViewModel,
    onNavigateBack: () -> Unit,
    onNavigateUp: () -> Unit,
    onShowDiagnostics: () -> Unit,
    onCalibrate: () -> Unit,
    hardwareEnabled: Boolean
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val calibrations by viewModel.calibrations.collectAsStateWithLifecycle()
    CompatibilityScreen(
        state = state,
        onNavigateBack = onNavigateBack,
        onNavigateUp = onNavigateUp,
        onRetry = viewModel::retry,
        onRefresh = viewModel::refresh,
        onShowDiagnostics = onShowDiagnostics,
        calibrationTimes = calibrations.mapValues { it.value.takenAtMillis },
        onCalibrate = onCalibrate,
        onExport = viewModel::export,
        hardwareEnabled = hardwareEnabled
    )
}

@Composable
private fun PermissionRequiredScreen(onShowDiagnostics: () -> Unit) {
    // Show a message until permissions are granted
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(PermissionDimensions.screenPadding)
                    .widthIn(max = PermissionDimensions.messageMaxWidth),
                verticalArrangement = Arrangement.spacedBy(PermissionDimensions.buttonGap)
            ) {
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.ui_permissions_needed),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(PermissionDimensions.messagePadding)
                    )
                }
                OutlinedButton(onClick = onShowDiagnostics, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.diagnostics_title))
                }
            }
        }
    }
}
