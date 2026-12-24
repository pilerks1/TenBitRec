package com.pilerks1.tenbitrec.ui.camera.state

import com.pilerks1.tenbitrec.camera.model.CaptureConfiguration
import com.pilerks1.tenbitrec.camera.model.RecordingAspectRatio
import com.pilerks1.tenbitrec.camera.model.Resolution
import com.pilerks1.tenbitrec.camera.model.VideoColorOption
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityConfiguration
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityFilter

/** One codec and color choice; the last one the user picks wins over the other two. */
internal enum class RecordingSetting { CODEC, BIT_DEPTH, ENCODING }

/** How the stabilization switch looks; [isBlocked] means it stays put and explains itself when tapped. */
data class StabilizationControl(val isChecked: Boolean, val isEnabled: Boolean, val isBlocked: Boolean)

/** Null while the filter is off or no scan has finished, when every setting stays selectable. */
private val CameraUiState.activeFilter: CompatibilityFilter?
    get() = compatibilityFilter.takeIf { isCompatibilityFilterEnabled }

/** The RES buttons skip values that don't work; with none left, the value stays as it is. */
internal fun CameraUiState.withNextFps(): CameraUiState {
    val rates = CompatibilityConfiguration.SCAN_FPS
    return copy(selectedFps = next(rates, rates.indexOf(selectedFps), selectedFps) { copy(fps = it) })
}

internal fun CameraUiState.withNextResolution(): CameraUiState = copy(
    selectedResolution = next(Resolution.entries, selectedResolution.ordinal, selectedResolution) { copy(resolution = it) })

internal fun CameraUiState.withNextAspectRatio(): CameraUiState = copy(
    selectedAspectRatio = next(RecordingAspectRatio.entries, selectedAspectRatio.ordinal, selectedAspectRatio) { copy(aspectRatio = it) })

private fun <T> CameraUiState.next(
    values: List<T>,
    index: Int,
    selected: T,
    apply: CaptureConfiguration.(T) -> CaptureConfiguration
): T {
    val others = (1..values.size).map { values[(index + it) % values.size] }.filter { it != selected }
    val filter = activeFilter ?: return others.first()
    val current = toCaptureConfiguration()
    val candidates = others.map { current.apply(it) }
    val chosen = filter.firstAllowed(current, candidates) ?: return selected
    return others[candidates.indexOf(chosen)]
}

/**
 * Applies the [touched] value already set in [requested], adjusting only the other two codec and
 * color settings, in [priority] order. Null when no allowed combination has the touched value.
 */
internal fun CameraUiState.withVideoSelection(
    touched: RecordingSetting,
    requested: CameraUiState,
    priority: List<RecordingSetting>
): CameraUiState? {
    val filter = activeFilter
    val current = toCaptureConfiguration()
    fun rank(candidate: Pair<String?, VideoColorOption>) = filter?.rank(candidate.applyTo(current))
    fun matches(candidate: Pair<String?, VideoColorOption>, setting: RecordingSetting): Boolean = when (setting) {
        RecordingSetting.CODEC -> candidate.first == requested.videoCodec
        RecordingSetting.BIT_DEPTH -> candidate.second.bitDepth == requested.videoBitDepth
        RecordingSetting.ENCODING -> candidate.second.encoding == requested.encoding
    }
    // Keep the touched value, then preserve the other values in most-recently-touched order.
    val remaining = priority.filter { it != touched }
    val selected = recordingOptions.colorsByVideoCodec
        .flatMap { (codec, colors) -> colors.map { codec to it } }
        .filter { matches(it, touched) && filter?.isAllowed(current, it.applyTo(current)) != false }
        .maxWithOrNull(
            compareBy<Pair<String?, VideoColorOption>> { rank(it) }
                .thenBy { matches(it, remaining[0]) }
                .thenBy { matches(it, remaining[1]) }
        )
        // A codec with no reported combination on this camera is tried as-is, unless the filter rules it out.
        ?: (requested.videoCodec to VideoColorOption(requested.videoBitDepth, requested.encoding)).takeIf {
            touched == RecordingSetting.CODEC && filter?.isAllowed(current, it.applyTo(current)) != false
        }
        ?: return null
    return copy(videoCodec = selected.first, videoBitDepth = selected.second.bitDepth, encoding = selected.second.encoding)
}

private fun Pair<String?, VideoColorOption>.applyTo(capture: CaptureConfiguration) =
    capture.copy(videoCodec = first, bitDepth = second.bitDepth, encoding = second.encoding)

/** Whether a codec or color choice can be picked; always true while the filter is inactive. */
internal fun CameraUiState.canSelect(touched: RecordingSetting, requested: CameraUiState): Boolean =
    activeFilter == null || withVideoSelection(touched, requested, RecordingSetting.entries) != null

/** True while unavailable choices are blocked rather than only grayed as a hint. */
internal val CameraUiState.isFilteringSettings: Boolean get() = activeFilter != null

internal fun CameraUiState.stabilizationControl(): StabilizationControl {
    val filter = compatibilityFilter
    if (filter?.isStabilizationUsable(true) == false) return StabilizationControl(isChecked = false, isEnabled = false, isBlocked = false)
    if (filter?.isStabilizationUsable(false) == false) return StabilizationControl(isChecked = true, isEnabled = false, isBlocked = false)
    val current = toCaptureConfiguration()
    val toggled = current.copy(isStabilizationEnabled = !isStabilizationEnabled)
    return StabilizationControl(isStabilizationEnabled, isEnabled = true,
        isBlocked = activeFilter?.isAllowed(current, toggled) == false)
}

/**
 * Switches stabilization when the current settings can't bind with it but can the other way.
 * A value that works in no combination is always replaced, even with the filter off.
 */
internal fun CameraUiState.withStabilizationCorrected(): CameraUiState {
    val filter = compatibilityFilter ?: return this
    if (!filter.isStabilizationUsable(true)) return copy(isStabilizationEnabled = false)
    if (!filter.isStabilizationUsable(false)) return copy(isStabilizationEnabled = true)
    val current = toCaptureConfiguration()
    val toggled = current.copy(isStabilizationEnabled = !isStabilizationEnabled)
    val fixes = isCompatibilityFilterEnabled && filter.rank(current) == CompatibilityFilter.Rank.UNSUPPORTED &&
        filter.rank(toggled) != CompatibilityFilter.Rank.UNSUPPORTED
    return if (fixes) copy(isStabilizationEnabled = !isStabilizationEnabled) else this
}
