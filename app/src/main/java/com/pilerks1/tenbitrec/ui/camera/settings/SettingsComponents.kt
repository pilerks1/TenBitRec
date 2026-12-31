package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.ui.ChoiceDropdown
import com.pilerks1.tenbitrec.ui.style.HeadingDimensions
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions
import com.pilerks1.tenbitrec.ui.style.disabledContent

/** One settings page's scrolling content. */
@Composable
internal fun SettingsPageColumn(content: @Composable ColumnScope.() -> Unit) = Column(
    modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = SettingsDimensions.screenPadding)
        .padding(top = HeadingDimensions.contentGap, bottom = SettingsDimensions.screenPadding),
    content = content
)

/** Opens the screens that cover every mode. */
@Composable
internal fun SettingsNavigationButtons(onNavigateToCompatibility: () -> Unit, onShowDiagnostics: () -> Unit) {
    Spacer(Modifier.height(SettingsDimensions.navigationGap))
    OutlinedButton(onClick = onNavigateToCompatibility, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.ui_check_device_compatibility))
    }
    OutlinedButton(onClick = onShowDiagnostics, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.diagnostics_title))
    }
}

/** Primary-colored title shown above each settings section. */
@Composable
fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = SettingsDimensions.sectionTitleBottomPadding)
    )
}

@Composable
fun SectionDivider() {
    HorizontalDivider(modifier = Modifier.padding(vertical = SettingsDimensions.dividerVerticalPadding))
}

/** [showOffColors] keeps a switch tappable in either position but draws it in the off colors. */
@Composable
fun HdrSettingsSwitchRow(
    label: String,
    description: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    showOffColors: Boolean = false
) {
    val colors = SwitchDefaults.colors()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.disabledContent)
            if (description != null) {
                Text(text = description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = if (!showOffColors) colors else colors.copy(
                checkedThumbColor = colors.uncheckedThumbColor,
                checkedTrackColor = colors.uncheckedTrackColor,
                checkedBorderColor = colors.uncheckedBorderColor,
                checkedIconColor = colors.uncheckedIconColor
            )
        )
    }
}

/**
 * A switch that turns a setting on and a dropdown for how it works, disabled while it's off. A null
 * [checked] leaves the switch out: the setting is always on. Choices that aren't [isSelectable] are grayed.
 */
@Composable
internal fun <T> SwitchChoiceRow(
    label: String,
    checked: Boolean?,
    onCheckedChange: (Boolean) -> Unit,
    value: String,
    choices: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    description: String? = null,
    enabled: Boolean = true,
    isSelectable: (T) -> Boolean = { true },
    switchDescription: String = label,
    dropdownDescription: String = label
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SettingsDimensions.rowGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.disabledContent)
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.disabledContent)
            }
        }
        if (checked != null) Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = switchDescription }
        )
        ChoiceDropdown(
            value = value,
            choices = choices,
            onSelect = onSelect,
            modifier = Modifier.semantics { contentDescription = dropdownDescription },
            enabled = enabled && checked != false,
            isSelectable = isSelectable
        )
    }
}

/**
 * Label above a Material 3 slider with its live value on the right; [progress] is normalized 0..1.
 * [marks] are detent progress fractions drawn as decorative dots on the track (no semantics).
 */
@Composable
fun HdrSettingsSliderRow(
    label: String,
    valueText: String,
    progress: Float,
    onProgressChange: (Float) -> Unit,
    marks: List<Float> = emptyList(),
    enabled: Boolean = true
) {
    // The setting owns the value; the state only mirrors it so drags keep their gesture.
    val sliderState = remember { SliderState(progress) }
    SideEffect { sliderState.value = progress }
    val interactionSource = remember { MutableInteractionSource() }
    val colors = SliderDefaults.colors()
    val textColor = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.disabledContent
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = label, color = textColor)
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Slider(
                state = sliderState,
                onValueChange = onProgressChange,
                enabled = enabled,
                interactionSource = interactionSource,
                thumb = {
                    SliderDefaults.Thumb(
                        interactionSource = interactionSource,
                        enabled = enabled,
                        thumbSize = SettingsDimensions.sliderThumbSize
                    )
                },
                track = { state ->
                    SliderDefaults.Track(
                        sliderState = state,
                        colors = colors,
                        enabled = enabled,
                        // The end is a hard stop; only detent marks get dots.
                        drawStopIndicator = null,
                        modifier = Modifier.drawWithContent {
                            drawContent()
                            val radius = SettingsDimensions.sliderMarkSize.toPx() / 2
                            marks.forEach { mark ->
                                val color = if (mark <= state.value) colors.activeTickColor
                                else colors.inactiveTickColor
                                drawCircle(color, radius, Offset(mark * size.width, center.y))
                            }
                        }
                    )
                },
                // Inset from the screen edge so the low end stays easy to reach.
                modifier = Modifier
                    .weight(1f)
                    .padding(start = SettingsDimensions.sliderStartInset)
            )
            Text(
                text = valueText,
                color = textColor,
                textAlign = TextAlign.End,
                modifier = Modifier.width(SettingsDimensions.sliderValueWidth)
            )
        }
    }
}
