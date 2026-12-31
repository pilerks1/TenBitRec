package com.pilerks1.tenbitrec.data.compatibility

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.util.Size
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.camera2.RAW_CAMERA_ID
import com.pilerks1.tenbitrec.camera.camera2.RawPreviewRanges
import com.pilerks1.tenbitrec.camera.camera2.RawStreamCapabilities
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.camera.processing.RawModeSupport
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraMetadata as M
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

/** Whether RAW mode can run, and which RAW streams and sessions the phone lists. Opens no camera. */
internal class RawReportCollector(
    private val metadata: CameraMetadata,
    private val support: RawModeSupport,
    private val manager: CameraManager,
    private val reporter: ErrorReporter
) {
    /** [zeroCopy] has the results of the tests, which run before this table is made. */
    fun supportTable(zeroCopy: List<Pair<String, String>>, recording: String?) = fields("RAW Mode Support",
        listOf<Pair<String, Any?>>("Status" to support(support is RawModeSupport.Available)) + when (support) {
            is RawModeSupport.Available -> listOf("Default RAW Format" to support.camera(null).stream.format.displayName)
            is RawModeSupport.Unavailable -> listOf("What the Phone Lacks" to missingPart(support))
        } + zeroCopy + listOf("RAW Video Recording" to (recording ?: S.UNKNOWN.label)))

    private fun missingPart(reason: RawModeSupport.Unavailable) = when (reason) {
        RawModeSupport.Unavailable.NOT_ARM64 -> "A 64-bit Arm processor"
        RawModeSupport.Unavailable.NO_BACK_CAMERA -> "A back camera with ID 0"
        RawModeSupport.Unavailable.NO_RAW_STREAM -> "A RAW stream with a 4:3 preview"
        RawModeSupport.Unavailable.NO_PHOTO_ENCODER -> "A hardware HEIC encoder for the photo size"
        RawModeSupport.Unavailable.NO_GPU -> "A GPU that can run the engine"
    }

    fun formats(): List<CompatibilityTable> {
        val streams = metadata[C.SCALER_STREAM_CONFIGURATION_MAP]
        val unbinned = if (Build.VERSION.SDK_INT >= 31) metadata[C.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION] else null
        val preview = RawStreamCapabilities.read(metadata, RawFormat.UNPACKED)?.previewSize
        val rows = FORMATS.flatMap { (format, name, bits) ->
            (sizeRows(streams, format, name, bits, preview, "Default") + sizeRows(unbinned, format, name, bits, preview, "Unbinned"))
                .ifEmpty { listOf(listOf(name, S.UNSUPPORTED.label) + List(FORMAT_COLUMNS.size - 2) { "—" }) }
        }
        return listOf(CompatibilityTable("RAW Formats", FORMAT_COLUMNS, rows), bitDepth(streams))
    }

    private fun sizeRows(map: StreamConfigurationMap?, format: Int, name: String, bits: Int?, preview: Size?, mode: String): List<List<String>> {
        if (map == null || format !in map.outputFormats) return emptyList()
        val sizes = (map.getOutputSizes(format).orEmpty().toList() + map.getHighResolutionOutputSizes(format).orEmpty()).distinct()
        return sizes.sortedByDescending { it.width.toLong() * it.height }.map { size ->
            val frameBytes = bits?.let { size.width.toLong() * size.height * it / 8 }
            listOf(name, S.SUPPORTED.label, size.label(), mode, if (size in dngSizes) "Yes" else "No",
                "${RawStreamCapabilities.maxFps(map, format, size, preview.takeIf { mode == "Default" })}",
                frameBytes?.let { decimals(it / 1e6) + " MB" } ?: "—",
                frameBytes?.let { decimals(it * 30 / 1e9, 2) } ?: "—", frameBytes?.let { decimals(it * 60 / 1e9, 2) } ?: "—",
                "${map.getOutputStallDuration(format, size) / 1_000_000} ms")
        }
    }

    /** The only sizes DngCreator accepts. */
    private val dngSizes = listOfNotNull(metadata[C.SENSOR_INFO_PIXEL_ARRAY_SIZE],
        metadata[C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE]?.let { Size(it.width(), it.height()) })

    private fun bitDepth(streams: StreamConfigurationMap?): CompatibilityTable {
        val depth = metadata[C.SENSOR_INFO_WHITE_LEVEL]?.let { Int.SIZE_BITS - it.countLeadingZeroBits() }
        return fields("RAW Details",
            "Real Bit Depth" to depth?.let { "$it-bit" },
            "Smallest Format That Holds It" to FORMATS.filter { (format, _, bits) -> bits != null && depth != null && bits >= depth && streams?.outputFormats?.contains(format) == true }
                .minByOrNull { it.third ?: Int.MAX_VALUE }?.second,
            "Pixels Combined in the Default Mode" to if (Build.VERSION.SDK_INT >= 31) metadata[C.SENSOR_INFO_BINNING_FACTOR]?.label() else null,
            "Cropped RAW" to if (Build.VERSION.SDK_INT >= 34) support(metadata[C.SCALER_AVAILABLE_STREAM_USE_CASES]?.contains(CROPPED_RAW) == true) else null,
            "RAW from Several Lenses" to if (Build.VERSION.SDK_INT >= 31) support(metadata[C.SCALER_MULTI_RESOLUTION_STREAM_CONFIGURATION_MAP]
                ?.outputFormats?.any { it in FORMATS.map { format -> format.first } } == true) else null,
            "RAW Streams at Once" to metadata[C.REQUEST_MAX_NUM_OUTPUT_RAW])
    }

    fun sessions() = CompatibilityTable("Preview and RAW Sessions", listOf("RAW Format", "Preview", "Status"), sessionRows())

    /** Android 15 can answer for a whole session without opening the camera. */
    private fun sessionRows(): List<List<String>> {
        val listed = RawPreviewRanges.listed(metadata)
        val streams = RawFormat.entries.mapNotNull { RawStreamCapabilities.read(metadata, it) }
        val canAsk = Build.VERSION.SDK_INT >= 35 && reporter.query("isCameraDeviceSetupSupported") { manager.isCameraDeviceSetupSupported(RAW_CAMERA_ID) } == true
        return streams.flatMap { stream -> listed.map { (range, profile) ->
            val answer = if (canAsk) reporter.query("sessionSupport") { isAccepted(stream, profile) } else null
            listOf(stream.format.displayName, range.displayName, support(answer).orNotReported())
        } }.ifEmpty { listOf(listOf("—", "—", S.UNSUPPORTED.label)) }
    }

    @RequiresApi(35)
    private fun isAccepted(stream: RawStreamCapabilities, profile: Long): Boolean {
        val setup = manager.getCameraDeviceSetup(RAW_CAMERA_ID)
        val preview = OutputConfiguration(stream.previewSize, SurfaceHolder::class.java).apply { dynamicRangeProfile = profile }
        val raw = OutputConfiguration(RawStreamCapabilities.imageFormat(stream.format), stream.rawSize)
        val session = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(preview, raw))
        session.sessionParameters = setup.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).build()
        return setup.isSessionConfigurationSupported(session)
    }

    @SuppressLint("InlinedApi")
    private companion object {
        const val CROPPED_RAW = M.SCALER_AVAILABLE_STREAM_USE_CASES_CROPPED_RAW.toLong()
        val FORMAT_COLUMNS = listOf("Format", "Listed", "Size", "Mode", "Fits a DNG", "Fastest FPS", "Frame", "GB/s at 30", "GB/s at 60", "Stall")
        /** Android's value, its name and its bits. The manufacturer's own layout has no known size. */
        val FORMATS = listOf(
            Triple(ImageFormat.RAW_SENSOR, RawFormat.UNPACKED.displayName, 16), Triple(44, "RAW14", 14), Triple(ImageFormat.RAW12, "RAW12", 12),
            Triple(ImageFormat.RAW10, "RAW10", 10), Triple(ImageFormat.RAW_PRIVATE, "Private", null)
        )
    }
}
