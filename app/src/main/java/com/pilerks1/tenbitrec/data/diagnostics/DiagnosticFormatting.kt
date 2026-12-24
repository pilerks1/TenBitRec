package com.pilerks1.tenbitrec.data.diagnostics

import android.content.Context
import android.media.MediaFormat
import android.os.Build
import android.system.ErrnoException
import android.system.OsConstants
import com.pilerks1.tenbitrec.BuildConfig
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.Resolution
import kotlinx.coroutines.TimeoutCancellationException
import java.io.FileNotFoundException
import java.time.Instant
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID

internal fun exportDiagnostic(appContext: Context, issue: IssueRecord): String = buildString {
    appendLine(appContext.getString(issue.code.message))
    diagnosticCause(appContext, issue)?.let { appendLine(it) }
    diagnosticSettingsSummary(appContext, issue)?.let { appendLine(it) }
    appendLine("Code: ${issue.code.name} | Severity: ${issue.code.severity}")
    appendLine("ID: ${issue.id} | Time: ${Instant.ofEpochMilli(issue.timestamp)}")
    appendLine("Occurrences: ${issue.occurrences}")
    append(issue.details)
}

/** The known cause, else the system's own error text; null when neither was recorded. */
internal fun diagnosticCause(appContext: Context, issue: IssueRecord): String? =
    issue.cause?.let { appContext.getString(it.message) }
        ?: issue.summary?.let { appContext.getString(R.string.diagnostics_system_error, it) }

internal fun videoCodecLabel(mime: String): String = when (mime) {
    MediaFormat.MIMETYPE_VIDEO_HEVC -> "HEVC"; MediaFormat.MIMETYPE_VIDEO_AVC -> "H.264"
    MediaFormat.MIMETYPE_VIDEO_AV1 -> "AV1"; MediaFormat.MIMETYPE_VIDEO_VP9 -> "VP9"
    MediaFormat.MIMETYPE_VIDEO_VP8 -> "VP8"; else -> mime
}

internal fun diagnosticSettingsSummary(appContext: Context, issue: IssueRecord): String? {
    val settings = issue.settings
    if (settings.isEmpty()) return null
    // Same labels the camera UI shows for the selected resolution.
    val resolution = settings["resolution"].let { name -> Resolution.entries.firstOrNull { it.name == name }?.qualityName ?: name.orEmpty() }
    val codec = videoCodecLabel(settings["videoCodec"].orEmpty())
    return appContext.getString(R.string.diagnostics_selected_settings, resolution, settings["fps"],
        settings["bitDepth"], settings["encoding"], codec,
        appContext.getString(if (settings["stabilization"] == "true") R.string.diagnostics_on else R.string.diagnostics_off))
}

internal fun newIssueRecord(
    contextProvider: (() -> Map<String, String>)?,
    code: IssueCode,
    operation: String,
    error: Throwable?,
    context: Map<String, String>,
    cause: IssueCause?
): IssueRecord {
    val chain = causeChain(error)
    val knownCause = cause ?: generalCause(chain)
    val snapshot = (contextProvider?.invoke().orEmpty() + context).filterKeys { it in CONTEXT_KEYS }
    val details = buildString {
        appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) / ${BuildConfig.BUILD_TYPE}")
        appendLine("CameraX: ${BuildConfig.CAMERAX_VERSION}")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})")
        appendLine("Operation: ${operation.take(100)}")
        // Only developer-controlled technical fields may cross this boundary.
        snapshot.toSortedMap().forEach { (key, value) ->
            appendLine("$key: $value")
        }
        // Messages are kept, but URIs and filesystem paths (which can name the user's files) are redacted.
        // The trace is complete, so the details and the copied text show the whole error.
        error?.let { append(redact(it.stackTraceToString())) }
    }
    return IssueRecord(UUID.randomUUID().toString(), code, System.currentTimeMillis(), operation.take(100), details,
        settings = if (code.includeSettings) snapshot.filterKeys { it in ISSUE_SETTINGS_KEYS } else emptyMap(),
        cause = knownCause,
        summary = if (knownCause == null) chain.lastOrNull()?.let(::systemSummary) else null)
}

/** The error and its causes, outermost first; bounded, and safe for a chain that loops. */
private fun causeChain(error: Throwable?): List<Throwable> {
    val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
    return generateSequence(error) { it.cause }.takeWhile { seen.add(it) }.take(5).toList()
}

/** Causes any operation can have. The specific errno is checked before the exception wrapping it. */
private fun generalCause(chain: List<Throwable>): IssueCause? {
    val errors = chain.filterIsInstance<ErrnoException>().map { it.errno }
    return when {
        OsConstants.ENOSPC in errors -> IssueCause.STORAGE_FULL
        OsConstants.EACCES in errors || chain.any { it is SecurityException } -> IssueCause.PERMISSION_DENIED
        chain.any { it is FileNotFoundException } -> IssueCause.FILE_MISSING
        chain.any { it is TimeoutCancellationException } -> IssueCause.TIMED_OUT
        else -> null
    }
}

private fun systemSummary(error: Throwable): String =
    (error.javaClass.simpleName + error.message?.let { ": " + redact(it) }.orEmpty()).take(200)

internal fun redact(message: String): String = SENSITIVE_TEXT.replace(message, "<redacted>")

private val SENSITIVE_TEXT = Regex("""(content|file)://\S+|/(storage|sdcard|data|mnt)/\S*""")
private val CONTEXT_KEYS = setOf("cameraId", "fps", "resolution", "encoding", "bitDepth", "videoCodec",
    "recording", "platformCode", "recovery", "destination", "query", "stabilization", "fields",
    "aspectRatio", "manualFps", "previewFrameRate", "previewDynamicRange")
