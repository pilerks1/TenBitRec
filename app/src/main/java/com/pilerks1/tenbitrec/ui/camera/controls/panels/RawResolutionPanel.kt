package com.pilerks1.tenbitrec.ui.camera.controls.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.pilerks1.tenbitrec.camera.camera2.RawCamera
import com.pilerks1.tenbitrec.camera.camera2.RawFrameRates
import com.pilerks1.tenbitrec.camera.model.RecordingAspectRatio
import com.pilerks1.tenbitrec.ui.PopupSystemBarsHidden
import com.pilerks1.tenbitrec.ui.camera.controls.ControlStage
import com.pilerks1.tenbitrec.ui.camera.controls.slider.RawFpsSlider
import com.pilerks1.tenbitrec.ui.camera.controls.slider.SliderActionButton
import com.pilerks1.tenbitrec.ui.camera.controls.slider.SliderPanelLayout
import com.pilerks1.tenbitrec.ui.camera.layout.AxisSpec
import com.pilerks1.tenbitrec.ui.camera.state.ManualControlsState
import com.pilerks1.tenbitrec.ui.style.SliderDimensions
import kotlin.math.roundToInt

/** RAW mode's size, aspect and frame rate. The first two have one choice each for now. */
@Composable
internal fun RawResolutionPanel(
    camera: RawCamera,
    state: ManualControlsState,
    axis: AxisSpec,
    enabled: Boolean,
    onSetFps: (Int) -> Unit
) {
    val size = camera.stream.rawSize
    SliderPanelLayout(
        axis = axis,
        actionCount = 2,
        modifier = Modifier.fillMaxSize(),
        contentGap = SliderDimensions.actionEdgePadding,
        actions = {
            ActionDropdown("${(size.width.toLong() * size.height / 1_000_000.0).roundToInt()}MP", "${size.width} × ${size.height}")
            ActionDropdown(RecordingAspectRatio.FOUR_THREE.displayLabel, RecordingAspectRatio.FOUR_THREE.displayLabel)
        },
        content = { axisReservation ->
            RawFpsSlider(
                fps = state.fpsRange?.upper ?: RawFrameRates.DEFAULT_FPS,
                state = state,
                caps = camera.capabilities,
                onFpsChange = onSetFps,
                axis = axis,
                axisReservation = axisReservation,
                enabled = enabled
            )
        }
    )
}

/** A panel button that opens a menu; its one [choice] is already selected. */
@Composable
private fun ActionDropdown(text: String, choice: String) {
    var isExpanded by remember { mutableStateOf(false) }
    Box {
        SliderActionButton(text = text, stage = ControlStage.ON, onClick = { isExpanded = true })
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            PopupSystemBarsHidden()
            DropdownMenuItem(text = { Text(choice) }, onClick = { isExpanded = false })
        }
    }
}
