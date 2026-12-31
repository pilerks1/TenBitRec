package com.pilerks1.tenbitrec.camera.direct

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureResult
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.view.Surface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pilerks1.tenbitrec.camera.camera2.CameraCatalog
import com.pilerks1.tenbitrec.camera.camera2.CameraFrameMetadata
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.camera2.CameraRequestSupersededException
import com.pilerks1.tenbitrec.camera.camera2.CameraResultReader
import com.pilerks1.tenbitrec.camera.camera2.RAW_CAMERA_ID
import com.pilerks1.tenbitrec.camera.camera2.RawStreamCapabilities
import com.pilerks1.tenbitrec.camera.camera2.awaitAvailable
import com.pilerks1.tenbitrec.camera.camera2.uprightDegrees
import com.pilerks1.tenbitrec.camera.control.CameraControlCoordinator
import com.pilerks1.tenbitrec.camera.control.CameraSessionManager
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange
import com.pilerks1.tenbitrec.camera.model.RawCaptureConfiguration
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.camera.processing.EngineResult
import com.pilerks1.tenbitrec.camera.processing.RawFrame
import com.pilerks1.tenbitrec.camera.processing.RawFrameLoop
import com.pilerks1.tenbitrec.camera.processing.RawPhotoRequest
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
import com.pilerks1.tenbitrec.data.calibration.CalibrationRepository
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.data.telemetry.TelemetryCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * RAW mode's owner of the camera. The camera is open exactly while RAW mode is active, the app is started
 * and the preview surface exists. State lives on the main thread; Camera2 calls run on the camera thread.
 */
class Camera2RawSessionManager(
    context: Context,
    private val telemetryCoordinator: TelemetryCoordinator,
    private val results: CameraResultReader,
    private val controls: CameraControlCoordinator,
    private val engine: RawProcessingEngine,
    private val calibrations: CalibrationRepository,
    private val reporter: ErrorReporter
) : CameraSessionManager {
    private data class Activation(val framingRange: () -> Range<Int>?, val onReady: () -> Unit, val onEngineFailed: () -> Unit)
    private class EngineFailedException(message: String) : Exception(message)
    private data class Inputs(
        val activation: Activation? = null,
        val isStarted: Boolean = false,
        val surface: Surface? = null,
        val configuration: RawCaptureConfiguration = RawCaptureConfiguration(RawFormat.UNPACKED)
    )
    private class ActiveSession(
        val session: CameraCaptureSession,
        val backend: Camera2RequestBackend,
        val frames: RawFrameLoop,
        val camera: OpenedCamera
    )
    private class OpenedCamera(val metadata: CameraMetadata, val stream: RawStreamCapabilities)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val catalog = CameraCatalog.get(context)
    // Started with the first use, so the CameraX video mode alone never creates it.
    private val thread = lazy { HandlerThread("RawCamera").apply { start() } }
    private val handler by lazy { Handler(thread.value.looper) }
    private val cameraDispatcher by lazy { handler.asCoroutineDispatcher() }
    private val executor = Executor { handler.post(it) }

    private val inputs = MutableStateFlow(Inputs())
    private val isClosed = MutableStateFlow(true)
    private val _isReady = MutableStateFlow(false)
    val isReady = _isReady.asStateFlow()
    private val rangesByFormat = mutableMapOf<RawFormat, Map<PreviewDynamicRange, Long>>()
    private val _previewRanges = MutableStateFlow(emptyMap<PreviewDynamicRange, Long>())
    /** What the preview can show beside the RAW stream; empty until RAW mode has opened the camera once. */
    val previewRanges = _previewRanges.asStateFlow()
    private var active: ActiveSession? = null
    private var displayRotation = Surface.ROTATION_0

    private var lifecycle: Lifecycle? = null
    private val lifecycleObserver: LifecycleEventObserver = LifecycleEventObserver { source, event ->
        if (event == Lifecycle.Event.ON_DESTROY) clearOwner()
        else inputs.update { it.copy(isStarted = source.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    }

    init {
        // Cancels and fully closes one session before the newest inputs may open the next.
        scope.launch { inputs.collectLatest(::holdCamera) }
    }

    /**
     * [onReady] runs on the main thread each time a session starts, with [isReady] already true.
     * [onEngineFailed] means that RAW mode can't run on this phone; the camera stays closed.
     */
    fun activate(lifecycle: Lifecycle, framingRange: () -> Range<Int>?, onReady: () -> Unit, onEngineFailed: () -> Unit) {
        clearOwner()
        inputs.update { it.copy(activation = Activation(framingRange, onReady, onEngineFailed)) }
        this.lifecycle = lifecycle
        lifecycle.addObserver(lifecycleObserver)
    }

    /**
     * Null just before the surface is destroyed. That call returns only once the session has stopped using
     * it, because the surface can't be used afterwards.
     */
    fun setPreviewSurface(surface: Surface?) {
        if (surface == null) active?.let { current ->
            detach()
            val stopped = CountDownLatch(1)
            handler.post {
                current.session.close()
                stopped.countDown()
            }
            stopped.await(SURFACE_RELEASE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
        inputs.update { it.copy(surface = surface) }
    }

    /** A preview range the camera can't show runs as SDR. A change reopens the camera. */
    fun configure(configuration: RawCaptureConfiguration) = inputs.update { it.copy(configuration = configuration) }

    /** Only photos need it; the system turns the preview. */
    override fun updateRotation(rotation: Int) {
        displayRotation = rotation
    }

    /**
     * Takes one photo with the settings on screen. Throws when it can't be taken. Not cancellable: call it
     * from a scope that outlives the camera.
     */
    suspend fun capturePhoto(request: RawPhotoRequest): RawFrame = capture(request, controls::capturePhoto)

    /** One frame for the calibration, with its sensor pixels and without an image. As [capturePhoto] otherwise. */
    suspend fun captureFixed(iso: Int, shutterNanos: Long): RawFrame =
        capture(RawPhotoRequest(develop = null, wantsSensorPixels = true)) { controls.captureFixed(it, iso, shutterNanos) }

    private suspend fun capture(request: RawPhotoRequest, submit: suspend (Long) -> Unit): RawFrame {
        val current = active ?: throw CameraRequestSupersededException()
        val slowest = current.camera.metadata[CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE]?.upper ?: 0L
        val photoId = current.frames.reserve(
            request = request,
            orientationDegrees = uprightDegrees(current.camera.stream.sensorOrientation, displayRotation),
            timeoutMillis = PHOTO_TIMEOUT_MS + 2 * slowest / 1_000_000
        )
        try {
            submit(photoId)
        } catch (error: Exception) {
            current.frames.fail(photoId, error)
        }
        return current.frames.await(photoId)
    }

    /** Whether the light flickers, and how fast, as the preview's last frame saw it (STATISTICS_SCENE_FLICKER). */
    fun sceneFlicker(): Int? = results.latest.value?.get(CaptureResult.STATISTICS_SCENE_FLICKER)

    override suspend fun deactivate(): Boolean {
        clearOwner()
        return withTimeoutOrNull(CameraSessionManager.CLOSE_TIMEOUT_MS) { isClosed.first { it } } != null
    }

    private fun clearOwner() {
        lifecycle?.removeObserver(lifecycleObserver)
        lifecycle = null
        inputs.update { it.copy(activation = null, isStarted = false) }
    }

    private suspend fun holdCamera(inputs: Inputs) {
        val activation = inputs.activation
        val surface = inputs.surface
        if (activation == null || surface == null || !inputs.isStarted) {
            isClosed.value = true
            return
        }
        isClosed.value = false
        var isReported = false
        while (true) {
            val wasReady = runSession(activation, surface, inputs.configuration) { failure, code ->
                if (failure is EngineFailedException) {
                    reporter.report(IssueCode.ENGINE_UNAVAILABLE, "startEngine", failure)
                    activation.onEngineFailed()
                    awaitCancellation()
                }
                if (!isReported) reporter.report(code, "rawSession", failure,
                    cause = (failure as? CameraLostException)?.issueCause)
                isReported = true
                // Anything else needs the user: leaving RAW mode or the app starts over.
                if ((failure as? CameraLostException)?.canReturn != true) awaitCancellation()
            }
            if (wasReady) isReported = false
            delay(REOPEN_DELAY_MS)
            cameraManager.awaitAvailable(RAW_CAMERA_ID, executor)
        }
    }

    /** Runs until the camera is lost, then returns whether the session had started. Always leaves the camera closed. */
    private suspend fun runSession(
        activation: Activation,
        surface: Surface,
        configuration: RawCaptureConfiguration,
        onFailure: suspend (Exception, IssueCode) -> Unit
    ): Boolean {
        var failure: Exception
        var isStarted = false
        var frames: RawFrameLoop? = null
        val connection = CameraConnection(cameraManager, RAW_CAMERA_ID, executor)
        try {
            val metadata = withContext(Dispatchers.Default) { catalog.camera(RAW_CAMERA_ID).metadata.getOrThrow() }
            val stream = checkNotNull(RawStreamCapabilities.read(metadata, configuration.format)) { "No ${configuration.format} stream" }
            val framingRange = activation.framingRange()
            // Kept even when this session is cancelled meanwhile, so that it is always closed.
            withContext(NonCancellable) { frames = createFrameLoop(metadata, stream) }
            val loop = checkNotNull(frames)
            currentCoroutineContext().ensureActive()
            val (requests, session) = withContext(cameraDispatcher) {
                val device = connection.open()
                val requests = RawRequestBuilder(device, surface, loop.surface, metadata, framingRange)
                val factory = RawSessionFactory(executor, surface, loop.surface, requests.initial())
                val ranges = rangesByFormat.getOrPut(configuration.format) { factory.previewRanges(device, metadata) }
                _previewRanges.value = ranges
                requests to factory.create(device, ranges.getValue(configuration.previewRange?.takeIf { it in ranges } ?: PreviewDynamicRange.SDR))
            }
            attach(session, requests, loop, OpenedCamera(metadata, stream))
            isStarted = true
            activation.onReady()
            failure = connection.awaitLoss()
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            failure = error
        } finally {
            withContext(NonCancellable) {
                val session = active?.session
                detach()
                // A photo taken just before leaving still gets its frame.
                if (!connection.isLost) frames?.let { loop ->
                    withTimeoutOrNull(LAST_PHOTO_TIMEOUT_MS) {
                        session?.let { withContext(cameraDispatcher) { it.close() } }
                        loop.awaitCaptures()
                    }
                }
                withContext(cameraDispatcher) { connection.close() }
                frames?.close()
            }
        }
        onFailure(failure, if (isStarted) IssueCode.CAMERA_RUNTIME else IssueCode.CAMERA_START)
        return isStarted
    }

    private suspend fun createFrameLoop(metadata: CameraMetadata, stream: RawStreamCapabilities): RawFrameLoop {
        calibrations.load()
        // Every format the camera has, so that choosing another doesn't compile shaders again.
        val formats = RawFormat.entries.filter { RawStreamCapabilities.read(metadata, it) != null }
        (engine.start(metadata, formats) as? EngineResult.Failure)?.let { throw EngineFailedException("${it.status}: ${it.message}") }
        return when (val loop = engine.createFrameLoop(metadata, stream.format, stream.rawSize) { calibrations.state.value[stream.format] }) {
            is EngineResult.Success -> loop.value
            is EngineResult.Failure -> error("${loop.status}: ${loop.message}")
        }
    }

    private fun attach(session: CameraCaptureSession, requests: RawRequestBuilder, frames: RawFrameLoop, camera: OpenedCamera) {
        val generation = telemetryCoordinator.beginCameraGeneration()
        val callback = RawCaptureCallback(frames) { result ->
            telemetryCoordinator.acceptFrame(CameraFrameMetadata(generation, result))
        }
        val backend = Camera2RequestBackend(generation, session, requests, callback, results, cameraDispatcher, controls::isCurrent)
        active = ActiveSession(session, backend, frames, camera)
        controls.attach(backend)
        _isReady.value = true
    }

    private fun detach() {
        val current = active ?: return
        active = null
        _isReady.value = false
        controls.detach(current.backend)
        telemetryCoordinator.endCameraGeneration(current.backend.generation)
    }

    /** Closing finishes in the background; the manager can't be used again. */
    fun release() {
        clearOwner()
        scope.launch {
            isClosed.first { it }
            if (thread.isInitialized()) thread.value.quitSafely()
            scope.cancel()
        }
    }

    private companion object {
        const val REOPEN_DELAY_MS = 500L
        const val SURFACE_RELEASE_TIMEOUT_MS = 1_000L
        const val LAST_PHOTO_TIMEOUT_MS = 1_000L
        /** On top of the exposure itself. Only a frame the camera never delivers takes this long. */
        const val PHOTO_TIMEOUT_MS = 5_000L
    }
}
