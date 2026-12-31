package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.ui.TabbedPages
import com.pilerks1.tenbitrec.ui.TitledScreen
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiEvent
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiState
import com.pilerks1.tenbitrec.ui.style.HeadingDimensions
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions

/**
 * Settings UI overlay: what every mode shares, above a tab for each mode. Changing tabs never changes
 * the camera's mode. Settings cannot open while recording, so every
 * section is editable here.
 */
@Composable
internal fun CameraSettingsScreen(
    state: CameraUiState,
    onEvent: (CameraUiEvent) -> Unit,
    onNavigateToCompatibility: () -> Unit,
    onShowDiagnostics: () -> Unit
) {
    val onClose = { onEvent(CameraUiEvent.CloseSettings) }
    BackHandler(onBack = onClose)
    val tabs = if (state.isRawModeOffered) CaptureMode.entries else listOf(CaptureMode.CAMERAX)
    val pagerState = rememberPagerState(initialPage = state.settingsTab.ordinal) { tabs.size }
    LaunchedEffect(pagerState.settledPage) { onEvent(CameraUiEvent.SetSettingsTab(tabs[pagerState.settledPage])) }

    TitledScreen(title = stringResource(R.string.ui_settings), onNavigateUp = onClose) { padding ->
        CollapsingHeaderLayout(
            modifier = Modifier.padding(padding).fillMaxSize(),
            header = {
                Column(
                    Modifier
                        .padding(horizontal = SettingsDimensions.screenPadding)
                        .padding(top = HeadingDimensions.contentGap, bottom = SettingsDimensions.commonBottomPadding)
                ) {
                    PresetSettingsSection(state, onEvent)
                    SectionDivider()
                    DisplaySettingsSection(state, onEvent)
                    SettingsNavigationButtons(onNavigateToCompatibility, onShowDiagnostics)
                }
            }
        ) {
            TabbedPages(pagerState, tabs.map { stringResource(if (it == CaptureMode.RAW) R.string.ui_raw else R.string.ui_camerax) }) { index ->
                when (tabs[index]) {
                    CaptureMode.CAMERAX -> CameraXSettingsPage(state, onEvent)
                    CaptureMode.RAW -> RawSettingsPage(state, onEvent)
                }
            }
        }
    }
}
