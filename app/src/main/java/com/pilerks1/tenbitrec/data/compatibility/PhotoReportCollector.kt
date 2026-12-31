package com.pilerks1.tenbitrec.data.compatibility

import android.content.Context
import android.hardware.HardwareBuffer
import android.hardware.camera2.CameraCharacteristics
import android.util.Size
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.camera2.RawCamera
import com.pilerks1.tenbitrec.camera.encoding.DeviceEncoder
import com.pilerks1.tenbitrec.camera.encoding.HeicEncoder
import com.pilerks1.tenbitrec.camera.encoding.YuvImage
import com.pilerks1.tenbitrec.camera.model.ChromaLocation
import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.camera.processing.BufferImport
import com.pilerks1.tenbitrec.camera.processing.DevelopedPhoto
import com.pilerks1.tenbitrec.camera.processing.EngineResult
import com.pilerks1.tenbitrec.camera.processing.RawModeSupport
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
import com.pilerks1.tenbitrec.camera.processing.RawTestFrame
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import java.nio.ByteBuffer
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

/**
 * Takes a photo without a camera: a made-up RAW frame goes through the GPU and the encoder to a finished file.
 * Also finds out whether the GPU could read the frame, and write the encoder's buffers, without a copy.
 */
internal class PhotoReportCollector(
    context: Context,
    private val metadata: CameraMetadata,
    private val support: RawModeSupport.Available,
    private val encoder: HeicEncoder,
    private val engine: RawProcessingEngine,
    private val reporter: ErrorReporter
) {
    class PhotoResult(val checks: List<PhotoOutputCheck>, val table: CompatibilityTable)
    class ZeroCopyResult(val tables: List<CompatibilityTable>, val summary: List<Pair<String, String>>)

    private val validator = PhotoOutputValidator(context, reporter)
    private val encodings = PhotoEncoding.entries.filter { encoder.inputFormat(it) != null }
    private val camera: RawCamera = support.camera(null)
    private val size = camera.stream.rawSize
    private val colorFilter = metadata[CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT]?.takeIf { it in 0..3 } ?: 0
    private val bitDepth = metadata[CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL]?.let { Int.SIZE_BITS - it.countLeadingZeroBits() } ?: 10

    /** The 8-bit photo comes from RAW where [canUseGpu]; the engine makes no 10-bit ones, so those test the encoder alone. */
    suspend fun photos(canUseGpu: Boolean, onStep: () -> Unit): PhotoResult {
        val results = encodings.map { encoding ->
            (if (encoding == PhotoEncoding.SDR_8 && canUseGpu) photoFromRaw() else TEST_IMAGE to validator.validate(encoder, camera.photoSize, encoding))
                .also { onStep() }
        }
        val rows = listOf(
            listOf("Status") + results.map { (_, result) -> support(result.check.failure == null).orNotReported() },
            listOf("Reason") + results.map { (_, result) -> result.check.failure ?: "—" },
            listOf("Made From") + results.map { it.first }
        ) + PhotoOutputValidator.FIELDS.mapIndexed { row, field -> listOf(field) + results.map { (_, result) -> result.details[row] } }
        return PhotoResult(results.map { it.second.check }, CompatibilityTable("Photo Test",
            listOf("Field") + results.map { it.second.check.encoding.displayName }, rows))
    }

    /** Where the engine can't develop the frame, the encoder is still tested. */
    private suspend fun photoFromRaw(): Pair<String, PhotoOutputValidator.Result> {
        val encoding = PhotoEncoding.SDR_8
        val developed = try { develop() } catch (error: IllegalStateException) {
            reporter.report(IssueCode.CAPABILITY_QUERY, "photoTest", error, notify = false)
            return "$TEST_IMAGE, because developing failed: ${error.message}" to validator.validate(encoder, camera.photoSize, encoding)
        }
        return developed.use {
            "${camera.stream.format.displayName} Test Frame" to
                validator.validate(encoder, it.size, encoding, YuvImage(it.pixels, it.size, it.rowStride, encoding))
        }
    }

    private suspend fun develop(): DevelopedPhoto {
        val format = camera.stream.format
        (engine.start(metadata, listOf(format)) as? EngineResult.Failure)?.let { error("${it.status}: ${it.message}") }
        val sensor = RawTestSensor(colorFilter, bitDepth)
        fun frame(rows: ByteBuffer, rowStride: Int) = RawTestFrame(format, colorFilter, size, rows, rowStride,
            sensor.black.toFloat(), sensor.white.toFloat(), camera.photoSize, ChromaLocation.LEFT)
        val image = reporter.query("RAW test image") { RawTestImage.create(format, size, sensor, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE) }
        if (image != null) return image.use { engine.developTest(frame(it.rows, it.rowStride)) }
        // The phone doesn't make RAW images this way, so the frame starts in ordinary memory.
        val rowStride = size.width * format.bits / 8
        val rows = ByteBuffer.allocateDirect(rowStride * size.height)
        RawTestPattern.fill(rows, rowStride, format, size, sensor)
        return engine.developTest(frame(rows, rowStride))
    }

    /** How often [photos] and [zeroCopy] call their onStep together. */
    fun stepCount(encoders: List<DeviceEncoder>): Int =
        encodings.size + support.cameras.size + testedEncoders(encoders).size * EncoderBufferTest.BufferKind.entries.size

    private fun testedEncoders(encoders: List<DeviceEncoder>): List<Pair<DeviceEncoder, Size>> = encoders
        .filter { it.info.isHardwareAccelerated && EncoderReportCollector.typeName(it.type) in TESTED_TYPES }
        .mapNotNull { encoder -> testSize(encoder)?.let { encoder to it } }

    suspend fun zeroCopy(encoders: List<DeviceEncoder>, onStep: () -> Unit): ZeroCopyResult {
        val input = support.cameras.keys.sortedBy { it.bits }.map { format -> (format to rawImport(format)).also { onStep() } }
        val test = EncoderBufferTest(engine)
        val outputRows = testedEncoders(encoders).flatMap { (encoder, size) ->
            EncoderBufferTest.BufferKind.entries.map { kind ->
                val surface = test.throughSurface(encoder, size, kind)
                val block = test.throughBlock(encoder, size, kind)
                onStep()
                listOf(EncoderReportCollector.typeName(encoder.type), encoder.info.name, kind.label, surface.status.label, surface.detail, block.status.label, block.detail)
            }
        }
        val possible = outputRows.groupBy { it.first() }.map { (type, rows) ->
            val kinds = rows.filter { S.POSSIBLE.label in listOf(it[3], it[5]) }.map { it[2] }.distinct()
            if (kinds.isEmpty()) "$type: ${S.UNSUPPORTED.label}" else "$type: ${S.POSSIBLE.label} (${kinds.joinToString()})"
        }
        return ZeroCopyResult(
            tables = listOf(
                CompatibilityTable("Zero Copy In", listOf("RAW Format", "Status", "As a Hardware Buffer", "By Its Address"),
                    input.map { (format, row) -> listOf(format.displayName) + row }),
                CompatibilityTable("Zero Copy Out", listOf("Type", "Encoder", "Buffer", "Encoder's Buffer", "Details", "App's Buffer", "Details"),
                    outputRows.ifEmpty { listOf(List(7) { "—" }) })),
            summary = listOf(
                "Zero Copy In" to input.joinToString("\n") { (format, row) -> "${format.displayName}: ${row.first()}" },
                "Zero Copy Out" to possible.joinToString("\n").ifEmpty { S.UNKNOWN.label })
        )
    }

    /** Status, then the outcome of both ways. A camera may allocate its buffers differently, so a pass is never certain. */
    private suspend fun rawImport(format: RawFormat): List<String> {
        var failure = "The phone makes no such image without a camera"
        for (usage in listOf(HardwareBuffer.USAGE_GPU_DATA_BUFFER, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)) {
            val image = reporter.query("RAW test image") { RawTestImage.create(format, size, RawTestSensor(colorFilter, bitDepth), usage) } ?: continue
            val result = image.use { it.hardwareBuffer().use { buffer -> engine.testRawImport(buffer, it.rows, it.rowStride) } }
            when (result) {
                is EngineResult.Failure -> failure = result.message
                is EngineResult.Success -> {
                    val (buffer, address) = result.value
                    return listOf((if (buffer.isUsable || address.isUsable) S.LIKELY else S.UNSUPPORTED).label, describe(buffer), describe(address))
                }
            }
        }
        return listOf(S.UNKNOWN.label, failure, "—")
    }

    private fun describe(result: BufferImport) = (if (result.isUsable) "Works: " else "No: ") + result.detail

    /** The photo size where the encoder takes it, because large buffers can behave differently from small ones. */
    private fun testSize(encoder: DeviceEncoder): Size? {
        val video = encoder.info.getCapabilitiesForType(encoder.type).videoCapabilities ?: return null
        return listOf(camera.photoSize, Size(3840, 2160), Size(512, 512)).firstOrNull { video.isSizeSupported(it.width, it.height) }
    }

    private companion object {
        const val TEST_IMAGE = "Test Image"
        val TESTED_TYPES = setOf("HEIC", "HEVC")
    }
}
