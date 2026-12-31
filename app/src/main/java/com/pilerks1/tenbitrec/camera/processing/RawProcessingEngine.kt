package com.pilerks1.tenbitrec.camera.processing

import android.graphics.Point
import android.hardware.HardwareBuffer
import android.util.Size
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.data.calibration.SensorCalibration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * The app's one way into the native engine. Every native call runs on its single thread, in order; a call
 * that has started always finishes, even when its caller is cancelled. Lives as long as the process.
 *
 * The Vulkan engine exists from [start] until it is released while nothing uses it: no frame loop, and no
 * photo that is still being developed or saved. [pipelineCache] is where it keeps its compiled shaders.
 */
class RawProcessingEngine(private val pipelineCache: File) {
    private val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "NativeEngine") }.asCoroutineDispatcher()

    // Everything below is used only on the dispatcher. The driver can't change while the process lives.
    private var description: GpuDescription? = null
    private var handle = 0L
    private var startedFor: List<RawFormat>? = null
    private var users = 0
    private var isReleaseWanted = false

    fun pipelineCacheBytes(): Long = pipelineCache.length()

    /** Waits a while for a camera session that is closing, or photos that are still being saved. */
    suspend fun awaitIdle() {
        withTimeoutOrNull(IDLE_TIMEOUT_MS) { while (withContext(dispatcher) { users } > 0) delay(IDLE_STEP_MS) }
    }

    /** What the GPU offers, and whether the engine can run on it. Read once per process. */
    suspend fun describeDevice(): EngineResult<GpuDescription> = withContext(dispatcher) { readDescription() }

    /** The names of the processor's optional math instructions. */
    suspend fun processorFeatures(): EngineResult<List<String>> = withContext(dispatcher) {
        call(NativeEngineLibrary::processorFeatures, GpuDescriptionCodec::decodeNames)
    }

    /**
     * Makes the engine ready for photos in [formats], whose shaders are the only ones built. Does nothing when it already is. The first start on a
     * phone compiles the shaders, which takes a moment.
     */
    suspend fun start(metadata: CameraMetadata, formats: List<RawFormat>): EngineResult<Unit> = withContext(dispatcher) {
        isReleaseWanted = false
        if (handle != 0L && startedFor == formats) return@withContext EngineResult.Success(Unit)
        if (users > 0) return@withContext busy()
        release()
        // Read before the engine exists, because both need the one Vulkan instance.
        when (val gpu = readDescription()) {
            is EngineResult.Failure -> return@withContext gpu
            is EngineResult.Success -> gpu.value.missingBaseline?.let {
                return@withContext EngineResult.Failure(EngineStatus.GPU_UNAVAILABLE, it)
            }
        }
        val configuration = FrameContractCodec.encodeEngine(metadata, formats, pipelineCache.path)
        when (val created = call({ NativeEngineLibrary.createEngine(configuration, configuration.position(), it) }, GpuDescriptionCodec::decodeHandle)) {
            is EngineResult.Failure -> created
            is EngineResult.Success -> {
                handle = created.value
                startedFor = formats
                EngineResult.Success(Unit)
            }
        }
    }

    /** Builds every shader pipeline without a cache and releases them again. Fails as busy while RAW mode needs the GPU. */
    suspend fun testPipelines(): EngineResult<PipelineTest> = withoutEngine {
        call(NativeEngineLibrary::testPipelines, GpuDescriptionCodec::decodePipelineTest)
    }

    /**
     * The native reader and frame loop for one RAW session, after [start]. The caller must close it.
     * [calibration] is asked for with each frame, so a new one applies at once.
     */
    suspend fun createFrameLoop(
        metadata: CameraMetadata,
        format: RawFormat,
        size: Size,
        calibration: () -> SensorCalibration?
    ): EngineResult<RawFrameLoop> = withContext(dispatcher) {
        if (handle == 0L) return@withContext EngineResult.Failure(EngineStatus.INTERNAL, "The engine isn't started")
        val profile = FrameContractCodec.encodeProfile(metadata)
        val loop = call({ output ->
            NativeEngineLibrary.createFrameLoop(handle, profile, profile.position(), format.bits, size.width, size.height, output)
        }, GpuDescriptionCodec::decodeHandle)
        when (loop) {
            is EngineResult.Success -> {
                addUser()
                EngineResult.Success(RawFrameLoop(loop.value, metadata, size, calibration, this@RawProcessingEngine, dispatcher))
            }
            is EngineResult.Failure -> loop
        }
    }

    /** Whether the GPU can read a RAW image in place: as a hardware buffer, and by its address. Fails as busy like [testPipelines]. */
    suspend fun testRawImport(buffer: HardwareBuffer?, rows: ByteBuffer, rowStride: Int): EngineResult<Pair<BufferImport, BufferImport>> = withoutEngine {
        call({ NativeEngineLibrary.testRawImport(buffer, rows, rowStride, it) }, GpuDescriptionCodec::decodeRawImport)
    }

    /** Whether the GPU can write an encoder's input buffer in place. Fails as busy like [testPipelines]. */
    suspend fun testEncoderBuffer(buffer: HardwareBuffer): EngineResult<BufferImport> = withoutEngine {
        call({ NativeEngineLibrary.testEncoderBuffer(buffer, it) }, GpuDescriptionCodec::decodeImport)
    }

    /** Develops a made-up frame, after [start]. The image must be closed. */
    suspend fun developTest(frame: RawTestFrame): DevelopedPhoto {
        val image = CompletableDeferred<NativeEngineLibrary.ImageEvent>()
        withContext(dispatcher) {
            check(handle != 0L) { "The engine isn't started" }
            val id = RawFrameLoop.nextPhotoId.getAndIncrement()
            NativeEngineLibrary.waitingImages[id] = { image.complete(it) }
            val layout = frame.run { intArrayOf(format.bits, colorFilter, size.width, size.height, imageSize.width, imageSize.height, chromaLocation.code) }
            val status = EngineStatus.of(NativeEngineLibrary.developTestPhoto(handle, id, frame.rows, frame.rowStride, layout, frame.black, frame.white))
            if (status != EngineStatus.OK) {
                NativeEngineLibrary.waitingImages.remove(id)
                throw RawDevelopException(status, "The test frame was refused: $status")
            }
            addUser()
        }
        val event = image.await()
        val buffer = event.buffer
        if (buffer == null) {
            withContext(dispatcher) { removeUser() }
            throw RawDevelopException(event.status, event.message ?: event.status.name)
        }
        return DevelopedPhoto(buffer.pixels, event.size, event.rowStride) {
            CoroutineScope(dispatcher).launch {
                giveBack(buffer)
                removeUser()
            }
        }
    }

    /** Runs [test] once nothing needs the engine, which starts again when it is needed. */
    private suspend fun <T> withoutEngine(test: () -> EngineResult<T>): EngineResult<T> = withContext(dispatcher) {
        if (users > 0) return@withContext busy()
        release()
        test()
    }

    /** Compares two frames with the same settings, which have their sensor pixels. One measurement for each place in the quad. */
    suspend fun measure(first: RawFrame, second: RawFrame): List<ChannelMeasurement> = withContext(dispatcher) {
        val levels = first.reportedLevels
        call({ output ->
            NativeEngineLibrary.measureFrames(checkNotNull(first.sensorPixels), checkNotNull(second.sensorPixels),
                first.size.width, first.size.height, levels.black, levels.white, output)
        }, CalibrationCodec::decodeMeasurement).orThrow()
    }

    /** Photosites more than [threshold] RAW values above their neighbors in both frames; empty when there are too many to be real. */
    suspend fun findHotPixels(first: RawFrame, second: RawFrame, threshold: Double): List<Point> = withContext(dispatcher) {
        call({ output ->
            NativeEngineLibrary.findHotPixels(checkNotNull(first.sensorPixels), checkNotNull(second.sensorPixels),
                first.size.width, first.size.height, threshold, output)
        }, CalibrationCodec::decodeHotPixels).orThrow().takeIf { it.size < CalibrationCodec.MAX_HOT_PIXELS }.orEmpty()
    }

    private fun <T> EngineResult<T>.orThrow(): T = when (this) {
        is EngineResult.Success -> value
        is EngineResult.Failure -> error("$status: $message")
    }

    /** Frees the GPU as soon as nothing uses it. The next [start] brings it back. */
    fun releaseWhenIdle() {
        CoroutineScope(dispatcher).launch {
            isReleaseWanted = true
            if (users == 0) release()
        }
    }

    // The three calls below belong to the frame loop, on the dispatcher.
    internal fun addUser() {
        users++
    }

    internal fun removeUser() {
        users--
        if (users == 0 && isReleaseWanted) release()
    }

    internal fun giveBack(buffer: LentBuffer) = NativeEngineLibrary.releaseBuffer(handle, buffer.token)

    private fun release() {
        if (handle == 0L) return
        NativeEngineLibrary.destroyEngine(handle)
        handle = 0L
        startedFor = null
    }

    private fun readDescription(): EngineResult<GpuDescription> = description?.let { EngineResult.Success(it) }
        ?: call(NativeEngineLibrary::describeDevice, GpuDescriptionCodec::decodeDescription).also {
            if (it is EngineResult.Success) description = it.value
        }

    private fun busy() = EngineResult.Failure(EngineStatus.BUSY, "RAW mode is using the GPU")

    private fun <T> call(native: (ByteBuffer) -> Int, decode: (ByteBuffer) -> T): EngineResult<T> {
        if (!NativeEngineLibrary.isSupportedAbi) {
            return EngineResult.Failure(EngineStatus.UNSUPPORTED_ABI, "Needs a 64-bit Arm processor")
        }
        try {
            NativeEngineLibrary.load()
        } catch (error: UnsatisfiedLinkError) {
            return EngineResult.Failure(EngineStatus.LOAD_FAILED, error.message ?: "The engine could not be loaded")
        }
        val buffer = ByteBuffer.allocateDirect(RESULT_BYTES).order(ByteOrder.nativeOrder())
        return when (val status = EngineStatus.of(native(buffer))) {
            EngineStatus.OK -> EngineResult.Success(decode(buffer))
            EngineStatus.BUFFER_TOO_SMALL -> EngineResult.Failure(status, "The engine's result was too large")
            else -> EngineResult.Failure(status, GpuDescriptionCodec.decodeMessage(buffer))
        }
    }

    private companion object {
        /** Several times what a driver with 200 extensions needs. */
        const val RESULT_BYTES = 128 * 1024
        const val IDLE_TIMEOUT_MS = 15_000L
        const val IDLE_STEP_MS = 100L
    }
}
