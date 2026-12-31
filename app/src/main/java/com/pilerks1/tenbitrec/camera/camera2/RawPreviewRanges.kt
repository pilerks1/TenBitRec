package com.pilerks1.tenbitrec.camera.camera2

import android.annotation.SuppressLint
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import androidx.annotation.RequiresApi
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange

/** The dynamic ranges a RAW-mode preview can use, each with its Camera2 profile. SDR is always one. */
internal object RawPreviewRanges {
    // The profile is only used from API 33; below that, a session has no profile to set.
    @SuppressLint("InlinedApi")
    private val SDR_ONLY = mapOf(PreviewDynamicRange.SDR to DynamicRangeProfiles.STANDARD)

    /**
     * Listing a profile doesn't say it works beside a RAW stream, so the opened [device] is asked about each
     * whole session. A camera that can't answer gets the benefit of the doubt.
     */
    fun query(
        device: CameraDevice,
        metadata: CameraMetadata,
        session: (profile: Long) -> SessionConfiguration
    ): Map<PreviewDynamicRange, Long> =
        listed(metadata).filter { (range, profile) ->
            range == PreviewDynamicRange.SDR ||
            try {
                device.isSessionConfigurationSupported(session(profile))
            } catch (_: UnsupportedOperationException) {
                true
            }
        }

    /** Read without opening the camera. */
    fun listed(metadata: CameraMetadata): Map<PreviewDynamicRange, Long> =
        if (Build.VERSION.SDK_INT < 33) SDR_ONLY else SDR_ONLY + candidates(metadata)

    /** A photo's request uses only the RAW stream, but recording will need both in one, as STANDARD allows. */
    @RequiresApi(33)
    private fun candidates(metadata: CameraMetadata): Map<PreviewDynamicRange, Long> {
        val profiles = metadata[CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES] ?: return emptyMap()
        return PROFILES.mapNotNull { (range, choices) ->
            choices.firstOrNull { profile ->
                profile in profiles.supportedProfiles && profiles.getProfileCaptureRequestConstraints(profile)
                    .let { it.isEmpty() || DynamicRangeProfiles.STANDARD in it }
            }?.let { range to it }
        }.toMap()
    }

    @RequiresApi(33)
    private val PROFILES: Map<PreviewDynamicRange, List<Long>> = mapOf(
        PreviewDynamicRange.HLG to listOf(DynamicRangeProfiles.HLG10),
        PreviewDynamicRange.HDR10 to listOf(DynamicRangeProfiles.HDR10),
        PreviewDynamicRange.HDR10_PLUS to listOf(DynamicRangeProfiles.HDR10_PLUS),
        PreviewDynamicRange.DOLBY_VISION_8_BIT to listOf(
            DynamicRangeProfiles.DOLBY_VISION_8B_HDR_OEM, DynamicRangeProfiles.DOLBY_VISION_8B_HDR_OEM_PO,
            DynamicRangeProfiles.DOLBY_VISION_8B_HDR_REF, DynamicRangeProfiles.DOLBY_VISION_8B_HDR_REF_PO),
        PreviewDynamicRange.DOLBY_VISION_10_BIT to listOf(
            DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM, DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM_PO,
            DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF, DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF_PO)
    )
}
