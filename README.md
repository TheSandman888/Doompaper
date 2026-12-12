# Doompaper

An autonomous AI retro first-person shooter Live Wallpaper, Live View home screen widget, and interactive companion app for Android.

## Features
- **Live Wallpaper**: Renders 3D raycasted retro FPS gameplay directly on your Android home screen with optional telemetry HUD and enhanced lighting effects.
- **Live View Home Screen Widget**: Resizable widget mirroring live autonomous AI gameplay with play/pause and next-map controls.
- **6-Layer NavMesh & Autonomous AI**: Automatically builds walkability, clearance, hazard, room-portal, flow-field, and stuck-recovery layers on every map so the AI loots weapons, armor, powerups, and keycards hands-free.
- **BYO `.WAD` & Open-Source Campaigns**: Play the built-in retro campaign, import your own `.wad` file via Android's system document picker, or sync open-source Freedoom Phase 1 & 2.

## Download & Install (Free APK)
1. Open the **Releases** section of this repository and download the latest `Doompaper-*.apk`.
2. Open the APK on your Android phone (allow installing from unknown sources if prompted).
3. Launch **Doompaper** and tap **Set Live Wallpaper** or **Add Live Widget**.

## Automated GitHub Builds
This repository includes `.github/workflows/build-apk.yml`, which automatically builds an installable APK on every push to `main` and publishes it to **Releases** whenever you push a version tag (e.g., `v1.0.0`) or click **Actions → Build & Release Doompaper APK → Run workflow**.

> Optional: To publish a release-signed APK instead of a debug-signed APK, add `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` under **Settings → Secrets and variables → Actions**.

## Credits, Licenses & Legal Notice
- **Freedoom Project (3-Clause BSD License)**: Optional Freedoom Phase 1 & 2 `.wad` downloads come directly from the official [Freedoom repository](https://github.com/freedoom/freedoom) (Copyright © 2001–2025 Contributors to the Freedoom project) and are not bundled in the APK.
- **VAGO Solutions**: Credit for the original MultiVec 40×25 depth + ASCII AI architecture and `tokenizer.json` character vocabulary format.
- **Open-Source Libraries (Apache-2.0)**: Built with Jetpack Compose, AndroidX, Google AI Edge LiteRT, and Kotlin.
- **Trademark & Non-Affiliation Notice**: Doompaper is an independent, fan-made open-source project and is not affiliated with, endorsed by, or sponsored by id Software LLC, Bethesda Softworks LLC, or ZeniMax Media Inc. No proprietary commercial game files are included; local `.wad` imports require your own legally obtained file.

See [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) (or tap **Credits & Legal Notices** inside the app) for full license texts and attributions.
