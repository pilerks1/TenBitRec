package com.pilerks1.tenbitrec.camera.camera2

import android.util.Range
import com.pilerks1.tenbitrec.camera.model.CameraCapabilities
import com.pilerks1.tenbitrec.camera.model.CameraControlValues
import com.pilerks1.tenbitrec.camera.model.ExposureMode

/** RAW mode's one frame rate, which is a maximum while framing. */
object RawFrameRates {
    const val DEFAULT_FPS = 30

    /** Full manual exposure takes any rate within the limits; automatic exposure only the camera's fixed ones. */
    fun nearest(fps: Int, controls: CameraControlValues, caps: CameraCapabilities): Int {
        val limits = caps.raw ?: return fps
        val allowed = fps.coerceIn(limits.minFps, limits.maxFps)
        return if (ExposureMode.resolve(controls, caps) == ExposureMode.FULL_MANUAL) allowed
            else FixedFrameRates.nearestFixedFrameRate(allowed, caps.fpsRanges) ?: allowed
    }

    /** The [preview] setting, or the widest listed range when it is unset or not listed. */
    fun previewRange(preview: Range<Int>?, caps: CameraCapabilities): Range<Int>? =
        preview?.takeIf { it in caps.fpsRanges }
            ?: caps.fpsRanges.maxWithOrNull(compareBy({ it.upper - it.lower }, { it.upper }))

    /**
     * The auto exposure range to request while framing: [previewRange], unless the slider's [fps] is lower.
     * Then it is a listed range that ends at [fps], as wide as possible when the setting is a variable one.
     */
    fun framingRange(fps: Int, preview: Range<Int>?, caps: CameraCapabilities): Range<Int>? {
        val chosen = previewRange(preview, caps) ?: return null
        if (chosen.upper <= fps) return chosen
        val limited = caps.fpsRanges.filter { it.upper == fps }
        return if (chosen.lower < chosen.upper) limited.minByOrNull { it.lower } else limited.maxByOrNull { it.lower }
    }
}
