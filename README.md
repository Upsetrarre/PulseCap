# PulseCap

**Internal Playback Recorder for Android**

PulseCap is an Android app project focused on capturing audio played by other apps through Android's official `AudioPlaybackCapture` API. The project is under active development; expect unfinished features, UI changes, and bugs.

> **Development build — not a stable release.**

## Project goals

- Capture eligible internal playback audio with Android's MediaProjection and AudioPlaybackCapture APIs.
- Record locally and provide a simple recording history.
- Offer a live PCM-based waveform and recording diagnostics.
- Provide compact floating controls for recording actions.
- Keep the app focused on recording rather than ads or unnecessary online features.

Capture availability depends on Android version, user-granted MediaProjection permission, foreground-service requirements, and the source app's playback-capture policy. Some apps may intentionally prevent their audio from being captured.

## Current development

PulseCap is being actively iterated on. Implemented and experimental features may change between commits.

Work in progress includes:
- Floating recording controls and draggable waveform overlay.
- Live waveform preview independent of saving a recording.
- Capture and recording lifecycle synchronization.
- UI customization and Indonesian/English language support.

These items should not be considered fully released until verified on a physical Android device.

## Build

### Requirements
- Android Studio with a compatible Android SDK.
- JDK 17.
- The Gradle wrapper included in this repository.

### Build a debug APK

**Linux/macOS**
```bash
chmod +x ./gradlew
./gradlew assembleDebug
```

**Windows**
```powershell
.\gradlew.bat assembleDebug
```

The APK is normally generated at:

```
app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions also builds a debug APK when changes are pushed to `main`. Open the repository's **Actions** tab, select a successful build, and download the `PulseCap-debug-apk` artifact. Artifacts are temporary and follow the retention period configured in the workflow.

## Permissions and privacy

- Internal playback capture requires explicit user approval through Android's MediaProjection permission flow.
- Android and individual source apps control whether playback can be captured.
- Overlay controls require the Android “Display over other apps” permission when that feature is enabled.
- Recordings are intended to be stored locally on the device.
- Do not assume every app's audio can be captured; protected or capture-disallowed playback may produce no audio.

## Project configuration

- Application ID: `com.recordingaudio.saz`
- Current configured ABI: `arm64-v8a`
- Minimum SDK: `24`

## Contributing, bug reports, and support

Found a bug? Open a GitHub issue with clear reproduction steps, device and Android version, and relevant logs with personal information and secrets removed.

If you know how to fix it, feel free to fork the project and submit a pull request. If you don't, report the issue and let the maintainer take a look. No paid support or guaranteed response time is provided; this is a community-driven project maintained in the maintainer's spare time.

Please do not publish keystore files, signing passwords, API keys, or private credentials in issues or commits.

## License

PulseCap's original source code is licensed under the **MIT License**. See [LICENSE](LICENSE).

Third-party libraries, assets, and other bundled components remain subject to their own respective licenses and notices. The MIT license for this repository does not replace those third-party terms.
