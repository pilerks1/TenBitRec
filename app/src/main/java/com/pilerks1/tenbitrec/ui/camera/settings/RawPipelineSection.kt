package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.BUILT_RAW_CURVES
import com.pilerks1.tenbitrec.camera.model.GammaCurve
import com.pilerks1.tenbitrec.camera.model.GammaSettings
import com.pilerks1.tenbitrec.camera.model.RawPipeline
import com.pilerks1.tenbitrec.camera.model.RawStep
import com.pilerks1.tenbitrec.camera.model.RawStepSection
import com.pilerks1.tenbitrec.ui.ChoiceRow
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions

/** One section's engine steps in pipeline order. Unbuilt steps and algorithms are grayed, never hidden. */
@Composable
internal fun RawPipelineSection(section: RawStepSection, pipeline: RawPipeline, onChange: (RawPipeline) -> Unit) {
    SectionTitle(stringResource(when (section) {
        RawStepSection.ALGORITHMS -> R.string.ui_algorithms
        RawStepSection.COLOR -> R.string.ui_color
    }))
    RawStep.entries.filter { it.section == section }.forEach { step ->
        Spacer(Modifier.height(SettingsDimensions.controlSpacing))
        val choice = pipeline[step]
        SwitchChoiceRow(
            label = step.title,
            checked = choice.enabled.takeUnless { step.isRequired },
            onCheckedChange = { onChange(pipeline.withStep(step, choice.copy(enabled = it))) },
            value = choice.algorithm.displayName,
            choices = step.algorithms.map { it to it.displayName },
            onSelect = { onChange(pipeline.withStep(step, choice.copy(algorithm = it))) },
            enabled = step.isAvailable,
            isSelectable = { it.isBuilt },
            dropdownDescription = "${step.title} algorithm"
        )
    }
    // The curve is the last step; it keeps its own levels, so it isn't a RawStep.
    if (section == RawStepSection.COLOR) RawCurveRows(pipeline.gamma) { onChange(pipeline.copy(gamma = it)) }
}

@Composable
private fun RawCurveRows(gamma: GammaSettings, onChange: (GammaSettings) -> Unit) {
    Spacer(Modifier.height(SettingsDimensions.controlSpacing))
    ChoiceRow(
        label = stringResource(R.string.ui_curve),
        value = gamma.curve.displayName,
        choices = GammaCurve.entries.map { it to it.displayName },
        // A new curve starts at its own grey default.
        onSelect = { if (it != gamma.curve) onChange(gamma.copy(curve = it, aeGreyPoint = it.defaultAeGreyPoint)) },
        isSelectable = { it in BUILT_RAW_CURVES }
    )
    CurveLevelSliders(gamma, onChange)
}
