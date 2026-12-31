package com.pilerks1.tenbitrec.camera.camerax

import androidx.camera.camera2.interop.applyCamera2Interop
import androidx.camera.core.CameraControl
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import com.google.common.util.concurrent.ListenableFuture
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestOverrides
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestSupersededException
import com.pilerks1.tenbitrec.camera.control.CameraRequestBackend
import com.pilerks1.tenbitrec.camera.control.ZoomAndBoostBackend
import com.pilerks1.tenbitrec.camera.model.MeteringFlags
import com.pilerks1.tenbitrec.camera.model.MeteringTarget
import kotlinx.coroutines.guava.await

/** Only this adapter writes CameraX interop. Its caller serializes all operations. */
class CameraXRequestBackend(
    override val generation: Long,
    private val control: CameraControl,
    private val isCurrent: (CameraRequestBackend) -> Boolean
) : CameraRequestBackend, ZoomAndBoostBackend {
    private var successful: CameraRequestOverrides? = null

    override suspend fun apply(overrides: CameraRequestOverrides) {
        ensureActive()
        if (successful == overrides) return
        try {
            control.applyCamera2Interop {
                // CameraX may reuse CameraControl across binds. Replace the whole app-owned
                // key set, including overrides a new backend has never seen. Callbacks remain.
                clearAllCaptureRequestOptions()
                overrides.forEach { key, value ->
                    setCaptureRequestOption(key, value)
                }
            }
            ensureActive()
            successful = overrides
        } catch (error: Exception) {
            successful = null // Reconcile all possibly submitted keys on the next explicit operation.
            if (error is CameraControl.OperationCanceledException) throw CameraRequestSupersededException(error)
            throw error
        }
    }

    override suspend fun setLowLightBoost(enabled: Boolean) = awaitCurrent {
        control.enableLowLightBoostAsync(enabled).await()
        Unit
    }

    override suspend fun applyMetering(target: MeteringTarget, flags: Int) = awaitCurrent {
        val point = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(target.x, target.y)
        control.startFocusAndMetering(FocusMeteringAction.Builder(point, cameraXFlags(flags))
            .setLockingMode(0).disableAutoCancel().build()).await()
        Unit
    }

    override suspend fun cancelMetering() = awaitCurrent {
        control.cancelFocusAndMetering().await()
        Unit
    }

    private fun cameraXFlags(flags: Int): Int = listOf(
        MeteringFlags.AF to FocusMeteringAction.FLAG_AF,
        MeteringFlags.AE to FocusMeteringAction.FLAG_AE,
        MeteringFlags.AWB to FocusMeteringAction.FLAG_AWB
    ).filter { (flag, _) -> flags and flag != 0 }.fold(0) { all, (_, flag) -> all or flag }

    private suspend fun <T> awaitCurrent(block: suspend () -> T): T {
        ensureActive()
        try {
            return block().also { ensureActive() }
        } catch (error: CameraControl.OperationCanceledException) {
            throw CameraRequestSupersededException(error)
        }
    }

    override fun setZoomRatio(ratio: Float): ListenableFuture<Void> {
        ensureActive()
        return control.setZoomRatio(ratio)
    }

    private fun ensureActive() {
        if (!isCurrent(this)) throw CameraRequestSupersededException()
    }

    override fun detach() {
        control.cancelFocusAndMetering()
    }
}
