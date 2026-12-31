package com.pilerks1.tenbitrec.ui.camera.state

import android.util.Range
import android.view.Surface
import com.pilerks1.tenbitrec.camera.camera2.RawCamera
import com.pilerks1.tenbitrec.camera.camera2.RawFrameRates
import com.pilerks1.tenbitrec.camera.model.Camera2Settings
import com.pilerks1.tenbitrec.camera.model.CameraCapabilities
import com.pilerks1.tenbitrec.camera.model.CameraControlValues
import com.pilerks1.tenbitrec.camera.model.CameraZoomState
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.camera.model.ChromaLocation
import com.pilerks1.tenbitrec.camera.model.GammaSettings
import com.pilerks1.tenbitrec.camera.model.LowLightBoostObservation
import com.pilerks1.tenbitrec.camera.model.LowLightBoostPolicy
import com.pilerks1.tenbitrec.camera.model.LowLightBoostRequestState
import com.pilerks1.tenbitrec.camera.model.LowLightBoostRuntimeState
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange
import com.pilerks1.tenbitrec.camera.model.PreviewOptions
import com.pilerks1.tenbitrec.camera.model.PreviewSettings
import com.pilerks1.tenbitrec.camera.model.RawCaptureType
import com.pilerks1.tenbitrec.camera.model.RawSettings
import com.pilerks1.tenbitrec.camera.model.RecordingAspectRatio
import com.pilerks1.tenbitrec.camera.model.RecordingOptions
import com.pilerks1.tenbitrec.camera.model.RegionalMeteringState
import com.pilerks1.tenbitrec.camera.model.Resolution
import com.pilerks1.tenbitrec.camera.model.VideoEncoding
import com.pilerks1.tenbitrec.camera.processing.RawModeSupport
import com.pilerks1.tenbitrec.camera.processing.RawPhotoMemory
import com.pilerks1.tenbitrec.camera.processing.RawPhotoQueueState
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityFilter
import com.pilerks1.tenbitrec.data.telemetry.CameraSample
import com.pilerks1.tenbitrec.data.telemetry.StatsSnapshot
import com.pilerks1.tenbitrec.ui.camera.controls.CameraControlPanel
import com.pilerks1.tenbitrec.ui.camera.controls.availableControlPanels
import kotlinx.coroutines.flow.StateFlow

/**
 * Callback surface passed to control composables instead of the concrete CameraViewModel.
 * Keeps UI widgets decoupled from the ViewModel (no opt-in leakage, easier previews/testing).
 */
data class CameraActions(
    val onEvent: (CameraUiEvent) -> Unit,
    val onManualControlsChange: ((ManualControlsState) -> ManualControlsState) -> Unit,
    val onManualControlInteractionFinished: () -> Unit,
    val stats: StateFlow<StatsSnapshot>,
    val recordingDurationNanos: StateFlow<Long>,
    val sliderTelemetry: StateFlow<CameraSample>,
    /** RAW mode's preview surface, or null just before it is destroyed. */
    val onRawPreviewSurface: (Surface?) -> Unit
)

/**
 * Represents the current state of the Camera UI.
 */
data class CameraUiState(
    // Presets
    val currentPresetId: String? = null,
    val isPresetBusy: Boolean = false,
    val arePresetsInitialized: Boolean = false,
    val saveRecordingOptions: Boolean = false,
    val saveStorageLocation: Boolean = false,
    val currentPresetName: String = "Default",
    val presetsList: List<String> = emptyList(),

    // Camera Status
    val isCameraReady: Boolean = false,
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val lowLightBoostState: LowLightBoostObservation = LowLightBoostObservation(),
    val lowLightBoostRequest: LowLightBoostRequestState = LowLightBoostRequestState(),
    val previewPlaceholderLabel: String? = null,

    // RAW mode
    val captureMode: CaptureMode = CaptureMode.CAMERAX,
    /** False hides RAW mode's button and settings pages. */
    val isRawModeOffered: Boolean = false,
    /** False grays record in RAW mode; only the UI testbed sets it until RAW recording exists. */
    val isRawRecordingAvailable: Boolean = false,
    val rawPhotoQueue: RawPhotoQueueState = RawPhotoQueueState(),
    /** The calibration screen; null when it is closed. */
    val calibration: CalibrationStep? = null,
    /** Photos taken since the screen opened; each one flashes the preview. */
    val photoCount: Int = 0,
    /** Confirmed by the opened camera; empty until RAW mode has opened it once. */
    val rawPreviewRanges: List<PreviewDynamicRange> = emptyList(),
    /** Null until the camera's metadata has been read. */
    val rawModeSupport: RawModeSupport? = null,
    /** Where the phone's encoder puts its color samples. HEVC's default until the compatibility scan has found it. */
    val photoChromaLocation: ChromaLocation = ChromaLocation.LEFT,
    val rawSettings: RawSettings = RawSettings(),

    // Settings / Configuration
    val selectedFps: Int = 30,
    val selectedResolution: Resolution = Resolution.FHD,
    val selectedAspectRatio: RecordingAspectRatio = RecordingAspectRatio.FOUR_THREE,

    // Color Settings
    val encoding: VideoEncoding = VideoEncoding.SDR,
    val videoBitDepth: Int = 8,
    val recordingOptions: RecordingOptions = RecordingOptions(),
    val gammaSettings: GammaSettings = GammaSettings(),

    // Manual Controls
    val activePanel: CameraControlPanel? = null,
    val cameraXControls: ManualControlsState = ManualControlsState(),
    val rawControls: ManualControlsState = DEFAULT_RAW_CONTROLS,
    /** Null until CameraX first binds. */
    val cameraXCapabilities: CameraCapabilities? = null,
    val zoomState: CameraZoomState = CameraZoomState(),
    val meteringState: RegionalMeteringState = RegionalMeteringState(),

    // Video Settings
    val bitrate: String = "",
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val audioBitrate: String = "",
    val isStabilizationEnabled: Boolean = true,

    // Preview
    val previewSettings: PreviewSettings = PreviewSettings(),
    val previewOptions: PreviewOptions = PreviewOptions(),

    // Display, app-wide
    val isRespectDisplayCutoutsEnabled: Boolean = false,
    val isForceDisplaySdrEnabled: Boolean = false,
    val useDynamicColor: Boolean = false,

    // Camera2
    val camera2Settings: Camera2Settings = Camera2Settings(),
    val isExtendManualRangesEnabled: Boolean = false,
    val isWaitToLockAeEnabled: Boolean = true,

    // Compatibility
    val isCompatibilityFilterEnabled: Boolean = true,
    /** Null until a scan for this phone and app version is available. */
    val compatibilityFilter: CompatibilityFilter? = null,

    // Storage
    val storageUri: String? = null,
    /** RAW mode's own folders; a missing type uses the default folder. */
    val rawStorageUris: Map<RawCaptureType, String> = emptyMap(),

    // UI Visibility
    val isSettingsSheetVisible: Boolean = false,
    val settingsTab: CaptureMode = CaptureMode.CAMERAX,
    val rawSettingsType: RawCaptureType = RawCaptureType.PHOTO,
    val isExposureTransitioning: Boolean = false
) {
    val rawCamera: RawCamera?
        get() = (rawModeSupport as? RawModeSupport.Available)?.camera(rawSettings.camera.format)

    /** What the camera lists, until opening it has shown which ones work beside the RAW stream. */
    val rawPreviewChoices: List<PreviewDynamicRange>
        get() = rawPreviewRanges.ifEmpty { rawCamera?.previewRanges.orEmpty() }

    /** The active mode's controls and capabilities. The other mode's are never read or changed. */
    val manualControlsState: ManualControlsState
        get() = if (captureMode == CaptureMode.RAW) rawControls else cameraXControls

    val cameraCapabilities: CameraCapabilities?
        get() = if (captureMode == CaptureMode.RAW) rawCamera?.capabilities else cameraXCapabilities

    /** A phone that turns out not to run RAW mode keeps its first reason. */
    fun withoutRawMode(reason: RawModeSupport.Unavailable): CameraUiState =
        if (rawModeSupport is RawModeSupport.Unavailable) this else copy(rawModeSupport = reason)

    fun withManualControls(controls: ManualControlsState): CameraUiState =
        if (captureMode == CaptureMode.RAW) copy(rawControls = controls) else copy(cameraXControls = controls)

    val canRecord: Boolean
        get() = isCameraReady && arePresetsInitialized && !isPresetBusy &&
            (captureMode == CaptureMode.CAMERAX || isRawRecordingAvailable)

    val canCalibrate: Boolean
        get() = isRawModeOffered && rawCamera?.capabilities?.supportsFullManualExposure == true

    /** What the next photo needs. */
    val photoMemory: RawPhotoMemory?
        get() = rawCamera?.let { RawPhotoMemory.of(it, rawSettings.photoOutput.saveDng) }

    val canTakePhoto: Boolean
        get() = captureMode == CaptureMode.RAW && isCameraReady && arePresetsInitialized && !isPresetBusy &&
            !isExposureTransitioning && photoMemory?.let(rawPhotoQueue::accepts) == true

    val isLowLightBoostEligible: Boolean
        get() = cameraCapabilities?.supportsLowLightBoost == true &&
            LowLightBoostPolicy.isEligible(manualControlsState, selectedFps, previewSettings.frameRate)

    val isLowLightBoostActive: Boolean
        get() = isCameraReady && !isExposureTransitioning && manualControlsState.isLowLightBoostEnabled &&
            isLowLightBoostEligible &&
            lowLightBoostState.generation != null && lowLightBoostState.generation == lowLightBoostRequest.generation &&
            lowLightBoostState.state == LowLightBoostRuntimeState.ACTIVE
}

internal fun CameraUiState.normalizeLowLightBoost(): CameraUiState {
    val caps = cameraXCapabilities ?: return this
    return copy(cameraXControls = LowLightBoostPolicy.normalize(
        cameraXControls, caps.supportsLowLightBoost, selectedFps, previewSettings.frameRate
    ))
}

/** Manual controls use the shared domain control model; panel selection lives in [CameraUiState]. */
typealias ManualControlsState = CameraControlValues

/** RAW mode always has its own frame rate, so FPS is never automatic there. */
private val DEFAULT_RAW_CONTROLS = CameraControlValues(
    isManualFps = true, fpsRange = Range(RawFrameRates.DEFAULT_FPS, RawFrameRates.DEFAULT_FPS)
)

/**
 * Explicit reset-all action; preview metering preserves manual overrides.
 */
internal val ManualControlsState.hasManualSliderOverride: Boolean
    get() = isManualIso ||
        isManualPostRawSensitivity ||
        isManualSs ||
        evValueIndex != 0 ||
        isManualFocus ||
        isManualWb

internal fun ManualControlsState.resetManualSlidersToAuto(): ManualControlsState {
    if (!hasManualSliderOverride) return this
    return withAutoExposure().copy(
        isManualEv = false,
        evValueIndex = 0,
        isManualFocus = false,
        focusDistanceDiopters = null,
        isManualWb = false,
        wbTemp = null,
        wbTint = null
    )
}

/** Stays on the CameraX video mode when this phone can't run RAW mode. */
internal fun CameraUiState.withNextCaptureMode(): CameraUiState {
    val next = when {
        captureMode == CaptureMode.RAW -> CaptureMode.CAMERAX
        isRawModeOffered && rawCamera != null -> CaptureMode.RAW
        else -> return this
    }
    return withCaptureMode(next)
}

internal fun CameraUiState.withCaptureMode(mode: CaptureMode): CameraUiState {
    val next = copy(captureMode = mode)
    return next.copy(activePanel = activePanel?.takeIf { it in availableControlPanels(next.cameraCapabilities) })
}

/** Opens on the active mode's tab; settings that are still open, as after the compatibility screen, keep theirs. */
internal fun CameraUiState.withSettingsOpened(): CameraUiState = if (isSettingsSheetVisible) this
    else copy(isSettingsSheetVisible = true, settingsTab = captureMode)
