package com.recordingaudio.saz.data

import com.recordingaudio.saz.model.AnimationPreset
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
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Strict allowlist preset snapshot containing ONLY user-tunable appearance, audio,
 * behavior, scaling, and visualization settings.
 *
 * Explicitly excludes all internal, device-specific, or sensitive data:
 * - No local file paths (customBackgroundPath, logs, recordings)
 * - No overlay window coordinates or runtime permissions/states
 * - No update repo/URLs, timestamps, or cached release info
 * - No developer logging toggles, diagnostic logs, crash reports, or audio data
 */
data class PresetPayload(
    val backgroundTemplate: BackgroundTemplate = BackgroundTemplate.CLEAN,
    val backgroundBlurPercent: Int = 25,
    val boxStyleTemplate: BoxStyleTemplate = BoxStyleTemplate.SMOKED,
    val boxColorPreset: BoxColorPreset = BoxColorPreset.DEFAULT,
    val boxBlur: Float = 0.50f,
    val useCustomThemeColor: Boolean = false,
    val themeHue: Float = 199f,
    val themeSaturation: Float = 0.77f,
    val themeValue: Float = 0.96f,
    val useCustomBoxColor: Boolean = false,
    val boxHue: Float = 220f,
    val boxSaturation: Float = 0.38f,
    val boxValue: Float = 0.28f,
    val audioSourceMode: AudioSourceMode = AudioSourceMode.INTERNAL,
    val audioQualityPreset: AudioQualityPreset = AudioQualityPreset.LOSSLESS,
    val animationPreset: AnimationPreset = AnimationPreset.BETTER,
    val lowPerformanceVisualizer: Boolean = false,
    val scalePreset: ScalePreset = ScalePreset.NORMAL,
    val appIconScale: Float = 1.0f,
    val audioIconScale: Float = 1.0f,
    val fontScale: Float = 1.0f,
    val uiElementScale: Float = 1.0f,
    val visualization: VisualizationSettings = VisualizationSettings()
)

sealed interface PresetValidationResult {
    data class Valid(
        val payload: PresetPayload,
        val sourceSchemaVersion: Int,
        val migratedFromVersion: Int? = null,
        val warnings: List<String> = emptyList()
    ) : PresetValidationResult

    data class Invalid(
        val reason: String,
        val details: List<String> = emptyList()
    ) : PresetValidationResult
}

data class PresetImportResult(
    val applied: PresetPayload,
    val sourceSchemaVersion: Int,
    val migratedFromVersion: Int?,
    val warnings: List<String>,
    val backupSaved: Boolean
)

/**
 * Validates, migrates (v1 -> v2), serializes, and parses JSON preset files using only
 * Android's built-in org.json API (zero extra dependencies).
 */
object PresetJsonCodec {
    const val FORMAT_ID = "audio_recording_preset"
    const val LEGACY_FORMAT_ID = "pulsecap_preset"
    const val CURRENT_SCHEMA_VERSION = 2
    const val MIN_SCHEMA_VERSION = 1
    const val MAX_IMPORT_BYTES = 256 * 1024 // 256 KB safety cap

    private val ALLOWED_FORMATS = setOf(FORMAT_ID, LEGACY_FORMAT_ID)

    // Strict allowlist of keys for internal-data safety verification & warnings
    private val KNOWN_TOP_LEVEL_KEYS = setOf(
        "format",
        "schemaVersion",
        "exportedAt",
        "appVersion",
        "appearance",
        "audio",
        "behavior",
        "visualization",
        // Legacy v1 flat keys accepted for migration
        "backgroundTemplate",
        "backgroundBlurPercent",
        "boxStyleTemplate",
        "boxColorPreset",
        "boxBlur",
        "useCustomThemeColor",
        "themeHue",
        "themeSaturation",
        "themeValue",
        "useCustomBoxColor",
        "boxHue",
        "boxSaturation",
        "boxValue",
        "audioSourceMode",
        "audioQualityPreset",
        "audioQuality",
        "animationPreset",
        "lowPerformanceVisualizer",
        "scalePreset",
        "appIconScale",
        "audioIconScale",
        "fontScale",
        "uiElementScale",
        "visMode",
        "fullColorMode"
    )

    private val FORBIDDEN_SENSITIVE_KEYS = setOf(
        "customBackgroundPath",
        "custom_bg_path",
        "recordings",
        "logs",
        "diagnostic_logs",
        "crashLog",
        "updateRepo",
        "latestReleaseUrl",
        "developerLoggingEnabled",
        "token",
        "apiKey",
        "password",
        "secret",
        "email"
    )

    fun buildExportFileName(timestampMs: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }
        return "audio_recording_preset_v${CURRENT_SCHEMA_VERSION}_${sdf.format(Date(timestampMs))}.json"
    }

    /** Extracts only safe preset fields from [UserSettings]; never includes paths or internal data. */
    fun fromUserSettings(settings: UserSettings): PresetPayload {
        // Never export CUSTOM background template because customBackgroundPath is a local device path.
        val exportTemplate = if (settings.backgroundTemplate == BackgroundTemplate.CUSTOM) {
            BackgroundTemplate.CLEAN
        } else {
            settings.backgroundTemplate
        }
        return PresetPayload(
            backgroundTemplate = exportTemplate,
            backgroundBlurPercent = settings.backgroundBlurPercent.coerceIn(0, 100),
            boxStyleTemplate = settings.boxStyleTemplate,
            boxColorPreset = settings.boxColorPreset,
            boxBlur = settings.boxBlur.coerceIn(0.01f, 1.0f),
            useCustomThemeColor = settings.useCustomThemeColor,
            themeHue = settings.themeHue.coerceIn(0f, 360f),
            themeSaturation = settings.themeSaturation.coerceIn(0f, 1f),
            themeValue = settings.themeValue.coerceIn(0f, 1f),
            useCustomBoxColor = settings.useCustomBoxColor,
            boxHue = settings.boxHue.coerceIn(0f, 360f),
            boxSaturation = settings.boxSaturation.coerceIn(0f, 1f),
            boxValue = settings.boxValue.coerceIn(0f, 1f),
            audioSourceMode = settings.audioSourceMode,
            audioQualityPreset = settings.audioQualityPreset,
            animationPreset = settings.animationPreset,
            lowPerformanceVisualizer = settings.lowPerformanceVisualizer,
            scalePreset = settings.scalePreset,
            appIconScale = settings.appIconScale.coerceIn(0.70f, 1.40f),
            audioIconScale = settings.audioIconScale.coerceIn(0.70f, 1.40f),
            fontScale = settings.fontScale.coerceIn(0.70f, 1.35f),
            uiElementScale = settings.uiElementScale.coerceIn(0.70f, 1.40f),
            visualization = sanitizeVisualization(settings.visualization)
        )
    }

    fun exportToJson(
        settings: UserSettings,
        appVersion: String = "",
        timestampMs: Long = System.currentTimeMillis()
    ): String = exportPayloadToJson(fromUserSettings(settings), appVersion, timestampMs)

    fun exportPayloadToJson(
        payload: PresetPayload,
        appVersion: String = "",
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        val isoUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(timestampMs))

        val vis = sanitizeVisualization(payload.visualization)
        val appearance = JSONObject().apply {
            val safeTpl = if (payload.backgroundTemplate == BackgroundTemplate.CUSTOM) {
                BackgroundTemplate.CLEAN
            } else {
                payload.backgroundTemplate
            }
            put("backgroundTemplate", safeTpl.name)
            put("backgroundBlurPercent", payload.backgroundBlurPercent.coerceIn(0, 100))
            put("boxStyleTemplate", payload.boxStyleTemplate.name)
            put("boxColorPreset", payload.boxColorPreset.name)
            put("boxBlur", round4(payload.boxBlur.coerceIn(0.01f, 1.0f)))
            put("useCustomThemeColor", payload.useCustomThemeColor)
            put("themeHue", round4(payload.themeHue.coerceIn(0f, 360f)))
            put("themeSaturation", round4(payload.themeSaturation.coerceIn(0f, 1f)))
            put("themeValue", round4(payload.themeValue.coerceIn(0f, 1f)))
            put("useCustomBoxColor", payload.useCustomBoxColor)
            put("boxHue", round4(payload.boxHue.coerceIn(0f, 360f)))
            put("boxSaturation", round4(payload.boxSaturation.coerceIn(0f, 1f)))
            put("boxValue", round4(payload.boxValue.coerceIn(0f, 1f)))
        }

        val audio = JSONObject().apply {
            put("audioSourceMode", payload.audioSourceMode.name)
            put("audioQualityPreset", payload.audioQualityPreset.name)
        }

        val behavior = JSONObject().apply {
            put("animationPreset", payload.animationPreset.name)
            put("lowPerformanceVisualizer", payload.lowPerformanceVisualizer)
            put("scalePreset", payload.scalePreset.name)
            put("appIconScale", round4(payload.appIconScale.coerceIn(0.70f, 1.40f)))
            put("audioIconScale", round4(payload.audioIconScale.coerceIn(0.70f, 1.40f)))
            put("fontScale", round4(payload.fontScale.coerceIn(0.70f, 1.35f)))
            put("uiElementScale", round4(payload.uiElementScale.coerceIn(0.70f, 1.40f)))
        }

        val visualization = JSONObject().apply {
            put("mode", vis.mode.name)
            put("scrollDirection", vis.scrollDirection.name)
            put("waveformWindowMs", vis.waveformWindowMs)
            put("fftSize", vis.fftSize)
            put("freqMinHz", vis.freqMinHz)
            put("freqMaxHz", vis.freqMaxHz)
            put("frequencyUnit", vis.frequencyUnit.name)
            put("spectrumBarCount", vis.spectrumBarCount)
            put("spectrumSmoothing", round4(vis.spectrumSmoothing))
            put("waveformThickness", round4(vis.waveformThickness))
            put("waveformAmplitudeScale", round4(vis.waveformAmplitudeScale))
            put("colorPreset", vis.colorPreset.name)
            put("backgroundOpacity", round4(vis.backgroundOpacity))
            put("useCustomColor", vis.useCustomColor)
            put("fullColorMode", vis.fullColorMode)
            put("fullColorContrast", round4(vis.fullColorContrast))
            put("fullColorLowBoost", round4(vis.fullColorLowBoost))
            put("fullColorSmoothing", round4(vis.fullColorSmoothing))
            put("customHue", round4(vis.customHue))
            put("customSaturation", round4(vis.customSaturation))
            put("customValue", round4(vis.customValue))
            put("vnBarCount", vis.vnBarCount)
            put("vnSensitivity", round4(vis.vnSensitivity))
            put("vnBarWidthPx", round4(vis.vnBarWidthPx))
            put("vnScrollSpeed", vis.vnScrollSpeed)
            put("vnSilenceThreshold", round4(vis.vnSilenceThreshold))
            put("vnSmoothing", round4(vis.vnSmoothing))
        }

        val root = JSONObject().apply {
            put("format", FORMAT_ID)
            put("schemaVersion", CURRENT_SCHEMA_VERSION)
            put("exportedAt", isoUtc)
            if (appVersion.isNotBlank()) put("appVersion", appVersion)
            put("appearance", appearance)
            put("audio", audio)
            put("behavior", behavior)
            put("visualization", visualization)
        }
        return root.toString(2)
    }

    /**
     * Parses and strictly validates a JSON preset string.
     * Supports schemaVersion 1 (flat or nested legacy presets) with automatic migration to v2.
     */
    fun parseAndValidate(
        rawJson: String,
        fallback: PresetPayload = PresetPayload()
    ): PresetValidationResult {
        val byteLen = rawJson.toByteArray(Charsets.UTF_8).size
        if (byteLen == 0 || rawJson.isBlank()) {
            return PresetValidationResult.Invalid("File JSON kosong.")
        }
        if (byteLen > MAX_IMPORT_BYTES) {
            return PresetValidationResult.Invalid("Ukuran file melebihi batas aman (maks 256 KB).")
        }

        val root = try {
            val trimmed = rawJson.trimStart('\uFEFF').trim()
            if (!trimmed.startsWith("{")) {
                return PresetValidationResult.Invalid("Format JSON harus berupa objek {...}.")
            }
            JSONObject(trimmed)
        } catch (e: Exception) {
            return PresetValidationResult.Invalid(
                reason = "JSON tidak valid atau rusak.",
                details = listOf(e.message ?: "Parse error")
            )
        }

        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        // Format check (required so arbitrary JSON files are rejected)
        val rawFormat = if (root.has("format") && !root.isNull("format")) {
            root.opt("format") as? String
        } else {
            null
        }
        if (rawFormat == null || rawFormat !in ALLOWED_FORMATS) {
            return PresetValidationResult.Invalid(
                reason = "Bukan file preset Audio Recording yang valid.",
                details = listOf("Field 'format' tidak cocok atau tidak ada (ditemukan: ${rawFormat ?: "kosong"}).")
            )
        }

        // Schema version check
        val schemaVersion = readStrictInt(root, "schemaVersion", errors)
            ?: return PresetValidationResult.Invalid(
                reason = "Versi skema preset tidak valid atau tidak ada.",
                details = if (errors.isNotEmpty()) errors else listOf("Field 'schemaVersion' wajib berupa angka bulat.")
            )
        if (schemaVersion < MIN_SCHEMA_VERSION) {
            return PresetValidationResult.Invalid(
                reason = "Versi skema tidak didukung (v$schemaVersion)."
            )
        }
        if (schemaVersion > CURRENT_SCHEMA_VERSION) {
            return PresetValidationResult.Invalid(
                reason = "Versi skema preset (v$schemaVersion) lebih baru dari versi aplikasi ini (maks v$CURRENT_SCHEMA_VERSION).",
                details = listOf("Perbarui aplikasi untuk mengimpor preset versi ini.")
            )
        }

        // Reject unknown sensitive keys loudly? Warn and strictly IGNORE them so old/extra metadata
        // never leaks into app state.
        val keyIter = root.keys()
        while (keyIter.hasNext()) {
            val k = keyIter.next()
            if (k in FORBIDDEN_SENSITIVE_KEYS) {
                warnings.add("Field internal '$k' diabaikan demi keamanan.")
            } else if (k !in KNOWN_TOP_LEVEL_KEYS) {
                warnings.add("Field tidak dikenal '$k' diabaikan.")
            }
        }

        val migratedFrom = if (schemaVersion < CURRENT_SCHEMA_VERSION) {
            warnings.add("Preset skema v$schemaVersion dimigrasikan otomatis ke v$CURRENT_SCHEMA_VERSION.")
            schemaVersion
        } else {
            null
        }

        // v2 uses nested sections; v1 may be flat or nested
        val appearanceObj = root.optJSONObject("appearance") ?: if (schemaVersion == 1) root else null
        val audioObj = root.optJSONObject("audio") ?: if (schemaVersion == 1) root else null
        val behaviorObj = root.optJSONObject("behavior") ?: if (schemaVersion == 1) root else null
        val visObj = root.optJSONObject("visualization") ?: if (schemaVersion == 1) root else null

        if (root.has("appearance") && root.optJSONObject("appearance") == null) {
            errors.add("Bagian 'appearance' harus berupa objek.")
        }
        if (root.has("audio") && root.optJSONObject("audio") == null) {
            errors.add("Bagian 'audio' harus berupa objek.")
        }
        if (root.has("behavior") && root.optJSONObject("behavior") == null) {
            errors.add("Bagian 'behavior' harus berupa objek.")
        }
        if (root.has("visualization") && root.optJSONObject("visualization") == null) {
            errors.add("Bagian 'visualization' harus berupa objek.")
        }

        var parsedTemplate = fallback.backgroundTemplate.takeUnless { it == BackgroundTemplate.CUSTOM } ?: BackgroundTemplate.CLEAN
        var bgBlur = fallback.backgroundBlurPercent
        var boxStyleTemplate = fallback.boxStyleTemplate
        var boxColorPreset = fallback.boxColorPreset
        var boxBlur = fallback.boxBlur
        var useCustomThemeColor = fallback.useCustomThemeColor
        var themeHue = fallback.themeHue
        var themeSat = fallback.themeSaturation
        var themeVal = fallback.themeValue
        var useCustomBoxColor = fallback.useCustomBoxColor
        var boxHue = fallback.boxHue
        var boxSat = fallback.boxSaturation
        var boxVal = fallback.boxValue

        if (appearanceObj != null) {
            if (appearanceObj.has("backgroundTemplate")) {
                val tpl = readEnum<BackgroundTemplate>(appearanceObj, "backgroundTemplate", errors)
                if (tpl == BackgroundTemplate.CUSTOM) {
                    warnings.add("Template 'CUSTOM' tidak membawa path gambar lokal; diganti ke 'CLEAN'.")
                    parsedTemplate = BackgroundTemplate.CLEAN
                } else if (tpl != null) {
                    parsedTemplate = tpl
                }
            }
            bgBlur = readIntInRange(appearanceObj, "backgroundBlurPercent", 0, 100, bgBlur, errors)
            boxStyleTemplate = readEnumOrKeep(appearanceObj, "boxStyleTemplate", boxStyleTemplate, errors)
            boxColorPreset = readEnumOrKeep(appearanceObj, "boxColorPreset", boxColorPreset, errors)
            boxBlur = readFloatInRange(appearanceObj, "boxBlur", 0.01f, 1.0f, boxBlur, errors)
            useCustomThemeColor = readBoolOrKeep(appearanceObj, "useCustomThemeColor", useCustomThemeColor, errors)
            themeHue = readFloatInRange(appearanceObj, "themeHue", 0f, 360f, themeHue, errors)
            themeSat = readFloatInRange(appearanceObj, "themeSaturation", 0f, 1f, themeSat, errors)
            themeVal = readFloatInRange(appearanceObj, "themeValue", 0f, 1f, themeVal, errors)
            useCustomBoxColor = readBoolOrKeep(appearanceObj, "useCustomBoxColor", useCustomBoxColor, errors)
            boxHue = readFloatInRange(appearanceObj, "boxHue", 0f, 360f, boxHue, errors)
            boxSat = readFloatInRange(appearanceObj, "boxSaturation", 0f, 1f, boxSat, errors)
            boxVal = readFloatInRange(appearanceObj, "boxValue", 0f, 1f, boxVal, errors)
        }

        var audioSourceMode = fallback.audioSourceMode
        var audioQualityPreset = fallback.audioQualityPreset
        if (audioObj != null) {
            audioSourceMode = readEnumOrKeep(audioObj, "audioSourceMode", audioSourceMode, errors)
            val qualityKey = when {
                audioObj.has("audioQualityPreset") -> "audioQualityPreset"
                schemaVersion == 1 && audioObj.has("audioQuality") -> "audioQuality"
                else -> null
            }
            if (qualityKey != null) {
                audioQualityPreset = readEnumOrKeep(audioObj, qualityKey, audioQualityPreset, errors)
            }
        }

        var animationPreset = fallback.animationPreset
        var lowPerf = fallback.lowPerformanceVisualizer
        var scalePreset = fallback.scalePreset
        var appIconScale = fallback.appIconScale
        var audioIconScale = fallback.audioIconScale
        var fontScale = fallback.fontScale
        var uiElementScale = fallback.uiElementScale
        if (behaviorObj != null) {
            animationPreset = readEnumOrKeep(behaviorObj, "animationPreset", animationPreset, errors)
            lowPerf = readBoolOrKeep(behaviorObj, "lowPerformanceVisualizer", lowPerf, errors)
            scalePreset = readEnumOrKeep(behaviorObj, "scalePreset", scalePreset, errors)
            appIconScale = readFloatInRange(behaviorObj, "appIconScale", 0.70f, 1.40f, appIconScale, errors)
            audioIconScale = readFloatInRange(behaviorObj, "audioIconScale", 0.70f, 1.40f, audioIconScale, errors)
            fontScale = readFloatInRange(behaviorObj, "fontScale", 0.70f, 1.35f, fontScale, errors)
            uiElementScale = readFloatInRange(behaviorObj, "uiElementScale", 0.70f, 1.40f, uiElementScale, errors)
        }

        val fbVis = sanitizeVisualization(fallback.visualization)
        var vis = fbVis
        if (visObj != null) {
            val modeKey = when {
                visObj.has("mode") -> "mode"
                schemaVersion == 1 && visObj.has("visMode") -> "visMode"
                else -> null
            }
            val mode = if (modeKey != null) readEnumOrKeep(visObj, modeKey, fbVis.mode, errors) else fbVis.mode
            val scrollDir = readEnumOrKeep(visObj, "scrollDirection", fbVis.scrollDirection, errors)
            val windowMs = readIntInRange(
                visObj,
                "waveformWindowMs",
                VisualizationSettings.MIN_WINDOW_MS,
                VisualizationSettings.MAX_WINDOW_MS,
                fbVis.waveformWindowMs,
                errors
            )
            val fftSize = if (visObj.has("fftSize")) {
                val parsed = readStrictInt(visObj, "fftSize", errors)
                if (parsed != null && parsed !in VisualizationSettings.ALLOWED_FFT_SIZES) {
                    errors.add("fftSize ($parsed) harus salah satu dari ${VisualizationSettings.ALLOWED_FFT_SIZES}.")
                    fbVis.fftSize
                } else {
                    parsed ?: fbVis.fftSize
                }
            } else {
                fbVis.fftSize
            }
            val freqMin = readIntInRange(visObj, "freqMinHz", 20, 2000, fbVis.freqMinHz, errors)
            val freqMax = readIntInRange(visObj, "freqMaxHz", 2000, 24000, fbVis.freqMaxHz, errors)
            if (freqMax < freqMin + 200) {
                errors.add("freqMaxHz ($freqMax) harus minimal 200 Hz lebih besar dari freqMinHz ($freqMin).")
            }
            val freqUnit = readEnumOrKeep(visObj, "frequencyUnit", fbVis.frequencyUnit, errors)
            val specBars = readIntInRange(visObj, "spectrumBarCount", 16, 64, fbVis.spectrumBarCount, errors)
            val specSmooth = readFloatInRange(visObj, "spectrumSmoothing", 0f, 0.95f, fbVis.spectrumSmoothing, errors)
            val waveThick = readFloatInRange(visObj, "waveformThickness", 0.5f, 1.8f, fbVis.waveformThickness, errors)
            val waveScale = readFloatInRange(visObj, "waveformAmplitudeScale", 0.5f, 2.5f, fbVis.waveformAmplitudeScale, errors)
            val colorPreset = readEnumOrKeep(visObj, "colorPreset", fbVis.colorPreset, errors)
            val bgOpacity = readFloatInRange(visObj, "backgroundOpacity", 0.10f, 0.95f, fbVis.backgroundOpacity, errors)
            val useCustomColor = readBoolOrKeep(visObj, "useCustomColor", fbVis.useCustomColor, errors)
            val fullColorMode = readBoolOrKeep(visObj, "fullColorMode", fbVis.fullColorMode, errors)
            val fcContrast = readFloatInRange(
                visObj,
                "fullColorContrast",
                VisualizationSettings.MIN_FULL_COLOR_CONTRAST,
                VisualizationSettings.MAX_FULL_COLOR_CONTRAST,
                fbVis.fullColorContrast,
                errors
            )
            val fcLowBoost = readFloatInRange(
                visObj,
                "fullColorLowBoost",
                VisualizationSettings.MIN_FULL_COLOR_LOW_BOOST,
                VisualizationSettings.MAX_FULL_COLOR_LOW_BOOST,
                fbVis.fullColorLowBoost,
                errors
            )
            val fcSmoothing = readFloatInRange(
                visObj,
                "fullColorSmoothing",
                VisualizationSettings.MIN_FULL_COLOR_SMOOTHING,
                VisualizationSettings.MAX_FULL_COLOR_SMOOTHING,
                fbVis.fullColorSmoothing,
                errors
            )
            val customHue = readFloatInRange(visObj, "customHue", 0f, 360f, fbVis.customHue, errors)
            val customSat = readFloatInRange(visObj, "customSaturation", 0f, 1f, fbVis.customSaturation, errors)
            val customVal = readFloatInRange(visObj, "customValue", 0f, 1f, fbVis.customValue, errors)
            val vnBarCount = readIntInRange(
                visObj,
                "vnBarCount",
                VisualizationSettings.MIN_VN_BAR_COUNT,
                VisualizationSettings.MAX_VN_BAR_COUNT,
                fbVis.vnBarCount,
                errors
            )
            val vnSens = readFloatInRange(
                visObj,
                "vnSensitivity",
                VisualizationSettings.MIN_VN_SENSITIVITY,
                VisualizationSettings.MAX_VN_SENSITIVITY,
                fbVis.vnSensitivity,
                errors
            )
            val vnWidth = readFloatInRange(
                visObj,
                "vnBarWidthPx",
                VisualizationSettings.MIN_VN_BAR_WIDTH_PX,
                VisualizationSettings.MAX_VN_BAR_WIDTH_PX,
                fbVis.vnBarWidthPx,
                errors
            )
            val vnSpeed = readIntInRange(
                visObj,
                "vnScrollSpeed",
                VisualizationSettings.MIN_VN_SCROLL_SPEED,
                VisualizationSettings.MAX_VN_SCROLL_SPEED,
                fbVis.vnScrollSpeed,
                errors
            )
            val vnSilence = readFloatInRange(
                visObj,
                "vnSilenceThreshold",
                VisualizationSettings.MIN_VN_SILENCE_THRESHOLD,
                VisualizationSettings.MAX_VN_SILENCE_THRESHOLD,
                fbVis.vnSilenceThreshold,
                errors
            )
            val vnSmooth = readFloatInRange(
                visObj,
                "vnSmoothing",
                VisualizationSettings.MIN_VN_SMOOTHING,
                VisualizationSettings.MAX_VN_SMOOTHING,
                fbVis.vnSmoothing,
                errors
            )
            vis = VisualizationSettings(
                mode = mode,
                scrollDirection = scrollDir,
                waveformWindowMs = windowMs,
                fftSize = fftSize,
                freqMinHz = freqMin,
                freqMaxHz = freqMax,
                frequencyUnit = freqUnit,
                spectrumBarCount = specBars,
                spectrumSmoothing = specSmooth,
                waveformThickness = waveThick,
                waveformAmplitudeScale = waveScale,
                colorPreset = colorPreset,
                backgroundOpacity = bgOpacity,
                useCustomColor = useCustomColor,
                fullColorMode = fullColorMode,
                fullColorContrast = fcContrast,
                fullColorLowBoost = fcLowBoost,
                fullColorSmoothing = fcSmoothing,
                customHue = customHue,
                customSaturation = customSat,
                customValue = customVal,
                vnBarCount = vnBarCount,
                vnSensitivity = vnSens,
                vnBarWidthPx = vnWidth,
                vnScrollSpeed = vnSpeed,
                vnSilenceThreshold = vnSilence,
                vnSmoothing = vnSmooth
            )
        }

        if (errors.isNotEmpty()) {
            return PresetValidationResult.Invalid(
                reason = "Ada ${errors.size} nilai preset yang tidak valid. Preset lama tidak diubah.",
                details = errors.take(8)
            )
        }

        return PresetValidationResult.Valid(
            payload = PresetPayload(
                backgroundTemplate = parsedTemplate,
                backgroundBlurPercent = bgBlur,
                boxStyleTemplate = boxStyleTemplate,
                boxColorPreset = boxColorPreset,
                boxBlur = boxBlur,
                useCustomThemeColor = useCustomThemeColor,
                themeHue = themeHue,
                themeSaturation = themeSat,
                themeValue = themeVal,
                useCustomBoxColor = useCustomBoxColor,
                boxHue = boxHue,
                boxSaturation = boxSat,
                boxValue = boxVal,
                audioSourceMode = audioSourceMode,
                audioQualityPreset = audioQualityPreset,
                animationPreset = animationPreset,
                lowPerformanceVisualizer = lowPerf,
                scalePreset = scalePreset,
                appIconScale = appIconScale,
                audioIconScale = audioIconScale,
                fontScale = fontScale,
                uiElementScale = uiElementScale,
                visualization = vis
            ),
            sourceSchemaVersion = schemaVersion,
            migratedFromVersion = migratedFrom,
            warnings = warnings
        )
    }

    private fun sanitizeVisualization(vis: VisualizationSettings): VisualizationSettings {
        val safeMin = vis.freqMinHz.coerceIn(20, 2000)
        val safeMax = vis.freqMaxHz.coerceIn(maxOf(2000, safeMin + 200), 24000)
        val safeFft = if (vis.fftSize in VisualizationSettings.ALLOWED_FFT_SIZES) vis.fftSize else 1024
        return vis.copy(
            waveformWindowMs = vis.waveformWindowMs.coerceIn(VisualizationSettings.MIN_WINDOW_MS, VisualizationSettings.MAX_WINDOW_MS),
            fftSize = safeFft,
            freqMinHz = safeMin,
            freqMaxHz = safeMax,
            spectrumBarCount = vis.spectrumBarCount.coerceIn(16, 64),
            spectrumSmoothing = vis.spectrumSmoothing.coerceIn(0f, 0.95f),
            waveformThickness = vis.waveformThickness.coerceIn(0.5f, 1.8f),
            waveformAmplitudeScale = vis.waveformAmplitudeScale.coerceIn(0.5f, 2.5f),
            backgroundOpacity = vis.backgroundOpacity.coerceIn(0.10f, 0.95f),
            fullColorContrast = vis.fullColorContrast.coerceIn(VisualizationSettings.MIN_FULL_COLOR_CONTRAST, VisualizationSettings.MAX_FULL_COLOR_CONTRAST),
            fullColorLowBoost = vis.fullColorLowBoost.coerceIn(VisualizationSettings.MIN_FULL_COLOR_LOW_BOOST, VisualizationSettings.MAX_FULL_COLOR_LOW_BOOST),
            fullColorSmoothing = vis.fullColorSmoothing.coerceIn(VisualizationSettings.MIN_FULL_COLOR_SMOOTHING, VisualizationSettings.MAX_FULL_COLOR_SMOOTHING),
            customHue = vis.customHue.coerceIn(0f, 360f),
            customSaturation = vis.customSaturation.coerceIn(0f, 1f),
            customValue = vis.customValue.coerceIn(0f, 1f),
            vnBarCount = vis.vnBarCount.coerceIn(VisualizationSettings.MIN_VN_BAR_COUNT, VisualizationSettings.MAX_VN_BAR_COUNT),
            vnSensitivity = vis.vnSensitivity.coerceIn(VisualizationSettings.MIN_VN_SENSITIVITY, VisualizationSettings.MAX_VN_SENSITIVITY),
            vnBarWidthPx = vis.vnBarWidthPx.coerceIn(VisualizationSettings.MIN_VN_BAR_WIDTH_PX, VisualizationSettings.MAX_VN_BAR_WIDTH_PX),
            vnScrollSpeed = vis.vnScrollSpeed.coerceIn(VisualizationSettings.MIN_VN_SCROLL_SPEED, VisualizationSettings.MAX_VN_SCROLL_SPEED),
            vnSilenceThreshold = vis.vnSilenceThreshold.coerceIn(VisualizationSettings.MIN_VN_SILENCE_THRESHOLD, VisualizationSettings.MAX_VN_SILENCE_THRESHOLD),
            vnSmoothing = vis.vnSmoothing.coerceIn(VisualizationSettings.MIN_VN_SMOOTHING, VisualizationSettings.MAX_VN_SMOOTHING)
        )
    }

    private fun round4(v: Float): Double = kotlin.math.round(v.toDouble() * 10000.0) / 10000.0

    private fun readStrictInt(obj: JSONObject, key: String, errors: MutableList<String>): Int? {
        if (!obj.has(key) || obj.isNull(key)) {
            errors.add("Field '$key' tidak ditemukan.")
            return null
        }
        val raw = obj.opt(key)
        if (raw is Boolean || raw is String || raw is JSONObject || raw is JSONArray) {
            errors.add("Field '$key' harus berupa angka bulat.")
            return null
        }
        val num = (raw as? Number)?.toDouble()
        if (num == null || !num.isFinite() || num % 1.0 != 0.0 || num < Int.MIN_VALUE || num > Int.MAX_VALUE) {
            errors.add("Field '$key' harus berupa angka bulat yang valid.")
            return null
        }
        return num.toInt()
    }

    private fun readIntInRange(
        obj: JSONObject,
        key: String,
        min: Int,
        max: Int,
        fallback: Int,
        errors: MutableList<String>
    ): Int {
        if (!obj.has(key)) return fallback
        val parsed = readStrictInt(obj, key, errors) ?: return fallback
        if (parsed < min || parsed > max) {
            errors.add("'$key' ($parsed) di luar rentang [$min..$max].")
            return fallback
        }
        return parsed
    }

    private fun readFloatInRange(
        obj: JSONObject,
        key: String,
        min: Float,
        max: Float,
        fallback: Float,
        errors: MutableList<String>
    ): Float {
        if (!obj.has(key)) return fallback
        if (obj.isNull(key)) {
            errors.add("Field '$key' tidak boleh null.")
            return fallback
        }
        val raw = obj.opt(key)
        if (raw is Boolean || raw is String || raw is JSONObject || raw is JSONArray) {
            errors.add("Field '$key' harus berupa angka.")
            return fallback
        }
        val d = (raw as? Number)?.toDouble()
        if (d == null || !d.isFinite()) {
            errors.add("Field '$key' bukan angka valid.")
            return fallback
        }
        val f = d.toFloat()
        if (f < min || f > max) {
            errors.add("'$key' ($f) di luar rentang [$min..$max].")
            return fallback
        }
        return f
    }

    private fun readBoolOrKeep(
        obj: JSONObject,
        key: String,
        fallback: Boolean,
        errors: MutableList<String>
    ): Boolean {
        if (!obj.has(key)) return fallback
        val raw = obj.opt(key)
        if (raw !is Boolean) {
            errors.add("Field '$key' harus berupa true/false.")
            return fallback
        }
        return raw
    }

    private inline fun <reified T : Enum<T>> readEnum(
        obj: JSONObject,
        key: String,
        errors: MutableList<String>
    ): T? {
        if (!obj.has(key) || obj.isNull(key)) {
            errors.add("Field '$key' tidak boleh null.")
            return null
        }
        val raw = obj.opt(key) as? String
        if (raw == null) {
            errors.add("Field '$key' harus berupa teks.")
            return null
        }
        val parsed = runCatching { enumValueOf<T>(raw.trim().uppercase(Locale.US)) }.getOrNull()
        if (parsed == null) {
            val allowed = enumValues<T>().joinToString("/") { it.name }
            errors.add("Nilai '$raw' tidak valid untuk '$key' (pilihan: $allowed).")
        }
        return parsed
    }

    private inline fun <reified T : Enum<T>> readEnumOrKeep(
        obj: JSONObject,
        key: String,
        fallback: T,
        errors: MutableList<String>
    ): T {
        if (!obj.has(key)) return fallback
        return readEnum<T>(obj, key, errors) ?: fallback
    }
}
