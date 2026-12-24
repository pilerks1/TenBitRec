package com.pilerks1.tenbitrec.data.compatibility

import com.pilerks1.tenbitrec.camera.model.CaptureConfiguration
import com.pilerks1.tenbitrec.camera.model.RecordingAspectRatio
import com.pilerks1.tenbitrec.camera.model.Resolution
import com.pilerks1.tenbitrec.camera.model.VideoColorOption
import com.pilerks1.tenbitrec.camera.model.VideoEncoding
import com.pilerks1.tenbitrec.camera.model.fromStorageId
import com.pilerks1.tenbitrec.data.diagnostics.IssueCause
import com.pilerks1.tenbitrec.data.diagnostics.IssueRecord
import kotlin.math.abs

/** What a completed scan says about settings the camera rejected. */
sealed interface CompatibilityAdvice {
    /** Changing any one of these gives a combination the scan confirmed. */
    data class Change(val settings: List<SuggestedSetting>) : CompatibilityAdvice
    data object NoSingleChange : CompatibilityAdvice
    /** The scan doesn't cover preview options, so a non-Auto one may be the reason. */
    data class ListedAsWorking(val hasPreviewOptions: Boolean) : CompatibilityAdvice
}

sealed interface SuggestedSetting {
    data class Stabilization(val enabled: Boolean) : SuggestedSetting
    data class RecordingResolution(val value: Resolution) : SuggestedSetting
    data class FrameRate(val fps: Int) : SuggestedSetting
    data class AspectRatio(val value: RecordingAspectRatio) : SuggestedSetting
    /** Null is the automatic codec. */
    data class Codec(val mimeType: String?) : SuggestedSetting
    data class Color(val value: VideoColorOption) : SuggestedSetting
}

/** Null when the issue isn't a rejected combination or the scan has no answer for it. */
fun CompatibilityReport.adviceFor(issue: IssueRecord): CompatibilityAdvice? {
    if (issue.cause != IssueCause.SETTINGS_REJECTED) return null
    val current = captureConfiguration(issue.settings) ?: return null
    val filter = CompatibilityFilter(this)
    if (filter.isConfirmed(current)) {
        val hasPreviewOptions = PREVIEW_KEYS.any { key -> issue.settings[key].let { it != null && it != "Auto" } }
        return CompatibilityAdvice.ListedAsWorking(hasPreviewOptions)
    }
    if (filter.rank(current) == CompatibilityFilter.Rank.WORKS) return null
    val suggestions = candidates(current).mapNotNull { choices ->
        choices.firstOrNull { (_, capture) -> filter.isConfirmed(capture) }?.first
    }.take(MAX_SUGGESTIONS)
    return if (suggestions.isEmpty()) CompatibilityAdvice.NoSingleChange else CompatibilityAdvice.Change(suggestions)
}

/** One list per setting, most useful setting first; each list starts with the closest value. */
private fun CompatibilityReport.candidates(
    current: CaptureConfiguration
): List<List<Pair<SuggestedSetting, CaptureConfiguration>>> {
    val stabilization = !current.isStabilizationEnabled
    val (lower, higher) = Resolution.entries.filter { it != current.resolution }.partition { it < current.resolution }
    val colorOptions = colors.mapNotNull { color ->
        fromStorageId<VideoEncoding>(color.encoding)?.let { VideoColorOption(color.depth, it) }
    }.sortedWith(compareBy({ it.encoding == VideoEncoding.UNSPECIFIED }, { it.bitDepth != current.bitDepth }))
    return listOf(
        listOf(SuggestedSetting.Stabilization(stabilization) to current.copy(isStabilizationEnabled = stabilization)),
        (lower.reversed() + higher).map { SuggestedSetting.RecordingResolution(it) to current.copy(resolution = it) },
        CompatibilityConfiguration.SCAN_FPS.sortedBy { abs(it - current.fps) }
            .map { SuggestedSetting.FrameRate(it) to current.copy(fps = it, isManualFps = false) },
        RecordingAspectRatio.entries.map { SuggestedSetting.AspectRatio(it) to current.copy(aspectRatio = it) },
        (listOf<String?>(null) + videoCodecs).map { SuggestedSetting.Codec(it) to current.copy(videoCodec = it) },
        colorOptions.map { SuggestedSetting.Color(it) to current.copy(bitDepth = it.bitDepth, encoding = it.encoding) }
    )
}

/** Reads back CameraXRecordingConfiguration.diagnosticContext; null when a needed value is missing. */
private fun captureConfiguration(settings: Map<String, String>): CaptureConfiguration? {
    val isManualFps = settings["manualFps"] == "true"
    return CaptureConfiguration(
        // Manual FPS is looked up at every scanned rate, so its own value isn't needed.
        fps = if (isManualFps) CompatibilityConfiguration.SCAN_FPS.first() else settings["fps"]?.toIntOrNull() ?: return null,
        isManualFps = isManualFps,
        resolution = Resolution.entries.firstOrNull { it.name == settings["resolution"] } ?: return null,
        aspectRatio = fromStorageId<RecordingAspectRatio>(settings["aspectRatio"]) ?: return null,
        encoding = VideoEncoding.entries.firstOrNull { it.displayName == settings["encoding"] } ?: return null,
        bitDepth = settings["bitDepth"]?.toIntOrNull() ?: return null,
        videoCodec = (settings["videoCodec"] ?: return null).takeIf { it != "Auto" },
        isStabilizationEnabled = settings["stabilization"] == "true"
    )
}

private val PREVIEW_KEYS = listOf("previewFrameRate", "previewDynamicRange")
private const val MAX_SUGGESTIONS = 3
