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
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.recordingaudio.saz.model.AnimationPreset
import com.recordingaudio.saz.model.AppLanguage
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.AudioSourceMode
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.BoxColorPreset
import com.recordingaudio.saz.model.BoxStyleTemplate
import com.recordingaudio.saz.model.FrequencyUnit
import com.recordingaudio.saz.model.ScalePreset
import com.recordingaudio.saz.model.UserSettings
import com.recordingaudio.saz.model.VisualizationColorPreset
import com.recordingaudio.saz.model.VisualizationMode
import com.recordingaudio.saz.model.VisualizationSettings
import com.recordingaudio.saz.model.WaveformScrollDirection
import com.recordingaudio.saz.update.UpdateChecker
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

class SettingsRepository(context: Context) {
    private val context: Context = context.applicationContext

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
        val VIS_MODE = stringPreferencesKey("vis_mode")
        val VIS_SCROLL_DIR = stringPreferencesKey("vis_scroll_direction")
        val VIS_WAVE_WINDOW_MS = intPreferencesKey("vis_waveform_window_ms")
        val VIS_FFT_SIZE = intPreferencesKey("vis_fft_size")
        val VIS_FREQ_MIN = intPreferencesKey("vis_freq_min_hz")
        val VIS_FREQ_MAX = intPreferencesKey("vis_freq_max_hz")
        val VIS_FREQ_UNIT = stringPreferencesKey("vis_freq_unit")
        val VIS_SPECTRUM_BARS = intPreferencesKey("vis_spectrum_bars")
        val VIS_SPECTRUM_SMOOTH = floatPreferencesKey("vis_spectrum_smoothing")
        val VIS_WAVE_THICKNESS = floatPreferencesKey("vis_wave_thickness")
        val VIS_WAVE_SCALE = floatPreferencesKey("vis_wave_scale")
        val VIS_COLOR = stringPreferencesKey("vis_color_preset")
        val VIS_BG_OPACITY = floatPreferencesKey("vis_bg_opacity")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val BOX_STYLE_TEMPLATE = stringPreferencesKey("box_style_template")
        val BOX_COLOR_PRESET = stringPreferencesKey("box_color_preset")
        val BOX_BLUR = floatPreferencesKey("box_blur")
        val USE_CUSTOM_THEME_COLOR = booleanPreferencesKey("use_custom_theme_color")
        val THEME_HUE = floatPreferencesKey("theme_hue")
        val THEME_SATURATION = floatPreferencesKey("theme_saturation")
        val THEME_VALUE = floatPreferencesKey("theme_value")
        val USE_CUSTOM_BOX_COLOR = booleanPreferencesKey("use_custom_box_color")
        val BOX_HUE = floatPreferencesKey("box_hue")
        val BOX_SATURATION = floatPreferencesKey("box_saturation")
        val BOX_VALUE = floatPreferencesKey("box_value")
        val AUDIO_SOURCE_MODE = stringPreferencesKey("audio_source_mode")
        val VIS_USE_CUSTOM_COLOR = booleanPreferencesKey("vis_use_custom_color")
        val VIS_FULL_COLOR_MODE = booleanPreferencesKey("vis_full_color_mode")
        val VIS_FULL_COLOR_CONTRAST = floatPreferencesKey("vis_full_color_contrast")
        val VIS_FULL_COLOR_LOW_BOOST = floatPreferencesKey("vis_full_color_low_boost")
        val VIS_FULL_COLOR_SMOOTHING = floatPreferencesKey("vis_full_color_smoothing")
        val VIS_CUSTOM_HUE = floatPreferencesKey("vis_custom_hue")
        val VIS_CUSTOM_SATURATION = floatPreferencesKey("vis_custom_saturation")
        val VIS_CUSTOM_VALUE = floatPreferencesKey("vis_custom_value")
        val VIS_VN_BAR_COUNT = intPreferencesKey("vis_vn_bar_count")
        val VIS_VN_SENSITIVITY = floatPreferencesKey("vis_vn_sensitivity")
        val VIS_VN_BAR_WIDTH_PX = floatPreferencesKey("vis_vn_bar_width_px")
        val VIS_VN_SCROLL_SPEED = intPreferencesKey("vis_vn_scroll_speed")
        val VIS_VN_SILENCE_THRESHOLD = floatPreferencesKey("vis_vn_silence_threshold")
        val VIS_VN_SMOOTHING = floatPreferencesKey("vis_vn_smoothing")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val ENABLE_UPDATE_DOWNLOAD = booleanPreferencesKey("enable_update_download")
        val UPDATE_REPO = stringPreferencesKey("update_repo")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val LATEST_KNOWN_VERSION = stringPreferencesKey("latest_known_version")
        val LATEST_RELEASE_URL = stringPreferencesKey("latest_release_url")
        val DEVELOPER_LOGGING_ENABLED = booleanPreferencesKey("developer_logging_enabled")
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
                boxStyleTemplate = enumOrDefault(prefs[Keys.BOX_STYLE_TEMPLATE], BoxStyleTemplate.SMOKED),
                boxColorPreset = enumOrDefault(prefs[Keys.BOX_COLOR_PRESET], BoxColorPreset.DEFAULT),
                boxBlur = (prefs[Keys.BOX_BLUR] ?: 0.50f).coerceIn(0.01f, 1.0f),
                useCustomThemeColor = prefs[Keys.USE_CUSTOM_THEME_COLOR] ?: false,
                themeHue = (prefs[Keys.THEME_HUE] ?: 199f).coerceIn(0f, 360f),
                themeSaturation = (prefs[Keys.THEME_SATURATION] ?: 0.77f).coerceIn(0f, 1f),
                themeValue = (prefs[Keys.THEME_VALUE] ?: 0.96f).coerceIn(0f, 1f),
                useCustomBoxColor = prefs[Keys.USE_CUSTOM_BOX_COLOR] ?: false,
                boxHue = (prefs[Keys.BOX_HUE] ?: 220f).coerceIn(0f, 360f),
                boxSaturation = (prefs[Keys.BOX_SATURATION] ?: 0.38f).coerceIn(0f, 1f),
                boxValue = (prefs[Keys.BOX_VALUE] ?: 0.28f).coerceIn(0f, 1f),
                audioSourceMode = enumOrDefault(prefs[Keys.AUDIO_SOURCE_MODE], AudioSourceMode.INTERNAL),
                language = enumOrDefault(prefs[Keys.APP_LANGUAGE], AppLanguage.SYSTEM),
                animationPreset = enumOrDefault(prefs[Keys.ANIMATION_PRESET], AnimationPreset.BETTER),
                audioQualityPreset = enumOrDefault(prefs[Keys.AUDIO_QUALITY], AudioQualityPreset.LOSSLESS),
                scalePreset = enumOrDefault(prefs[Keys.SCALE_PRESET], ScalePreset.NORMAL),
                appIconScale = (prefs[Keys.APP_ICON_SCALE] ?: 1.0f).coerceIn(0.70f, 1.40f),
                audioIconScale = (prefs[Keys.AUDIO_ICON_SCALE] ?: 1.0f).coerceIn(0.70f, 1.40f),
                fontScale = (prefs[Keys.FONT_SCALE] ?: 1.0f).coerceIn(0.70f, 1.35f),
                uiElementScale = (prefs[Keys.UI_ELEMENT_SCALE] ?: 1.0f).coerceIn(0.70f, 1.40f),
                floatingControlsEnabled = prefs[Keys.FLOATING_CONTROLS] ?: false,
                floatingWaveformVisible = prefs[Keys.FLOATING_WAVEFORM] ?: false,
                bubblePosX = prefs[Keys.BUBBLE_POS_X] ?: -1,
                bubblePosY = prefs[Keys.BUBBLE_POS_Y] ?: -1,
                waveformPosX = prefs[Keys.WAVEFORM_POS_X] ?: -1,
                waveformPosY = prefs[Keys.WAVEFORM_POS_Y] ?: -1,
                lowPerformanceVisualizer = prefs[Keys.LOW_PERF_VISUALIZER] ?: false,
                autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
                enableUpdateDownload = prefs[Keys.ENABLE_UPDATE_DOWNLOAD] ?: false,
                updateRepo = prefs[Keys.UPDATE_REPO]
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && !it.equals("Upsetrarre/Unknown", ignoreCase = true) }
                    ?: UpdateChecker.DEFAULT_REPO,
                lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L,
                latestKnownVersion = prefs[Keys.LATEST_KNOWN_VERSION],
                latestReleaseUrl = prefs[Keys.LATEST_RELEASE_URL],
                developerLoggingEnabled = prefs[Keys.DEVELOPER_LOGGING_ENABLED] ?: false,
                visualization = VisualizationSettings(
                    mode = enumOrDefault(prefs[Keys.VIS_MODE], VisualizationMode.TIME_DOMAIN_WAVEFORM),
                    scrollDirection = enumOrDefault(prefs[Keys.VIS_SCROLL_DIR], WaveformScrollDirection.RIGHT_TO_LEFT),
                    waveformWindowMs = (prefs[Keys.VIS_WAVE_WINDOW_MS] ?: VisualizationSettings.DEFAULT_WINDOW_MS)
                        .coerceIn(VisualizationSettings.MIN_WINDOW_MS, VisualizationSettings.MAX_WINDOW_MS),
                    fftSize = (prefs[Keys.VIS_FFT_SIZE] ?: 1024).let {
                        if (it in VisualizationSettings.ALLOWED_FFT_SIZES) it else 1024
                    },
                    freqMinHz = (prefs[Keys.VIS_FREQ_MIN] ?: 30).coerceIn(20, 2000),
                    freqMaxHz = run {
                        val minF = (prefs[Keys.VIS_FREQ_MIN] ?: 30).coerceIn(20, 2000)
                        (prefs[Keys.VIS_FREQ_MAX] ?: 18000).coerceIn((minF + 200).coerceAtMost(24000), 24000)
                    },
                    frequencyUnit = enumOrDefault(prefs[Keys.VIS_FREQ_UNIT], FrequencyUnit.KHZ),
                    spectrumBarCount = (prefs[Keys.VIS_SPECTRUM_BARS] ?: 32).coerceIn(16, 64),
                    spectrumSmoothing = (prefs[Keys.VIS_SPECTRUM_SMOOTH] ?: 0.70f).coerceIn(0f, 0.95f),
                    waveformThickness = (prefs[Keys.VIS_WAVE_THICKNESS] ?: 1.0f).coerceIn(0.5f, 1.8f),
                    waveformAmplitudeScale = (prefs[Keys.VIS_WAVE_SCALE] ?: 1.0f).coerceIn(0.5f, 2.5f),
                    colorPreset = enumOrDefault(prefs[Keys.VIS_COLOR], VisualizationColorPreset.CYAN_TEAL),
                    backgroundOpacity = (prefs[Keys.VIS_BG_OPACITY] ?: 0.60f).coerceIn(0.10f, 0.95f),
                    useCustomColor = prefs[Keys.VIS_USE_CUSTOM_COLOR] ?: false,
                    fullColorMode = prefs[Keys.VIS_FULL_COLOR_MODE] ?: false,
                    fullColorContrast = (prefs[Keys.VIS_FULL_COLOR_CONTRAST] ?: VisualizationSettings.DEFAULT_FULL_COLOR_CONTRAST)
                        .coerceIn(VisualizationSettings.MIN_FULL_COLOR_CONTRAST, VisualizationSettings.MAX_FULL_COLOR_CONTRAST),
                    fullColorLowBoost = (prefs[Keys.VIS_FULL_COLOR_LOW_BOOST] ?: VisualizationSettings.DEFAULT_FULL_COLOR_LOW_BOOST)
                        .coerceIn(VisualizationSettings.MIN_FULL_COLOR_LOW_BOOST, VisualizationSettings.MAX_FULL_COLOR_LOW_BOOST),
                    fullColorSmoothing = (prefs[Keys.VIS_FULL_COLOR_SMOOTHING] ?: VisualizationSettings.DEFAULT_FULL_COLOR_SMOOTHING)
                        .coerceIn(VisualizationSettings.MIN_FULL_COLOR_SMOOTHING, VisualizationSettings.MAX_FULL_COLOR_SMOOTHING),
                    customHue = (prefs[Keys.VIS_CUSTOM_HUE] ?: 195f).coerceIn(0f, 360f),
                    customSaturation = (prefs[Keys.VIS_CUSTOM_SATURATION] ?: 0.0f).coerceIn(0f, 1f),
                    customValue = (prefs[Keys.VIS_CUSTOM_VALUE] ?: 0.98f).coerceIn(0f, 1f),
                    vnBarCount = (prefs[Keys.VIS_VN_BAR_COUNT] ?: VisualizationSettings.DEFAULT_VN_BAR_COUNT)
                        .coerceIn(VisualizationSettings.MIN_VN_BAR_COUNT, VisualizationSettings.MAX_VN_BAR_COUNT),
                    vnSensitivity = (prefs[Keys.VIS_VN_SENSITIVITY] ?: VisualizationSettings.DEFAULT_VN_SENSITIVITY)
                        .coerceIn(VisualizationSettings.MIN_VN_SENSITIVITY, VisualizationSettings.MAX_VN_SENSITIVITY),
                    vnBarWidthPx = (prefs[Keys.VIS_VN_BAR_WIDTH_PX] ?: VisualizationSettings.DEFAULT_VN_BAR_WIDTH_PX)
                        .coerceIn(VisualizationSettings.MIN_VN_BAR_WIDTH_PX, VisualizationSettings.MAX_VN_BAR_WIDTH_PX),
                    vnScrollSpeed = (prefs[Keys.VIS_VN_SCROLL_SPEED] ?: VisualizationSettings.DEFAULT_VN_SCROLL_SPEED)
                        .coerceIn(VisualizationSettings.MIN_VN_SCROLL_SPEED, VisualizationSettings.MAX_VN_SCROLL_SPEED),
                    vnSilenceThreshold = (prefs[Keys.VIS_VN_SILENCE_THRESHOLD] ?: VisualizationSettings.DEFAULT_VN_SILENCE_THRESHOLD)
                        .coerceIn(VisualizationSettings.MIN_VN_SILENCE_THRESHOLD, VisualizationSettings.MAX_VN_SILENCE_THRESHOLD),
                    vnSmoothing = (prefs[Keys.VIS_VN_SMOOTHING] ?: VisualizationSettings.DEFAULT_VN_SMOOTHING)
                        .coerceIn(VisualizationSettings.MIN_VN_SMOOTHING, VisualizationSettings.MAX_VN_SMOOTHING)
                )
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
            val dest = File(dir, "custom_background_${System.currentTimeMillis()}.$ext")
            val temp = File(dir, "custom_background_tmp_${System.currentTimeMillis()}.$ext")
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Could not open selected image.")
            try {
                input.use { src ->
                    FileOutputStream(temp).use { dst -> src.copyTo(dst) }
                }
                if (!temp.exists() || temp.length() == 0L) {
                    throw IOException("Imported image file is empty.")
                }
                if (!temp.renameTo(dest)) {
                    temp.copyTo(dest, overwrite = true)
                    temp.delete()
                }
                dir.listFiles()?.forEach { f ->
                    if (f.absolutePath != dest.absolutePath) f.delete()
                }
            } catch (t: Throwable) {
                runCatching { temp.delete() }
                throw t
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
            prefs[Keys.FONT_SCALE] = fontScale.coerceIn(0.70f, 1.35f)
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

    suspend fun saveVisualizationSettings(vis: VisualizationSettings) {
        val safeMin = vis.freqMinHz.coerceIn(20, 2000)
        val safeMax = vis.freqMaxHz.coerceIn(maxOf(2000, safeMin + 200), 24000)
        val safeFft = if (vis.fftSize in VisualizationSettings.ALLOWED_FFT_SIZES) vis.fftSize else 1024
        context.pulseCapDataStore.edit { prefs ->
            prefs[Keys.VIS_MODE] = vis.mode.name
            prefs[Keys.VIS_SCROLL_DIR] = vis.scrollDirection.name
            prefs[Keys.VIS_WAVE_WINDOW_MS] = vis.waveformWindowMs.coerceIn(
                VisualizationSettings.MIN_WINDOW_MS,
                VisualizationSettings.MAX_WINDOW_MS
            )
            prefs[Keys.VIS_FFT_SIZE] = safeFft
            prefs[Keys.VIS_FREQ_MIN] = safeMin
            prefs[Keys.VIS_FREQ_MAX] = safeMax
            prefs[Keys.VIS_FREQ_UNIT] = vis.frequencyUnit.name
            prefs[Keys.VIS_SPECTRUM_BARS] = vis.spectrumBarCount.coerceIn(16, 64)
            prefs[Keys.VIS_SPECTRUM_SMOOTH] = vis.spectrumSmoothing.coerceIn(0f, 0.95f)
            prefs[Keys.VIS_WAVE_THICKNESS] = vis.waveformThickness.coerceIn(0.5f, 1.8f)
            prefs[Keys.VIS_WAVE_SCALE] = vis.waveformAmplitudeScale.coerceIn(0.5f, 2.5f)
            prefs[Keys.VIS_COLOR] = vis.colorPreset.name
            prefs[Keys.VIS_BG_OPACITY] = vis.backgroundOpacity.coerceIn(0.10f, 0.95f)
            prefs[Keys.VIS_USE_CUSTOM_COLOR] = vis.useCustomColor
            prefs[Keys.VIS_FULL_COLOR_MODE] = vis.fullColorMode
            prefs[Keys.VIS_FULL_COLOR_CONTRAST] = vis.fullColorContrast.coerceIn(
                VisualizationSettings.MIN_FULL_COLOR_CONTRAST,
                VisualizationSettings.MAX_FULL_COLOR_CONTRAST
            )
            prefs[Keys.VIS_FULL_COLOR_LOW_BOOST] = vis.fullColorLowBoost.coerceIn(
                VisualizationSettings.MIN_FULL_COLOR_LOW_BOOST,
                VisualizationSettings.MAX_FULL_COLOR_LOW_BOOST
            )
            prefs[Keys.VIS_FULL_COLOR_SMOOTHING] = vis.fullColorSmoothing.coerceIn(
                VisualizationSettings.MIN_FULL_COLOR_SMOOTHING,
                VisualizationSettings.MAX_FULL_COLOR_SMOOTHING
            )
            prefs[Keys.VIS_CUSTOM_HUE] = vis.customHue.coerceIn(0f, 360f)
            prefs[Keys.VIS_CUSTOM_SATURATION] = vis.customSaturation.coerceIn(0f, 1f)
            prefs[Keys.VIS_CUSTOM_VALUE] = vis.customValue.coerceIn(0f, 1f)
            prefs[Keys.VIS_VN_BAR_COUNT] = vis.vnBarCount.coerceIn(
                VisualizationSettings.MIN_VN_BAR_COUNT,
                VisualizationSettings.MAX_VN_BAR_COUNT
            )
            prefs[Keys.VIS_VN_SENSITIVITY] = vis.vnSensitivity.coerceIn(
                VisualizationSettings.MIN_VN_SENSITIVITY,
                VisualizationSettings.MAX_VN_SENSITIVITY
            )
            prefs[Keys.VIS_VN_BAR_WIDTH_PX] = vis.vnBarWidthPx.coerceIn(
                VisualizationSettings.MIN_VN_BAR_WIDTH_PX,
                VisualizationSettings.MAX_VN_BAR_WIDTH_PX
            )
            prefs[Keys.VIS_VN_SCROLL_SPEED] = vis.vnScrollSpeed.coerceIn(
                VisualizationSettings.MIN_VN_SCROLL_SPEED,
                VisualizationSettings.MAX_VN_SCROLL_SPEED
            )
            prefs[Keys.VIS_VN_SILENCE_THRESHOLD] = vis.vnSilenceThreshold.coerceIn(
                VisualizationSettings.MIN_VN_SILENCE_THRESHOLD,
                VisualizationSettings.MAX_VN_SILENCE_THRESHOLD
            )
            prefs[Keys.VIS_VN_SMOOTHING] = vis.vnSmoothing.coerceIn(
                VisualizationSettings.MIN_VN_SMOOTHING,
                VisualizationSettings.MAX_VN_SMOOTHING
            )
        }
    }

    suspend fun setAppLanguage(language: AppLanguage) {
        context.pulseCapDataStore.edit { it[Keys.APP_LANGUAGE] = language.name }
    }

    suspend fun setBoxStyleTemplate(template: BoxStyleTemplate) {
        context.pulseCapDataStore.edit { it[Keys.BOX_STYLE_TEMPLATE] = template.name }
    }

    suspend fun setBoxColorPreset(preset: BoxColorPreset) {
        context.pulseCapDataStore.edit { it[Keys.BOX_COLOR_PRESET] = preset.name }
    }

    suspend fun setBoxBlur(blur: Float) {
        context.pulseCapDataStore.edit { it[Keys.BOX_BLUR] = blur.coerceIn(0.01f, 1.0f) }
    }

    suspend fun setThemeColor(enabled: Boolean, hue: Float, saturation: Float, value: Float = 0.96f) {
        context.pulseCapDataStore.edit { prefs ->
            prefs[Keys.USE_CUSTOM_THEME_COLOR] = enabled
            prefs[Keys.THEME_HUE] = hue.coerceIn(0f, 360f)
            prefs[Keys.THEME_SATURATION] = saturation.coerceIn(0f, 1f)
            prefs[Keys.THEME_VALUE] = value.coerceIn(0f, 1f)
        }
    }

    suspend fun setBoxCustomColor(enabled: Boolean, hue: Float, saturation: Float, value: Float = 0.28f) {
        context.pulseCapDataStore.edit { prefs ->
            prefs[Keys.USE_CUSTOM_BOX_COLOR] = enabled
            prefs[Keys.BOX_HUE] = hue.coerceIn(0f, 360f)
            prefs[Keys.BOX_SATURATION] = saturation.coerceIn(0f, 1f)
            prefs[Keys.BOX_VALUE] = value.coerceIn(0f, 1f)
        }
    }

    suspend fun setAudioSourceMode(mode: AudioSourceMode) {
        context.pulseCapDataStore.edit { it[Keys.AUDIO_SOURCE_MODE] = mode.name }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.pulseCapDataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun setEnableUpdateDownload(enabled: Boolean) {
        context.pulseCapDataStore.edit { it[Keys.ENABLE_UPDATE_DOWNLOAD] = enabled }
    }

    suspend fun setUpdateRepo(repo: String) {
        val cleaned = repo.trim()
        val normalized = if (cleaned.isEmpty() || cleaned.equals("Upsetrarre/Unknown", ignoreCase = true)) {
            UpdateChecker.DEFAULT_REPO
        } else {
            cleaned
        }
        context.pulseCapDataStore.edit { it[Keys.UPDATE_REPO] = normalized }
    }

    suspend fun saveUpdateCheckOutcome(checkedAtMs: Long, latestVersion: String?, releaseUrl: String?) {
        context.pulseCapDataStore.edit { prefs ->
            prefs[Keys.LAST_UPDATE_CHECK_MS] = checkedAtMs
            if (latestVersion != null) prefs[Keys.LATEST_KNOWN_VERSION] = latestVersion
            if (releaseUrl != null) prefs[Keys.LATEST_RELEASE_URL] = releaseUrl
        }
    }

    suspend fun setDeveloperLoggingEnabled(enabled: Boolean) {
        context.pulseCapDataStore.edit { it[Keys.DEVELOPER_LOGGING_ENABLED] = enabled }
    }

    private fun presetBackupFile(): File = File(context.filesDir, PRESET_BACKUP_FILE_NAME)

    fun hasPresetBackup(): Boolean {
        val f = presetBackupFile()
        return f.exists() && f.length() in 1L..PresetJsonCodec.MAX_IMPORT_BYTES.toLong()
    }

    /**
     * Atomically backs up current preset settings (both in memory and to app-private storage)
     * before applying a validated [PresetPayload]. On any write error, rolls back to the backup
     * so the previous preset is never lost or partially overwritten.
     */
    suspend fun applyPresetWithBackup(
        payload: PresetPayload,
        sourceSchemaVersion: Int,
        migratedFromVersion: Int?,
        warnings: List<String>,
        appVersion: String
    ): Result<PresetImportResult> = withContext(Dispatchers.IO) {
        val previousSnapshot = getCurrent()
        val previousPayload = PresetJsonCodec.fromUserSettings(previousSnapshot)
        val backupSaved = runCatching {
            val backupJson = PresetJsonCodec.exportPayloadToJson(previousPayload, appVersion = appVersion)
            val target = presetBackupFile()
            val temp = File(context.filesDir, "${PRESET_BACKUP_FILE_NAME}.tmp")
            FileOutputStream(temp).use { out ->
                out.write(backupJson.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            true
        }.getOrDefault(false)

        try {
            context.pulseCapDataStore.edit { prefs ->
                applyPresetToPrefs(prefs, payload)
            }
            Result.success(
                PresetImportResult(
                    applied = payload,
                    sourceSchemaVersion = sourceSchemaVersion,
                    migratedFromVersion = migratedFromVersion,
                    warnings = warnings,
                    backupSaved = backupSaved
                )
            )
        } catch (t: Throwable) {
            runCatching {
                context.pulseCapDataStore.edit { prefs ->
                    applyPresetToPrefs(prefs, previousPayload)
                }
            }
            Result.failure(t)
        }
    }

    suspend fun restoreLastPresetBackup(appVersion: String): Result<PresetImportResult> = withContext(Dispatchers.IO) {
        val file = presetBackupFile()
        if (!file.exists() || file.length() <= 0L) {
            return@withContext Result.failure(IOException("Tidak ada backup preset sebelumnya."))
        }
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrElse {
            return@withContext Result.failure(it)
        }
        val fallback = PresetJsonCodec.fromUserSettings(getCurrent())
        when (val validated = PresetJsonCodec.parseAndValidate(raw, fallback = fallback)) {
            is PresetValidationResult.Invalid -> Result.failure(IllegalArgumentException(validated.reason))
            is PresetValidationResult.Valid -> {
                try {
                    context.pulseCapDataStore.edit { prefs ->
                        applyPresetToPrefs(prefs, validated.payload)
                    }
                    Result.success(
                        PresetImportResult(
                            applied = validated.payload,
                            sourceSchemaVersion = validated.sourceSchemaVersion,
                            migratedFromVersion = validated.migratedFromVersion,
                            warnings = validated.warnings,
                            backupSaved = true
                        )
                    )
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }
        }
    }

    private fun applyPresetToPrefs(prefs: androidx.datastore.preferences.core.MutablePreferences, payload: PresetPayload) {
        val safeTemplate = if (payload.backgroundTemplate == BackgroundTemplate.CUSTOM) {
            BackgroundTemplate.CLEAN
        } else {
            payload.backgroundTemplate
        }
        prefs[Keys.BACKGROUND_TEMPLATE] = safeTemplate.name
        prefs[Keys.BACKGROUND_BLUR] = payload.backgroundBlurPercent.coerceIn(0, 100)
        prefs[Keys.BOX_STYLE_TEMPLATE] = payload.boxStyleTemplate.name
        prefs[Keys.BOX_COLOR_PRESET] = payload.boxColorPreset.name
        prefs[Keys.BOX_BLUR] = payload.boxBlur.coerceIn(0.01f, 1.0f)
        prefs[Keys.USE_CUSTOM_THEME_COLOR] = payload.useCustomThemeColor
        prefs[Keys.THEME_HUE] = payload.themeHue.coerceIn(0f, 360f)
        prefs[Keys.THEME_SATURATION] = payload.themeSaturation.coerceIn(0f, 1f)
        prefs[Keys.THEME_VALUE] = payload.themeValue.coerceIn(0f, 1f)
        prefs[Keys.USE_CUSTOM_BOX_COLOR] = payload.useCustomBoxColor
        prefs[Keys.BOX_HUE] = payload.boxHue.coerceIn(0f, 360f)
        prefs[Keys.BOX_SATURATION] = payload.boxSaturation.coerceIn(0f, 1f)
        prefs[Keys.BOX_VALUE] = payload.boxValue.coerceIn(0f, 1f)
        prefs[Keys.AUDIO_SOURCE_MODE] = payload.audioSourceMode.name
        prefs[Keys.AUDIO_QUALITY] = payload.audioQualityPreset.name
        prefs[Keys.ANIMATION_PRESET] = payload.animationPreset.name
        prefs[Keys.LOW_PERF_VISUALIZER] = payload.lowPerformanceVisualizer
        prefs[Keys.SCALE_PRESET] = payload.scalePreset.name
        prefs[Keys.APP_ICON_SCALE] = payload.appIconScale.coerceIn(0.70f, 1.40f)
        prefs[Keys.AUDIO_ICON_SCALE] = payload.audioIconScale.coerceIn(0.70f, 1.40f)
        prefs[Keys.FONT_SCALE] = payload.fontScale.coerceIn(0.70f, 1.35f)
        prefs[Keys.UI_ELEMENT_SCALE] = payload.uiElementScale.coerceIn(0.70f, 1.40f)

        val vis = payload.visualization
        val safeMin = vis.freqMinHz.coerceIn(20, 2000)
        val safeMax = vis.freqMaxHz.coerceIn(maxOf(2000, safeMin + 200), 24000)
        val safeFft = if (vis.fftSize in VisualizationSettings.ALLOWED_FFT_SIZES) vis.fftSize else 1024
        prefs[Keys.VIS_MODE] = vis.mode.name
        prefs[Keys.VIS_SCROLL_DIR] = vis.scrollDirection.name
        prefs[Keys.VIS_WAVE_WINDOW_MS] = vis.waveformWindowMs.coerceIn(
            VisualizationSettings.MIN_WINDOW_MS,
            VisualizationSettings.MAX_WINDOW_MS
        )
        prefs[Keys.VIS_FFT_SIZE] = safeFft
        prefs[Keys.VIS_FREQ_MIN] = safeMin
        prefs[Keys.VIS_FREQ_MAX] = safeMax
        prefs[Keys.VIS_FREQ_UNIT] = vis.frequencyUnit.name
        prefs[Keys.VIS_SPECTRUM_BARS] = vis.spectrumBarCount.coerceIn(16, 64)
        prefs[Keys.VIS_SPECTRUM_SMOOTH] = vis.spectrumSmoothing.coerceIn(0f, 0.95f)
        prefs[Keys.VIS_WAVE_THICKNESS] = vis.waveformThickness.coerceIn(0.5f, 1.8f)
        prefs[Keys.VIS_WAVE_SCALE] = vis.waveformAmplitudeScale.coerceIn(0.5f, 2.5f)
        prefs[Keys.VIS_COLOR] = vis.colorPreset.name
        prefs[Keys.VIS_BG_OPACITY] = vis.backgroundOpacity.coerceIn(0.10f, 0.95f)
        prefs[Keys.VIS_USE_CUSTOM_COLOR] = vis.useCustomColor
        prefs[Keys.VIS_FULL_COLOR_MODE] = vis.fullColorMode
        prefs[Keys.VIS_FULL_COLOR_CONTRAST] = vis.fullColorContrast.coerceIn(
            VisualizationSettings.MIN_FULL_COLOR_CONTRAST,
            VisualizationSettings.MAX_FULL_COLOR_CONTRAST
        )
        prefs[Keys.VIS_FULL_COLOR_LOW_BOOST] = vis.fullColorLowBoost.coerceIn(
            VisualizationSettings.MIN_FULL_COLOR_LOW_BOOST,
            VisualizationSettings.MAX_FULL_COLOR_LOW_BOOST
        )
        prefs[Keys.VIS_FULL_COLOR_SMOOTHING] = vis.fullColorSmoothing.coerceIn(
            VisualizationSettings.MIN_FULL_COLOR_SMOOTHING,
            VisualizationSettings.MAX_FULL_COLOR_SMOOTHING
        )
        prefs[Keys.VIS_CUSTOM_HUE] = vis.customHue.coerceIn(0f, 360f)
        prefs[Keys.VIS_CUSTOM_SATURATION] = vis.customSaturation.coerceIn(0f, 1f)
        prefs[Keys.VIS_CUSTOM_VALUE] = vis.customValue.coerceIn(0f, 1f)
        prefs[Keys.VIS_VN_BAR_COUNT] = vis.vnBarCount.coerceIn(
            VisualizationSettings.MIN_VN_BAR_COUNT,
            VisualizationSettings.MAX_VN_BAR_COUNT
        )
        prefs[Keys.VIS_VN_SENSITIVITY] = vis.vnSensitivity.coerceIn(
            VisualizationSettings.MIN_VN_SENSITIVITY,
            VisualizationSettings.MAX_VN_SENSITIVITY
        )
        prefs[Keys.VIS_VN_BAR_WIDTH_PX] = vis.vnBarWidthPx.coerceIn(
            VisualizationSettings.MIN_VN_BAR_WIDTH_PX,
            VisualizationSettings.MAX_VN_BAR_WIDTH_PX
        )
        prefs[Keys.VIS_VN_SCROLL_SPEED] = vis.vnScrollSpeed.coerceIn(
            VisualizationSettings.MIN_VN_SCROLL_SPEED,
            VisualizationSettings.MAX_VN_SCROLL_SPEED
        )
        prefs[Keys.VIS_VN_SILENCE_THRESHOLD] = vis.vnSilenceThreshold.coerceIn(
            VisualizationSettings.MIN_VN_SILENCE_THRESHOLD,
            VisualizationSettings.MAX_VN_SILENCE_THRESHOLD
        )
        prefs[Keys.VIS_VN_SMOOTHING] = vis.vnSmoothing.coerceIn(
            VisualizationSettings.MIN_VN_SMOOTHING,
            VisualizationSettings.MAX_VN_SMOOTHING
        )
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T {
        if (raw == null) return default
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
    }

    companion object {
        private const val PRESET_BACKUP_FILE_NAME = "preset_backup_latest.json"
    }
}
