package com.pilerks1.tenbitrec.camera.direct

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.util.Range
import android.util.Size
import android.view.Surface
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestOverrides
import com.pilerks1.tenbitrec.camera.model.MeteringTarget
import kotlin.math.roundToInt
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata as ReportedCameraMetadata

internal typealias MeteringRegions = Map<CaptureRequest.Key<Array<MeteringRectangle>>, MeteringRectangle>

/** Marks a photo's request. A null [digitalGain] is worked out from the photo's own result. */
internal data class RawPhotoTag(val photoId: Long, val digitalGain: Int?)

/**
 * Builds complete RAW-mode requests for one session: RAW mode's base values, for everything CameraX would
 * otherwise choose, then the app's overrides, then the metering regions.
 */
internal class RawRequestBuilder(
    private val device: CameraDevice,
    private val previewSurface: Surface,
    private val rawSurface: Surface,
    metadata: ReportedCameraMetadata,
    private val framingRange: Range<Int>?
) {
    private val activeArray = metadata[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE]
        ?.let { Size(it.width(), it.height()) } ?: Size(1, 1)
    private val continuousAf = metadata[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]?.let { modes ->
        listOf(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            .firstOrNull { it in modes }
    }

    private val hasHotPixelMap = metadata[CameraCharacteristics.STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES]
        ?.contains(true) == true
    private val hasZeroShutterLag = CaptureRequest.CONTROL_ENABLE_ZSL in metadata.requestKeys

    fun preview(overrides: CameraRequestOverrides, regions: MeteringRegions): CaptureRequest =
        builder(CameraDevice.TEMPLATE_PREVIEW, previewSurface, overrides, regions).build()

    /**
     * Only the RAW stream gets a photo's frame, because its ISO and shutter can differ from the preview's.
     * [tag] comes back with the frame's result.
     */
    fun photo(overrides: CameraRequestOverrides, regions: MeteringRegions, tag: RawPhotoTag): CaptureRequest =
        builder(CameraDevice.TEMPLATE_STILL_CAPTURE, rawSurface, overrides, regions).apply {
            set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)
            if (hasHotPixelMap) set(CaptureRequest.STATISTICS_HOT_PIXEL_MAP_MODE, true)
            // The template may allow an earlier frame, which would have the preview's exposure.
            if (hasZeroShutterLag) set(CaptureRequest.CONTROL_ENABLE_ZSL, false)
            setTag(tag)
        }.build()

    private fun builder(
        template: Int,
        target: Surface,
        overrides: CameraRequestOverrides,
        regions: MeteringRegions
    ): CaptureRequest.Builder = device.createCaptureRequest(template).apply {
        addTarget(target)
        set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
        set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
        set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
        set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        set(CaptureRequest.CONTROL_ZOOM_RATIO, 1f)
        continuousAf?.let { set(CaptureRequest.CONTROL_AF_MODE, it) }
        // The session is created with this range, so changing exposure mode doesn't have to reconfigure it.
        framingRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        overrides.forEach { key, value -> set(key, value) }
        regions.forEach { (key, region) -> set(key, arrayOf(region)) }
    }

    /** The first request, which also carries the session parameters. */
    fun initial(): CaptureRequest = preview(CameraRequestOverrides.Builder().build(), emptyMap())

    /**
     * A square 15% of the shorter side, around the point. The 4:3 preview shows the centered 4:3 part of
     * the active array.
     */
    fun meteringRegion(target: MeteringTarget): MeteringRectangle {
        val width = minOf(activeArray.width.toFloat(), activeArray.height * 4f / 3f)
        val height = width * 3f / 4f
        val side = (height * REGION_SIZE).roundToInt().coerceAtLeast(1)
        val left = (activeArray.width - width) / 2f + target.x * width - side / 2f
        val top = (activeArray.height - height) / 2f + target.y * height - side / 2f
        return MeteringRectangle(
            left.roundToInt().coerceIn(0, (activeArray.width - side).coerceAtLeast(0)),
            top.roundToInt().coerceIn(0, (activeArray.height - side).coerceAtLeast(0)),
            side, side, MeteringRectangle.METERING_WEIGHT_MAX
        )
    }

    private companion object {
        const val REGION_SIZE = 0.15f
    }
}
