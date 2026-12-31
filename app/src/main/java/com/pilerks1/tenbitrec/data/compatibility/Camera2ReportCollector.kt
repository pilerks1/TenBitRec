package com.pilerks1.tenbitrec.data.compatibility

import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.DynamicRangeProfiles
import android.os.Build
import android.util.Range
import com.pilerks1.tenbitrec.camera.camera2.CameraCapabilitiesReader
import com.pilerks1.tenbitrec.camera.camera2.CameraCatalog
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.model.Camera2Control
import com.pilerks1.tenbitrec.camera.model.GammaMode
import com.pilerks1.tenbitrec.camera.model.formatShutterNanos
import com.pilerks1.tenbitrec.camera.model.modeName
import com.pilerks1.tenbitrec.camera.model.trimmedDecimal
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraMetadata as M
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

internal class Camera2ReportCollector(
    private val metadata: CameraMetadata,
    private val catalog: CameraCatalog,
    private val manager: CameraManager,
    private val reporter: ErrorReporter
) {
    private fun <T> read(key: C.Key<T>): T? = try { metadata[key] } catch (error: Exception) {
        reporter.report(IssueCode.CAPABILITY_QUERY, "camera2Metadata", error, mapOf("query" to key.name), notify = false)
        null
    }

    fun collect(cameraId: String): List<CompatibilityTable> {
        val requestKeys = metadata.requestKeys
        val caps = CameraCapabilitiesReader.extractCapabilities(metadata, false)
        val hardware = listOf(
            listOf("Hardware Level", read(C.INFO_SUPPORTED_HARDWARE_LEVEL)?.let(::hardwareLevel).orNotReported()),
            listOf("Camera ID", cameraId),
            listOf("Facing", read(C.LENS_FACING)?.let { when (it) {
                C.LENS_FACING_BACK -> "Back"; C.LENS_FACING_FRONT -> "Front"; else -> "External"
            } }.orNotReported()),
            listOf("Capabilities", modeNames(read(C.REQUEST_AVAILABLE_CAPABILITIES)) { value -> capabilityNames.getOrNull(value) ?: value.toString() }),
            listOf("Sensor Size", read(C.SENSOR_INFO_PHYSICAL_SIZE)?.let { "${it.width} × ${it.height} mm" }.orNotReported()),
            listOf("Pixel Dimensions", read(C.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let { "${it.width} × ${it.height}" }.orNotReported()),
            listOf("Active Array", read(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { "${it.width()} × ${it.height()} · ${it.left}, ${it.top}" }.orNotReported()),
            listOf("Focal Lengths", read(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString { "$it mm" }.orNotReported()),
            listOf("Apertures", read(C.LENS_INFO_AVAILABLE_APERTURES)?.joinToString { "f/$it" }.orNotReported()),
            listOf("Optical Stabilization", modeNames(read(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)) { if (it == 0) "Off" else if (it == 1) "On" else it.toString() }),
            listOf("Sensor Orientation", read(C.SENSOR_ORIENTATION)?.let { "$it°" }.orNotReported()),
            listOf("Camera Software", read(C.INFO_VERSION).orNotReported()),
            listOf("Timestamps", read(C.SENSOR_INFO_TIMESTAMP_SOURCE)?.let { if (it == M.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) "Real Time" else "Unknown Clock" }.orNotReported()),
            listOf("Readout Timestamps", (if (Build.VERSION.SDK_INT >= 34) read(C.SENSOR_READOUT_TIMESTAMP)?.let { support(it == M.SENSOR_READOUT_TIMESTAMP_HARDWARE) } else null).orNotReported())
        )
        val aeModes = read(C.CONTROL_AE_AVAILABLE_MODES)
        val manualKeys = CaptureRequest.SENSOR_SENSITIVITY in requestKeys &&
            CaptureRequest.SENSOR_EXPOSURE_TIME in requestKeys && CaptureRequest.CONTROL_AE_MODE in requestKeys
        val fullManual = caps.supportsFullManualExposure && aeModes?.contains(M.CONTROL_AE_MODE_OFF) == true && manualKeys
        val isoPriority = Build.VERSION.SDK_INT >= 36 && caps.supportsIsoPriorityAe &&
            CaptureRequest.CONTROL_AE_PRIORITY_MODE in requestKeys && CaptureRequest.SENSOR_SENSITIVITY in requestKeys
        val shutterPriority = Build.VERSION.SDK_INT >= 36 && caps.supportsShutterPriorityAe &&
            CaptureRequest.CONTROL_AE_PRIORITY_MODE in requestKeys && CaptureRequest.SENSOR_EXPOSURE_TIME in requestKeys
        val exposure = buildList {
            if (aeModes?.contains(M.CONTROL_AE_MODE_ON) == true) add(listOf("Auto", "Auto", "Auto"))
            if (fullManual) add(listOf("Manual", "Manual", "Manual"))
            if (isoPriority) add(listOf("ISO Priority", "Manual", "Auto"))
            if (shutterPriority) add(listOf("Shutter Priority", "Auto", "Manual"))
            if (read(C.CONTROL_AE_LOCK_AVAILABLE) == true) add(listOf("AE Lock", "Locked", "Locked"))
        }
        val focus = read(C.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
        val evRange = read(C.CONTROL_AE_COMPENSATION_RANGE)
        val evStep = read(C.CONTROL_AE_COMPENSATION_STEP)
        val ev = if (evRange != null && evStep != null) {
            "${decimal(evRange.lower * evStep.toDouble())}…${decimal(evRange.upper * evStep.toDouble())} EV · ${evStep} EV/step · [${evRange.lower}, ${evRange.upper}]"
        } else S.NOT_REPORTED.label
        val ranges = listOf(
            listOf("Zoom", range(caps.zoomRatioRange, "x")),
            listOf("ISO", range(caps.isoRange)),
            listOf("Shutter", shutter(caps.ssRangeNanos)),
            listOf("Post-RAW Boost", range(caps.postRawSensitivityBoostRange, "%")),
            listOf("EV", ev),
            listOf("Focus", focus?.let { "0…$it D" +
                (if (it > 0f) " · ∞…${decimal(1.0 / it)} m" else "") }.orNotReported()),
            listOf("Manual FPS\nfor Auto Exposure", caps.fpsRanges.joinToString { "[${it.lower}, ${it.upper}]" }.ifEmpty { S.NOT_REPORTED.label }),
            listOf("CCT", range(caps.cctTemperatureRange, "K")),
            listOf("Highest Analog ISO", read(C.SENSOR_MAX_ANALOG_SENSITIVITY).orNotReported())
        )
        val processing = Camera2Control.entries.map { control ->
            listOf(control.title, modeNames(read(control.availableModesKey), control::modeName))
        }.toMutableList()
        processing += listOf("White Balance", modeNames(read(C.CONTROL_AWB_AVAILABLE_MODES)) { listOf("Off", "Auto", "Incandescent", "Fluorescent", "Warm Fluorescent", "Daylight", "Cloudy Daylight", "Twilight", "Shade").getOrNull(it) ?: it.toString() })
        processing += listOf("Antibanding", modeNames(read(C.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES)) { listOf("Off", "50 Hz", "60 Hz", "Auto").getOrNull(it) ?: it.toString() })
        processing += listOf("AWB Lock", support(read(C.CONTROL_AWB_LOCK_AVAILABLE)).orNotReported())
        processing += listOf("Tonemapping", modeNames(read(C.TONEMAP_AVAILABLE_TONE_MAP_MODES)) { value -> GammaMode.entries.firstOrNull { it.camera2Value == value }?.displayName ?: value.toString() })
        processing += listOf("Tonemap Curve Points", caps.maxTonemapCurvePoints?.toString().orNotReported())
        return listOf(
            CompatibilityTable("Hardware", listOf("Field", "Value"), hardware),
            CompatibilityTable("Exposure", listOf("Mode", "ISO", "Shutter"), exposure),
            CompatibilityTable("Ranges", listOf("Control", "Reported Range"), ranges),
            CompatibilityTable("Processing", listOf("Setting", "Reported Modes"), processing),
            CompatibilityTable("Dynamic Range Profiles", listOf("Profile", "Also in One Request", "Extra Delay"), dynamicRangeProfiles()),
            CompatibilityTable("Metering", listOf("Region", "Max Regions"), listOf(
                listOf("AF", read(C.CONTROL_MAX_REGIONS_AF)?.toString().orNotReported()),
                listOf("AE", read(C.CONTROL_MAX_REGIONS_AE)?.toString().orNotReported()),
                listOf("AWB", read(C.CONTROL_MAX_REGIONS_AWB)?.toString().orNotReported())
            )),
            lenses(cameraId)
        )
    }

    /** The cameras behind this one. */
    private fun lenses(cameraId: String): CompatibilityTable {
        val open = manager.cameraIdList.toSet()
        val rows = metadata.physicalCameraIds.sorted().mapNotNull { id ->
            val lens = catalog.camera(id).metadata.getOrNull() ?: return@mapNotNull null
            listOf(id, yesNo(id in open).orNotReported(), lens[C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.joinToString { "$it mm" }.orNotReported(),
                catalog.lensZoomRatio(id, cameraId)?.let { "${it}x" }.orNotReported(),
                yesNo(lens[C.REQUEST_AVAILABLE_CAPABILITIES]?.contains(M.REQUEST_AVAILABLE_CAPABILITIES_RAW)).orNotReported(),
                lens[C.SENSOR_INFO_PIXEL_ARRAY_SIZE]?.label().orNotReported())
        }
        return CompatibilityTable("Physical Cameras", listOf("ID", "Opens Directly", "Focal Length", "Zoom", "RAW", "Pixels"),
            rows.ifEmpty { listOf(listOf(cameraId, "Yes", "—", "1.0x", "—", "—")) })
    }

    /** Camera2 profiles, including the API 37 SMPTE 2094-50 variants CameraX does not expose. */
    private fun dynamicRangeProfiles(): List<List<String>> {
        val profiles = if (Build.VERSION.SDK_INT >= 33) {
            read(C.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)?.supportedProfiles.orEmpty()
        } else emptySet()
        val recommended = if (Build.VERSION.SDK_INT >= 33) read(C.REQUEST_RECOMMENDED_TEN_BIT_DYNAMIC_RANGE_PROFILE) else null
        return profiles.sorted().map { profile ->
            val details = if (Build.VERSION.SDK_INT >= 33) read(C.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES) else null
            val others = if (Build.VERSION.SDK_INT >= 33) details?.getProfileCaptureRequestConstraints(profile) else null
            listOf(dynamicRangeProfileName(profile) + if (profile == recommended) " (Recommended)" else "",
                others?.let { if (it.isEmpty()) "Any" else it.sorted().joinToString(transform = ::dynamicRangeProfileName) }.orNotReported(),
                (if (Build.VERSION.SDK_INT >= 33) yesNo(details?.isExtraLatencyPresent(profile)) else null).orNotReported())
        }.ifEmpty { listOf(listOf(S.NOT_REPORTED.label, "—", "—")) }
    }

    private fun dynamicRangeProfileName(profile: Long): String = when (profile) {
        DynamicRangeProfiles.STANDARD -> "Standard"
        DynamicRangeProfiles.HLG10 -> "HLG10"
        DynamicRangeProfiles.HDR10 -> "HDR10"
        DynamicRangeProfiles.HDR10_PLUS -> "HDR10+"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF -> "DV 10-bit Ref"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF_PO -> "DV 10-bit Ref PO"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM -> "DV 10-bit OEM"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM_PO -> "DV 10-bit OEM PO"
        DynamicRangeProfiles.DOLBY_VISION_8B_HDR_REF -> "DV 8-bit Ref"
        DynamicRangeProfiles.DOLBY_VISION_8B_HDR_REF_PO -> "DV 8-bit Ref PO"
        DynamicRangeProfiles.DOLBY_VISION_8B_HDR_OEM -> "DV 8-bit OEM"
        DynamicRangeProfiles.DOLBY_VISION_8B_HDR_OEM_PO -> "DV 8-bit OEM PO"
        DynamicRangeProfiles.STANDARD_SMPTE_2094_50 -> "Standard · 2094-50"
        DynamicRangeProfiles.HLG10_SMPTE_2094_50 -> "HLG10 · 2094-50"
        DynamicRangeProfiles.HDR10_SMPTE_2094_50 -> "HDR10 · 2094-50"
        DynamicRangeProfiles.HDR10_PLUS_SMPTE_2094_50 -> "HDR10+ · 2094-50"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF_SMPTE_2094_50 -> "DV 10-bit Ref · 2094-50"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF_PO_SMPTE_2094_50 -> "DV 10-bit Ref PO · 2094-50"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM_SMPTE_2094_50 -> "DV 10-bit OEM · 2094-50"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM_PO_SMPTE_2094_50 -> "DV 10-bit OEM PO · 2094-50"
        DynamicRangeProfiles.DOLBY_VISION_8B_HDR_REF_SMPTE_2094_50 -> "DV 8-bit Ref · 2094-50"
        DynamicRangeProfiles.DOLBY_VISION_8B_HDR_REF_PO_SMPTE_2094_50 -> "DV 8-bit Ref PO · 2094-50"
        DynamicRangeProfiles.DOLBY_VISION_8B_HDR_OEM_SMPTE_2094_50 -> "DV 8-bit OEM · 2094-50"
        DynamicRangeProfiles.DOLBY_VISION_8B_HDR_OEM_PO_SMPTE_2094_50 -> "DV 8-bit OEM PO · 2094-50"
        else -> profile.toString()
    }

    private fun hardwareLevel(level: Int): String = when (level) {
        C.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        C.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        C.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
        C.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
        C.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
        else -> level.toString()
    }

    private fun modeNames(values: IntArray?, name: (Int) -> String): String =
        values?.joinToString(transform = name)?.ifEmpty { "—" }.orNotReported()

    private fun <T : Comparable<T>> range(value: Range<T>?, unit: String = ""): String =
        value?.let { "${it.lower}…${it.upper}${if (unit.isEmpty()) "" else " $unit"}" }.orNotReported()
    private fun shutter(value: Range<Long>?): String =
        value?.let { "${formatShutterNanos(it.lower)}…${formatShutterNanos(it.upper)}" }.orNotReported()
    private fun decimal(value: Double): String = value.trimmedDecimal(3)
}

private val capabilityNames = listOf("Backward Compatible", "Manual Sensor", "Manual Post Processing", "RAW", "Private Reprocessing", "Read Sensor Settings", "Burst Capture", "YUV Reprocessing", "Depth Output", "Constrained High Speed Video", "Motion Tracking", "Logical Multi Camera", "Monochrome", "Secure Image Data", "System Camera", "Offline Processing", "Ultra High Resolution Sensor", "Remosaic Reprocessing", "Dynamic Range Ten Bit", "Stream Use Case", "Color Space Profiles")
