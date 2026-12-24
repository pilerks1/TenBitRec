package com.pilerks1.tenbitrec.data.compatibility

import com.pilerks1.tenbitrec.camera.model.CaptureConfiguration
import com.pilerks1.tenbitrec.camera.model.StabilizationMode

enum class CompatibilityStatus(val label: String, val symbol: String) {
    SUPPORTED("Supported", "✓"),
    /** The session binds and only Camera2 lists the frame rate, so CameraX may record at a lower one. */
    CAMERA2_FPS("Partially supported", "✓"),
    UNSUPPORTED("Unsupported", "×"),
    CONDITIONAL("Conditional", "◐"),
    UNKNOWN("Unknown", "?"),
    NOT_REPORTED("Not reported", "—")
}

data class CompatibilityTable(
    val title: String,
    val columns: List<String>,
    val rows: List<List<String>>
)

data class CompatibilityColor(val encoding: String, val depth: Int, val label: String)

data class CompatibilityConfiguration(
    val aspectRatio: String,
    val codec: String?,
    val stabilization: Boolean,
    val resolution: String,
    val encoding: String,
    val depth: Int,
    val fps: Int
) {
    companion object {
        /** Recording frame rates evaluated by every compatibility scan. */
        val SCAN_FPS = listOf(24, 30, 60)

        fun of(capture: CaptureConfiguration) = CompatibilityConfiguration(
            aspectRatio = capture.aspectRatio.storageId,
            codec = capture.videoCodec,
            stabilization = capture.isStabilizationEnabled,
            resolution = capture.resolution.storageId,
            encoding = capture.encoding.storageId,
            depth = capture.bitDepth,
            fps = capture.fps
        )
    }
}

/**
 * AE boost is a reported runtime capability, not a SessionConfig query parameter.
 * [stabilizationMode] is what the app requests for this combination; OFF when nothing binds.
 */
data class CompatibilityCombination(
    val configuration: CompatibilityConfiguration,
    val status: CompatibilityStatus,
    val boostStatus: CompatibilityStatus,
    val stabilizationMode: StabilizationMode
)

data class CompatibilityReport(
    val environment: String,
    val cameraId: String,
    val startedAt: Long,
    val completedAt: Long? = null,
    val total: Int,
    val videoCodecs: List<String>,
    val colors: List<CompatibilityColor>,
    val cameraX: List<CompatibilityTable>,
    val camera2: List<CompatibilityTable>,
    val combinations: List<CompatibilityCombination> = emptyList()
)
