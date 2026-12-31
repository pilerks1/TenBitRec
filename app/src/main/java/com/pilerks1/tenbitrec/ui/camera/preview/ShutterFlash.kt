package com.pilerks1.tenbitrec.ui.camera.preview

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind

private const val SHUTTER_FLASH_ALPHA = 0.5f
private const val SHUTTER_FLASH_MS = 180

/** Darkens the preview for a moment each time [photoCount] goes up, to show that a photo was taken. */
@Composable
internal fun ShutterFlash(photoCount: Int, modifier: Modifier = Modifier) {
    val alpha = remember { Animatable(0f) }
    val shownCount = remember { intArrayOf(photoCount) }
    LaunchedEffect(photoCount) {
        if (photoCount == shownCount[0]) return@LaunchedEffect
        shownCount[0] = photoCount
        alpha.snapTo(SHUTTER_FLASH_ALPHA)
        alpha.animateTo(0f, tween(SHUTTER_FLASH_MS))
    }
    val color = MaterialTheme.colorScheme.scrim
    Spacer(modifier.drawBehind { if (alpha.value > 0f) drawRect(color, alpha = alpha.value) })
}
