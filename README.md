# Audio Recording

![Version](https://img.shields.io/github/v/release/Upsetrarre/PulseCap?include_prereleases&label=version&color=2dd4bf)
![Platform](https://img.shields.io/badge/Android-10%2B_for_internal_capture-38bdf8)
![ABI](https://img.shields.io/badge/ABI-arm64--v8a-64748b)
![License](https://img.shields.io/badge/license-MIT-34d399)

**Internal Playback Recorder for Android (`com.recordingaudio.saz`)**

Audio Recording captures internal playback audio directly from supported Android apps using the official `MediaProjection` and `AudioPlaybackCapture` APIs — without microphone input and without telemetry.

## Key Features

- **Real Internal Audio Capture** — Captures eligible playback audio with live PCM diagnostics (`NO DATA`, `SILENCE`, `AUDIO DETECTED`, `CAPTURE ERROR`).
- **Real Codecs** — Lossless **FLAC**, **MP3 (320 kbps)** via `jump3r`, and **Ogg Opus (96 kbps)** via `MediaCodec`.
- **Live Audio Visualization** — Time-domain waveform, stereo waveform, and FFT frequency spectrum with configurable **0.2 s – 1.0 s** scroll window and direction.
- **Floating Quick Controls** — Compact draggable bubble with animated radial menu (scaled by power-saving FPS preset) and independent floating waveform pill.
- **5-Minute Idle Auto-Stop** — Clear session state machine (`IDLE → WAITING_SIGNAL → CAPTURING → IDLE_TIMEOUT`) that stops `MediaProjection`, `AudioRecord`, notification, and foreground service when idle.
- **Developer Logging (OFF by default) & Bug Reports** — True no-op logger when disabled; when enabled, bounded rotating logs (max 5 files / 2 MB total). Export technical-only `.zip`/`.txt` bug reports with device info, last diagnostics, and uncaught crash reports.
- **Customization & Languages** — Custom box color & brightness, staged DPI scaling (**Done / Cancel**), English & **Bahasa Indonesia** support.
- **GitHub Update Check** — Read-only background check against GitHub Releases (12h cooldown) that opens the release page in your browser.

## Screenshots

> Physical device screenshots for **v0.2.5 (Build 21)** can be added under `docs/screenshots/` after on-device verification.

## Requirements

- **Android 10+ (API 29)** required for internal `AudioPlaybackCapture` (`minSdk 24` for app install).
- **Android 14+ (API 34)** requires `foregroundServiceType="mediaProjection"` and user consent per capture session.
- **Architecture:** `arm64-v8a` only.
- **Free Storage:** At least **50 MB** free space recommended before starting a recording.

## Installation

1. Open [GitHub Releases](https://github.com/Upsetrarre/Unknown/releases).
2. Download the latest `AudioRecording-v0.2.5-build-21.apk`.
3. Install the APK on your `arm64-v8a` Android device.
4. Grant the requested permissions when prompted for internal capture.

> Note: Some apps intentionally disallow `AudioPlaybackCapture`. In those cases the app displays **"No capturable audio detected"**.

## Manifest Permissions

| Permission | Purpose |
| --- | --- |
| `RECORD_AUDIO` | Required by Android `AudioPlaybackCaptureConfiguration` to capture internal playback audio (microphone is not used by default). |
| `INTERNET` | Used **solely** for optional read-only GitHub Releases update checks. No audio, logs, or telemetry are ever uploaded. |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Required on Android 14+ to run `MediaProjection` capture reliably while switching apps or rotating the screen. |
| `POST_NOTIFICATIONS` | Displays ongoing recording status/controls and optional GitHub update notifications (Android 13+). |
| `SYSTEM_ALERT_WINDOW` | Optional; enables the floating control bubble and waveform overlay only when enabled by the user. |
| `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`) | Legacy pre-Android 10 fallback only. Android 10+ uses zero-permission `MediaStore`. |

## Privacy Statement

- **100% local recordings** stored strictly on-device in `Music/Audio Recording/`.
- **Zero telemetry** — no Firebase, Crashlytics, Analytics, or ad SDKs.
- **Internet usage** is strictly limited to checking GitHub Releases metadata (`https://api.github.com/repos/{owner}/{repo}/releases/latest`).
- **Bug reports** include only technical logs, device metadata, and capture diagnostics — never audio files or transcripts.
- **Developer logging** defaults to **OFF** to save storage and battery.

## Versioning & Changelog

Release format: `v{versionName} (Build {versionCode})` — matching `app/build.gradle.kts` and GitHub Actions artifacts. See [CHANGELOG.md](CHANGELOG.md).

- **v0.2.5 (Build 21)** — Multi-threaded audio pipeline (~800 ms ring buffer + urgent reader + dedicated encoder thread), faster FLAC/Opus encoding, 3-tab bottom navigation (**Home**, **Saved Audio**, **Settings**), 1%–100% box brightness with staged **Done / Cancel** confirm for blur & box style, GPU sensor parallax background for custom images, and non-overwriting GitHub release tags.
- **v0.2.4 (Build 20)** — Stable-readiness release: 5-min idle auto-stop state machine, developer logging (default OFF, max 5 files / 2 MB), global crash handler, `.zip`/`.txt` bug reports, storage check & warning, rotation handling, privacy & permission disclosures, and updated docs.

## Build from Source

Requirements: JDK 17, Android SDK, and the included Gradle wrapper.

```bash
# Linux / macOS
chmod +x ./gradlew
./gradlew assembleDebug
./gradlew :app:testDebugUnitTest
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions automatically builds and attaches `AudioRecording-v{version}-build-{code}.apk` on pushes to `main` or `v*` tags.

## Source & Attribution

- Repository: `https://github.com/Upsetrarre/PulseCap`
- Originally inspired by / based on community Android `MediaProjection` & `AudioPlaybackCapture` internal recording architectures.

## License

Original source code is licensed under the **MIT License** — see [LICENSE](LICENSE).

Third-party libraries remain under their respective licenses — see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Notably, `de.sciss:jump3r` (optional MP3 encoder) is licensed under **LGPL 2.1**.
