package com.pilerks1.tenbitrec.data.diagnostics

import androidx.annotation.StringRes
import com.pilerks1.tenbitrec.R

enum class IssueSeverity { INFO, WARNING, ERROR }

enum class IssueCode(
    @StringRes val message: Int,
    val severity: IssueSeverity = IssueSeverity.ERROR,
    val includeSettings: Boolean = false
) {
    CAMERA_START(R.string.issue_camera_start),
    CAMERA_RUNTIME(R.string.issue_camera_runtime),
    CAMERA_CONFIGURATION(R.string.issue_camera_configuration, includeSettings = true),
    CAMERA_SETUP(R.string.issue_camera_setup),
    CAMERA_CONTROL(R.string.issue_camera_control, IssueSeverity.WARNING),
    RECORDING_START(R.string.issue_recording_start),
    RECORDING_BUSY(R.string.issue_recording_busy, IssueSeverity.INFO),
    RECORDING_FAILED(R.string.issue_recording_failed),
    RECORDING_CONTROL(R.string.issue_recording_control),
    STORAGE_ACCESS(R.string.issue_storage_access),
    STORAGE_FALLBACK(R.string.issue_storage_fallback, IssueSeverity.WARNING),
    STORAGE_CLEANUP(R.string.issue_storage_cleanup, IssueSeverity.WARNING),
    PRESET_OPERATION(R.string.issue_preset_operation),
    PRESET_UNREADABLE(R.string.issue_preset_unreadable, IssueSeverity.WARNING),
    PRESET_UPGRADED(R.string.issue_preset_upgraded, IssueSeverity.INFO),
    PRESET_FOLDER(R.string.issue_preset_folder, IssueSeverity.WARNING),
    COMPATIBILITY_SCAN(R.string.issue_compatibility_scan),
    COMPATIBILITY_CACHE(R.string.issue_compatibility_cache, IssueSeverity.WARNING),
    CAMERA_DUMP(R.string.issue_camera_dump),
    CAPABILITY_QUERY(R.string.issue_capability_query, IssueSeverity.WARNING),
    ENGINE_UNAVAILABLE(R.string.issue_engine_unavailable, IssueSeverity.WARNING),
    RAW_PHOTO(R.string.issue_raw_photo),
    RAW_PROCESSING(R.string.issue_raw_processing),
    GPU_DEVICE_LOST(R.string.issue_gpu_device_lost),
    RAW_BACKGROUND(R.string.issue_raw_background, IssueSeverity.WARNING),
    CALIBRATION(R.string.issue_calibration, IssueSeverity.WARNING),
    TELEMETRY(R.string.issue_telemetry, IssueSeverity.WARNING),
    CRASH(R.string.issue_crash, IssueSeverity.INFO)
}

/** Why an issue happened, when a documented exception type or platform code says so. Stored by name. */
enum class IssueCause(@StringRes val message: Int) {
    SETTINGS_REJECTED(R.string.cause_settings_rejected),
    CAMERA_IN_USE(R.string.cause_camera_in_use),
    TOO_MANY_CAMERAS(R.string.cause_too_many_cameras),
    CAMERA_DISABLED(R.string.cause_camera_disabled),
    DO_NOT_DISTURB(R.string.cause_do_not_disturb),
    STREAM_CONFIGURATION(R.string.cause_stream_configuration),
    CAMERA_FATAL(R.string.cause_camera_fatal),
    CAMERA_REMOVED(R.string.cause_camera_removed),
    CAMERA_TEMPORARY(R.string.cause_camera_temporary),
    STORAGE_FULL(R.string.cause_storage_full),
    FILE_SIZE_LIMIT(R.string.cause_file_size_limit),
    CAMERA_CLOSED(R.string.cause_camera_closed),
    CAMERA_STOPPED(R.string.cause_camera_stopped),
    INVALID_OUTPUT(R.string.cause_invalid_output),
    ENCODER_FAILED(R.string.cause_encoder_failed),
    RECORDER_FAILED(R.string.cause_recorder_failed),
    NO_VIDEO_DATA(R.string.cause_no_video_data),
    PERMISSION_DENIED(R.string.cause_permission_denied),
    FILE_MISSING(R.string.cause_file_missing),
    TIMED_OUT(R.string.cause_timed_out)
}

/** [summary] is the redacted system error, kept only when no [cause] is known. */
data class IssueRecord(
    val id: String,
    val code: IssueCode,
    val timestamp: Long,
    val operation: String,
    val details: String,
    val occurrences: Int = 1,
    val settings: Map<String, String> = emptyMap(),
    val cause: IssueCause? = null,
    val summary: String? = null
)

data class ErrorReportState(
    val history: List<IssueRecord> = emptyList(),
    val pending: List<String> = emptyList(),
    val persistenceAvailable: Boolean = true
)

/** The only settings an issue record may store and export. */
internal val ISSUE_SETTINGS_KEYS = setOf("resolution", "fps", "bitDepth", "encoding", "videoCodec", "stabilization",
    "aspectRatio", "manualFps", "previewFrameRate", "previewDynamicRange")
