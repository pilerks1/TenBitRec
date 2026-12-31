package com.pilerks1.tenbitrec.ui.camera.preview

import android.util.Size
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.pilerks1.tenbitrec.camera.camera2.uprightDegrees
import com.pilerks1.tenbitrec.camera.model.MeteringAnchor
import com.pilerks1.tenbitrec.camera.model.MeteringTarget

/**
 * RAW mode's preview, drawn by the camera itself. The system turns its buffers upright. [onSurface]
 * receives the surface once it has [bufferSize], and null just before it is destroyed.
 */
@Composable
internal fun RawPreview(bufferSize: Size, onSurface: (Surface?) -> Unit, modifier: Modifier = Modifier) {
    val currentOnSurface by rememberUpdatedState(onSurface)
    AndroidView(
        factory = { context ->
            SurfaceView(context).apply {
                holder.setFixedSize(bufferSize.width, bufferSize.height)
                // SurfaceView creates its surface just before a frame is drawn, and Compose may lay it out
                // after that point. Nothing else on screen changes while no camera runs, so ask for a frame.
                addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ -> view.postInvalidate() }
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = Unit
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                        if (width == bufferSize.width && height == bufferSize.height) currentOnSurface(holder.surface)
                    }
                    override fun surfaceDestroyed(holder: SurfaceHolder) = currentOnSurface(null)
                })
            }
        },
        modifier = modifier
    )
}

/** Turns a point on the upright preview back into the buffer, which keeps the sensor's orientation. */
internal fun rawMeteringTarget(anchor: MeteringAnchor, sensorOrientation: Int, displayRotation: Int): MeteringTarget =
    when (uprightDegrees(sensorOrientation, displayRotation)) {
        90 -> MeteringTarget(anchor.y, 1f - anchor.x)
        180 -> MeteringTarget(1f - anchor.x, 1f - anchor.y)
        270 -> MeteringTarget(1f - anchor.y, anchor.x)
        else -> MeteringTarget(anchor.x, anchor.y)
    }
