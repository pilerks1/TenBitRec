package com.pilerks1.tenbitrec.ui.camera.controls

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.camera.processing.RawModeSupport
import com.pilerks1.tenbitrec.ui.camera.layout.AxisSpec
import com.pilerks1.tenbitrec.ui.camera.layout.AxisStack
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiEvent
import com.pilerks1.tenbitrec.ui.camera.state.CameraUiState
import com.pilerks1.tenbitrec.ui.style.AppColors
import com.pilerks1.tenbitrec.ui.style.CameraDimensions

/** Camera buttons use their visible bounds for both layout and touch input. */
@Composable
internal fun CameraControlTouchTargets(content: @Composable () -> Unit) {
    val configuration = LocalViewConfiguration.current
    val buttonConfiguration = remember(configuration) {
        object : ViewConfiguration by configuration {
            override val minimumTouchTargetSize = DpSize.Zero
        }
    }
    CompositionLocalProvider(
        LocalViewConfiguration provides buttonConfiguration,
        LocalMinimumInteractiveComponentSize provides 0.dp,
        content = content
    )
}

/** The camera's main buttons, with the size each takes along the control axis. */
enum class PrimaryAction(val sizeDp: Float) {
    SETTINGS(CameraDimensions.SECONDARY_ACTION_DP),
    PAUSE(CameraDimensions.SECONDARY_ACTION_DP),
    RECORD(CameraDimensions.RECORD_BUTTON_DP),
    PHOTO(CameraDimensions.RECORD_BUTTON_DP),
    CAPTURE_MODE(CameraDimensions.SECONDARY_ACTION_DP)
}

/** The visible buttons, left to right in portrait and bottom to top in landscape. */
internal fun CameraUiState.primaryActions(): List<PrimaryAction> = when {
    isRecording -> listOf(PrimaryAction.PAUSE, PrimaryAction.RECORD)
    captureMode == CaptureMode.RAW ->
        listOf(PrimaryAction.SETTINGS, PrimaryAction.RECORD, PrimaryAction.PHOTO, PrimaryAction.CAPTURE_MODE)
    isRawModeOffered -> listOf(PrimaryAction.SETTINGS, PrimaryAction.RECORD, PrimaryAction.CAPTURE_MODE)
    else -> listOf(PrimaryAction.SETTINGS, PrimaryAction.RECORD)
}

@Composable
internal fun PrimaryCameraActions(
    state: CameraUiState,
    onEvent: (CameraUiEvent) -> Unit,
    axis: AxisSpec,
    modifier: Modifier = Modifier
) {
    val actions = state.primaryActions()
    AxisStack(axis = axis, modifier = modifier) {
        (if (axis.usesVerticalTrack) actions.asReversed() else actions).forEach { action ->
            key(action) { PrimaryActionButton(action, state, onEvent) }
        }
    }
}

@Composable
private fun PrimaryActionButton(action: PrimaryAction, state: CameraUiState, onEvent: (CameraUiEvent) -> Unit) {
    when (action) {
        PrimaryAction.SETTINGS -> IconAction(
            icon = Icons.Filled.Settings,
            contentDescription = stringResource(R.string.ui_settings),
            sizeDp = action.sizeDp,
            onClick = { onEvent(CameraUiEvent.OpenSettings) }
        )
        PrimaryAction.PAUSE -> IconAction(
            icon = if (state.isPaused) Icons.Filled.PlayArrow else ImageVector.vectorResource(R.drawable.ic_pause),
            contentDescription = stringResource(if (state.isPaused) R.string.ui_play else R.string.ui_pause),
            sizeDp = action.sizeDp,
            onClick = { onEvent(CameraUiEvent.TogglePause) }
        )
        PrimaryAction.RECORD -> IconAction(
            icon = ImageVector.vectorResource(
                if (state.isRecording) R.drawable.ic_stop else R.drawable.ic_radio_button_checked
            ),
            contentDescription = stringResource(if (state.isRecording) R.string.ui_stop else R.string.ui_record),
            tint = if (state.isRecording) MaterialTheme.colorScheme.onSurface else AppColors.Status.critical,
            sizeDp = action.sizeDp,
            enabled = state.canRecord,
            onClick = { onEvent(CameraUiEvent.ToggleRecording) }
        )
        PrimaryAction.PHOTO -> IconAction(
            icon = ImageVector.vectorResource(R.drawable.ic_circle),
            contentDescription = stringResource(R.string.ui_take_photo),
            sizeDp = action.sizeDp,
            enabled = state.canTakePhoto,
            onClick = { onEvent(CameraUiEvent.TakePhoto) }
        )
        PrimaryAction.CAPTURE_MODE -> {
            val context = LocalContext.current
            val unavailable = (state.rawModeSupport as? RawModeSupport.Unavailable)?.let { stringResource(it.message) }
            CaptureModeAction(
                isRaw = state.captureMode == CaptureMode.RAW,
                isAvailable = state.rawCamera != null,
                sizeDp = action.sizeDp,
                onClick = {
                    if (unavailable != null) Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show()
                    else onEvent(CameraUiEvent.ToggleCaptureMode)
                }
            )
        }
    }
}

private val RawModeSupport.Unavailable.message: Int
    get() = when (this) {
        RawModeSupport.Unavailable.NOT_ARM64 -> R.string.ui_raw_needs_arm64
        RawModeSupport.Unavailable.NO_BACK_CAMERA -> R.string.ui_raw_needs_back_camera
        RawModeSupport.Unavailable.NO_RAW_STREAM -> R.string.ui_raw_needs_raw_stream
        RawModeSupport.Unavailable.NO_PHOTO_ENCODER -> R.string.ui_raw_needs_photo_encoder
        RawModeSupport.Unavailable.NO_GPU -> R.string.ui_raw_needs_gpu
    }

/** Named after the mode it switches to, in the control rail's text style. Grayed, it still says why. */
@Composable
private fun CaptureModeAction(isRaw: Boolean, isAvailable: Boolean, sizeDp: Float, onClick: () -> Unit) {
    val description = stringResource(if (isRaw) R.string.ui_switch_to_camerax else R.string.ui_switch_to_raw)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(sizeDp.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick { onClick(); true }
            }
    ) {
        Text(
            text = stringResource(if (isRaw) R.string.ui_cax else R.string.ui_raw),
            color = if (isAvailable) MaterialTheme.colorScheme.onSurface else ControlStage.UNAVAILABLE.contentColor,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            softWrap = false,
            // Large font sizes may extend past the button instead of being cut off.
            modifier = Modifier.wrapContentSize(unbounded = true)
        )
    }
}

@Composable
private fun IconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    sizeDp: Float,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(sizeDp.dp)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else ControlStage.UNAVAILABLE.contentColor,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
fun ManualResetButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f),
                shape = MaterialTheme.shapes.extraSmall
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(R.string.ui_rst),
            color = ControlStage.ON.contentColor,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center
        )
    }
}
