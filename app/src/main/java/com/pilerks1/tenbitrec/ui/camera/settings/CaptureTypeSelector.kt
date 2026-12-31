package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.RawCaptureType
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions

/** The Photo and Video buttons that pick which of RAW mode's own settings are shown. */
@Composable
internal fun CaptureTypeSelector(
    selected: RawCaptureType,
    onSelect: (RawCaptureType) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(modifier = modifier, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.selectableGroup()) {
            RawCaptureType.entries.forEach { type ->
                val isSelected = type == selected
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .height(SettingsDimensions.captureTypeItemHeight)
                        .widthIn(min = SettingsDimensions.captureTypeItemMinWidth)
                        .clip(CircleShape)
                        .then(if (isSelected) Modifier.background(MaterialTheme.colorScheme.primary) else Modifier)
                        .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(type) })
                ) {
                    Text(
                        text = stringResource(if (type == RawCaptureType.PHOTO) R.string.ui_photo else R.string.ui_video),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
