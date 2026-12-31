package com.pilerks1.tenbitrec.data.compatibility

import android.util.Range
import android.util.Size
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import kotlinx.coroutines.CancellationException
import java.util.Locale
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

internal val FIELD_VALUE = listOf("Field", "Value")

/** A two-column table. A null value is one the phone doesn't report. */
internal fun fields(title: String, vararg rows: Pair<String, Any?>) = fields(title, rows.toList())

internal fun fields(title: String, rows: List<Pair<String, Any?>>) = CompatibilityTable(title, FIELD_VALUE,
    rows.map { (field, value) -> listOf(field, value.orNotReported()) })

internal fun Any?.orNotReported(): String = this?.toString()?.ifEmpty { "—" } ?: S.NOT_REPORTED.label

internal fun support(value: Boolean?): String? = value?.let { if (it) S.SUPPORTED.label else S.UNSUPPORTED.label }

internal fun yesNo(value: Boolean?): String? = value?.let { if (it) "Yes" else "No" }

internal fun Size.label() = "$width × $height"

internal fun Range<*>.label() = "$lower to $upper"

internal fun decimals(value: Number, digits: Int = 1): String = String.format(Locale.US, "%.${digits}f", value.toDouble())

internal fun bytes(value: Long): String = when {
    value < 0 -> "Unlimited" // an unsigned 64-bit value past Long.MAX_VALUE
    value >= 1L shl 30 -> "${decimals(value / (1L shl 30).toDouble())} GB"
    value >= 1L shl 20 -> "${value shr 20} MB"
    value >= 1L shl 10 -> "${value shr 10} KB"
    else -> "$value B"
}

/** One query. A phone that fails it loses only that value, and the failure goes to the error history. */
internal inline fun <T> ErrorReporter.query(source: String, block: () -> T): T? = try {
    block()
} catch (error: Exception) {
    if (error is CancellationException) throw error
    report(IssueCode.CAPABILITY_QUERY, "compatibilityQuery", error, mapOf("query" to source), notify = false)
    null
}
