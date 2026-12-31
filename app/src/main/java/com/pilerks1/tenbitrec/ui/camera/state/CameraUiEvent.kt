package com.pilerks1.tenbitrec.ui.camera.state

import android.util.Range
import com.pilerks1.tenbitrec.camera.model.Camera2Control
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.camera.model.GammaSettings
import com.pilerks1.tenbitrec.camera.model.MeteringAnchor
import com.pilerks1.tenbitrec.camera.model.MeteringMode
import com.pilerks1.tenbitrec.camera.model.MeteringTarget
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange
import com.pilerks1.tenbitrec.camera.model.RawCaptureType
import com.pilerks1.tenbitrec.camera.model.RawSettings
import com.pilerks1.tenbitrec.camera.model.VideoEncoding
import com.pilerks1.tenbitrec.ui.camera.controls.CameraControlPanel

/**
 * Represents all possible user actions or events that can occur in the Camera UI.
 */
sealed interface CameraUiEvent {
    /** Handled by CameraPresetController. */
    sealed interface PresetEvent : CameraUiEvent

    /** Handled by CameraSettingsController. */
    sealed interface SettingsEvent : CameraUiEvent

    /** Ignored from the moment a recording start is requested until its finalization completes. */
    sealed interface BlockedWhileRecording : CameraUiEvent

    // Preset Events
    data object RetryPresets : PresetEvent
    data class AddPreset(val name: String) : PresetEvent, BlockedWhileRecording
    data object SavePreset : PresetEvent, BlockedWhileRecording
    data class SetSaveRecordingOptions(val enabled: Boolean) : PresetEvent, BlockedWhileRecording
    data class SetSaveStorageLocation(val enabled: Boolean) : PresetEvent, BlockedWhileRecording
    data class LoadPreset(val name: String) : PresetEvent, BlockedWhileRecording
    data class DeletePreset(val name: String) : PresetEvent, BlockedWhileRecording
    data object DeleteAllPresets : PresetEvent, BlockedWhileRecording

    data object ToggleRecording : CameraUiEvent
    data object TogglePause : CameraUiEvent
    data object TakePhoto : BlockedWhileRecording
    data object ToggleCaptureMode : BlockedWhileRecording
    data object CycleFps : SettingsEvent
    data object CycleResolution : SettingsEvent
    data object CycleAspectRatio : SettingsEvent
    data class TogglePanel(val panel: CameraControlPanel) : CameraUiEvent
    data class SetZoomRatio(val ratio: Float) : CameraUiEvent
    data class SelectZoomLens(val cameraId: String) : CameraUiEvent
    data class SetLowLightBoost(val enabled: Boolean) : CameraUiEvent

    // Color Events
    data class SetVideoBitDepth(val bitDepth: Int) : SettingsEvent
    data class SetEncoding(val encoding: VideoEncoding) : SettingsEvent
    data class SetVideoCodec(val mimeType: String?) : SettingsEvent
    data class SetAudioCodec(val mimeType: String?) : SettingsEvent
    data class SetAudioBitrate(val bitrate: String) : SettingsEvent
    data class SetGammaSettings(val settings: GammaSettings) : SettingsEvent

    data class SetBitrate(val bitrate: String) : SettingsEvent
    data class SetStabilization(val enabled: Boolean) : SettingsEvent

    // Preview Events
    data class SetPreviewFrameRate(val range: Range<Int>?) : SettingsEvent
    data class SetPreviewDynamicRange(val dynamicRange: PreviewDynamicRange?) : SettingsEvent
    data class SetRespectDisplayCutouts(val enabled: Boolean) : SettingsEvent
    data class SetForceDisplaySdr(val enabled: Boolean) : SettingsEvent
    data class SetUseDynamicColor(val enabled: Boolean) : SettingsEvent

    // Camera2 Events
    data class SetCamera2OverrideEnabled(val control: Camera2Control, val enabled: Boolean) : SettingsEvent
    data class SetCamera2Mode(val control: Camera2Control, val mode: Int) : SettingsEvent
    data class SetExtendManualRanges(val enabled: Boolean) : SettingsEvent
    data class SetWaitToLockAe(val enabled: Boolean) : SettingsEvent

    // RAW mode Event
    data class SetRawSettings(val settings: RawSettings) : SettingsEvent

    // Calibration Events
    data object OpenCalibration : BlockedWhileRecording
    data object ContinueCalibration : BlockedWhileRecording
    data object CloseCalibration : CameraUiEvent

    // Compatibility Event
    data class SetCompatibilityFilter(val enabled: Boolean) : SettingsEvent

    // Storage Event
    /** A null [rawType] sets the CameraX video mode's folder. */
    data class SetStorageUri(val uri: String, val rawType: RawCaptureType? = null) : SettingsEvent, BlockedWhileRecording

    data class StartMetering(
        val target: MeteringTarget,
        val anchor: MeteringAnchor,
        val mode: MeteringMode,
        val generation: Long
    ) : CameraUiEvent
    data class RemapMetering(val target: MeteringTarget, val generation: Long, val requestId: Long) : CameraUiEvent
    data class CancelMetering(val generation: Long) : CameraUiEvent
    data object OpenSettings : BlockedWhileRecording
    data object CloseSettings : CameraUiEvent
    data class SetSettingsTab(val tab: CaptureMode) : CameraUiEvent
    data class SetRawSettingsType(val type: RawCaptureType) : CameraUiEvent
}
