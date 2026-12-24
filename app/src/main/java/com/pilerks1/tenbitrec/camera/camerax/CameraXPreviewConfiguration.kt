package com.pilerks1.tenbitrec.camera.camerax

import androidx.camera.core.CameraInfo
import androidx.camera.core.DynamicRange
import androidx.camera.core.Preview
import androidx.camera.video.Recorder
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange
import com.pilerks1.tenbitrec.camera.model.PreviewOptions
import com.pilerks1.tenbitrec.camera.model.PreviewSettings
import com.pilerks1.tenbitrec.camera.model.StabilizationMode
import com.pilerks1.tenbitrec.camera.model.StabilizationSupport

/** CameraX mapping and discovery for the independent preview preferences. */
object CameraXPreviewConfiguration {
    private val dynamicRanges = linkedMapOf(
        PreviewDynamicRange.SDR to DynamicRange.SDR,
        PreviewDynamicRange.HLG to DynamicRange.HLG_10_BIT,
        PreviewDynamicRange.HDR10 to DynamicRange.HDR10_10_BIT,
        PreviewDynamicRange.HDR10_PLUS to DynamicRange.HDR10_PLUS_10_BIT,
        PreviewDynamicRange.DOLBY_VISION_8_BIT to DynamicRange.DOLBY_VISION_8_BIT,
        PreviewDynamicRange.DOLBY_VISION_10_BIT to DynamicRange.DOLBY_VISION_10_BIT
    )

    fun queryOptions(cameraInfo: CameraInfo): PreviewOptions {
        val supported = cameraInfo.querySupportedDynamicRanges(dynamicRanges.values.toSet())
        return PreviewOptions(
            frameRates = cameraInfo.supportedFrameRateRanges
                .sortedWith(compareBy({ it.lower }, { it.upper })),
            dynamicRanges = dynamicRanges.filterValues { it in supported }.keys.toList(),
            stabilization = StabilizationSupport(
                preview = Preview.getPreviewCapabilities(cameraInfo).isStabilizationSupported,
                video = Recorder.getVideoCapabilities(cameraInfo).isStabilizationSupported
            )
        )
    }

    fun build(settings: PreviewSettings, rotation: Int, stabilization: StabilizationMode): Preview =
        Preview.Builder()
            .setTargetRotation(rotation)
            .apply {
                // An explicit false here also turns video stabilization off, so VIDEO leaves it unset.
                if (stabilization != StabilizationMode.VIDEO) {
                    setPreviewStabilizationEnabled(stabilization == StabilizationMode.PREVIEW_AND_VIDEO)
                }
                settings.frameRate?.let(::setTargetFrameRate)
                settings.dynamicRange?.let { setDynamicRange(dynamicRanges.getValue(it)) }
            }
            .build()
}
