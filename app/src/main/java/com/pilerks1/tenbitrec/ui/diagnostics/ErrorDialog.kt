package com.pilerks1.tenbitrec.ui.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityAdvice
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityState
import com.pilerks1.tenbitrec.data.compatibility.SuggestedSetting
import com.pilerks1.tenbitrec.data.compatibility.adviceFor
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCause
import com.pilerks1.tenbitrec.data.diagnostics.IssueRecord
import com.pilerks1.tenbitrec.data.diagnostics.videoCodecLabel
import com.pilerks1.tenbitrec.ui.style.DiagnosticsDimensions
import kotlinx.coroutines.flow.StateFlow

/** One issue with its cause and advice. A null action hides its button. */
@Composable
internal fun ErrorDialog(
    issue: IssueRecord,
    reporter: ErrorReporter,
    compatibility: StateFlow<CompatibilityState>,
    onDismiss: () -> Unit,
    onShowHistory: (() -> Unit)?,
    onOpenCompatibility: (() -> Unit)?
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var expanded by remember(issue.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.diagnostics_issue)) },
        text = {
            Column(Modifier.heightIn(max = DiagnosticsDimensions.detailsMaxHeight).verticalScroll(rememberScrollState())) {
                val sectionModifier = Modifier.padding(top = DiagnosticsDimensions.settingsTopPadding)
                Text(stringResource(issue.code.message))
                reporter.causeText(issue)?.let { Text(it, sectionModifier) }
                reporter.settingsSummary(issue)?.let { Text(it, sectionModifier) }
                if (issue.cause == IssueCause.SETTINGS_REJECTED) {
                    CompatibilityAdviceText(issue, compatibility, sectionModifier)
                    onOpenCompatibility?.let { open ->
                        TextButton(onClick = open) { Text(stringResource(R.string.ui_check_device_compatibility)) }
                    }
                }
                TextButton(onClick = { expanded = !expanded }) { Text(stringResource(R.string.diagnostics_details)) }
                if (expanded) SelectionContainer { Text(reporter.export(issue), style = MaterialTheme.typography.bodySmall) }
                onShowHistory?.let { show -> TextButton(onClick = show) { Text(stringResource(R.string.diagnostics_title)) } }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                    ClipData.newPlainText(resources.getString(R.string.diagnostics_title), reporter.export(issue))
                )
            }) {
                Text(stringResource(R.string.diagnostics_copy))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.diagnostics_dismiss)) } }
    )
}

/** Follows the shared report, so advice appears when a scan that was still running finishes. */
@Composable
private fun CompatibilityAdviceText(issue: IssueRecord, compatibility: StateFlow<CompatibilityState>, modifier: Modifier) {
    val state by compatibility.collectAsStateWithLifecycle()
    val report = state.report.takeIf { state.ready }
    val advice = remember(issue.id, report) { report?.adviceFor(issue) } ?: return
    Column(modifier) {
        when (advice) {
            is CompatibilityAdvice.Change -> {
                Text(stringResource(R.string.advice_settings_that_work))
                advice.settings.forEach { Text(stringResource(R.string.advice_item, label(it))) }
            }
            CompatibilityAdvice.NoSingleChange -> Text(stringResource(R.string.advice_no_single_change))
            is CompatibilityAdvice.ListedAsWorking -> {
                Text(stringResource(R.string.advice_listed_as_working))
                if (advice.hasPreviewOptions) Text(stringResource(R.string.advice_preview_auto))
            }
        }
    }
}

@Composable
private fun label(setting: SuggestedSetting): String = when (setting) {
    is SuggestedSetting.Stabilization -> stringResource(R.string.advice_stabilization,
        stringResource(if (setting.enabled) R.string.diagnostics_on else R.string.diagnostics_off))
    is SuggestedSetting.RecordingResolution -> setting.value.qualityName
    is SuggestedSetting.FrameRate -> stringResource(R.string.advice_frame_rate, setting.fps)
    is SuggestedSetting.AspectRatio -> setting.value.displayLabel
    is SuggestedSetting.Codec -> stringResource(R.string.advice_codec,
        setting.mimeType?.let(::videoCodecLabel) ?: stringResource(R.string.ui_auto))
    is SuggestedSetting.Color -> stringResource(R.string.advice_color, setting.value.bitDepth, setting.value.encoding.displayName)
}
