package com.pilerks1.tenbitrec.camera.control

import com.google.common.util.concurrent.ListenableFuture
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestOverrides
import com.pilerks1.tenbitrec.camera.camera2.RawPhotoExposure
import com.pilerks1.tenbitrec.camera.model.MeteringTarget

/**
 * One pipeline's writer for one camera session. [CameraControlCoordinator] serializes every suspending
 * call, which throws CameraRequestSupersededException once the backend is no longer the attached one.
 */
interface CameraRequestBackend {
    val generation: Long

    /** Replaces the whole app-owned key set. */
    suspend fun apply(overrides: CameraRequestOverrides)

    /**
     * Meters at [target] for the 3A routines in [flags] (MeteringFlags). Returns once frames use it, because
     * earlier frames still report the old area as settled.
     */
    suspend fun applyMetering(target: MeteringTarget, flags: Int)
    suspend fun cancelMetering()

    fun detach()
}

/** Single photos, for a pipeline that takes them. */
interface PhotoBackend {
    /** Returns once the request is submitted. The pipeline follows the photo by its id. */
    suspend fun capturePhoto(photoId: Long, exposure: RawPhotoExposure)
}

/** Zoom and low-light boost, for a pipeline that has them. */
interface ZoomAndBoostBackend {
    /** Sent at once; the newest request wins. */
    fun setZoomRatio(ratio: Float): ListenableFuture<Void>
    suspend fun setLowLightBoost(enabled: Boolean)
}
