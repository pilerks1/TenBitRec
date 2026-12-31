package com.pilerks1.tenbitrec.camera.control

import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.os.SystemClock
import android.util.Range
import com.google.common.util.concurrent.ListenableFuture
import com.pilerks1.tenbitrec.camera.camera2.CameraFrameMetadata
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestCompiler
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestOverrides
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestSupersededException
import com.pilerks1.tenbitrec.camera.camera2.CameraResultReader
import com.pilerks1.tenbitrec.camera.camera2.IspRequestSettings
import com.pilerks1.tenbitrec.camera.camera2.RawPhotoExposure
import com.pilerks1.tenbitrec.camera.model.CameraCapabilities
import com.pilerks1.tenbitrec.camera.model.CameraControlValues
import com.pilerks1.tenbitrec.camera.model.ExposureMode
import com.pilerks1.tenbitrec.camera.model.LowLightBoostPolicy
import com.pilerks1.tenbitrec.camera.model.LowLightBoostRequestState
import com.pilerks1.tenbitrec.camera.model.MeteringAnchor
import com.pilerks1.tenbitrec.camera.model.MeteringMode
import com.pilerks1.tenbitrec.camera.model.MeteringTarget
import com.pilerks1.tenbitrec.camera.model.RegionalMeteringState
import com.pilerks1.tenbitrec.camera.model.UNITY_POST_RAW_SENSITIVITY_BOOST
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

data class DesiredCameraState(
    val controls: CameraControlValues,
    val settings: IspRequestSettings,
    val capabilities: CameraCapabilities?,
    val selectedFps: Int,
    val previewFpsRange: Range<Int>? = null
)

/** Serializes one backend's submissions, its zoom, boost and metering, and result-driven exposure handoffs. */
class CameraControlCoordinator(private val results: CameraResultReader, private val reporter: ErrorReporter) {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val mutex = Mutex()
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private var backend: CameraRequestBackend? = null
    private var desired: DesiredCameraState? = null
    private var revision = 0L
    private var immediate = false
    private var lastSubmissionMs = 0L
    private var transitionVersion = 0L
    private var transitioning = false
    private var isLensHeld = false
    private var boostRequested = false
    private val boostChanges = MutableStateFlow(0L)
    private var boostRevision = 0L
        set(value) {
            field = value
            boostChanges.value = value
        }
    private var attemptedBoostRevision: Long? = null
    private val _lowLightBoostRequest = MutableStateFlow(LowLightBoostRequestState())
    val lowLightBoostRequest = _lowLightBoostRequest.asStateFlow()
    private val _meteringState = MutableStateFlow(RegionalMeteringState())
    val meteringState = _meteringState.asStateFlow()
    private var meteringTarget: MeteringTarget? = null
    private var meteringRevision = 0L
    private var appliedMeteringRevision = 0L
    private var nextMeteringId = 0L
    private var meteringMonitor: TemporaryMeteringMonitor? = null
        set(value) {
            field = value
            monitorJob?.cancel()
            // Frames are only examined on Main while a temporary metering monitor is active.
            monitorJob = value?.let { monitor ->
                scope.launch {
                    results.latest.filterNotNull().collect { frame ->
                        if (!transitioning && frame.generation == backend?.generation && monitor.shouldCancel(frame)) {
                            cancelMetering()
                        }
                    }
                }
            }
        }
    private var monitorJob: Job? = null

    init {
        scope.launch {
            for (ignored in signal) {
                if (!immediate) delay((lastSubmissionMs + 33L - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                immediate = false
                try {
                    mutex.withLock {
                        if (!transitioning) desired?.let { state -> backend?.let {
                            submit(it, state)
                            if (desired === state && !transitioning) reconcileMetering(it, state)
                        } }
                    }
                } catch (_: CameraRequestSupersededException) {
                    // The replacement attachment/update will receive the latest desired state.
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    reporter.report(IssueCode.CAMERA_CONTROL, "applyCameraSettings", failure)
                }
            }
        }
    }

    fun attach(attachment: CameraRequestBackend) {
        reset()
        backend = attachment
        _lowLightBoostRequest.value = LowLightBoostRequestState(generation = attachment.generation)
        _meteringState.value = RegionalMeteringState(generation = attachment.generation)
        // The owner supplies a capability-adapted desired state after binding.
    }

    /** Ignored unless [attachment] is the attached one, so no pipeline can disconnect another. */
    fun detach(attachment: CameraRequestBackend?) {
        if (backend === attachment) reset()
    }

    private fun reset() {
        clearMetering(0L)
        appliedMeteringRevision = meteringRevision
        transitionVersion++
        transitioning = false
        isLensHeld = false
        backend?.detach()
        backend = null
        desired = null
        boostRevision++
        attemptedBoostRevision = null
        _lowLightBoostRequest.value = LowLightBoostRequestState()
    }

    fun update(state: DesiredCameraState, coalesce: Boolean = false) {
        val previous = desired
        if (previous != null && (manualModes(previous.controls) != manualModes(state.controls) ||
            focusMode(previous) != focusMode(state))
        ) restartMetering()
        updateBoostIntent(state)
        desired = state
        revision++
        immediate = immediate || !coalesce
        signal.trySend(Unit)
    }

    private fun manualModes(controls: CameraControlValues) = listOf(
        controls.isManualIso, controls.isManualSs, controls.isManualFocus, controls.isManualWb
    )

    private fun focusMode(state: DesiredCameraState): Int? =
        CameraRequestCompiler.focusMode(state.controls, state.settings, state.capabilities)

    private fun restartMetering() {
        if (meteringTarget == null) return
        meteringMonitor = null
        meteringRevision++
    }

    private fun updateBoostIntent(state: DesiredCameraState) {
        val requested = state.boostEnabled()
        if (requested != boostRequested) {
            boostRequested = requested
            boostRevision++
        }
    }

    private fun DesiredCameraState.boostEnabled(): Boolean =
        controls.isLowLightBoostEnabled && capabilities?.supportsLowLightBoost == true &&
            LowLightBoostPolicy.isEligible(controls, selectedFps, previewFpsRange)

    /** A loaded preset supersedes pending completions; its new bind owns the next attempt. */
    fun invalidateLowLightBoostRequest() {
        desired = null
        boostRevision++
        attemptedBoostRevision = boostRevision
        _lowLightBoostRequest.value = LowLightBoostRequestState(generation = backend?.generation)
    }

    private suspend fun reconcileLowLightBoost(attachment: CameraRequestBackend, enabled: Boolean) {
        ensureCurrent(attachment)
        if (enabled != boostRequested) throw CameraRequestSupersededException()
        if (attemptedBoostRevision == boostRevision) return
        val version = boostRevision
        attemptedBoostRevision = version
        try {
            coroutineScope {
                val request = async(start = CoroutineStart.UNDISPATCHED) {
                    (attachment as? ZoomAndBoostBackend)?.setLowLightBoost(enabled)
                }
                val superseded = async { boostChanges.first { it != version } }
                try {
                    select {
                        request.onAwait { }
                        superseded.onAwait { throw CameraRequestSupersededException() }
                    }
                } finally {
                    request.cancel()
                    superseded.cancel()
                }
            }
            ensureCurrent(attachment)
        } catch (superseded: CameraRequestSupersededException) {
            throw superseded
        } catch (cancelled: CancellationException) {
            // Cancelling the await does not undo a submitted request. Reconcile the latest intent.
            if (backend === attachment && version == boostRevision) {
                attemptedBoostRevision = null
            }
            signal.trySend(Unit)
            throw cancelled
        } catch (failure: Exception) {
            if (backend === attachment && version == boostRevision) {
                reporter.report(IssueCode.CAMERA_CONTROL, "lowLightBoost", failure)
            }
        }
        ensureCurrent(attachment)
        if (version != boostRevision) throw CameraRequestSupersededException()
    }

    // Native zoom supersedes earlier zoom requests without waiting for exposure submissions.
    fun setZoomRatio(ratio: Float): ListenableFuture<Void>? {
        onZoomChanged()
        return (backend as? ZoomAndBoostBackend)?.setZoomRatio(ratio)
    }

    private fun onZoomChanged() {
        if (_meteringState.value.mode == MeteringMode.TEMPORARY) cancelMetering()
    }

    fun startMetering(target: MeteringTarget, anchor: MeteringAnchor, mode: MeteringMode, generation: Long) {
        val attachment = backend ?: return
        if (attachment.generation != generation) return
        val state = desired ?: return
        val flags = meteringFlags(state.controls, state.capabilities, focusMode(state))
        if (flags == 0) {
            cancelMetering()
            return
        }
        meteringTarget = target
        meteringMonitor = null
        meteringRevision++
        _meteringState.value = RegionalMeteringState(generation, ++nextMeteringId, mode, anchor, flags)
        signal.trySend(Unit)
    }

    fun remapMetering(target: MeteringTarget, generation: Long, requestId: Long) {
        val current = _meteringState.value
        if (current.mode != MeteringMode.PERSISTENT || current.generation != generation ||
            current.requestId != requestId
        ) return
        meteringTarget = target
        meteringRevision++
        signal.trySend(Unit)
    }

    fun cancelMetering(generation: Long = _meteringState.value.generation) {
        if (_meteringState.value.generation != generation) return
        clearMetering(generation)
        signal.trySend(Unit)
    }

    private fun clearMetering(generation: Long) {
        meteringTarget = null
        meteringMonitor = null
        meteringRevision++
        _meteringState.value = RegionalMeteringState(generation = generation)
    }

    private suspend fun reconcileMetering(attachment: CameraRequestBackend, state: DesiredCameraState) {
        val current = _meteringState.value
        val flags = if (current.mode == null) 0 else meteringFlags(state.controls, state.capabilities, focusMode(state))
        if (current.mode != null && flags != current.eligibleFlags) {
            meteringMonitor = null
            meteringRevision++
            if (flags == 0) {
                meteringTarget = null
                _meteringState.value = RegionalMeteringState(generation = attachment.generation)
            } else _meteringState.value = current.copy(eligibleFlags = flags)
        }
        if (appliedMeteringRevision == meteringRevision) return
        val version = meteringRevision
        val target = meteringTarget
        meteringMonitor = null
        try {
            attachment.cancelMetering()
            ensureCurrent(attachment)
            if (version != meteringRevision) return
            if (target != null && flags != 0) {
                attachment.applyMetering(target, flags)
                ensureCurrent(attachment)
                if (version != meteringRevision) return
                if (_meteringState.value.mode == MeteringMode.TEMPORARY) {
                    meteringMonitor = TemporaryMeteringMonitor(flags, results.latest.value?.frameNumber ?: -1L)
                }
            }
            appliedMeteringRevision = version
        } catch (_: CameraRequestSupersededException) {
            // Rebind owns cleanup; an old request must never touch its replacement.
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (backend !== attachment) return
            clearMetering(attachment.generation)
            appliedMeteringRevision = meteringRevision
            try {
                attachment.cancelMetering()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cleanupError: Exception) {
                failure.addSuppressed(cleanupError)
                // Preserve the original application error.
            }
            reporter.report(IssueCode.CAMERA_CONTROL, "applyMetering", failure)
        }
    }

    private fun snapshot(state: DesiredCameraState, lock: Boolean? = null): CameraRequestOverrides =
        CameraRequestCompiler.compile(state.controls, state.settings, state.capabilities, lock)
            .let { if (isLensHeld) CameraRequestCompiler.holdLens(it, state.capabilities) else it }

    private suspend fun submit(attachment: CameraRequestBackend, state: DesiredCameraState, lock: Boolean? = null) {
        ensureCurrent(attachment)
        val supportsBoost = state.capabilities?.supportsLowLightBoost == true
        val enableBoost = state.boostEnabled()
        if (supportsBoost && !enableBoost) reconcileLowLightBoost(attachment, false)
        attachment.apply(snapshot(state, lock))
        ensureCurrent(attachment)
        if (supportsBoost && enableBoost) reconcileLowLightBoost(attachment, true)
        lastSubmissionMs = SystemClock.elapsedRealtime()
    }

    /**
     * Sends any change that is still waiting, then the photo, so it has the settings on screen. Throws
     * CameraRequestSupersededException when the camera is gone first.
     */
    suspend fun capturePhoto(photoId: Long) = mutex.withLock {
        val attachment = backend ?: throw CameraRequestSupersededException()
        val photos = attachment as? PhotoBackend ?: throw CameraRequestSupersededException()
        val state = desired ?: throw CameraRequestSupersededException()
        submit(attachment, state)
        photos.capturePhoto(photoId, RawPhotoExposure.compile(snapshot(state), state.controls, state.capabilities))
    }

    /** A frame for the calibration, with exactly this exposure. Throws as [capturePhoto] does. */
    suspend fun captureFixed(photoId: Long, iso: Int, shutterNanos: Long) = mutex.withLock {
        val photos = backend as? PhotoBackend ?: throw CameraRequestSupersededException()
        val state = desired ?: throw CameraRequestSupersededException()
        photos.capturePhoto(photoId, RawPhotoExposure.fixed(snapshot(state), iso, shutterNanos))
    }

    /** Keeps focus and stabilization still, for the calibration, until released or the camera closes. */
    fun holdLens(isHeld: Boolean) {
        isLensHeld = isHeld && backend != null
        immediate = true
        signal.trySend(Unit)
    }

    suspend fun transition(
        previous: CameraControlValues,
        target: DesiredCameraState,
        waitToLockAe: Boolean
    ): CameraControlValues {
        restartMetering()
        val version = ++transitionVersion
        transitioning = true
        // Withdraw boost immediately, but commit exposure targets only after the handoff succeeds.
        desired = desired?.let { state ->
            state.copy(controls = state.controls.copy(isLowLightBoostEnabled = target.controls.isLowLightBoostEnabled))
        }
        updateBoostIntent(target)
        return try {
            mutex.withLock {
                val attachment = backend ?: throw CameraRequestSupersededException()
                val startRevision = revision
                fun checkCurrent() {
                    ensureCurrent(attachment)
                    if (version != transitionVersion) throw CameraRequestSupersededException()
                }
                try {
                    withTimeout(2_000L) {
                        val resolved = performExposureHandoff(previous, target, waitToLockAe, attachment, ::checkCurrent)
                        val finalState = target.copy(controls = resolved)
                        desired = if (revision == startRevision) finalState else {
                            (desired ?: finalState).let { latest ->
                                latest.copy(controls = latest.controls.withExposure(resolved))
                            }
                        }
                        resolved
                    }
                } catch (failure: Exception) {
                    // Rebind/cancellation must never restore old settings onto a new camera.
                    checkCurrent()
                    if (failure is CameraRequestSupersededException) throw failure
                    if (failure is CancellationException && failure !is TimeoutCancellationException) throw failure
                    val auto = target.controls.withAutoExposure()
                        .copy(isManualEv = previous.isManualEv, evValueIndex = previous.evValueIndex)
                    val recovery = target.copy(controls = auto)
                    val recovered = try {
                        withTimeout(2_000L) {
                            submitAndAwait(attachment, recovery, ExposureMode.AUTO)
                        }
                        true
                    } catch (superseded: CameraRequestSupersededException) {
                        throw superseded
                    } catch (cancelled: CancellationException) {
                        if (cancelled !is TimeoutCancellationException) throw cancelled
                        false
                    } catch (recoveryError: Exception) {
                        failure.addSuppressed(recoveryError)
                        false
                    }
                    val confirmed = if (recovered) auto else previous
                    desired = target.copy(controls = confirmed)
                    reporter.report(IssueCode.CAMERA_CONTROL, "exposureHandoff", failure,
                        mapOf("recovery" to if (recovered) "Auto restored" else "Auto recovery unconfirmed"))
                    confirmed
                }
            }
        } finally {
            if (version == transitionVersion) transitioning = false
            signal.trySend(Unit)
        }
    }

    private suspend fun performExposureHandoff(
        previous: CameraControlValues,
        target: DesiredCameraState,
        waitToLockAe: Boolean,
        attachment: CameraRequestBackend,
        checkCurrent: () -> Unit
    ): CameraControlValues {
        val caps = requireNotNull(target.capabilities)
        val oldMode = ExposureMode.resolve(previous, caps)
        val newMode = ExposureMode.resolve(target.controls, caps)
        checkCurrent()
        // Reset EV only in the same snapshot that disables AE, never before locking.
        var resolved = if (newMode == ExposureMode.FULL_MANUAL) {
            target.controls.copy(isManualEv = false, evValueIndex = 0)
        } else target.controls
        if (newMode != ExposureMode.AUTO) {
            if (caps.supportsLowLightBoost) {
                reconcileLowLightBoost(attachment, false)
                checkCurrent()
            }
            val held = if (waitToLockAe && oldMode != ExposureMode.FULL_MANUAL && caps.supportsAeLock) {
                val source = target.copy(controls = previous.copy(isLowLightBoostEnabled = false))
                submitAndAwait(attachment, source, oldMode, true)
            } else {
                results.latest.value?.takeIf { it.generation == attachment.generation }
                    ?: error("No current exposure result available")
            }
            checkCurrent()
            val reportedIso = held[CaptureResult.SENSOR_SENSITIVITY]
                ?: error("No reported sensor sensitivity")
            val heldShutter = held[CaptureResult.SENSOR_EXPOSURE_TIME]
                ?: error("No reported exposure time")
            val reportedBoost = held[CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST]
                // Forced Post RAW control may have no reported gain; use unity.
                ?: if (caps.supportsPostRawSensitivityBoost) {
                    previous.postRawSensitivityBoost ?: UNITY_POST_RAW_SENSITIVITY_BOOST
                } else null
            // Only a reported boost counts here: RAW mode's own gain is already part of the ISO it requested.
            val rawIso = caps.raw?.split(reportedIso, held[CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST])
            val heldIso = rawIso?.analogIso ?: reportedIso
            val heldBoost = rawIso?.digitalGain ?: reportedBoost
            val handoff = resolved.copy(
                isoValue = if (resolved.isManualIso) heldIso else null,
                ssValueNanos = if (resolved.isManualSs) heldShutter else null,
                isManualPostRawSensitivity = newMode == ExposureMode.FULL_MANUAL && caps.supportsPostRawSensitivityBoost,
                postRawSensitivityBoost = if (newMode == ExposureMode.FULL_MANUAL) heldBoost else null
            )
            if (waitToLockAe) {
                val heldDuration = held[CaptureResult.SENSOR_FRAME_DURATION]
                    ?: error("No reported frame duration")
                // Establish continuity before applying an explicit user target.
                val handoffOverrides = snapshot(target.copy(controls = handoff), false)
                val overrides = if (newMode == ExposureMode.FULL_MANUAL) {
                    handoffOverrides.plus(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(heldDuration, heldShutter))
                } else handoffOverrides
                val before = results.latest.value?.frameNumber ?: -1L
                attachment.apply(overrides)
                awaitFrame(attachment, before) { frame -> matchesExposure(frame, overrides, newMode) }
                checkCurrent()
            }
            // Automatic slider values are observations, not explicit new user targets.
            // Immediate transitions preserve controls that were already manual.
            resolved = resolved.copy(
                isoValue = if (resolved.isManualIso && resolved.isoValue == previous.isoValue &&
                    (waitToLockAe || !previous.isManualIso)
                ) heldIso else resolved.isoValue,
                ssValueNanos = if (resolved.isManualSs && resolved.ssValueNanos == previous.ssValueNanos &&
                    (waitToLockAe || !previous.isManualSs)
                ) heldShutter else resolved.ssValueNanos,
                isManualPostRawSensitivity = handoff.isManualPostRawSensitivity,
                postRawSensitivityBoost = if (handoff.isManualPostRawSensitivity) {
                    resolved.postRawSensitivityBoost?.takeUnless {
                        it == previous.postRawSensitivityBoost &&
                            (waitToLockAe || !previous.isManualPostRawSensitivity)
                    } ?: heldBoost
                } else null
            )
            // RAW mode's frame rate comes only from its own slider.
            if (newMode == ExposureMode.FULL_MANUAL && resolved.isManualFps && caps.raw == null) {
                resolved = resolved.copy(fpsRange = manualFps(resolved, caps, target.selectedFps))
            }
        }
        val finalState = target.copy(controls = resolved)
        submitAndAwait(attachment, finalState, newMode)
        checkCurrent()
        return resolved
    }

    private suspend fun submitAndAwait(
        attachment: CameraRequestBackend,
        state: DesiredCameraState,
        mode: ExposureMode,
        lock: Boolean? = null
    ): CameraFrameMetadata {
        val before = results.latest.value?.frameNumber ?: -1L
        val expected = snapshot(state, lock)
        submit(attachment, state, lock)
        return awaitFrame(attachment, before) { matchesExposure(it, expected, mode, locked = lock == true) }
    }

    private suspend fun awaitFrame(
        attachment: CameraRequestBackend,
        after: Long,
        predicate: (CameraFrameMetadata) -> Boolean
    ): CameraFrameMetadata = results.latest.filterNotNull().first {
        ensureCurrent(attachment)
        it.generation == attachment.generation && it.frameNumber > after && predicate(it)
    }

    internal fun isCurrent(attachment: CameraRequestBackend): Boolean = backend === attachment

    private fun ensureCurrent(attachment: CameraRequestBackend) {
        if (backend !== attachment) throw CameraRequestSupersededException()
    }

    fun close() {
        reset()
        signal.close()
        scope.cancel()
    }
}
