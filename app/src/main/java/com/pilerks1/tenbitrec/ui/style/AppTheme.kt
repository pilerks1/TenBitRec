package com.pilerks1.tenbitrec.ui.style

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource

/**
 * The app's single dark Material 3 theme; dynamic color swaps in the wallpaper palette. Press ripples are off app-wide.
 * Primary is two tonal steps darker than Material's dark default (tone 60 instead of 80) so accents read as theme
 * color; onPrimary moves from tone 20 to 10 to keep text on primary-filled controls readable.
 */
@Composable
fun AppTheme(dynamicColor: Boolean, content: @Composable () -> Unit) {
    val dynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val baseScheme = if (dynamic) dynamicDarkColorScheme(LocalContext.current) else darkColorScheme()
    val primary = if (dynamic) colorResource(android.R.color.system_accent1_400) else BASELINE_PRIMARY_60
    val onPrimary = if (dynamic) colorResource(android.R.color.system_accent1_900) else BASELINE_PRIMARY_10
    MaterialTheme(
        colorScheme = baseScheme.copy(
            primary = primary,
            onPrimary = onPrimary,
            background = Color.Black,
            surface = Color.Black
        )
    ) {
        CompositionLocalProvider(LocalRippleConfiguration provides null, content = content)
    }
}

/** Material 3 baseline primary palette, tones 60 and 10. */
private val BASELINE_PRIMARY_60 = Color(0xFF9A82DB)
private val BASELINE_PRIMARY_10 = Color(0xFF21005D)

/** Material's standard color for disabled text and icons. */
val ColorScheme.disabledContent: Color get() = onSurface.copy(alpha = 0.38f)

/** Material's standard container color for disabled buttons. */
val ColorScheme.disabledContainer: Color get() = onSurface.copy(alpha = 0.12f)

/** Fixed status colors that intentionally ignore the theme and dynamic color. */
internal object AppColors {
    /** Alpha that dims a disabled slider one step below its normal look. */
    const val DISABLED_SLIDER_ALPHA = 0.6f

    /** Status meanings shared by recording, thermal, and compatibility. */
    object Status {
        val good = Color.Green
        val warning = Color.Yellow
        val elevated = Color(0xFFFFA500)
        val critical = Color.Red
    }
}
