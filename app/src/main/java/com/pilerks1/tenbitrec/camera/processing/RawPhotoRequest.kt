package com.pilerks1.tenbitrec.camera.processing

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.TotalCaptureResult
import android.util.Size
import com.pilerks1.tenbitrec.camera.model.ChromaLocation
import kotlinx.coroutines.CompletableDeferred
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What one frame is taken for: [develop] is how the engine finishes it, or null for no image. [wantsSensorPixels]
 * is for a DNG or a calibration.
 */
class RawPhotoRequest(val develop: RawDevelopRequest?, val wantsSensorPixels: Boolean)

/** `DevelopRequest` in develop_request.h. The image is 8-bit BT.709 with its color samples at [chromaLocation]. */
data class RawDevelopRequest(
    val greyPoint: Float,
    val useStaticLevels: Boolean,
    val correctLensShading: Boolean,
    val clampHighlights: Boolean,
    val chromaLocation: ChromaLocation,
    /** The image's width and height are multiples of these, as its encoder wants. */
    val alignment: Size
)

class RawDevelopException(val status: EngineStatus, message: String) : Exception(message)

/** Native memory, valid until its token is given back. */
internal class LentBuffer(val token: Long, val pixels: ByteBuffer)

/**
 * A finished photo in native memory, valid only until [close]: every row of luma, then every row of Cb and Cr
 * pairs, each row [rowStride] bytes long.
 */
class DevelopedPhoto internal constructor(
    val pixels: ByteBuffer,
    val size: Size,
    val rowStride: Int,
    private val release: () -> Unit
) : AutoCloseable {
    private val isClosed = AtomicBoolean()

    override fun close() {
        if (isClosed.compareAndSet(false, true)) release()
    }
}

/** One captured RAW frame. Must be closed; its pixels and its image are gone then. */
class RawFrame internal constructor(
    /** 16 bits each, without row padding, in native memory. Null when the request didn't want them. */
    val sensorPixels: ByteBuffer?,
    private val image: CompletableDeferred<DevelopedPhoto>?,
    val size: Size,
    val result: TotalCaptureResult,
    val characteristics: CameraCharacteristics,
    /** Turns the image upright, clockwise. */
    val orientationDegrees: Int,
    /** Its digital gain is what belongs on top of the gain in the RAW; 1 is none. */
    val correction: FrameCorrection,
    /** The levels as the phone reports them. */
    val reportedLevels: RawLevels,
    private val release: () -> Unit
) : AutoCloseable {
    /** Waits for the engine. Throws [RawDevelopException] when it fails. Only for a request that wanted an image. */
    suspend fun awaitImage(): DevelopedPhoto = checkNotNull(image).await()

    override fun close() = release()
}
