package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.GammaCurve
import com.pilerks1.tenbitrec.camera.model.GammaMode
import com.pilerks1.tenbitrec.camera.model.GammaPreset
import com.pilerks1.tenbitrec.camera.model.GammaSettings
import com.pilerks1.tenbitrec.camera.model.PqReferenceOotf
import com.pilerks1.tenbitrec.ui.ChoiceRow
import com.pilerks1.tenbitrec.ui.camera.controls.slider.SliderScale
import com.pilerks1.tenbitrec.ui.camera.controls.slider.logarithmicScale
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions
import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun GammaSettingsSection(settings: GammaSettings, modes: List<GammaMode>, onChange: (GammaSettings) -> Unit) {
    SectionTitle(stringResource(R.string.ui_gamma))
    val mode = settings.supportedMode(modes) ?: GammaMode.AUTO
    ChoiceRow(
        label = stringResource(R.string.ui_mode),
        value = mode.displayName,
        choices = modes.map { it to it.displayName },
        onSelect = { onChange(settings.copy(mode = it)) },
        enabled = modes.isNotEmpty()
    )
    val activeSettings = settings.copy(mode = mode)
    when (mode) {
        GammaMode.GAMMA_VALUE -> {
            Spacer(Modifier.height(SettingsDimensions.smallGap))
            GammaValueRow(settings.value) { onChange(activeSettings.copy(value = it)) }
        }
        GammaMode.CONTRAST_CURVE -> {
            Spacer(Modifier.height(SettingsDimensions.smallGap))
            ChoiceRow(
                label = stringResource(R.string.ui_gamma_curve),
                value = settings.curve.displayName,
                choices = GammaCurve.entries.map { it to it.displayName },
                onSelect = { curve ->
                    // A new curve starts at its own grey default.
                    if (curve != settings.curve) {
                        onChange(activeSettings.copy(curve = curve, aeGreyPoint = curve.defaultAeGreyPoint))
                    }
                }
            )
            ContrastCurveControls(activeSettings, onChange)
        }
        GammaMode.PRESET_CURVE -> {
            Spacer(Modifier.height(SettingsDimensions.smallGap))
            ChoiceRow(
                label = stringResource(R.string.ui_preset_curve),
                value = settings.preset.displayName,
                choices = GammaPreset.entries.map { it to it.displayName },
                onSelect = { onChange(activeSettings.copy(preset = it)) }
            )
        }
        GammaMode.AUTO, GammaMode.FAST, GammaMode.HIGH_QUALITY -> Unit
    }
}

/** Log-scale sliders; values are rounded (3 significant figures / whole nits) and kept in range. */
private val aeGreyScale = logarithmicScale(
    lower = GammaSettings.AE_GREY_RANGE.start.toDouble(),
    upper = GammaSettings.AE_GREY_RANGE.endInclusive.toDouble(),
    reference = GammaSettings.AE_GREY_RANGE.start.toDouble(),
    decode = { BigDecimal(it).round(MathContext(3)).toFloat().coerceIn(GammaSettings.AE_GREY_RANGE) },
    encode = Float::toDouble,
    format = ::formatPercent
)

/** Drags within this slider fraction of a detent snap to it (about ±4.7% on grey, e.g. 4.23%–4.64%, and ±4.4% on max brightness). */
private const val DETENT_PROGRESS = 0.011f

/**
 * BT.2408 reference white, VESA DisplayHDR 400/600, and common mastering peaks up to the PQ ceiling.
 * 203 and 10,000 sit on the slider ends, so [innerDetents] drops them.
 */
private val MAX_BRIGHTNESS_DETENTS = listOf(203, 400, 600, 1000, 2000, 4000, 10_000)

private val maxBrightnessScale = logarithmicScale(
    lower = GammaSettings.MAX_BRIGHTNESS_RANGE.first.toDouble(),
    upper = GammaSettings.MAX_BRIGHTNESS_RANGE.last.toDouble(),
    reference = GammaSettings.MAX_BRIGHTNESS_RANGE.first.toDouble(),
    decode = { it.roundToInt().coerceIn(GammaSettings.MAX_BRIGHTNESS_RANGE) },
    encode = Int::toDouble,
    format = Int::toString
)

/** Grey point as a percentage with 3 significant figures, e.g. 4.77, 12.3, 1.00. */
private fun formatPercent(fraction: Float): String = String.format(Locale.ROOT, "%.3g", fraction * 100f)

/** Detents away from the slider ends; the ends are already hard stops, so snapping there only gets in the way. */
private fun <T : Any> SliderScale<T>.innerDetents(detents: List<T>): List<T> =
    detents.filter { progress(it) in DETENT_PROGRESS..(1f - DETENT_PROGRESS) }

/** The nearest inner detent within [DETENT_PROGRESS] of [progress], otherwise the slider value. */
private fun <T : Any> SliderScale<T>.snappedValue(progress: Float, detents: List<T>): T =
    innerDetents(detents).minByOrNull { abs(progress - progress(it)) }
        ?.takeIf { abs(progress - progress(it)) < DETENT_PROGRESS } ?: value(progress)

private fun <T : Any> SliderScale<T>.marks(detents: List<T>): List<Float> = innerDetents(detents).map(::progress)

/** PQ snaps to the grey that lands sensor clip on max brightness; other curves to their default. */
private fun greyDetent(settings: GammaSettings): Float =
    if (settings.curve == GammaCurve.PQ) {
        PqReferenceOotf.idealGreyPoint(settings.maxBrightnessNits.toDouble()).toFloat()
    } else settings.curve.defaultAeGreyPoint

@Composable
private fun ContrastCurveControls(settings: GammaSettings, onChange: (GammaSettings) -> Unit) {
    CurveLevelSliders(settings, onChange)
    Spacer(Modifier.height(SettingsDimensions.smallGap))
    HdrSettingsSwitchRow(
        label = stringResource(R.string.ui_skew_tonemap_points),
        description = stringResource(R.string.ui_skew_tonemap_points_description),
        checked = settings.isSkewTonemapPointsEnabled,
        onCheckedChange = { onChange(settings.copy(isSkewTonemapPointsEnabled = it)) }
    )
    if (settings.curve == GammaCurve.PQ) {
        Spacer(Modifier.height(SettingsDimensions.smallGap))
        HdrSettingsSwitchRow(
            label = stringResource(R.string.ui_use_bt2390),
            description = stringResource(R.string.ui_use_bt2390_description),
            checked = settings.isBt2390Enabled,
            onCheckedChange = { onChange(settings.copy(isBt2390Enabled = it)) }
        )
    }
}

/** The curve's grey point, and max brightness for PQ. */
@Composable
internal fun CurveLevelSliders(settings: GammaSettings, onChange: (GammaSettings) -> Unit) {
    val greyDetents = listOf(greyDetent(settings))
    Spacer(Modifier.height(SettingsDimensions.smallGap))
    HdrSettingsSliderRow(
        label = stringResource(R.string.ui_ae_grey_point),
        valueText = stringResource(R.string.ui_percent_format, formatPercent(settings.aeGreyPoint)),
        progress = aeGreyScale.progress(settings.aeGreyPoint),
        onProgressChange = {
            onChange(settings.copy(aeGreyPoint = aeGreyScale.snappedValue(it, greyDetents)))
        },
        marks = aeGreyScale.marks(greyDetents)
    )
    if (settings.curve == GammaCurve.PQ) {
        Spacer(Modifier.height(SettingsDimensions.smallGap))
        HdrSettingsSliderRow(
            label = stringResource(R.string.ui_max_brightness),
            valueText = stringResource(R.string.ui_nits_format, settings.maxBrightnessNits.toString()),
            progress = maxBrightnessScale.progress(settings.maxBrightnessNits),
            onProgressChange = {
                onChange(settings.copy(maxBrightnessNits = maxBrightnessScale.snappedValue(it, MAX_BRIGHTNESS_DETENTS)))
            },
            marks = maxBrightnessScale.marks(MAX_BRIGHTNESS_DETENTS)
        )
    }
}

private fun validGamma(text: String): Float? = text.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }

/**
 * The text is a local draft so it can be cleared or hold intermediate input such as "0.".
 * Only valid drafts update the setting; an invalid draft reverts to the setting on focus loss.
 */
@Composable
private fun GammaValueRow(value: Float, onChange: (Float) -> Unit) {
    val focusManager = LocalFocusManager.current
    var text by remember { mutableStateOf(value.toString()) }
    LaunchedEffect(value) {
        if (validGamma(text) != value) text = value.toString()
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.ui_gamma_value), modifier = Modifier.weight(1f))
        OutlinedTextField(
            value = text,
            onValueChange = { input ->
                if (input.all { it.isDigit() || it == '.' }) {
                    text = input
                    validGamma(input)?.let(onChange)
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            textStyle = LocalTextStyle.current.copy(textAlign = TextAlign.End),
            singleLine = true,
            modifier = Modifier
                .width(SettingsDimensions.inputWidth)
                .onFocusChanged { if (!it.isFocused && validGamma(text) == null) text = value.toString() }
        )
    }
}
