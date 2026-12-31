package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.GammaMode
import com.pilerks1.tenbitrec.camera.model.VideoColorOption
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiEvent
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiState
import com.pilerks1.tenbitrec.ui.camera.state.RecordingSetting
import com.pilerks1.tenbitrec.ui.camera.state.canSelect
import com.pilerks1.tenbitrec.ui.camera.state.isFilteringSettings
import com.pilerks1.tenbitrec.ui.camera.state.stabilizationControl

/** The CameraX video mode's settings. */
@Composable
internal fun CameraXSettingsPage(
    state: CameraUiState,
    onEvent: (CameraUiEvent) -> Unit
) {
    val options = state.recordingOptions
    // With the filter active, gray always means the choice can't be picked, so the hint-only gray is off.
    val filtering = state.isFilteringSettings
    SettingsPageColumn {
        VideoSettingsSection(
            videoCodec = state.videoCodec,
            videoCodecs = options.videoCodecs,
            onVideoCodecChange = { onEvent(CameraUiEvent.SetVideoCodec(it)) },
            compatibleVideoCodecs = if (filtering) null else options.colorsByVideoCodec.filterValues {
                VideoColorOption(state.videoBitDepth, state.encoding) in it
            }.keys,
            isVideoCodecSelectable = { state.canSelect(RecordingSetting.CODEC, state.copy(videoCodec = it)) },
            bitrate = state.bitrate,
            onBitrateChange = { onEvent(CameraUiEvent.SetBitrate(it)) },
            stabilization = state.stabilizationControl(),
            onStabilizationChange = { onEvent(CameraUiEvent.SetStabilization(it)) }
        )

        SectionDivider()

        ColorSettingsSection(
            bitDepth = state.videoBitDepth,
            colors = options.allColors(),
            compatibleColors = if (filtering) null else options.colors(state.videoCodec),
            isBitDepthSelectable = { state.canSelect(RecordingSetting.BIT_DEPTH, state.copy(videoBitDepth = it)) },
            isEncodingSelectable = { state.canSelect(RecordingSetting.ENCODING, state.copy(encoding = it)) },
            onBitDepthChange = { onEvent(CameraUiEvent.SetVideoBitDepth(it)) },
            encoding = state.encoding,
            onEncodingChange = { onEvent(CameraUiEvent.SetEncoding(it)) }
        )

        SectionDivider()
        GammaSettingsSection(state.gammaSettings, listOf(GammaMode.AUTO) + state.cameraCapabilities?.gammaModes.orEmpty()) {
            onEvent(CameraUiEvent.SetGammaSettings(it))
        }

        SectionDivider()

        AudioSettingsSection(
            codec = state.audioCodec,
            codecs = options.audioCodecs,
            onCodecChange = { onEvent(CameraUiEvent.SetAudioCodec(it)) },
            bitrate = state.audioBitrate,
            onBitrateChange = { onEvent(CameraUiEvent.SetAudioBitrate(it)) }
        )

        SectionDivider()

        PreviewSettingsSection(
            settings = state.previewSettings,
            options = state.previewOptions,
            onFrameRateChange = { onEvent(CameraUiEvent.SetPreviewFrameRate(it)) },
            onDynamicRangeChange = { onEvent(CameraUiEvent.SetPreviewDynamicRange(it)) }
        )
        DisplaySettingsRows(state, onEvent)

        SectionDivider()

        Camera2SettingsSection(
            settings = state.camera2Settings,
            capabilities = state.cameraCapabilities?.camera2Modes,
            isManualFocus = state.manualControlsState.isManualFocus,
            onOverrideEnabledChange = { control, enabled ->
                onEvent(CameraUiEvent.SetCamera2OverrideEnabled(control, enabled))
            },
            onModeChange = { control, mode -> onEvent(CameraUiEvent.SetCamera2Mode(control, mode)) },
            isExtendManualRangesEnabled = state.isExtendManualRangesEnabled,
            onExtendManualRangesChange = { onEvent(CameraUiEvent.SetExtendManualRanges(it)) },
            isWaitToLockAeEnabled = state.isWaitToLockAeEnabled,
            onWaitToLockAeChange = { onEvent(CameraUiEvent.SetWaitToLockAe(it)) }
        )

        SectionDivider()

        StorageSettingsSection(
            storageUri = state.storageUri,
            onStorageUriSelected = { onEvent(CameraUiEvent.SetStorageUri(it)) }
        )

        SectionDivider()

        SectionTitle(stringResource(R.string.ui_compatibility))
        HdrSettingsSwitchRow(
            label = stringResource(R.string.ui_filter_incompatible_settings),
            description = stringResource(R.string.ui_filter_incompatible_settings_description),
            checked = state.isCompatibilityFilterEnabled,
            onCheckedChange = { onEvent(CameraUiEvent.SetCompatibilityFilter(it)) }
        )
    }
}
