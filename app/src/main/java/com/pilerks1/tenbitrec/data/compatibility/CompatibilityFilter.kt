package com.pilerks1.tenbitrec.data.compatibility

import com.pilerks1.tenbitrec.camera.model.CaptureConfiguration

/** Answers which settings a completed scan allows. Lookups only; it never changes a setting. */
class CompatibilityFilter(report: CompatibilityReport) {
    /** Ordered from worst to best, so ranks compare directly. */
    enum class Rank { UNSUPPORTED, UNCONFIRMED, WORKS }

    private val statuses = report.combinations.associate { it.configuration to it.status }
    private val usableStabilization = report.combinations
        .filter { it.status != CompatibilityStatus.UNSUPPORTED }
        .mapTo(mutableSetOf()) { it.configuration.stabilization }

    /** Whether any combination works with stabilization [enabled], whatever the current settings. */
    fun isStabilizationUsable(enabled: Boolean): Boolean = enabled in usableStabilization

    /**
     * Unknown and unscanned combinations count as working, so a failed query never blocks a setting.
     * Manual FPS needs one frame rate that isn't unsupported. A rate only Camera2 lists counts as
     * working when the combination has no confirmed rate at all.
     */
    fun rank(capture: CaptureConfiguration): Rank {
        val rates = CompatibilityConfiguration.SCAN_FPS.map { status(capture.copy(fps = it)) }
        if (capture.isManualFps) {
            return if (rates.any { it != CompatibilityStatus.UNSUPPORTED }) Rank.WORKS else Rank.UNSUPPORTED
        }
        return when (status(capture)) {
            CompatibilityStatus.UNSUPPORTED -> Rank.UNSUPPORTED
            CompatibilityStatus.CAMERA2_FPS ->
                if (CompatibilityStatus.SUPPORTED in rates) Rank.UNCONFIRMED else Rank.WORKS
            else -> Rank.WORKS
        }
    }

    /** Whether the scan confirmed that [capture] works; unlike [rank], unknown results don't count. */
    fun isConfirmed(capture: CaptureConfiguration): Boolean {
        val results = if (capture.isManualFps) CompatibilityConfiguration.SCAN_FPS.map { status(capture.copy(fps = it)) }
            else listOf(status(capture))
        return rank(capture) == Rank.WORKS &&
            results.any { it == CompatibilityStatus.SUPPORTED || it == CompatibilityStatus.CAMERA2_FPS }
    }

    /** A change may never make the result worse, which still lets the user leave a combination that fails. */
    fun isAllowed(current: CaptureConfiguration, candidate: CaptureConfiguration): Boolean =
        rank(candidate) >= rank(current)

    /** The first of [candidates] that works, else the first one no worse than [current]. */
    fun firstAllowed(current: CaptureConfiguration, candidates: List<CaptureConfiguration>): CaptureConfiguration? =
        candidates.firstOrNull { rank(it) == Rank.WORKS } ?: candidates.firstOrNull { isAllowed(current, it) }

    private fun status(capture: CaptureConfiguration): CompatibilityStatus =
        statuses[CompatibilityConfiguration.of(capture)] ?: CompatibilityStatus.UNKNOWN
}
