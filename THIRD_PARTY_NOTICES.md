# Third-Party Notices

This application (**Audio Recording**, `com.recordingaudio.saz`) uses the following third-party libraries and assets, each governed by its own license:

## 1. jump3r (`de.sciss:jump3r`) — GNU LGPL v2.1
- **Purpose:** Pure-Java port of LAME used strictly for the optional **MP3 (320 kbps)** encoding preset.
- **License:** GNU Lesser General Public License v2.1 (LGPL-2.1).
- **Compliance Note:**
  - `jump3r` is consumed as an unmodified external Maven/Gradle dependency (`implementation(libs.jump3r)`).
  - Source code for `jump3r` is available from its upstream repository / Maven Central.
  - Users wishing to avoid LGPL MP3 encoding can use the built-in **FLAC (Lossless)** or **Ogg Opus** presets, or rebuild the project with a modified/replaced `jump3r` dependency from source.

## 2. AndroidX, Jetpack Compose, Material 3, Room, DataStore, Coil, Kotlinx Coroutines — Apache License 2.0
- Licensed under the Apache License, Version 2.0 (`https://www.apache.org/licenses/LICENSE-2.0`).

## 3. Bundled Fonts (Space Grotesk, Plus Jakarta Sans, JetBrains Mono) — SIL Open Font License 1.1
- Licensed under the SIL Open Font License, Version 1.1.

## 4. Upstream Inspiration
- Project repository: `https://github.com/Upsetrarre/PulseCap`
- Originally inspired by / based on community Android `MediaProjection` & `AudioPlaybackCapture` internal recording architectures. All respective copyrights and licenses remain with their authors.
