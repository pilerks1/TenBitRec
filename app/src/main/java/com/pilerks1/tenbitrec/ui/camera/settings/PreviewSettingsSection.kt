package com.pilerks1.tenbitrec.ui.camera.settings

import android.util.Range
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange
import com.pilerks1.tenbitrec.camera.model.PreviewOptions
import com.pilerks1.tenbitrec.camera.model.PreviewSettings
import com.pilerks1.tenbitrec.camera.model.formatFpsRange
import com.pilerks1.tenbitrec.ui.ChoiceRow
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions

@Composable
fun PreviewSettingsSection(
    settings: PreviewSettings,
    options: PreviewOptions,
    onFrameRateChange: (Range<Int>?) -> Unit,
    onDynamicRangeChange: (PreviewDynamicRange?) -> Unit
) {
    SectionTitle(stringResource(R.string.ui_preview))

    ChoiceRow(
        label = stringResource(R.string.ui_frame_rate),
        value = settings.frameRate?.let(::frameRateLabel) ?: "Auto",
        choices = listOf(null to "Auto") + options.frameRates.map { it to frameRateLabel(it) },
        onSelect = onFrameRateChange
    )
    Spacer(Modifier.height(SettingsDimensions.controlSpacing))
    ChoiceRow(
        label = stringResource(R.string.ui_dynamic_range),
        value = settings.dynamicRange?.displayName ?: "Auto",
        choices = listOf(null to "Auto") + options.dynamicRanges.map { it to it.displayName },
        onSelect = onDynamicRangeChange
    )
}

internal fun frameRateLabel(range: Range<Int>): String = "${formatFpsRange(range.lower, range.upper)} FPS"
