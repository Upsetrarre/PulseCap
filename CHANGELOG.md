# Changelog

All releases follow the consistent format `v{versionName} (Build {versionCode})`.

## v0.2.5 (Build 21)
- Split audio capture into a 3-stage multi-threaded pipeline (urgent-audio `READ_BLOCKING` capture thread with ~800 ms ring buffer, dedicated encoder worker thread, and conflated analyzer/visualizer coroutine) to prevent audio skips when recording heavy apps like `djay`.
- Optimized `PureFlacWriter` (CRC-8/CRC-16 lookup tables, batched MD5, reusable frame buffer, `BufferedOutputStream`) and `OpusStreamEncoder` (reusable PCM byte buffer), plus `droppedEncoderChunks` telemetry in Diagnostics.
- Simplified bottom navigation to 3 core tabs: **Home**, **Saved Audio**, and **Settings** (with Permissions, Bug Report & Logs, and About inside Settings).
- Expanded box brightness range to **1%–100%** with live mini-preview and staged **Done / Cancel** confirm flow for both box color/brightness and background blur.
- Added GPU-accelerated sensor-driven parallax background motion (Gyroscope / Accelerometer with rotation-aware axis remapping) active exclusively for imported custom images.
- Updated GitHub Actions release workflow to prevent silently overwriting an existing release tag if a push occurs with the same version.

## v0.2.4 (Build 20)
- Added 5-minute idle auto-stop state machine (`IDLE → WAITING_SIGNAL → CAPTURING → IDLE_TIMEOUT`) that stops `MediaProjection`, `AudioRecord`, overlay waveform, notification, and foreground service.
- Added **Developer Logging** switch (default **OFF**, true no-op when disabled) with persisted DataStore setting and bounded rotation (max 5 files / 2 MB total).
- Added global local-only uncaught exception handler (`CrashHandler`) with next-launch Bug Report prompt.
- Added **Bug Report** menu exporting technical-only `.zip`/`.txt` reports (device info, diagnostics, crash log, atomic log snapshots) + Copy to Clipboard.
- Added pre-recording free storage display and 50 MB minimum check.
- Prevented Activity recreation on screen rotation/layout changes; improved `"No capturable audio detected"` messaging.
- Updated About screen attribution (`Upsetrarre/PulseCap`), privacy & permission disclosures, `README.md`, `THIRD_PARTY_NOTICES.md`, and CI release naming.

## v0.2.3 (Build 19)
- Migrated user-facing branding to **Audio Recording**.
- Added custom waveform scroll window (0.2 s – 1.0 s), animation-preset-aware popup open/close animations, Bahasa Indonesia localization, staged DPI **Done / Cancel** apply flow, customizable box color & brightness, and background GitHub Releases update check.

## v0.2.2 (Build 18)
- Fixed duplicate floating waveform overlays after session stop/task removal and resolved undraggable/unresponsive floating bubble controls.
