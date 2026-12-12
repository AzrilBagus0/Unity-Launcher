# Universal Unity Game Launcher (Android 12+) — Version 2.0

A local-first Android Studio project for cataloguing Android Unity APKs and inspecting Windows Unity game archives. **v2.0 – Full Compatibility Manager** adds persistent profiles, PE architecture detection, Unity version heuristics, progress/cancellation, storage estimates, diagnostics, and a dark gaming UI.

## Important technical boundaries

- Android Unity APKs are **inspected, not installed automatically**. Use Android's package installer after reviewing the APK.
- Windows `.exe` files are **not run natively on Android**. A separately installed compatible Windows-on-Android runtime (for example, a suitable Winlator build) is required.
- Runtime package detection is heuristic. There is no universal Winlator intent/import API, so the app cannot guarantee automatic game import or launch.
- Runtime graphics, CPU, memory, DXVK/VKD3D and container settings are only shown as supported when a runtime-specific integration actually exposes them. This project does **not** pretend to control them through undocumented APIs.
- **Test settings with automatic rollback** is only possible where a runtime publishes a documented settings interface. Otherwise the app records *user-reported* outcomes in the compatibility database.
- ZIP, 7Z and RAR archive extraction is streamed with traversal and size/entry limits and supports cooperative cancellation.
- Unity version and PE architecture are read from file contents (headers / data samples), not guessed from filenames.
- Game data remains local. No game files are uploaded. No copyrighted games or proprietary runtime binaries are bundled.

## Features in 2.0

- Android 12+ / API 31 minimum, Kotlin, Android Studio project.
- **Scan modes**: Quick (structure only) and Full (PE + Unity metadata).
- Storage Access Framework import picker.
- APK package metadata inspection.
- ZIP / 7Z / RAR streaming extraction into app cache with:
  - path traversal protection
  - entry count and extracted-size limits
  - **progress updates** and **cancellation**
  - **storage preflight** estimates vs free space
- **Accurate PE executable architecture** detection (machine type, 32/64-bit, subsystem).
- **Unity version identification** from common data files (`globalgamemanagers`, etc.).
- Device ABI, Android API, free/total storage, RAM, CPU cores, Vulkan feature flag.
- **Persistent per-game profiles** (JSON store on device).
- **User-editable compatibility database** (outcome, notes, settings tried, preferred runtime).
- Runtime package probes for common Winlator package IDs + conservative handoff.
- **Detailed diagnostic logs** with in-app viewer and **exportable** text report (share sheet).
- **Modern dark gaming interface**.
- GitHub Actions debug APK build artifact.

## Build

1. Install Android Studio with JDK 17 and Android SDK Platform 35.
2. Open this repository as a project.
3. Allow Gradle sync.
4. Build via **Build > Build Bundle(s) / APK(s) > Build APK(s)**, or run:

   ```bash
   ./gradlew assembleDebug
   ```

5. APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## GitHub Actions

Push to `main` or `master`, or run the workflow manually. The workflow builds `assembleDebug` and uploads the APK as an artifact. It does not publish a release automatically.

## Compatibility database

After importing a game you can **Edit** the profile:

| Field | Purpose |
|-------|---------|
| Outcome | `untested` / `works` / `partial` / `fails` |
| Notes | Free-form observations |
| Settings tried | What you changed inside the external runtime |
| Preferred runtime | Package or name you used successfully |

This is the supported path for “test with rollback”: change settings **inside** the runtime, then record the result here. Automatic rollback requires a documented runtime API that this project does not invent.

## Current limitations / next milestones

1. Optional Room migration if profile volume grows large.
2. Background `WorkManager` extraction with system notifications.
3. Deeper Unity SerializedFile / TypeTree parsers for more reliable product metadata.
4. Runtime-specific adapters only against **documented** APIs or explicit user-selected folder handoff.
5. Managed on-device games directory (instead of transient cache extracts).
6. Configurable extraction safety limits in Settings.

## Security notes

Archive extraction rejects canonical paths outside the app cache destination and caps entry count and total output. Treat imported executables and archives as untrusted. This is a compatibility inspector, not an antivirus product.

## License

MIT for this project source. Third-party dependencies retain their own licenses. This repository does not include game content or runtime binaries.
