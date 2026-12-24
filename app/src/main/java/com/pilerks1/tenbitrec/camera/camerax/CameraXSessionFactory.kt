package com.pilerks1.tenbitrec.camera.camerax

import android.util.Range
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraInfo
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import com.pilerks1.tenbitrec.camera.model.CaptureConfiguration
import com.pilerks1.tenbitrec.camera.model.RecordingAspectRatio
import com.pilerks1.tenbitrec.camera.model.Resolution
import com.pilerks1.tenbitrec.camera.model.StabilizationMode
import com.pilerks1.tenbitrec.camera.model.StabilizationSupport

/** Builds unbound use cases shared by recording and capability queries. */
object CameraXSessionFactory {
    /** The best stabilization CameraX accepts for [config], or null when it accepts no session. */
    fun supportedStabilization(
        info: CameraInfo,
        config: CaptureConfiguration,
        support: StabilizationSupport
    ): StabilizationMode? = stabilizationCandidates(config, support)
        .firstOrNull { info.isSessionConfigSupported(session(config, it)) }

    /**
     * The stabilization to bind. When CameraX accepts none, the phone's best mode is still requested
     * so the bind reports the failure; a phone without digital stabilization binds with it off.
     */
    fun stabilizationToBind(
        info: CameraInfo,
        config: CaptureConfiguration,
        support: StabilizationSupport
    ): StabilizationMode {
        val candidates = stabilizationCandidates(config, support)
        return candidates.singleOrNull() ?: supportedStabilization(info, config, support)
            ?: candidates.firstOrNull() ?: StabilizationMode.OFF
    }

    /** Best first; empty when stabilization is on but the phone supports none. */
    private fun stabilizationCandidates(config: CaptureConfiguration, support: StabilizationSupport) = buildList {
        if (!config.isStabilizationEnabled) add(StabilizationMode.OFF) else {
            if (support.preview) add(StabilizationMode.PREVIEW_AND_VIDEO)
            if (support.video) add(StabilizationMode.VIDEO)
        }
    }

    /** An unbound session for capability queries, which don't depend on rotation. */
    fun session(config: CaptureConfiguration, stabilization: StabilizationMode): SessionConfig =
        SessionConfig.Builder(listOf(preview(config, 0, stabilization), video(config, 0, stabilization))).build()

    fun preview(config: CaptureConfiguration, rotation: Int, stabilization: StabilizationMode): Preview =
        CameraXPreviewConfiguration.build(config.previewSettings, rotation, stabilization)

    /** The Recorder keeps CameraX's default executor, separate from capture-result processing. */
    fun video(config: CaptureConfiguration, rotation: Int, stabilization: StabilizationMode): VideoCapture<Recorder> {
        val recorder = CameraXRecordingConfiguration.configure(
            Recorder.Builder()
                .setQualitySelector(QualitySelector.from(config.resolution.toCameraXQuality()))
                .setAspectRatio(config.aspectRatio.cameraXValue),
            config
        ).build()
        return VideoCapture.Builder(recorder)
            .setVideoStabilizationEnabled(stabilization != StabilizationMode.OFF)
            .setTargetRotation(rotation)
            .setDynamicRange(CameraXRecordingConfiguration.dynamicRange(config))
            .apply {
                if (!config.isManualFps) setTargetFrameRate(Range(config.fps, config.fps))
            }.build()
    }
}

/** The only translation between the app's resolution enum and CameraX's Quality type. */
fun Resolution.toCameraXQuality(): Quality = when (this) {
    Resolution.FHD -> Quality.FHD
    Resolution.QHD -> Quality.QHD
    Resolution.UHD -> Quality.UHD
    Resolution.HIGHEST -> Quality.HIGHEST
}

internal val RecordingAspectRatio.cameraXValue: Int
    get() = when (this) {
        RecordingAspectRatio.FOUR_THREE -> AspectRatio.RATIO_4_3
        RecordingAspectRatio.SIXTEEN_NINE -> AspectRatio.RATIO_16_9
    }
