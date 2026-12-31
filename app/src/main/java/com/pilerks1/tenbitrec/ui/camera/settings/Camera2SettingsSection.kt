package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.Camera2Control
import com.pilerks1.tenbitrec.camera.model.Camera2ModeCapabilities
import com.pilerks1.tenbitrec.camera.model.Camera2ModeOverride
import com.pilerks1.tenbitrec.camera.model.Camera2Settings
import com.pilerks1.tenbitrec.camera.model.modeName
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions

@Composable
fun Camera2SettingsSection(
    settings: Camera2Settings,
    capabilities: Camera2ModeCapabilities?,
    isManualFocus: Boolean,
    onOverrideEnabledChange: (Camera2Control, Boolean) -> Unit,
    onModeChange: (Camera2Control, Int) -> Unit,
    isExtendManualRangesEnabled: Boolean,
    onExtendManualRangesChange: (Boolean) -> Unit,
    isWaitToLockAeEnabled: Boolean,
    onWaitToLockAeChange: (Boolean) -> Unit
) {
    SectionTitle(stringResource(R.string.ui_camera2))
    val modes = capabilities?.modes.orEmpty()
    Camera2Control.entries.forEach { control ->
        Spacer(Modifier.height(SettingsDimensions.controlSpacing))
        Camera2ModeRow(
            control = control,
            value = settings[control],
            modes = modes[control].orEmpty(),
            enabled = control != Camera2Control.CONTROL_AF_MODE || !isManualFocus,
            onEnabledChange = { onOverrideEnabledChange(control, it) },
            onModeChange = { onModeChange(control, it) }
        )
    }
    Spacer(Modifier.height(SettingsDimensions.sectionSpacing))
    HdrSettingsSwitchRow(
        label = stringResource(R.string.ui_extend_manual_ranges),
        description = stringResource(R.string.ui_accept_larger_ranges_for_manual_ss_and_iso),
        checked = isExtendManualRangesEnabled,
        onCheckedChange = onExtendManualRangesChange
    )
    Spacer(modifier = Modifier.height(SettingsDimensions.sectionSpacing))
    HdrSettingsSwitchRow(
        label = stringResource(R.string.ui_wait_to_lock_ae),
        checked = isWaitToLockAeEnabled,
        onCheckedChange = onWaitToLockAeChange
    )
}

@Composable
internal fun Camera2ModeRow(
    control: Camera2Control,
    value: Camera2ModeOverride,
    modes: List<Int>,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onModeChange: (Int) -> Unit,
    description: String? = control.description
) = SwitchChoiceRow(
    label = control.title,
    description = description,
    checked = value.enabled,
    onCheckedChange = onEnabledChange,
    value = value.mode?.let(control::modeName) ?: "—",
    choices = modes.map { it to control.modeName(it) },
    onSelect = onModeChange,
    enabled = enabled && modes.isNotEmpty(),
    switchDescription = "${control.title} override",
    dropdownDescription = "${control.title} mode"
)

internal val Camera2Control.description: String?
    get() = when (this) {
        Camera2Control.COLOR_CORRECTION_ABERRATION_MODE -> "Reduces colored fringes around edges"
        Camera2Control.CONTROL_AF_MODE -> "Autofocus priority"
        Camera2Control.DISTORTION_CORRECTION_MODE -> "Corrects lens distortion"
        Camera2Control.EDGE_MODE -> null
        Camera2Control.HOT_PIXEL_MODE -> "Corrects defective sensor pixels"
        Camera2Control.NOISE_REDUCTION_MODE -> null
        Camera2Control.SHADING_MODE -> "Corrects brightness falloff toward image corners"
    }
