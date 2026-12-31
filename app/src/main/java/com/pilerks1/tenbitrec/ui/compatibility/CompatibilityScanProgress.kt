package com.pilerks1.tenbitrec.ui.compatibility

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityState
import com.pilerks1.tenbitrec.ui.style.CompatibilityDimensions
import kotlinx.coroutines.flow.StateFlow

/** Covers the camera during a required scan. It has no buttons, and back or outside taps don't close it. */
@Composable
internal fun RequiredScanDialog(compatibility: StateFlow<CompatibilityState>) {
    val state by compatibility.collectAsStateWithLifecycle()
    if (!state.isRequiredScan) return
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.ui_first_compatibility_check))
                Spacer(Modifier.height(CompatibilityDimensions.loadingGap))
                CompatibilityScanProgress(state)
            }
        },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    )
}

/** The scan's current part and its count. Only the moment before the first count has none. */
@Composable
internal fun ColumnScope.CompatibilityScanProgress(state: CompatibilityState) {
    val report = state.report
    Text(stringResource(if (report == null) R.string.ui_capabilities else R.string.ui_combinations))
    Spacer(Modifier.height(CompatibilityDimensions.loadingGap))
    when {
        report != null -> Progress(report.combinations.size, report.total)
        state.capabilities != null -> Progress(state.capabilities.done, state.capabilities.total)
        else -> CircularProgressIndicator()
    }
}

@Composable
private fun Progress(done: Int, total: Int) {
    LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
    Text("$done / $total", Modifier.padding(top = CompatibilityDimensions.progressTopPadding))
}
