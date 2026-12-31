package com.pilerks1.tenbitrec.ui.camera.settings

import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiEvent
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiState
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions

/** How the app itself looks on this phone, whichever mode is active. Never stored in presets. */
@Composable
internal fun DisplaySettingsSection(state: CameraUiState, onEvent: (CameraUiEvent) -> Unit) {
    SectionTitle(stringResource(R.string.ui_display))
    HdrSettingsSwitchRow(
        label = stringResource(R.string.ui_respect_display_cutouts),
        description = stringResource(R.string.ui_prevents_selfie_camera_from_blocking_preview_elements),
        checked = state.isRespectDisplayCutoutsEnabled,
        onCheckedChange = { onEvent(CameraUiEvent.SetRespectDisplayCutouts(it)) }
    )

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        Spacer(Modifier.height(SettingsDimensions.sectionSpacing))
        HdrSettingsSwitchRow(
            label = stringResource(R.string.ui_force_display_sdr),
            description = stringResource(R.string.ui_limits_display_brightness),
            checked = state.isForceDisplaySdrEnabled,
            onCheckedChange = { onEvent(CameraUiEvent.SetForceDisplaySdr(it)) }
        )
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Spacer(Modifier.height(SettingsDimensions.sectionSpacing))
        HdrSettingsSwitchRow(
            label = stringResource(R.string.ui_dynamic_color),
            description = stringResource(R.string.ui_use_colors_from_your_wallpaper),
            checked = state.useDynamicColor,
            onCheckedChange = { onEvent(CameraUiEvent.SetUseDynamicColor(it)) }
        )
    }
}
