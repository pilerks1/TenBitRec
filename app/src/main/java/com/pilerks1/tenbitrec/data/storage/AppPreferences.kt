package com.pilerks1.tenbitrec.data.storage

import android.content.Context
import androidx.core.content.edit
import com.pilerks1.tenbitrec.camera.model.CaptureMode
import com.pilerks1.tenbitrec.camera.model.RawCaptureType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Small global preferences; preset documents belong to StorageManager. */
class AppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("tenbitrec_prefs", Context.MODE_PRIVATE)
    private val dynamicColor = MutableStateFlow(prefs.getBoolean("use_dynamic_color", false))

    var storageUri: String?
        get() = prefs.getString("storage_uri", null)
        set(value) = prefs.edit { putString("storage_uri", value) }

    /** RAW photos and videos each have their own folder; a missing type uses the default one. */
    var rawStorageUris: Map<RawCaptureType, String>
        get() = RawCaptureType.entries.mapNotNull { type ->
            prefs.getString(rawStorageKey(type), null)?.let { type to it }
        }.toMap()
        set(value) = prefs.edit { RawCaptureType.entries.forEach { putString(rawStorageKey(it), value[it]) } }

    private fun rawStorageKey(type: RawCaptureType) = "raw_${type.storageId}_storage_uri"

    /**
     * Opaque last-used settings document, owned by PresetManager. Kept here rather than in a
     * document file because the application preloads this file before the first bind needs it.
     */
    var lastUsedSettings: String?
        get() = prefs.getString("last_used_settings", null)
        set(value) = prefs.edit { putString("last_used_settings", value) }

    /** The mode the app was left in; it starts there again. */
    var captureMode: CaptureMode
        get() = if (prefs.getString("capture_mode", null) == "raw") CaptureMode.RAW else CaptureMode.CAMERAX
        set(value) = prefs.edit { putString("capture_mode", if (value == CaptureMode.RAW) "raw" else "camerax") }

    /** The Android build for which the user took or declined the sensor calibration. */
    var calibrationAnsweredFor: String?
        get() = prefs.getString("calibration_answered_for", null)
        set(value) = prefs.edit { putString("calibration_answered_for", value) }

    /** App-wide display choices; never stored in presets. */
    var respectDisplayCutouts: Boolean
        get() = prefs.getBoolean("respect_display_cutouts", false)
        set(value) = prefs.edit { putBoolean("respect_display_cutouts", value) }

    var forceDisplaySdr: Boolean
        get() = prefs.getBoolean("force_display_sdr", false)
        set(value) = prefs.edit { putBoolean("force_display_sdr", value) }

    /** App-wide theme choice, observed by the activity; never stored in presets. */
    val useDynamicColor: StateFlow<Boolean> = dynamicColor.asStateFlow()

    fun setUseDynamicColor(enabled: Boolean) {
        prefs.edit { putBoolean("use_dynamic_color", enabled) }
        dynamicColor.value = enabled
    }
}
