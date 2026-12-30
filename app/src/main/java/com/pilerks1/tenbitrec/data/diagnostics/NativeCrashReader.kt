package com.pilerks1.tenbitrec.data.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.pilerks1.tenbitrec.data.storage.PrivateDocumentStore
import org.json.JSONObject
import java.util.UUID

/**
 * The latest crash in native code since the last start, which the Kotlin crash handler never sees. Android
 * keeps old exits, so the time of the last one handled is saved, apart from the history the user can clear.
 */
internal suspend fun takeNativeCrash(context: Context, store: PrivateDocumentStore): IssueRecord? {
    val crash = context.getSystemService(ActivityManager::class.java)
        .getHistoricalProcessExitReasons(null, 0, 0)
        .filter { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE }
        .maxByOrNull { it.timestamp } ?: return null
    val handled = store.read(HANDLED_ID)?.let { JSONObject(it).getLong("time") } ?: 0
    if (crash.timestamp <= handled) return null
    store.write(HANDLED_ID, JSONObject().put("time", crash.timestamp).toString())
    val summary = "Native crash, signal ${crash.status}"
    return IssueRecord(UUID.randomUUID().toString(), IssueCode.CRASH, crash.timestamp, "nativeCrash",
        buildString {
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})")
            appendLine(summary)
            crash.description?.let { appendLine(redact(it)) }
        },
        summary = summary)
}

private const val HANDLED_ID = "native-crash"
