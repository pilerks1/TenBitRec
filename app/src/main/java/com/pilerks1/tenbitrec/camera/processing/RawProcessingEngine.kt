package com.pilerks1.tenbitrec.camera.processing

import android.util.Size
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.model.RawFormat
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * The app's one way into the native engine. Every native call runs on its single thread, in order; a call
 * that has started always finishes, even when its caller is cancelled. Lives as long as the process.
 */
class RawProcessingEngine {
    private val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "NativeEngine") }.asCoroutineDispatcher()

    // Used only on the dispatcher. The driver can't change while the process lives.
    private var description: GpuDescription? = null

    /** What the GPU offers, and whether the engine can run on it. Read once per process. */
    suspend fun describeDevice(): EngineResult<GpuDescription> = withContext(dispatcher) {
        description?.let { EngineResult.Success(it) }
            ?: call(NativeEngineLibrary::describeDevice, GpuDescriptionCodec::decodeDescription).also {
                if (it is EngineResult.Success) description = it.value
            }
    }

    /** Builds every shader pipeline without a cache and releases them again. */
    suspend fun testPipelines(): EngineResult<PipelineTest> = withContext(dispatcher) {
        call(NativeEngineLibrary::testPipelines, GpuDescriptionCodec::decodePipelineTest)
    }

    /** The native reader and frame loop for one RAW session. The caller must close it. */
    suspend fun createFrameLoop(metadata: CameraMetadata, format: RawFormat, size: Size): EngineResult<RawFrameLoop> = withContext(dispatcher) {
        val profile = FrameContractCodec.encodeProfile(metadata)
        val handle = call({ output ->
            NativeEngineLibrary.createFrameLoop(profile, profile.position(), format.bits, size.width, size.height, output)
        }, GpuDescriptionCodec::decodeHandle)
        when (handle) {
            is EngineResult.Success -> EngineResult.Success(RawFrameLoop(handle.value, metadata, size, dispatcher))
            is EngineResult.Failure -> handle
        }
    }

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
    }
}
