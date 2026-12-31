package com.pilerks1.tenbitrec.camera.camera2

import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import android.util.Size

object RawCrop {
    /**
     * The part of a RAW frame of [rawSize] that shows what the preview shows, in the frame's pixels. The whole
     * frame when the camera says nothing else. Its size is cut down to a multiple of [alignment], which is even.
     */
    fun of(result: TotalCaptureResult, metadata: CameraMetadata, rawSize: Size, alignment: Size): Rect {
        val whole = Rect(0, 0, rawSize.width, rawSize.height)
        val active = metadata[CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE] ?: return whole
        val region = Rect(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            result[CaptureResult.SCALER_RAW_CROP_REGION] ?: active else active)
        // A frame is the active array itself, or the whole pixel array around it.
        if (active.width() == rawSize.width && active.height() == rawSize.height) region.offset(-active.left, -active.top)
        val visible = if (region.intersect(whole)) region else whole
        // Even, so that the Bayer pattern stays whole.
        val left = visible.left + visible.left % 2
        val top = visible.top + visible.top % 2
        val width = visible.right - left
        val height = visible.bottom - top
        return Rect(left, top, left + width - width % alignment.width, top + height - height % alignment.height)
    }
}
