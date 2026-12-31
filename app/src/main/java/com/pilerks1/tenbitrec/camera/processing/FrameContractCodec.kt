package com.pilerks1.tenbitrec.camera.processing

import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.LensShadingMap
import android.hardware.camera2.params.RggbChannelVector
import android.util.Size
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.camera2.RawCrop
import com.pilerks1.tenbitrec.camera.model.RawFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Packs what the engine needs to know about the sensor and each frame. frame_contract_reader.cpp reads the
 * same order: a version, then every field without padding, where an optional is a byte, then the value when
 * it is 1. A changed layout raises the version there and here. The packed size is the buffer's position.
 */
internal object FrameContractCodec {
    private const val VERSION = 4
    private const val PROFILE_BYTES = 1024
    private const val FRAME_BYTES = 512
    private const val REQUEST_BYTES = 64
    private const val ENGINE_BYTES = 256
    private const val RECT_BYTES = 16
    private const val POINT_BYTES = 8

    /** Android lists the color filter's colors, black levels included, in the same order as the engine's quad. */
    fun encodeProfile(metadata: CameraMetadata): ByteBuffer {
        val opticalBlack = metadata[CameraCharacteristics.SENSOR_OPTICAL_BLACK_REGIONS]?.toList().orEmpty()
        return newBuffer(PROFILE_BYTES + opticalBlack.size * RECT_BYTES).apply { putProfile(metadata, opticalBlack) }
    }

    private fun ByteBuffer.putProfile(metadata: CameraMetadata, opticalBlack: List<Rect>) {
        putInt(metadata.require(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))
        putCalibration(
            illuminant = metadata.require(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1),
            color = metadata.require(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1),
            forward = metadata[CameraCharacteristics.SENSOR_FORWARD_MATRIX1],
            calibration = metadata[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1]
        )
        val illuminant2 = metadata[CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2]
        val color2 = metadata[CameraCharacteristics.SENSOR_COLOR_TRANSFORM2]
        putBool(illuminant2 != null && color2 != null)
        if (illuminant2 != null && color2 != null) putCalibration(illuminant2.toInt() and 0xFF, color2,
            metadata[CameraCharacteristics.SENSOR_FORWARD_MATRIX2], metadata[CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2])
        RawLevels.static(metadata).forEach(::putFloat)
        putFloat(metadata.require(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL).toFloat())
        putInt(opticalBlack.size)
        opticalBlack.forEach { putRect(it) }
    }

    /** `EngineConfig` in engine.h: the kinds of photo to build shaders for, and the pipeline cache's path. */
    fun encodeEngine(metadata: CameraMetadata, formats: List<RawFormat>, cachePath: String): ByteBuffer {
        val path = cachePath.toByteArray()
        return newBuffer(ENGINE_BYTES + path.size).apply {
            putInt(metadata.require(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))
            putInt(formats.size)
            formats.forEach { putInt(it.bits) }
            putInt(path.size)
            put(path)
        }
    }

    /** `PhotoPlan` in frame_contract_reader.h. */
    fun encodeRequest(request: RawPhotoRequest): ByteBuffer = newBuffer(REQUEST_BYTES).apply {
        putBool(request.wantsSensorPixels)
        putBool(request.develop != null)
        request.develop?.let {
            putDouble(it.greyPoint.toDouble())
            putBool(it.useStaticLevels)
            putBool(it.correctLensShading)
            putBool(it.clampHighlights)
            putInt(it.chromaLocation.code)
        }
    }

    fun encodeFrame(
        photoId: Long,
        result: TotalCaptureResult,
        metadata: CameraMetadata,
        size: Size,
        correction: FrameCorrection,
        alignment: Size
    ): ByteBuffer {
        // SENSOR_INFO_LENS_SHADING_APPLIED is ignored, as in DngCreator: the S24 sets it, but its RAW is uncorrected.
        val shading = result[CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP]
        val shadingBytes = (shading?.gainFactorCount ?: 0) * Float.SIZE_BYTES
        val hotPixels = result[CaptureResult.STATISTICS_HOT_PIXEL_MAP].orEmpty()
        val noise = correction.noise?.map { it.scale to it.offset }
            ?: result[CaptureResult.SENSOR_NOISE_PROFILE]?.takeIf { it.size == 4 }?.map { it.first to it.second }
        val greenSplit = result[CaptureResult.SENSOR_GREEN_SPLIT]
        return newBuffer(FRAME_BYTES + shadingBytes + hotPixels.size * POINT_BYTES).apply {
            putLong(photoId)
            putLong(result.require(CaptureResult.SENSOR_TIMESTAMP))
            putLong(result[CaptureResult.SENSOR_EXPOSURE_TIME] ?: 0L)
            putInt(result[CaptureResult.SENSOR_SENSITIVITY] ?: 0)
            putFloat(correction.digitalGain)
            putInt(size.width)
            putInt(size.height)
            correction.levels.black.forEach(::putFloat)
            putFloat(correction.levels.white)
            result.require(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT).forEach { putDouble(it.toDouble()) }
            putBool(shading != null)
            shading?.let { putShadingMap(it, metadata, size) }
            putBool(true)
            putRect(RawCrop.of(result, metadata, size, alignment))
            putBool(noise != null)
            noise?.forEach { putDouble(it.first); putDouble(it.second) }
            putBool(greenSplit != null)
            greenSplit?.let(::putFloat)
            putInt(hotPixels.size)
            hotPixels.forEach { putInt(it.x); putInt(it.y) }
        }
    }

    private fun ByteBuffer.putRect(rect: Rect) {
        putInt(rect.left)
        putInt(rect.top)
        putInt(rect.width())
        putInt(rect.height())
    }

    private fun ByteBuffer.putCalibration(
        illuminant: Int,
        color: ColorSpaceTransform,
        forward: ColorSpaceTransform?,
        calibration: ColorSpaceTransform?
    ) {
        putShort(illuminant.toShort())
        putMatrix(color)
        putBool(forward != null)
        forward?.let { putMatrix(it) }
        putMatrix(calibration ?: IDENTITY)
    }

    /**
     * The map spans the active array from its first to its last sample, as DngCreator also writes it. The RAW
     * frame is either that array or the whole pixel array around it.
     */
    private fun ByteBuffer.putShadingMap(map: LensShadingMap, metadata: CameraMetadata, size: Size) {
        val active = metadata[CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE]
            ?: Rect(0, 0, size.width, size.height)
        val isActiveArray = active.width() == size.width && active.height() == size.height
        putInt(map.columnCount)
        putInt(map.rowCount)
        putDouble(if (isActiveArray) 0.0 else active.left.toDouble() / size.width)
        putDouble(if (isActiveArray) 0.0 else active.top.toDouble() / size.height)
        putDouble(active.width().toDouble() / size.width / (map.columnCount - 1).coerceAtLeast(1))
        putDouble(active.height().toDouble() / size.height / (map.rowCount - 1).coerceAtLeast(1))
        val channels = quadChannels(metadata.require(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))
        for (row in 0 until map.rowCount) for (column in 0 until map.columnCount) {
            channels.forEach { putFloat(map.getGainFactor(it, column, row)) }
        }
    }

    /** The shading map's channel for each photosite of the 2×2 quad. Red's place is the arrangement's value. */
    private fun quadChannels(arrangement: Int): List<Int> = List(4) { index ->
        when (index) {
            arrangement -> RggbChannelVector.RED
            3 - arrangement -> RggbChannelVector.BLUE
            else -> if (index < 2) RggbChannelVector.GREEN_EVEN else RggbChannelVector.GREEN_ODD
        }
    }

    private fun ByteBuffer.putMatrix(matrix: ColorSpaceTransform) {
        for (row in 0 until 3) for (column in 0 until 3) putDouble(matrix.getElement(column, row).toDouble())
    }

    private fun ByteBuffer.putBool(value: Boolean) {
        put(if (value) 1 else 0)
    }

    private fun newBuffer(bytes: Int): ByteBuffer =
        ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()).putInt(VERSION)

    private fun <T : Any> CameraMetadata.require(key: CameraCharacteristics.Key<T>): T =
        checkNotNull(this[key]) { "The camera doesn't report ${key.name}" }

    private fun <T : Any> TotalCaptureResult.require(key: CaptureResult.Key<T>): T =
        checkNotNull(this[key]) { "The capture result has no ${key.name}" }

    private val IDENTITY = ColorSpaceTransform(intArrayOf(1, 1, 0, 1, 0, 1, 0, 1, 1, 1, 0, 1, 0, 1, 0, 1, 1, 1))
}
