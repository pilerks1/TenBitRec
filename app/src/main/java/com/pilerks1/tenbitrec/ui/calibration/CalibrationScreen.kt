package com.pilerks1.tenbitrec.ui.calibration

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.calibration.CalibrationProblem
import com.pilerks1.tenbitrec.data.calibration.DynamicRange
import com.pilerks1.tenbitrec.ui.camera.state.CalibrationStep
import com.pilerks1.tenbitrec.ui.style.CalibrationDimensions
import java.util.Locale

/** Guides the user through the sensor calibration. The camera's preview stays visible behind it, for aiming. */
@Composable
internal fun CalibrationScreen(step: CalibrationStep, onNext: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(
        // Nothing behind it can be touched.
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
            .pointerInput(Unit) { detectTapGestures { } }.safeDrawingPadding().padding(CalibrationDimensions.screenPadding),
        contentAlignment = Alignment.Center
    ) {
        Card(Modifier.widthIn(max = CalibrationDimensions.cardMaxWidth)) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(CalibrationDimensions.cardPadding),
                verticalArrangement = Arrangement.spacedBy(CalibrationDimensions.gap)
            ) {
                when (step) {
                    CalibrationStep.Intro -> Page(R.string.calibration_title, R.string.calibration_intro)
                    is CalibrationStep.CoverLens -> Page(R.string.calibration_cover_title, R.string.calibration_cover, step.problem)
                    is CalibrationStep.FaceWall -> Page(R.string.calibration_wall_title, R.string.calibration_wall, step.problem)
                    is CalibrationStep.Measuring -> {
                        Page(R.string.calibration_measuring_title,
                            if (step.isLensCovered) R.string.calibration_keep_covered else R.string.calibration_keep_still)
                        LinearProgressIndicator(progress = { step.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    is CalibrationStep.Done -> Results(step)
                }
                Buttons(step, onNext, onClose)
            }
        }
    }
}

@Composable
private fun ColumnScope.Page(@StringRes title: Int, @StringRes text: Int, problem: CalibrationProblem? = null) {
    Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
    problem?.let { Text(stringResource(it.message), color = MaterialTheme.colorScheme.error) }
    Text(stringResource(text))
}

@Composable
private fun ColumnScope.Results(result: CalibrationStep.Done) {
    Page(R.string.calibration_done_title, R.string.calibration_done)
    Row { listOf(R.string.ui_iso, R.string.calibration_total, R.string.calibration_clean, R.string.calibration_above, R.string.calibration_below)
        .forEach { Cell(stringResource(it), isHeading = true) } }
    result.ranges.forEach { RangeRow(it) }
    Text(pluralStringResource(R.plurals.calibration_hot_pixels, result.hotPixels, result.hotPixels), style = MaterialTheme.typography.bodySmall)
    if (result.isRangeApproximate) Text(stringResource(R.string.calibration_approximate), style = MaterialTheme.typography.bodySmall)
    if (!result.isLinear) Text(stringResource(R.string.calibration_not_linear), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun RangeRow(range: DynamicRange) = Row {
    Cell(range.iso.toString())
    listOf(range.total, range.clean, range.aboveGrey, range.belowGrey).forEach { Cell("%.1f".format(Locale.US, it)) }
}

@Composable
private fun RowScope.Cell(text: String, isHeading: Boolean = false) = Text(
    text, Modifier.weight(1f), textAlign = TextAlign.End, softWrap = false,
    style = if (isHeading) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium
)

@Composable
private fun Buttons(step: CalibrationStep, onNext: () -> Unit, onClose: () -> Unit) {
    val next = when (step) {
        CalibrationStep.Intro -> R.string.calibration_continue
        is CalibrationStep.CoverLens, is CalibrationStep.FaceWall -> R.string.calibration_start
        is CalibrationStep.Measuring -> null
        is CalibrationStep.Done -> R.string.calibration_finish
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CalibrationDimensions.gap, Alignment.End)) {
        if (step !is CalibrationStep.Done) TextButton(onClick = onClose) {
            Text(stringResource(if (step == CalibrationStep.Intro) R.string.calibration_not_now else R.string.ui_cancel))
        }
        next?.let { Button(onClick = onNext) { Text(stringResource(it)) } }
    }
}

private val CalibrationProblem.message: Int
    get() = when (this) {
        CalibrationProblem.NOT_DARK -> R.string.calibration_not_dark
        CalibrationProblem.TOO_BRIGHT -> R.string.calibration_too_bright
        CalibrationProblem.TOO_DARK -> R.string.calibration_too_dark
        CalibrationProblem.UNEVEN -> R.string.calibration_uneven
        CalibrationProblem.UNSTEADY -> R.string.calibration_unsteady
        CalibrationProblem.FAILED -> R.string.calibration_failed
    }

private const val SCRIM_ALPHA = 0.5f
