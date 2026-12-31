package com.pilerks1.tenbitrec.ui

import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.view.doOnAttach
import com.pilerks1.tenbitrec.ui.style.SettingsDimensions
import com.pilerks1.tenbitrec.ui.style.disabledContent

/**
 * Labeled dropdown row shared by settings and the compatibility report. A choice that isn't
 * [isCompatible] is only grayed as a hint; one that isn't [isSelectable] can't be picked either.
 */
@Composable
fun <T> ChoiceRow(
    label: String,
    value: String,
    choices: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    isCompatible: (T) -> Boolean = { true },
    isSelectable: (T) -> Boolean = { true },
    enabled: Boolean = true
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SettingsDimensions.rowGap),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f),
            color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.disabledContent)
        ChoiceDropdown(value, choices, onSelect, enabled = enabled, isCompatible = isCompatible, isSelectable = isSelectable)
    }
}

@Composable
fun <T> ChoiceDropdown(
    value: String,
    choices: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isCompatible: (T) -> Boolean = { true },
    isSelectable: (T) -> Boolean = { true }
) {
    val available = enabled && choices.isNotEmpty()
    var expanded by remember(available, choices) { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val scrollbarColor = MaterialTheme.colorScheme.onSurface
    val wraps = value.contains(' ')
    Box(modifier) {
        Button(
            onClick = { expanded = true },
            enabled = available,
            modifier = if (wraps) Modifier.widthIn(max = SettingsDimensions.dropdownMaxWidth + SettingsDimensions.dropdownExtraWidth) else Modifier,
            contentPadding = PaddingValues(horizontal = SettingsDimensions.dropdownHorizontalPadding, vertical = SettingsDimensions.dropdownVerticalPadding),
            colors = surfaceButtonColors()
        ) {
            Text(value, modifier = if (wraps) Modifier.widthIn(max = SettingsDimensions.dropdownMaxWidth) else Modifier,
                textAlign = TextAlign.Center,
                softWrap = wraps, overflow = TextOverflow.Clip)
        }
        DropdownMenu(
            expanded = expanded && available,
            onDismissRequest = { expanded = false },
            scrollState = scrollState,
            modifier = Modifier.heightIn(max = SettingsDimensions.dropdownMaxHeight).drawWithContent {
                drawContent()
                if (scrollState.maxValue > 0) {
                    val inset = SettingsDimensions.scrollbarInset.toPx()
                    val trackHeight = (size.height - 2 * inset).coerceAtLeast(0f)
                    val viewportHeight = scrollState.viewportSize.toFloat()
                    val thumbHeight = (trackHeight * viewportHeight / (viewportHeight + scrollState.maxValue))
                        .coerceIn(SettingsDimensions.scrollbarMinThumbHeight.toPx().coerceAtMost(trackHeight), trackHeight)
                    val thumbTop = inset + (trackHeight - thumbHeight) * scrollState.value / scrollState.maxValue
                    val width = SettingsDimensions.scrollbarWidth.toPx()
                    val left = size.width - SettingsDimensions.scrollbarEdgeGap.toPx() - width
                    drawRoundRect(scrollbarColor.copy(alpha = 0.15f), Offset(left, inset),
                        Size(width, trackHeight), CornerRadius(width))
                    drawRoundRect(scrollbarColor.copy(alpha = 0.65f), Offset(left, thumbTop),
                        Size(width, thumbHeight), CornerRadius(width))
                }
            }
        ) {
            PopupSystemBarsHidden()
            choices.forEach { (choice, name) ->
                val nameWraps = name.contains(' ')
                val selectable = isSelectable(choice)
                DropdownMenuItem(
                    text = {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(name, modifier = if (nameWraps) Modifier.widthIn(max = SettingsDimensions.dropdownMaxWidth) else Modifier,
                                color = if (selectable && isCompatible(choice)) LocalContentColor.current else MaterialTheme.colorScheme.disabledContent,
                                textAlign = TextAlign.Center,
                                softWrap = nameWraps, overflow = TextOverflow.Clip)
                        }
                    },
                    enabled = selectable,
                    contentPadding = PaddingValues(horizontal = SettingsDimensions.dropdownHorizontalPadding),
                    onClick = {
                        expanded = false
                        onSelect(choice)
                    }
                )
            }
        }
    }
}

/**
 * The menu is its own focusable window; on large screens Android shows the system bars for it
 * unless that window also asks to hide them, matching SystemUiManagement on the host screen.
 */
@Composable
internal fun PopupSystemBarsHidden() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.doOnAttach { attached ->
            attached.windowInsetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.systemBars())
            }
        }
        onDispose { }
    }
}

/** Settings text buttons; matches the camera controls' On look (ControlStage.ON), with Material's default disabled look. */
@Composable
internal fun surfaceButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = MaterialTheme.colorScheme.surfaceVariant,
    contentColor = MaterialTheme.colorScheme.onSurface
)
