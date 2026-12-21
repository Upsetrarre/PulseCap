package com.recordingaudio.saz.data

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.recordingaudio.saz.model.AnimationPreset
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.ScalePreset
import com.recordingaudio.saz.model.UserSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

private val Context.pulseCapDataStore: DataStore<Preferences> by preferencesDataStore(name = "pulsecap_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val BACKGROUND_TEMPLATE = stringPreferencesKey("background_template")
        val CUSTOM_BG_PATH = stringPreferencesKey("custom_bg_path")
        val BACKGROUND_BLUR = intPreferencesKey("background_blur")
        val ANIMATION_PRESET = stringPreferencesKey("animation_preset")
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val SCALE_PRESET = stringPreferencesKey("scale_preset")
        val APP_ICON_SCALE = floatPreferencesKey("app_icon_scale")
        val AUDIO_ICON_SCALE = floatPreferencesKey("audio_icon_scale")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val UI_ELEMENT_SCALE = floatPreferencesKey("ui_element_scale")
        val FLOATING_CONTROLS = booleanPreferencesKey("floating_controls_enabled")
        val FLOATING_WAVEFORM = booleanPreferencesKey("floating_waveform_visible")
        val BUBBLE_POS_X = intPreferencesKey("bubble_pos_x")
        val BUBBLE_POS_Y = intPreferencesKey("bubble_pos_y")
        val WAVEFORM_POS_X = intPreferencesKey("waveform_pos_x")
        val WAVEFORM_POS_Y = intPreferencesKey("waveform_pos_y")
        val LOW_PERF_VISUALIZER = booleanPreferencesKey("low_perf_visualizer")
    }

    val settings: Flow<UserSettings> = context.pulseCapDataStore.data
        .catch { ex ->
            if (ex is IOException) emit(emptyPreferences()) else throw ex
        }
        .map { prefs ->
            val rawBgPath = prefs[Keys.CUSTOM_BG_PATH]
            val validBgPath = rawBgPath?.takeIf { File(it).exists() && File(it).length() > 0L }
            val template = enumOrDefault(prefs[Keys.BACKGROUND_TEMPLATE], BackgroundTemplate.CLEAN)
            val effectiveTemplate = if (template == BackgroundTemplate.CUSTOM && validBgPath == null) {
                BackgroundTemplate.CLEAN
            } else {
                template
            }
            UserSettings(
                backgroundTemplate = effectiveTemplate,
                customBackgroundPath = validBgPath,
                backgroundBlurPercent = (prefs[Keys.BACKGROUND_BLUR] ?: 25).coerceIn(0, 100),
                animationPreset = enumOrDefault(prefs[Keys.ANIMATION_PRESET], AnimationPreset.BETTER),
                audioQualityPreset = enumOrDefault(prefs[Keys.AUDIO_QUALITY], AudioQualityPreset.LOSSLESS),
                scalePreset = enumOrDefault(prefs[Keys.SCALE_PRESET], ScalePreset.NORMAL),
                appIconScale = (prefs[Keys.APP_ICON_SCALE] ?: 1.0f).coerceIn(0.70f, 1.40f),
                audioIconScale = (prefs[Keys.AUDIO_ICON_SCALE] ?: 1.0f).coerceIn(0.70f, 1.40f),
                fontScale = (prefs[Keys.FONT_SCALE] ?: 1.0f).coerceIn(0.70f, 1.40f),
                uiElementScale = (prefs[Keys.UI_ELEMENT_SCALE] ?: 1.0f).coerceIn(0.70f, 1.40f),
                floatingControlsEnabled = prefs[Keys.FLOATING_CONTROLS] ?: false,
                floatingWaveformVisible = prefs[Keys.FLOATING_WAVEFORM] ?: false,
                bubblePosX = prefs[Keys.BUBBLE_POS_X] ?: -1,
                bubblePosY = prefs[Keys.BUBBLE_POS_Y] ?: -1,
                waveformPosX = prefs[Keys.WAVEFORM_POS_X] ?: -1,
                waveformPosY = prefs[Keys.WAVEFORM_POS_Y] ?: -1,
                lowPerformanceVisualizer = prefs[Keys.LOW_PERF_VISUALIZER] ?: false
            )
        }

    suspend fun getCurrent(): UserSettings = settings.first()

    suspend fun setBackgroundTemplate(template: BackgroundTemplate) {
        context.pulseCapDataStore.edit { it[Keys.BACKGROUND_TEMPLATE] = template.name }
    }

    suspend fun importCustomBackground(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val ext = when {
                mime.contains("png") -> "png"
                mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
                else -> "jpg"
            }
            val dir = File(context.filesDir, "backgrounds").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val dest = File(dir, "custom_background_${System.currentTimeMillis()}.$ext")
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Could not open selected image.")
            input.use { src ->
                FileOutputStream(dest).use { dst -> src.copyTo(dst) }
            }
            if (!dest.exists() || dest.length() == 0L) {
                throw IOException("Imported image file is empty.")
            }
            context.pulseCapDataStore.edit { prefs ->
                prefs[Keys.CUSTOM_BG_PATH] = dest.absolutePath
                prefs[Keys.BACKGROUND_TEMPLATE] = BackgroundTemplate.CUSTOM.name
            }
            dest.absolutePath
        }
    }

    suspend fun removeCustomBackground() {
        withContext(Dispatchers.IO) {
            File(context.filesDir, "backgrounds").listFiles()?.forEach { it.delete() }
        }
        context.pulseCapDataStore.edit { prefs ->
            prefs.remove(Keys.CUSTOM_BG_PATH)
            if (prefs[Keys.BACKGROUND_TEMPLATE] == BackgroundTemplate.CUSTOM.name) {
                prefs[Keys.BACKGROUND_TEMPLATE] = BackgroundTemplate.CLEAN.name
            }
        }
    }

    suspend fun setBackgroundBlur(percent: Int) {
        context.pulseCapDataStore.edit { it[Keys.BACKGROUND_BLUR] = percent.coerceIn(0, 100) }
    }

    suspend fun setAnimationPreset(preset: AnimationPreset) {
        context.pulseCapDataStore.edit { it[Keys.ANIMATION_PRESET] = preset.name }
    }

    suspend fun setAudioQualityPreset(preset: AudioQualityPreset) {
        context.pulseCapDataStore.edit { it[Keys.AUDIO_QUALITY] = preset.name }
    }

    suspend fun applyScalePreset(preset: ScalePreset) {
        context.pulseCapDataStore.edit { prefs ->
            prefs[Keys.SCALE_PRESET] = preset.name
            if (preset != ScalePreset.CUSTOM) {
                prefs[Keys.APP_ICON_SCALE] = preset.factor
                prefs[Keys.AUDIO_ICON_SCALE] = preset.factor
                prefs[Keys.FONT_SCALE] = preset.factor
                prefs[Keys.UI_ELEMENT_SCALE] = preset.factor
            }
        }
    }

    suspend fun setCustomScales(
        appIconScale: Float,
        audioIconScale: Float,
        fontScale: Float,
        uiElementScale: Float
    ) {
        context.pulseCapDataStore.edit { prefs ->
            prefs[Keys.SCALE_PRESET] = ScalePreset.CUSTOM.name
            prefs[Keys.APP_ICON_SCALE] = appIconScale.coerceIn(0.70f, 1.40f)
            prefs[Keys.AUDIO_ICON_SCALE] = audioIconScale.coerceIn(0.70f, 1.40f)
            prefs[Keys.FONT_SCALE] = fontScale.coerceIn(0.70f, 1.40f)
            prefs[Keys.UI_ELEMENT_SCALE] = uiElementScale.coerceIn(0.70f, 1.40f)
        }
    }

    suspend fun setFloatingControlsEnabled(enabled: Boolean) {
        context.pulseCapDataStore.edit { it[Keys.FLOATING_CONTROLS] = enabled }
    }

    suspend fun setFloatingWaveformVisible(visible: Boolean) {
        context.pulseCapDataStore.edit { it[Keys.FLOATING_WAVEFORM] = visible }
    }

    suspend fun setBubblePosition(x: Int, y: Int) {
        context.pulseCapDataStore.edit { prefs ->
            prefs[Keys.BUBBLE_POS_X] = x
            prefs[Keys.BUBBLE_POS_Y] = y
        }
    }

    suspend fun setWaveformPosition(x: Int, y: Int) {
        context.pulseCapDataStore.edit { prefs ->
            prefs[Keys.WAVEFORM_POS_X] = x
            prefs[Keys.WAVEFORM_POS_Y] = y
        }
    }

    suspend fun setLowPerformanceVisualizer(enabled: Boolean) {
        context.pulseCapDataStore.edit { it[Keys.LOW_PERF_VISUALIZER] = enabled }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T {
        if (raw == null) return default
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
    }
}
