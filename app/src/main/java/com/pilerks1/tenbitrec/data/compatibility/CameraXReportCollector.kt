package com.pilerks1.tenbitrec.data.compatibility

import android.hardware.camera2.CameraCharacteristics
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.camera.model.PreviewOptions
import com.pilerks1.tenbitrec.camera.model.StabilizationSupport
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

/** What CameraX offers beside the grid of recording combinations. */
internal class CameraXReportCollector(private val metadata: CameraMetadata, private val reporter: ErrorReporter) {
    fun collect(
        preview: PreviewOptions?,
        boost: Boolean?,
        audioCodecs: List<String>
    ): List<CompatibilityTable> = listOf(
        fields("Capabilities",
            "Stabilization" to stabilizationType(preview?.stabilization, reporter.query("Optical stabilization") { hasOpticalStabilization() }),
            "AE Boost" to (support(boost) ?: S.UNKNOWN.label)),
        CompatibilityTable("Audio Codecs", listOf("Codec"), listOf(listOf("Auto")) + audioCodecs.map { listOf(it) })
    )

    private fun hasOpticalStabilization(): Boolean? = metadata[CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION]
        ?.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)

    private fun stabilizationType(support: StabilizationSupport?, optical: Boolean?): String {
        val digital = support?.let { it.preview || it.video }
        return when {
            digital == null || optical == null -> S.UNKNOWN.label
            digital && optical -> "Optical and Digital"
            optical -> "Optical Only"
            digital -> "Digital Only"
            else -> "None"
        }
    }
}
