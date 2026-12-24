package com.recordingaudio.saz.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.BuildConfig
import com.recordingaudio.saz.R
import com.recordingaudio.saz.ui.components.GlassCard
import com.recordingaudio.saz.ui.components.GlassDefaults
import com.recordingaudio.saz.ui.theme.LocalAppScaling

private const val SOURCE_REPO_URL = "https://github.com/Upsetrarre/PulseCap"

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    onOpenUrl: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val appIconSize = (22f * LocalAppScaling.current.appIconScale).dp

    fun openUrl(url: String) {
        if (!url.startsWith("https://")) return
        if (onOpenUrl != null) {
            onOpenUrl(url)
        } else {
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                }
                context.startActivity(intent)
            }.onFailure { err ->
                Toast.makeText(context, "Unable to open link: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(
                start = 18.dp,
                end = 18.dp,
                top = 10.dp,
                bottom = 28.dp + bottomInset
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "topbar") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("about_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(appIconSize)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.settings_about_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }

            item(key = "hero") {
                GlassCard(
                    shape = RoundedCornerShape(GlassDefaults.HeroCornerRadius),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size((40f * LocalAppScaling.current.appIconScale).dp)
                        )
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) · com.recordingaudio.saz",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Internal Android audio recorder (arm64-v8a) powered by MediaProjection and AudioPlaybackCapture with real FLAC, MP3, and Opus encoding. 100% local — no Firebase, Crashlytics, Analytics, or remote telemetry.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item(key = "attribution") {
                AboutSectionCard(title = "Source Repository & Attribution") {
                    Text(
                        text = "Project Source Repository:",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { openUrl(SOURCE_REPO_URL) }
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                            .testTag("about_source_repo_link"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = SOURCE_REPO_URL,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                textDecoration = TextDecoration.Underline,
                                fontWeight = FontWeight.Medium
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open source repository in browser",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = "Originally inspired by / based on community Android MediaProjection & AudioPlaybackCapture internal recording architectures. All third-party and upstream rights remain with their respective authors.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        text = "Build Architecture:",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "• Package / Namespace: com.recordingaudio.saz\n" +
                            "• Target ABI: arm64-v8a\n" +
                            "• Recordings folder: Music/Audio Recording/ (MediaStore scoped storage)\n" +
                            "• Local logs (OFF by default): Documents/com.recordingaudio.saz/ (max 5 files / 2 MB)\n" +
                            "• Shared PCM pipeline: AudioRecord → Encoder + FFT Analyzer + Live Diagnostics\n" +
                            "• Real codecs: RFC 9639 FLAC, LAME MP3 (jump3r, 320 kbps), MediaCodec Ogg Opus (96 kbps)\n" +
                            "• Auto-stop foreground service after 5 min idle or on MediaProjection revocation",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item(key = "privacy_permissions") {
                AboutSectionCard(title = "Privacy & Permission Disclosure") {
                    Text(
                        text = "100% local recordings. Zero analytics, ads, or telemetry. Recordings are stored strictly on-device in Music/Audio Recording/.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        text = "• INTERNET — Used strictly for optional read-only GitHub Releases update checks. No audio, logs, or personal data is ever uploaded.\n" +
                            "• RECORD_AUDIO — Required by Android AudioPlaybackCaptureConfiguration to read internal playback audio (microphone is not used by default).\n" +
                            "• FOREGROUND_SERVICE & FOREGROUND_SERVICE_MEDIA_PROJECTION — Required on Android 14+ to run active MediaProjection audio capture reliably in the background.\n" +
                            "• POST_NOTIFICATIONS — Shows ongoing recording status/controls and optional GitHub update alerts (Android 13+).\n" +
                            "• SYSTEM_ALERT_WINDOW — Optional; enables the floating quick-control bubble and waveform pill only when toggled on by the user.\n" +
                            "• WRITE_EXTERNAL_STORAGE (maxSdkVersion 28) — Legacy pre-Android 10 saving only; Android 10+ uses zero-permission MediaStore.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item(key = "third_party") {
                AboutSectionCard(title = "Licenses & Third-Party Notices") {
                    Text(
                        text = "• Audio Recording original code — MIT License (see LICENSE in repository root)\n" +
                            "• Jetpack Compose, Material 3, Room, DataStore Preferences, Coil — Apache License 2.0\n" +
                            "• jump3r (de.sciss:jump3r, pure-Java LAME MP3 port) — LGPL 2.1. Used solely as an unmodified Maven dependency for optional MP3 encoding; users may choose FLAC/Opus presets or replace/relink jump3r under LGPL 2.1 terms. See THIRD_PARTY_NOTICES.md.\n" +
                            "• Space Grotesk, Plus Jakarta Sans, JetBrains Mono — SIL Open Font License",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item(key = "credits") {
                AboutSectionCard(title = "Acknowledgements & Credits") {
                    val acknowledgements = listOf(
                        "A. Thanks to My God.",
                        "B. Thanks to Me.",
                        "C. Thanks to All Support.",
                        "D. Thanks to GPT-6.",
                        "E. Thanks to Google AI Studio.",
                        "F. Thanks to Everyone."
                    )
                    acknowledgements.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    GlassCard(
        shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            content()
        }
    }
}
