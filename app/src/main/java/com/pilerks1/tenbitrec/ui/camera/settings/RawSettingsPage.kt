package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.Camera2Control
import com.pilerks1.tenbitrec.camera.model.RawCameraSettings
import com.pilerks1.tenbitrec.camera.model.RawCaptureType
import com.pilerks1.tenbitrec.camera.model.RawSettings
import com.pilerks1.tenbitrec.camera.model.RawStepSection
import com.pilerks1.tenbitrec.ui.ChoiceRow
import com.pilerks1.tenbitrec.camera.camera2.RawFrameRates
import com.pilerks1.tenbitrec.camera.processing.RawModeSupport
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiEvent
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiState
import com.pilerks1.tenbitrec.ui.style.HeadingDimensions
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions
import kotlinx.coroutines.launch

/**
 * RAW mode's settings: what photo and video share, then the buttons that pick one of them, pinned
 * once scrolled past, and that type's own settings.
 */
@Composable
internal fun RawSettingsPage(state: CameraUiState, onEvent: (CameraUiEvent) -> Unit) {
    val types = RawCaptureType.entries
    val pagerState = rememberPagerState(initialPage = state.rawSettingsType.ordinal) { types.size }
    LaunchedEffect(pagerState.settledPage) { onEvent(CameraUiEvent.SetRawSettingsType(types[pagerState.settledPage])) }
    val scope = rememberCoroutineScope()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = HeadingDimensions.contentGap, bottom = SettingsDimensions.screenPadding)
    ) {
        item {
            Column(Modifier.padding(horizontal = SettingsDimensions.screenPadding)) { RawSharedSections(state, onEvent) }
        }
        stickyHeader {
            Box(Modifier.fillMaxWidth().padding(vertical = SettingsDimensions.captureTypeVerticalPadding),
                contentAlignment = Alignment.Center) {
                CaptureTypeSelector(
                    selected = types[pagerState.targetPage],
                    position = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
                    onSelect = { scope.launch { pagerState.animateScrollToPage(it.ordinal) } }
                )
            }
        }
        item {
            HorizontalPager(pagerState, verticalAlignment = Alignment.Top) { index ->
                Column(Modifier.padding(horizontal = SettingsDimensions.screenPadding)) {
                    val type = types[index]
                    RawCaptureTypeSections(type, state.rawSettings, state.rawCamera?.defaultPhotoQuality) { onEvent(CameraUiEvent.SetRawSettings(it)) }
                    SectionDivider()
                    StorageSettingsSection(state.rawStorageUris[type]) { onEvent(CameraUiEvent.SetStorageUri(it, type)) }
                }
            }
        }
    }
}

/** Set by the one camera session and preview, whichever type is captured. */
@Composable
private fun RawSharedSections(state: CameraUiState, onEvent: (CameraUiEvent) -> Unit) {
    RawPreviewSection(state) { onEvent(CameraUiEvent.SetRawSettings(state.rawSettings.copy(camera = it))) }

    SectionDivider()
    RawCameraSection(state) { onEvent(CameraUiEvent.SetRawSettings(state.rawSettings.copy(camera = it))) }
}

/** Photo and video differ only in their values and output sections. */
@Composable
private fun RawCaptureTypeSections(type: RawCaptureType, settings: RawSettings, defaultPhotoQuality: Int?, onChange: (RawSettings) -> Unit) {
    RawStepSection.entries.forEach { section ->
        RawPipelineSection(section, settings.pipeline(type)) { onChange(settings.withPipeline(type, it)) }
        SectionDivider()
    }
    when (type) {
        RawCaptureType.PHOTO -> RawPhotoOutputSection(settings.photoOutput, defaultPhotoQuality) { onChange(settings.copy(photoOutput = it)) }
        RawCaptureType.VIDEO -> RawVideoOutputSections(settings.videoOutput)
    }
}

@Composable
private fun RawPreviewSection(state: CameraUiState, onChange: (RawCameraSettings) -> Unit) {
    val camera = state.rawSettings.camera
    // Every range the camera lists, up to what the RAW stream delivers at its size, in the CameraX tab's order.
    val capabilities = state.rawCamera?.capabilities
    val frameRates = capabilities?.fpsRanges.orEmpty().sortedWith(compareBy({ it.lower }, { it.upper }))
    SectionTitle(stringResource(R.string.ui_preview))
    // The camera's own processing (ISP) is the only source until the engine can draw the preview.
    FixedChoiceRow(stringResource(R.string.ui_source), stringResource(R.string.ui_isp))
    Spacer(Modifier.height(SettingsDimensions.controlSpacing))
    ChoiceRow(
        label = stringResource(R.string.ui_dynamic_range),
        value = camera.previewDynamicRange?.takeIf { it in state.rawPreviewChoices }?.displayName
            ?: stringResource(R.string.ui_auto),
        choices = listOf(null to stringResource(R.string.ui_auto)) + state.rawPreviewChoices.map { it to it.displayName },
        onSelect = { onChange(camera.copy(previewDynamicRange = it)) }
    )
    Spacer(Modifier.height(SettingsDimensions.controlSpacing))
    ChoiceRow(
        label = stringResource(R.string.ui_frame_rate),
        value = capabilities?.let { RawFrameRates.previewRange(camera.previewFrameRate, it) }?.let(::frameRateLabel).orEmpty(),
        choices = frameRates.map { it to frameRateLabel(it) },
        onSelect = { onChange(camera.copy(previewFrameRate = it)) }
    )
}

@Composable
private fun RawCameraSection(state: CameraUiState, onChange: (RawCameraSettings) -> Unit) {
    val camera = state.rawSettings.camera
    val capabilities = state.rawCamera?.capabilities
    val formats = (state.rawModeSupport as? RawModeSupport.Available)?.cameras?.keys.orEmpty()
    val autofocusModes = capabilities?.camera2Modes?.modes?.get(Camera2Control.CONTROL_AF_MODE).orEmpty()
    val supportsStabilization = capabilities?.supportsOpticalStabilization == true
    SectionTitle(stringResource(R.string.ui_camera))
    ChoiceRow(
        label = stringResource(R.string.ui_raw_format),
        value = state.rawCamera?.stream?.format?.displayName.orEmpty(),
        choices = formats.map { it to it.displayName },
        onSelect = { onChange(camera.copy(format = it)) }
    )
    Spacer(Modifier.height(SettingsDimensions.controlSpacing))
    HdrSettingsSwitchRow(
        label = stringResource(R.string.ui_optical_stabilization),
        checked = camera.isOpticalStabilizationEnabled && supportsStabilization,
        enabled = supportsStabilization,
        onCheckedChange = { onChange(camera.copy(isOpticalStabilizationEnabled = it)) }
    )
    Spacer(Modifier.height(SettingsDimensions.controlSpacing))
    Camera2ModeRow(
        control = Camera2Control.CONTROL_AF_MODE,
        value = camera.autofocus,
        modes = autofocusModes,
        enabled = !state.rawControls.isManualFocus,
        description = Camera2Control.CONTROL_AF_MODE.description
            .takeIf { autofocusModes.isNotEmpty() && !state.rawControls.isManualFocus },
        onEnabledChange = { onChange(camera.copy(autofocus = camera.autofocus.copy(enabled = it))) },
        onModeChange = { onChange(camera.copy(autofocus = camera.autofocus.copy(mode = it))) }
    )
    Spacer(Modifier.height(SettingsDimensions.controlSpacing))
    HdrSettingsSwitchRow(
        label = stringResource(R.string.ui_wait_to_lock_ae),
        checked = camera.isWaitToLockAeEnabled,
        onCheckedChange = { onChange(camera.copy(isWaitToLockAeEnabled = it)) }
    )
}
