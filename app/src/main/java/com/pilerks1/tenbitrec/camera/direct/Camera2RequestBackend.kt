package com.pilerks1.tenbitrec.camera.direct

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestOverrides
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestSupersededException
import com.pilerks1.tenbitrec.camera.camera2.CameraResultReader
import com.pilerks1.tenbitrec.camera.camera2.RawPhotoExposure
import com.pilerks1.tenbitrec.camera.control.CameraRequestBackend
import com.pilerks1.tenbitrec.camera.control.PhotoBackend
import com.pilerks1.tenbitrec.camera.model.MeteringFlags
import com.pilerks1.tenbitrec.camera.model.MeteringTarget
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The only code that submits RAW-mode requests. It rebuilds the whole request from its state every time,
 * so a released override returns to RAW mode's base value. Its caller serializes all operations.
 */
internal class Camera2RequestBackend(
    override val generation: Long,
    private val session: CameraCaptureSession,
    private val requests: RawRequestBuilder,
    private val callback: CameraCaptureSession.CaptureCallback,
    private val results: CameraResultReader,
    private val cameraDispatcher: CoroutineDispatcher,
    private val isCurrent: (CameraRequestBackend) -> Boolean
) : CameraRequestBackend, PhotoBackend {
    private data class State(
        val overrides: CameraRequestOverrides,
        val regions: MeteringRegions = emptyMap()
    )

    private var desired = State(CameraRequestOverrides.Builder().build())
    private var submitted: State? = null

    override suspend fun apply(overrides: CameraRequestOverrides) = submit(desired.copy(overrides = overrides))

    /** Regions alone move continuous AF, AE and AWB; nothing is locked or triggered. */
    override suspend fun applyMetering(target: MeteringTarget, flags: Int) {
        val region = requests.meteringRegion(target)
        val regions = REGION_KEYS.filterKeys { flags and it != 0 }.values.associateWith { region }
        submit(desired.copy(regions = regions))
        val key = regions.keys.firstOrNull() ?: return
        withTimeoutOrNull(REGION_APPLIED_TIMEOUT_MS) {
            results.latest.filterNotNull().first { it.generation == generation && it.requested(key)?.firstOrNull() == region }
        }
        ensureCurrent()
    }

    override suspend fun cancelMetering() = submit(desired.copy(regions = emptyMap()))

    /** The repeating request continues after it. */
    override suspend fun capturePhoto(photoId: Long, exposure: RawPhotoExposure) {
        ensureCurrent()
        val tag = RawPhotoTag(photoId, exposure.digitalGain)
        onSession { session.capture(requests.photo(exposure.overrides, desired.regions, tag), callback, null) }
    }

    private suspend fun submit(state: State) {
        ensureCurrent()
        desired = state
        if (state == submitted) return
        submitted = null
        onSession { session.setRepeatingRequest(requests.preview(state.overrides, state.regions), callback, null) }
        ensureCurrent()
        submitted = state
    }

    private suspend fun onSession(call: () -> Unit) = try {
        withContext(cameraDispatcher) { call() }
    } catch (error: IllegalStateException) {
        // The session closed first; the manager detaches this backend next.
        throw CameraRequestSupersededException(error)
    }

    private fun ensureCurrent() {
        if (!isCurrent(this)) throw CameraRequestSupersededException()
    }

    /** The manager closes the session, which ends its requests. */
    override fun detach() = Unit

    private companion object {
        const val REGION_APPLIED_TIMEOUT_MS = 1_000L
        val REGION_KEYS = mapOf(
            MeteringFlags.AE to CaptureRequest.CONTROL_AE_REGIONS,
            MeteringFlags.AF to CaptureRequest.CONTROL_AF_REGIONS,
            MeteringFlags.AWB to CaptureRequest.CONTROL_AWB_REGIONS
        )
    }
}
