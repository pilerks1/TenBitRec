package com.pilerks1.tenbitrec.ui.camera.state

import androidx.core.net.toUri
import com.pilerks1.tenbitrec.camera.model.Bitrate
import com.pilerks1.tenbitrec.camera.model.Camera2Control
import com.pilerks1.tenbitrec.camera.model.Camera2Settings
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.camera.model.GammaMode
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.data.storage.AppPreferences
import com.pilerks1.tenbitrec.data.storage.MediaStorageManager
import com.pilerks1.tenbitrec.data.telemetry.StatsManager
import com.pilerks1.tenbitrec.ui.camera.CameraRuntime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Applies settings edits using the existing recording and rebind gates. */
internal class CameraSettingsController(
    private val uiState: MutableStateFlow<CameraUiState>,
    private val preferencesManager: AppPreferences,
    private val mediaStorage: MediaStorageManager,
    private val statsManager: StatsManager,
    private val cameraRuntime: CameraRuntime,
    private val reporter: ErrorReporter,
    private val binding: CameraBindingController,
    private val isRecordingBusy: () -> Boolean,
    private val applyCameraControls: () -> Unit
) {
    fun onEvent(event: CameraUiEvent.SettingsEvent) {
        when (event) {
            // Draft settings modifications (saved only by Add/Save)
            is CameraUiEvent.CycleFps -> updateSettings(requiresHardRebind = true) { it.withNextFps() }
            is CameraUiEvent.CycleResolution -> updateSettings(requiresHardRebind = true) { it.withNextResolution() }
            is CameraUiEvent.CycleAspectRatio -> updateSettings(requiresHardRebind = true) { it.withNextAspectRatio() }

            // Encoding & Gamma
            is CameraUiEvent.SetVideoBitDepth -> selectVideoConfiguration(
                RecordingSetting.BIT_DEPTH, uiState.value.copy(videoBitDepth = event.bitDepth))
            is CameraUiEvent.SetEncoding -> selectVideoConfiguration(
                RecordingSetting.ENCODING, uiState.value.copy(encoding = event.encoding))
            is CameraUiEvent.SetVideoCodec -> selectVideoConfiguration(
                RecordingSetting.CODEC, uiState.value.copy(videoCodec = event.mimeType))
            is CameraUiEvent.SetAudioCodec -> updateSettings(requiresHardRebind = true) {
                it.copy(audioCodec = event.mimeType)
            }
            is CameraUiEvent.SetAudioBitrate -> if (Bitrate.isValidAudio(event.bitrate)) {
                updateSettings(requiresHardRebind = true) { it.copy(audioBitrate = event.bitrate) }
            }
            is CameraUiEvent.SetGammaSettings -> if (
                event.settings.mode == GammaMode.AUTO || event.settings.mode in uiState.value.cameraXCapabilities?.gammaModes.orEmpty()) {
                updateSettings(requiresHardRebind = false) { state ->
                    state.copy(gammaSettings = event.settings)
                }
            }

            is CameraUiEvent.SetBitrate -> if (Bitrate.isValid(event.bitrate)) {
                updateSettings(requiresHardRebind = true) { it.copy(bitrate = event.bitrate) }
            }
            is CameraUiEvent.SetStabilization -> updateSettings(requiresHardRebind = true) { it.copy(isStabilizationEnabled = event.enabled) }
            is CameraUiEvent.SetCompatibilityFilter -> {
                updatePresentation { it.copy(isCompatibilityFilterEnabled = event.enabled) }
                correctStabilization()
            }
            is CameraUiEvent.SetCamera2OverrideEnabled -> {
                if (event.control != Camera2Control.CONTROL_AF_MODE || !uiState.value.cameraXControls.isManualFocus) {
                    updateCamera2Settings { settings ->
                        settings.withOverride(event.control, settings[event.control].copy(enabled = event.enabled))
                    }
                }
            }
            is CameraUiEvent.SetCamera2Mode -> {
                val state = uiState.value
                val modes = state.cameraXCapabilities?.camera2Modes?.modes
                    ?.get(event.control).orEmpty()
                if (state.camera2Settings[event.control].enabled && event.mode in modes &&
                    (event.control != Camera2Control.CONTROL_AF_MODE || !state.cameraXControls.isManualFocus)
                ) {
                    updateCamera2Settings { settings ->
                        settings.withOverride(event.control, settings[event.control].copy(mode = event.mode))
                    }
                }
            }

            is CameraUiEvent.SetExtendManualRanges -> updateSettings(requiresHardRebind = true) {
                it.copy(
                    isExtendManualRangesEnabled = event.enabled,
                    cameraXControls = it.cameraXControls.resetManualSlidersToAuto()
                )
            }

            // Only the camera values reach the RAW session, as controls; what rebuilds the session follows when Settings closes.
            is CameraUiEvent.SetRawSettings -> {
                updatePresentation { it.copy(rawSettings = event.settings) }
                if (uiState.value.captureMode == CaptureMode.RAW) applyCameraControls()
            }

            is CameraUiEvent.SetWaitToLockAe -> updatePresentation {
                it.copy(isWaitToLockAeEnabled = event.enabled)
            }

            is CameraUiEvent.SetPreviewFrameRate -> updateSettings(requiresHardRebind = true) {
                it.copy(previewSettings = it.previewSettings.copy(frameRate = event.range))
            }
            is CameraUiEvent.SetPreviewDynamicRange -> updateSettings(requiresHardRebind = true) {
                it.copy(previewSettings = it.previewSettings.copy(dynamicRange = event.dynamicRange))
            }

            // App-wide display preferences; not part of presets.
            is CameraUiEvent.SetRespectDisplayCutouts -> {
                preferencesManager.respectDisplayCutouts = event.enabled
                uiState.update { it.copy(isRespectDisplayCutoutsEnabled = event.enabled) }
            }
            is CameraUiEvent.SetForceDisplaySdr -> {
                preferencesManager.forceDisplaySdr = event.enabled
                uiState.update { it.copy(isForceDisplaySdrEnabled = event.enabled) }
            }
            is CameraUiEvent.SetUseDynamicColor -> {
                preferencesManager.setUseDynamicColor(event.enabled)
                uiState.update { it.copy(useDynamicColor = event.enabled) }
            }

            // Active destinations remain global; presets may optionally restore them.
            is CameraUiEvent.SetStorageUri -> {
                try {
                    val uri = event.uri.toUri()
                    mediaStorage.takePersistablePermission(uri)
                } catch (e: Exception) {
                    reporter.report(IssueCode.STORAGE_ACCESS, "selectRecordingFolder", e)
                    return
                }

                if (event.rawType == null) {
                    preferencesManager.storageUri = event.uri
                    statsManager.updateStorageUri(event.uri)
                    uiState.update { it.copy(storageUri = event.uri) }
                } else {
                    uiState.update { it.copy(rawStorageUris = it.rawStorageUris + (event.rawType to event.uri)) }
                    preferencesManager.rawStorageUris = uiState.value.rawStorageUris
                }
            }
        }
    }

    /**
     * Helper to automatically apply state whenever a setting changes.
     * Defer camera rebinds if the Settings UI is currently open.
     */
    private fun updateSettings(requiresHardRebind: Boolean = false, update: (CameraUiState) -> CameraUiState) {
        if (isRecordingBusy()) return
        val wasBoostSelected = uiState.value.cameraXControls.isLowLightBoostEnabled
        uiState.update { update(it).normalizeLowLightBoost() }
        if (!cameraRuntime.usesCameraHardware) return

        val boostWithdrawn = wasBoostSelected && !uiState.value.cameraXControls.isLowLightBoostEnabled
        if (boostWithdrawn && (requiresHardRebind || uiState.value.isSettingsSheetVisible)) applyCameraControls()
        when {
            requiresHardRebind -> binding.requestRebind()
            // Defer changes while in settings UI
            uiState.value.isSettingsSheetVisible -> binding.deferSoftRebind()
            else -> applyCameraControls()
        }
    }

    private fun updatePresentation(update: (CameraUiState) -> CameraUiState) {
        if (!isRecordingBusy()) uiState.update(update)
    }

    private fun updateCamera2Settings(update: (Camera2Settings) -> Camera2Settings) {
        if (isRecordingBusy()) return
        val capabilities = uiState.value.cameraXCapabilities?.camera2Modes ?: return
        uiState.update { state ->
            state.copy(camera2Settings = update(state.camera2Settings).reconcile(capabilities))
        }
        // Camera2 overrides apply immediately, including while the settings screen is open.
        applyCameraControls()
    }

    private var recordingPriority = RecordingSetting.entries.toList()

    private fun selectVideoConfiguration(touched: RecordingSetting, requested: CameraUiState) {
        if (uiState.value.withVideoSelection(touched, requested, recordingPriority) == null) return
        val priority = recordingPriority
        recordingPriority = listOf(touched) + priority.filter { it != touched }
        updateSettings(requiresHardRebind = true) { it.withVideoSelection(touched, requested, priority) ?: it }
    }

    /** Applies a needed stabilization change once no recording is running; the caller retries after one. */
    fun correctStabilization() {
        if (isRecordingBusy() || uiState.value.withStabilizationCorrected() == uiState.value) return
        updateSettings(requiresHardRebind = true) { it.withStabilizationCorrected() }
    }
}
