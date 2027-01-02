# ChiyoGram

**English** | [简体中文](README_zh.md)

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Telegram Core](https://img.shields.io/badge/Telegram%20Core-13.5.0-26A5E4?logo=telegram&logoColor=white)](https://github.com/DrKLO/Telegram)
[![GitHub Release](https://img.shields.io/github/v/release/ChiyoMeow/ChiyoGram?include_prereleases&label=Release)](https://github.com/ChiyoMeow/ChiyoGram/releases)
[![CI](https://github.com/ChiyoMeow/ChiyoGram/actions/workflows/ci.yml/badge.svg)](https://github.com/ChiyoMeow/ChiyoGram/actions/workflows/ci.yml)
[![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white)](https://github.com/ChiyoMeow/ChiyoGram/releases)

**ChiyoGram** is an independently maintained, privacy-focused, open-source Telegram Android client forked from the archived [NagramX](https://github.com/risin42/NagramX).

It keeps the rich feature set of NagramX while removing crash telemetry and upstream third-party service dependencies, staying closely synced with official Telegram for Android core releases, and offering a practical de-Google configuration path.

---

## Highlights

- **Fast Upstream Sync & Timely Security Updates** — Maintains minimal invasive changes against official Telegram for Android (`13.5.0`) so upstream bug fixes and security patches can be merged quickly.
- **Privacy-Hardened & Telemetry-Cleaned** — Firebase Crashlytics and Firebase Phone Number Verification (`firebase-pnv`) are completely removed, Firebase Analytics & Advertising ID collection are disabled, Google `datatransport` (Firelog) uploads are blocked, upstream hidden metadata channels and third-party cloud settings bots (`NextAloneBot`) are removed, and automatic update checks are **OFF by default**.
- **De-Google Friendly** — Works smoothly on standard Android as well as de-Googled setups (GrapheneOS, LineageOS without GApps, microG). Switching push to **In-App** or **UnifiedPush** automatically disables Firebase Messaging auto-init, paired with **OSMDroid (OpenStreetMap)** for maps.
- **100% Open-Source & Verifiable Releases** — Licensed under GPL-3.0 with zero closed-source binaries or plugin runtimes. Built in public via least-privilege GitHub Actions with automated privacy guards, `SHA256SUMS.txt`, and `update-metadata.json`. The built-in GitHub Releases updater verifies HTTPS host allowlists, SHA-256 digest, package name, anti-downgrade `versionCode`, and signing certificate match before handing off to Android's standard Package Installer.
- **Full NagramX Feature Set** — Inherits all features and customizations from NagramX (`Chiyo-Settings`), including multi-engine & AI translation, local `.ttf` emoji management, offline JSON settings backup/import, and extensive UI/chat customization.
- **Bot Token Login & Multi-Account Support** — Log in directly with a Telegram Bot Token, open conversations by Chat ID or `@username`, use a streamlined bot UI with local short-circuiting of user-only RPCs, and keep logged-in bot accounts synced in foreground alongside normal accounts or when main accounts wake from push notifications.

---

## Download & Community

- **GitHub Releases (Recommended)**: [ChiyoMeow/ChiyoGram Releases](https://github.com/ChiyoMeow/ChiyoGram/releases) (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`)
- **Announcements Channel**: [@ChiyoGram_Channel](https://t.me/ChiyoGram_Channel)
- **Feedback & Discussion Group**: [@ChiyoGram_Chat](https://t.me/ChiyoGram_Chat)
- **CI Builds Channel**: [@ChiyoGram_CI](https://t.me/ChiyoGram_CI)

---

## Verify Official APKs

Always verify downloaded APKs before installing:

- **Application ID (Package Name)**: `io.github.chiyomeow.ChiyoGram`
- **Signing Certificate SHA-256**:
  - `4D:4F:15:B6:EE:46:43:5B:15:DB:93:7C:22:36:A3:19:8F:2C:26:00:B2:29:44:B5:94:D7:16:5E:E0:39:E6:93`
  - (`apksigner` hex: `4d4f15b6ee46435b15db937c2236a3198f2c2600b22944b594d7165ee039e693`)

Verify checksum and APK signature locally:

```bash
# 1. Verify file integrity against the release SHA256SUMS.txt
sha256sum -c SHA256SUMS.txt --ignore-missing

# 2. Verify APK signing certificate fingerprint (Android SDK Build Tools)
apksigner verify --print-certs ChiyoGram-v*.apk
```

---

## De-Google Recommended Setup

ChiyoGram uses Google FCM by default on devices with Play Services so background notifications work out of the box. If you prefer a de-Googled setup (or use GrapheneOS / LineageOS without GApps), apply these three settings:

1. **Disable Google Push**: Go to `Settings → Chiyo-Settings → General → Notifications → Push Service Type` and select **In-App** or **UnifiedPush**, then restart the app. Firebase Messaging auto-init is automatically turned off once a non-FCM mode is selected.
2. **Switch Maps to OpenStreetMap**: Go to `Settings → Chiyo-Settings → General → Map` and enable **Use OSMDroid Map**.
3. **Control Network & On-Device Services**: Keep `Settings → Chiyo-Settings → About → Update Channel` set to **OFF** (use manual update checks whenever you like), optionally disable **Detect Message Language** under `Settings → Chiyo-Settings → Translator → Options` to stop invoking on-device ML Kit, and keep online translators/AI endpoints disabled or configured to your own provider.

---

## Network & Privacy Transparency

ChiyoGram aims to be transparent about what was removed and which optional external services remain:

| Component | Status in ChiyoGram |
| :--- | :--- |
| **Firebase Crashlytics** | **Removed** (dependency, plugin, and runtime init deleted) |
| **Firebase Phone Number Verification (`firebase-pnv`)** | **Removed** (dependency stripped and disabled via `BuildVars.SUPPORTS_FPNV = false`) |
| **Firebase Analytics & ADID** | **Disabled** (`firebase_analytics_collection_deactivated=true`, `google_analytics_adid_collection_enabled=false`, `firebase_data_collection_default_enabled=false`) |
| **Google Datatransport (Firelog / CCT)** | **Removed** (`TransportBackendDiscovery`, `JobInfoSchedulerService`, and `AlarmManagerSchedulerBroadcastReceiver` removed from manifest; MLKit and FCM telemetry cannot be queued or uploaded to `firebaselogging.googleapis.com`) |
| **Upstream Telegram Metadata Channel** | **Removed** (emoji packs and link-preview rules are 100% local) |
| **Upstream Cloud Settings Sync (`NextAloneBot`)** | **Removed** (use local offline JSON export/import instead) |
| **Optional SIM Binding Diagnostics (`account.reportSimBindDiagnostics`)** | **Disabled by default (`DEVICE_ONLY`)** (optional SIM telemetry snapshots/uploads are blocked locally even if enabled remotely and excluded from settings backups; required Telegram SIM verification protocols stay intact and local SIM debug logs redact MCC/MNC, carrier names, subscription IDs, and VPN/network flags) |
| **GitHub Releases Updater** | **Opt-in / Manual** (auto-check defaults to `OFF` with a one-time, skippable first-launch choice; zero automatic requests before explicit opt-in; connects only to `api.github.com` and GitHub release asset hosts when triggered) |
| **Push Notifications (FCM / microG / UnifiedPush / In-App)** | **Configurable** (default FCM on GMS devices; switching to `In-App` or `UnifiedPush` disables Firebase Messaging auto-init; UnifiedPush gateway is user-configurable) |
| **Maps (Google Maps / OpenStreetMap)** | **Configurable** (enable **Use OSMDroid Map** to use OpenStreetMap tiles instead of Google Maps) |
| **Translation & Voice Transcription** | **User-triggered only** (only connects to the translation or AI API provider you explicitly invoke) |
| **Telegram Core GMS / MLKit Libraries** | **Retained for upstream compatibility (runtime de-Google)** (offline MLKit language ID runs locally with Firelog upload disabled and can be turned off in `Chiyo-Settings → Translator → Options`; on-demand features like Chromecast, Google Sign-In, or sticker cutout only connect when explicitly invoked; pre-download meta-data removed) |

---

## FAQ

### How is ChiyoGram different from NagramX?
`risin42/NagramX` has been archived. ChiyoGram continues maintenance as an independent fork with its own Application ID (`io.github.chiyomeow.ChiyoGram`) and signing key, removes Firebase Crashlytics and upstream bot/channel dependencies, replaces the Telegram metadata updater with a verified GitHub Releases updater, and gates Firebase auto-init for non-FCM push modes.

### Can I use ChiyoGram without Google Play Services (GrapheneOS / LineageOS / microG)?
Yes. ChiyoGram provides **runtime / configuration-level de-Googling**: on devices without Google Play Services it automatically falls back to the built-in push service and supports **UnifiedPush**, **microG**, and **OpenStreetMap (OSMDroid)**, while Google Firelog (`datatransport`) background telemetry uploads are disabled at the manifest level. Note that optional GMS/Firebase libraries remain compiled into the APK to preserve fast upstream Telegram sync and out-of-the-box FCM support for standard Android users, so it is not a binary-stripped F-Droid FOSS build.

### How does the built-in updater verify updates?
When you check for updates, ChiyoGram queries GitHub Releases over HTTPS, enforces strict host allowlists on every redirect, reconciles SHA-256 digests across `update-metadata.json`, `SHA256SUMS.txt`, and GitHub's asset digest, verifies the downloaded APK's SHA-256, package name, non-downgrade `versionCode`, and signing certificate against the currently installed app, and then opens Android's standard Package Installer for your confirmation.

### Are official builds bit-for-bit reproducible?
Not yet. Official builds are **open-source and verifiable**—built transparently via public GitHub Actions workflows with published SHA-256 checksums and signing certificate verification—rather than bit-for-bit deterministic builds. Deterministic reproducible builds remain on our roadmap for future releases.

---

## Building from Source

### Prerequisites
- **JDK 21**
- **Android SDK** (`compileSdk 37` / `targetSdk 36` / `minSdk 27` / Build Tools `36.0.0`)
- **Android NDK** `27.2.12479018` and `28.2.13676358`
- **CMake** `3.31.6+`, **Ninja**, and **NASM**

### Steps

1. Clone the repository with submodules:

   ```bash
   git clone --recursive --shallow-submodules https://github.com/ChiyoMeow/ChiyoGram.git
   cd ChiyoGram
   ```

   If you already cloned without submodules:

   ```bash
   git submodule update --init --recursive --depth=1
   ```

2. Obtain `TELEGRAM_APP_ID` and `TELEGRAM_APP_HASH` from the [Telegram Developer Portal](https://my.telegram.org/auth), and create `local.properties` in the project root (all keys can also be supplied via environment variables):

   ```properties
   sdk.dir=/path/to/Android/Sdk
   TELEGRAM_APP_ID=<your_telegram_app_id>
   TELEGRAM_APP_HASH=<your_telegram_app_hash>

   # Optional: required only if you want Google Maps (OpenStreetMap works without it)
   GOOGLE_MAPS_API_KEY=<your_google_maps_api_key>

   # Required for release/staging builds only (debug builds work without a release keystore)
   KEYSTORE_FILE=/path/to/your-release.p12
   KEYSTORE_PASS=<your_keystore_password>
   ALIAS_NAME=<your_key_alias>
   ALIAS_PASS=<your_key_password>
   ```

3. *(Optional, for your own fork with FCM)* Replace `TMessagesProj/google-services.json` with your own Firebase project's client configuration matching your Application ID.

4. Build an APK for a target ABI (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`, or `universal`):

   **Linux / macOS:**
   ```bash
   NATIVE_TARGET=arm64-v8a ./gradlew :TMessagesProj:assembleDebug --no-daemon
   ```

   **Windows (PowerShell):**
   ```powershell
   $env:NATIVE_TARGET = "arm64-v8a"
   .\gradlew.bat :TMessagesProj:assembleDebug --no-daemon
   ```

---

## GitHub Actions CI/CD

ChiyoGram ships two least-privilege workflows under `.github/workflows/`:

- **`ci.yml`** — Runs on pushes and pull requests with `contents: read` and **zero repository secrets**. Verifies release scripts, enforces privacy regression guards, and compiles an ephemerally signed debug APK.
- **`release.yml`** — Manually triggered via `workflow_dispatch` only. Builds signed release APKs across `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64` (plus optional `universal`), verifies uniform package/version/certificate metadata, generates `SHA256SUMS.txt` and `update-metadata.json`, and publishes to GitHub Releases only when explicitly enabled.

Required Repository Secrets for `release.yml`:
- `TELEGRAM_APP_ID`
- `TELEGRAM_APP_HASH`
- `GOOGLE_MAPS_API_KEY`
- `KEYSTORE_BASE64` (Base64-encoded release keystore file)
- `KEYSTORE_PASS`
- `ALIAS_NAME`
- `ALIAS_PASS`

---

## License & Upstream Attribution

ChiyoGram is free software licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE) for details.

ChiyoGram is based on [NagramX](https://github.com/risin42/NagramX) and builds upon the open-source work of:

- [Telegram for Android](https://github.com/DrKLO/Telegram)
- [NagramX](https://github.com/risin42/NagramX)
- [Nagram](https://github.com/NextAlone/Nagram)
- [Nekogram](https://github.com/Nekogram/Nekogram)

### Additional Acknowledgments

- [AyuGram](https://github.com/AyuGram/AyuGram4A)
- [Cherrygram](https://github.com/arsLan4k1390/Cherrygram)
- [Dr4iv3rNope](https://github.com/Dr4iv3rNope/NotSoAndroidAyuGram)
- [exteraGram](https://github.com/exteraSquad/exteraGram)
- [Momogram](https://github.com/im030/Momogram) & [Nekogram X](https://github.com/NekoX-Dev/NekoX) *(Bot Login implementation and bot-mode RPC guards)*
- [OctoGram](https://github.com/OctoGramApp/OctoGram)
