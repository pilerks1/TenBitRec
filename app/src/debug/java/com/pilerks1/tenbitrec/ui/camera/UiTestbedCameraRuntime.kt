package com.pilerks1.tenbitrec.ui.camera

import android.util.Range
import android.util.Rational
import android.util.Size
import com.pilerks1.tenbitrec.camera.camera2.RawCamera
import com.pilerks1.tenbitrec.camera.camera2.RawStreamCapabilities
import com.pilerks1.tenbitrec.camera.model.Camera2Control
import com.pilerks1.tenbitrec.camera.model.Camera2ModeCapabilities
import com.pilerks1.tenbitrec.camera.model.Camera2Settings
import com.pilerks1.tenbitrec.camera.model.CameraCapabilities
import com.pilerks1.tenbitrec.camera.model.CameraZoomState
import com.pilerks1.tenbitrec.camera.model.GammaMode
import com.pilerks1.tenbitrec.camera.model.LowLightBoostObservation
import com.pilerks1.tenbitrec.camera.model.LowLightBoostRequestState
import com.pilerks1.tenbitrec.camera.model.LowLightBoostRuntimeState
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange
import com.pilerks1.tenbitrec.camera.model.PreviewOptions
import com.pilerks1.tenbitrec.camera.model.ChromaLocation
import com.pilerks1.tenbitrec.camera.model.RawControlLimits
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.camera.model.RawSettings
import com.pilerks1.tenbitrec.camera.model.RecordingOptions
import com.pilerks1.tenbitrec.camera.model.StabilizationSupport
import com.pilerks1.tenbitrec.camera.model.VideoColorOption
import com.pilerks1.tenbitrec.camera.model.VideoEncoding
import com.pilerks1.tenbitrec.camera.model.ZoomInventory
import com.pilerks1.tenbitrec.camera.model.ZoomShortcut
import com.pilerks1.tenbitrec.camera.processing.RawModeSupport
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiEvent
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiState

/** Simulated capabilities and lenses for the debug UI testbed. */
private object UiTestbedCameraData {

    val testbedZoomState: CameraZoomState = run {
        val factors = listOf(0.5f, 1f, 3f)
        val lenses = factors.map { factor ->
            ZoomShortcut("testbed-$factor", factor)
        }
        CameraZoomState(ZoomInventory("testbed-main", lenses), 1f, 0.5f, 10f, true)
    }

    private val sdr = listOf(VideoColorOption(8, VideoEncoding.SDR), VideoColorOption(8, VideoEncoding.UNSPECIFIED))
    private val hdr = listOf(VideoEncoding.HLG, VideoEncoding.HDR10, VideoEncoding.HDR10_PLUS, VideoEncoding.UNSPECIFIED)
        .map { VideoColorOption(10, it) }
    private val dolbyVision = listOf(8, 10).map { VideoColorOption(it, VideoEncoding.DOLBY_VISION) }

    val recordingOptions = RecordingOptions(
        videoCodecs = listOf("video/avc", "video/hevc", "video/av01", "video/apv", "video/dolby-vision", "video/x-vnd.on2.vp9"),
        audioCodecs = listOf("audio/mp4a-latm", "audio/opus", "audio/vorbis"),
        colorsByVideoCodec = mapOf(
            null to sdr + hdr + dolbyVision,
            "video/avc" to sdr,
            "video/hevc" to sdr + hdr,
            "video/av01" to sdr + hdr,
            "video/apv" to hdr,
            "video/dolby-vision" to dolbyVision,
            "video/x-vnd.on2.vp9" to sdr + hdr.filter { it.encoding == VideoEncoding.HDR10 || it.encoding == VideoEncoding.UNSPECIFIED }
        )
    )

    val previewOptions = PreviewOptions(
        frameRates = listOf(Range(15, 30), Range(24, 24), Range(30, 30), Range(30, 60), Range(60, 60)),
        dynamicRanges = PreviewDynamicRange.entries,
        stabilization = StabilizationSupport(preview = true, video = true)
    )

    private val camera2Modes = Camera2ModeCapabilities(
        mapOf(
            Camera2Control.COLOR_CORRECTION_ABERRATION_MODE to listOf(0, 1, 2),
            Camera2Control.CONTROL_AF_MODE to listOf(3, 4, 5),
            Camera2Control.DISTORTION_CORRECTION_MODE to listOf(0, 1, 2),
            Camera2Control.EDGE_MODE to listOf(0, 1, 2, 3),
            Camera2Control.HOT_PIXEL_MODE to listOf(0, 1, 2),
            Camera2Control.NOISE_REDUCTION_MODE to listOf(0, 1, 2, 3, 4),
            Camera2Control.SHADING_MODE to listOf(0, 1, 2)
        )
    )

    val camera2Settings = Camera2Settings().reconcile(camera2Modes)

    val allControlsCapabilities = CameraCapabilities(
        isoRange = Range(50, 12_800),
        postRawSensitivityBoostRange = Range(100, 400),
        ssRangeNanos = Range(100_000L, 30_000_000_000L),
        evRange = Range(-12, 12),
        evStep = Rational(1, 3),
        focusMinDistanceDiopters = 10f,
        fpsRanges = listOf(
            Range(15, 30),
            Range(24, 24),
            Range(30, 30),
            Range(60, 60),
            Range(120, 120)
        ),
        maxFrameDurationNanos = 30_000_000_000L,
        supportsFullManualExposure = true,
        hasManualIsoControl = true,
        hasManualShutterControl = true,
        hasExposureCompensationControl = true,
        hasManualFocusControl = true,
        supportsCCT = true,
        cctTemperatureRange = Range(2_000, 10_000),
        supportsShutterPriorityAe = true,
        supportsIsoPriorityAe = true,
        supportsAeLock = true,
        supportsPostRawSensitivityBoost = true,
        supportsLowLightBoost = true,
        supportsOpticalStabilization = true,
        camera2Modes = camera2Modes,
        gammaModes = GammaMode.entries - GammaMode.AUTO,
        maxTonemapCurvePoints = 1024,
        zoomRatioRange = Range(testbedZoomState.minRatio, testbedZoomState.maxRatio)
    )

    /** RAW12 is this phone's packed format. */
    val rawCameras = listOf(RawFormat.RAW12, RawFormat.UNPACKED).associateWith(::rawCamera)

    private fun rawCamera(format: RawFormat) = RawCamera(
        capabilities = allControlsCapabilities.copy(
            isoRange = Range(50, 800),
            postRawSensitivityBoostRange = Range(25, 3200),
            fpsRanges = allControlsCapabilities.fpsRanges.filter { it.upper <= 30 },
            supportsLowLightBoost = false,
            raw = RawControlLimits(analogIsoLimit = 800, minFps = 1, maxFps = 30)
        ),
        stream = RawStreamCapabilities(format, Size(4080, 3060), Size(1440, 1080), maxFps = 30, sensorOrientation = 90),
        previewRanges = listOf(PreviewDynamicRange.SDR, PreviewDynamicRange.HLG),
        photoSize = Size(4080, 3060),
        photoAlignment = Size(2, 2),
        defaultPhotoQuality = 80
    )
}

/**
 * No-camera runtime used to exercise the real UI with simulated capabilities.
 */
internal class UiTestbedCameraRuntime : CameraRuntime {
    override val usesCameraHardware: Boolean = false
    override val offersRawMode: Boolean = true

    override fun initialUiState(): CameraUiState = newTestbedState()

    override fun handleEvent(
        event: CameraUiEvent,
        currentState: CameraUiState
    ): CameraRuntimeEventResult {
        val replacement = when (event) {
            is CameraUiEvent.SelectZoomLens -> currentState.zoomState.shortcuts
                .firstOrNull { it.cameraId == event.cameraId }?.zoomRatio
                ?.let { currentState.copy(zoomState = currentState.zoomState.copy(ratio = it)) }
            is CameraUiEvent.SetZoomRatio -> currentState.copy(zoomState = currentState.zoomState.let {
                it.copy(ratio = event.ratio.coerceIn(it.minRatio, it.maxRatio))
            })
            is CameraUiEvent.SetLowLightBoost -> setLowLightBoost(event.enabled, currentState)
            is CameraUiEvent.StartMetering,
            is CameraUiEvent.RemapMetering,
            is CameraUiEvent.CancelMetering -> null
            is CameraUiEvent.TakePhoto -> currentState.copy(photoCount = currentState.photoCount + 1)
            // Only the buttons change; nothing is recorded and the timer stays at zero.
            is CameraUiEvent.ToggleRecording -> currentState.copy(isRecording = !currentState.isRecording, isPaused = false)
            is CameraUiEvent.TogglePause -> currentState.copy(isPaused = !currentState.isPaused)
            else -> return CameraRuntimeEventResult.NotHandled
        }
        return CameraRuntimeEventResult.Handled(replacement)
    }

    /** Simulates the camera reporting boost as active for the current request. */
    private fun setLowLightBoost(enabled: Boolean, currentState: CameraUiState): CameraUiState? {
        if (enabled && !currentState.isLowLightBoostEligible) return null
        val generation = (currentState.lowLightBoostRequest.generation ?: 0L) + 1
        return currentState.copy(
            cameraXControls = currentState.cameraXControls.copy(isLowLightBoostEnabled = enabled),
            lowLightBoostRequest = LowLightBoostRequestState(generation),
            lowLightBoostState = LowLightBoostObservation(
                generation,
                if (enabled) LowLightBoostRuntimeState.ACTIVE else LowLightBoostRuntimeState.OFF
            )
        )
    }

    private fun newTestbedState(): CameraUiState = CameraUiState(
        isCameraReady = true,
        isRawRecordingAvailable = true,
        previewPlaceholderLabel = "UI TESTBED — NO CAMERA",
        cameraXCapabilities = UiTestbedCameraData.allControlsCapabilities,
        rawModeSupport = RawModeSupport.Available(UiTestbedCameraData.rawCameras),
        photoChromaLocation = ChromaLocation.LEFT,
        zoomState = UiTestbedCameraData.testbedZoomState,
        recordingOptions = UiTestbedCameraData.recordingOptions,
        previewOptions = UiTestbedCameraData.previewOptions,
        camera2Settings = UiTestbedCameraData.camera2Settings,
        rawSettings = RawSettings().reconcile(UiTestbedCameraData.allControlsCapabilities.camera2Modes)
    )
}
