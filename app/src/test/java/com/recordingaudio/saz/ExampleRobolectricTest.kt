package com.recordingaudio.saz

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.recordingaudio.saz.data.PresetJsonCodec
import com.recordingaudio.saz.data.PresetValidationResult
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.UserSettings
import com.recordingaudio.saz.model.VisualizationMode
import com.recordingaudio.saz.model.VisualizationSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun readAppNameAndPackageFromContext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertTrue("Expected non-blank app_name", appName.isNotBlank())
        assertEquals("Audio Recording", appName)
        assertEquals("com.recordingaudio.saz", context.packageName)
    }

    @Test
    fun presetJsonCodec_exportsOnlyPresetSettingsAndExcludesSensitiveData() {
        val settings = UserSettings(
            backgroundTemplate = BackgroundTemplate.CUSTOM,
            customBackgroundPath = "/data/user/0/com.recordingaudio.saz/files/backgrounds/secret_photo.jpg",
            updateRepo = "Upsetrarre/PrivateSecretRepo",
            latestReleaseUrl = "https://github.com/Upsetrarre/PrivateSecretRepo/releases/tag/v9",
            developerLoggingEnabled = true,
            bubblePosX = 912,
            bubblePosY = 440,
            visualization = VisualizationSettings(
                fullColorMode = true,
                fullColorContrast = 3.2f,
                fullColorLowBoost = 0.95f,
                fullColorSmoothing = 0.14f
            )
        )
        val json = PresetJsonCodec.exportToJson(settings, appVersion = "0.2.9")

        assertFalse(json.contains("secret_photo.jpg"))
        assertFalse(json.contains("customBackgroundPath"))
        assertFalse(json.contains("PrivateSecretRepo"))
        assertFalse(json.contains("updateRepo"))
        assertFalse(json.contains("latestReleaseUrl"))
        assertFalse(json.contains("developerLoggingEnabled"))
        assertFalse(json.contains("bubblePosX"))
        assertFalse(json.contains("waveformPosX"))

        val parsed = PresetJsonCodec.parseAndValidate(json)
        assertTrue("Expected valid round-trip preset, got $parsed", parsed is PresetValidationResult.Valid)
        val valid = parsed as PresetValidationResult.Valid
        assertEquals(PresetJsonCodec.CURRENT_SCHEMA_VERSION, valid.sourceSchemaVersion)
        assertEquals(BackgroundTemplate.CLEAN, valid.payload.backgroundTemplate)
        assertTrue(valid.payload.visualization.fullColorMode)
        assertEquals(3.2f, valid.payload.visualization.fullColorContrast, 0.001f)
        assertEquals(0.95f, valid.payload.visualization.fullColorLowBoost, 0.001f)
        assertEquals(0.14f, valid.payload.visualization.fullColorSmoothing, 0.001f)
    }

    @Test
    fun presetJsonCodec_migratesLegacyV1AndRejectsInvalidOrFutureSchema() {
        val legacyV1 = """
            {
              "format": "pulsecap_preset",
              "schemaVersion": 1,
              "audioQuality": "HIGH",
              "visMode": "STEREO_WAVEFORM",
              "fullColorMode": true,
              "customBackgroundPath": "/secret/local/path.png"
            }
        """.trimIndent()
        val migrated = PresetJsonCodec.parseAndValidate(legacyV1)
        assertTrue("Expected valid v1 migration, got $migrated", migrated is PresetValidationResult.Valid)
        val v1Ok = migrated as PresetValidationResult.Valid
        assertEquals(1, v1Ok.migratedFromVersion)
        assertEquals(AudioQualityPreset.HIGH, v1Ok.payload.audioQualityPreset)
        assertEquals(VisualizationMode.STEREO_WAVEFORM, v1Ok.payload.visualization.mode)
        assertTrue(v1Ok.payload.visualization.fullColorMode)
        assertTrue(v1Ok.warnings.any { it.contains("dimigrasikan") })
        assertTrue(v1Ok.warnings.any { it.contains("customBackgroundPath") })

        val future = """{"format":"audio_recording_preset","schemaVersion":99}"""
        assertTrue(PresetJsonCodec.parseAndValidate(future) is PresetValidationResult.Invalid)

        val randomJson = """{"name":"my-node-app","version":"1.0.0"}"""
        assertTrue(PresetJsonCodec.parseAndValidate(randomJson) is PresetValidationResult.Invalid)

        val badRange = """
            {
              "format": "audio_recording_preset",
              "schemaVersion": 2,
              "visualization": {
                "fullColorContrast": 99.0,
                "fftSize": 777
              }
            }
        """.trimIndent()
        val badRes = PresetJsonCodec.parseAndValidate(badRange)
        assertTrue(badRes is PresetValidationResult.Invalid)
        assertTrue((badRes as PresetValidationResult.Invalid).details.size >= 2)
    }

    @Test
    fun updateChecker_validatesUrlsDigestsAndPrefersArm64Apk() {
        val checker = com.recordingaudio.saz.update.UpdateChecker
        assertEquals(
            "https://github.com/Upsetrarre/PulseCap/releases/download/v0.2.9/app.apk",
            checker.safeApkDownloadUrl("https://github.com/Upsetrarre/PulseCap/releases/download/v0.2.9/app.apk")
        )
        assertEquals(
            "https://objects.githubusercontent.com/some/path.apk",
            checker.safeApkDownloadUrl("https://objects.githubusercontent.com/some/path.apk")
        )
        assertEquals(null, checker.safeApkDownloadUrl("http://github.com/insecure.apk"))
        assertEquals(null, checker.safeApkDownloadUrl("https://evil.example.com/fake.apk"))

        val validHex = "a".repeat(64)
        assertEquals(validHex, checker.parseSha256Digest("sha256:${"A".repeat(64)}"))
        assertEquals(null, checker.parseSha256Digest("md5:1234"))

        assertEquals(
            "Audio-Recording-v0.2.9.apk",
            checker.sanitizeApkFileName("../../evil/Audio-Recording-v0.2.9.apk")
        )

        val assets = org.json.JSONArray(
            """
            [
              {"name": "source-code.zip", "browser_download_url": "https://github.com/Upsetrarre/PulseCap/releases/download/v0.2.9/source-code.zip", "size": 1000},
              {"name": "Audio-Recording-universal.apk", "browser_download_url": "https://github.com/Upsetrarre/PulseCap/releases/download/v0.2.9/Audio-Recording-universal.apk", "size": 20000},
              {"name": "Audio-Recording-evil.apk", "browser_download_url": "https://evil.example.com/bad.apk", "size": 20000},
              {"name": "Audio-Recording-arm64-v8a-v0.2.9.apk", "browser_download_url": "https://github.com/Upsetrarre/PulseCap/releases/download/v0.2.9/Audio-Recording-arm64-v8a-v0.2.9.apk", "size": 15000, "digest": "sha256:$validHex"}
            ]
            """.trimIndent()
        )
        val picked = checker.selectBestApkAsset(assets)
        assertEquals("Audio-Recording-arm64-v8a-v0.2.9.apk", picked?.name)
        assertEquals(validHex, picked?.sha256)
        assertEquals(15000L, picked?.sizeBytes)
    }
}
