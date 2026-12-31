package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.RawCaptureType
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Photo and Video buttons that pick which of RAW mode's own settings are shown. [position] is the
 * pages' scroll position, from 0 for the first type, and the highlight follows it through taps and swipes.
 */
@Composable
internal fun CaptureTypeSelector(
    selected: RawCaptureType,
    position: () -> Float,
    onSelect: (RawCaptureType) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(modifier = modifier, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
        // Read while drawing and placing only, so a swipe doesn't recompose the page.
        Box(
            Modifier
                .offset { IntOffset((position() * SettingsDimensions.captureTypeItemWidth.toPx()).roundToInt(), 0) }
                .size(SettingsDimensions.captureTypeItemWidth, SettingsDimensions.captureTypeItemHeight)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
        )
        Row(Modifier.selectableGroup()) {
            RawCaptureType.entries.forEach { type ->
                val isSelected = type == selected
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(SettingsDimensions.captureTypeItemWidth, SettingsDimensions.captureTypeItemHeight)
                        .clip(CircleShape)
                        .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(type) })
                ) {
                    val selectedColor = MaterialTheme.colorScheme.onPrimary
                    val unselectedColor = MaterialTheme.colorScheme.onSurface
                    BasicText(
                        text = stringResource(if (type == RawCaptureType.PHOTO) R.string.ui_photo else R.string.ui_video),
                        style = MaterialTheme.typography.labelLarge,
                        color = {
                            lerp(selectedColor, unselectedColor, abs(position() - type.ordinal).coerceAtMost(1f))
                        }
                    )
                }
            }
        }
    }
}
