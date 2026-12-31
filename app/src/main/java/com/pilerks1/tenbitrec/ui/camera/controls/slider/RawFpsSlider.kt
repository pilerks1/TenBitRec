package com.pilerks1.tenbitrec.ui.camera.controls.slider

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.pilerks1.tenbitrec.camera.camera2.FixedFrameRates
import com.pilerks1.tenbitrec.camera.camera2.RawFrameRates
import com.pilerks1.tenbitrec.camera.model.CameraCapabilities
import com.pilerks1.tenbitrec.ui.camera.layout.AxisSpec
import com.pilerks1.tenbitrec.ui.camera.state.ManualControlsState
import kotlin.math.roundToInt

/** RAW mode's one frame rate: any whole rate in full manual, and the camera's fixed rates otherwise. */
@Composable
internal fun RawFpsSlider(
    fps: Int,
    state: ManualControlsState,
    caps: CameraCapabilities,
    onFpsChange: (Int) -> Unit,
    axis: AxisSpec,
    axisReservation: SliderAxisReservation,
    enabled: Boolean
) {
    val limits = caps.raw ?: return
    val valueRange = limits.minFps.toFloat()..limits.maxFps.toFloat()
    val ticks = remember(caps) {
        (FixedFrameRates.fixedFrameRates(caps.fpsRanges) + limits.minFps + limits.maxFps)
            .filter { it in limits.minFps..limits.maxFps }.distinct().sorted()
            .map { SliderTick(valueFraction(it.toFloat(), valueRange), it.toString()) }
    }
    var dragged by remember(fps) { mutableIntStateOf(fps) }
    fun allowed(range: ClosedFloatingPointRange<Float>) = RawFrameRates.nearest(range.endInclusive.roundToInt(), state, caps)
    RotatingRangeSlider(
        value = dragged.toFloat()..dragged.toFloat(),
        onValueChange = { dragged = allowed(it) },
        onValueChangeFinished = { released, _, _, _ ->
            dragged = allowed(released)
            onFpsChange(dragged)
        },
        valueRange = valueRange,
        axis = axis,
        ticks = ticks,
        singleThumb = true,
        enabled = enabled && limits.minFps < limits.maxFps,
        axisReservation = axisReservation,
        modifier = Modifier.fillMaxSize()
    )
}
