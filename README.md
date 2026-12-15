# Relay — v0.1.1 (development preview)

Relay is an independent, text-first Android and Android TV media browser for files available to your own Telegram account. No metadata service, Firebase, analytics, cover art or proprietary app credentials. Use only material you are authorized to access.

**Status:** v0.1.0 compiled and played individual and raw split Telegram files on a phone in user testing after CI and ListView fixes. v0.1.2 includes the previously untested QR-first login and a GitHub-based updater. Android builds, QR, updater and TV still require validation. The development environment has no Android SDK.

## Design

- Kotlin, native Android Views/ListView, no Compose/WebView. One application for remote, touch, tablet and phone, two-pane layout at 720 dp and wider; single-pane otherwise.
- TDLib official upstream Java/JNI API, via pinned community-built `io.github.tdlib-android:core:0.1.4` (no KTX wrapper). Minimum Android 8 (API 26), ARM32/ARM64/x86/x86-64 builds plus universal.
- A standalone JVM core: `PieceMap`, `VirtualMedia.readAt` and `RangeReader`. Physical slices can omit container headers; the initial catalog supports raw splits only. No assembly of a complete file in memory or on disk.
- Media3 1.6.1 progressive source with custom `DataSource`. Reads are limited to 64 KiB, TDLib requests up to 16 MiB per window, Media3 compressed sample buffer target 24 MiB (not a hard RAM cap). Direct reading from TDLib's local file, not a second application-level cache.
- Normal Android PlayerView controls for touch and remote. Resume position in local private preferences. Diagnostic overlay (DBG or MENU key) reports process PSS, video size, buffered time and current physical file/byte.

## Build on GitHub (no credentials in the repository)

1. Extract the ZIP and create a new empty GitHub repository. Upload the **contents** of this folder, including `.github/workflows/android.yml` (check that the hidden directory is included). Do not upload personal Telegram credentials, session files or signing keys.
2. Open **Actions** → **Android debug build**. If it has not started on push to `main`/`master`, select **Run workflow**. The build runs the core tests before assembling APKs.
3. On a successful run, download `relay-debug-apks` from **Artifacts**. Extract it and choose `app-universal-debug.apk` or the architecture-specific debug APK. Actual filenames depend on AGP.
4. Install the selected APK on a test device. Configure persistent signing before relying on updates (see below). Without it, CI debug signing keys may vary between runs.

Local alternative: Android Studio with JDK 17, Android SDK 36, Build Tools 35.0.0, Gradle 8.11.1. Open this directory as a Gradle project and sync. No Gradle wrapper binary is bundled; use installed Gradle or generate one with `gradle wrapper --gradle-version 8.11.1`. Run `gradle :core:verifyCore :app:assembleDebug`.

## Optional: QR-first builds without manual API entry

For private development builds, obtain Relay's own Telegram application credentials from https://my.telegram.org. In GitHub, go to **Settings → Secrets and variables → Actions → New repository secret** and add `RELAY_API_ID` (decimal ID) and `RELAY_API_HASH` (32 hexadecimal characters). Both are optional as a pair. The workflow passes them as environment variables to Gradle; local builds can set the same environment variables. If neither is configured, manual credential entry remains available. Existing locally stored credentials and sessions take precedence.

These are application identifiers, not a user's login codes or session keys. The values are embedded in the resulting APK and can be extracted from it. GitHub Secrets keep them out of source control, not out of the binary. Distribute only to intended recipients; never embed personal login tokens or session files. A public release requires its own appropriate application credentials and review of Telegram's API terms.

## In-app updates from GitHub Actions

This is opt-in publication, for public GitHub repositories only. Each successful default-branch build publishes a rolling `nightly` pre-release after the tests pass. Ordinary Actions artifacts remain available. No GitHub PAT or other GitHub credentials are embedded in Relay. A private repository requires a different authenticated distribution method; this client does not support one yet.

### One-time persistent signing

Generate a private keystore locally using a JDK (Windows CMD or PowerShell, Linux or macOS):

```sh
keytool -genkeypair -v -keystore relay-signing.jks -storetype JKS -alias relay -keyalg RSA -keysize 3072 -validity 10000
```

Keep the keystore and passwords securely backed up offline. Never commit them. In PowerShell, copy the base64-encoded keystore to the clipboard:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path .\relay-signing.jks).Path)) | Set-Clipboard
```

Add repository Actions secrets: `RELAY_KEYSTORE_B64` (clipboard contents), `RELAY_KEYSTORE_PASSWORD`, `RELAY_KEY_ALIAS` (`relay` if the command above was used), `RELAY_KEY_PASSWORD` (the key password). Add the optional Telegram credentials described above. Under **Settings → Secrets and variables → Actions → Variables**, add `RELAY_PUBLISH_NIGHTLY` with value `true` to enable publication. The publish job uses the short-lived workflow `GITHUB_TOKEN` with contents write permission; no PAT needed. Do not enable publication if you do not want the binary distributed to everyone who can access that repository. Immutable releases must not be enabled for the rolling nightly tag.

If the installed APK was signed with a different key, Android will refuse an in-place update. You may need to uninstall it and log in one last time, losing local app data. If you have the exact old private signing key, reuse it instead. Keep the same key and application ID for all later builds. Debug builds are for development; do not treat them as production releases.

### Updating

Install the first persistently signed build manually. The app checks for updates after successful authentication on launch (can be disabled). The chat menu has `Updates` for manual checks, channel selection and automatic check settings. The default channel is nightly; stable reads the latest non-prerelease GitHub Release. To publish stable in the future, attach the same `relay-update.json` and all five matching APKs from a tested signed build to a normal release. Stable cannot downgrade a newer nightly. CI version codes increase with workflow run number/attempt, independent of the display version; keep the same workflow identity and use the same signing key for future stable releases. Do not distribute unsigned or differently signed APKs under the updater manifest.

Relay selects a compatible ABI, downloads to a private cache, verifies declared size and SHA-256, APK package/version and signing certificate against the running app, then invokes Android's package installer. The user must confirm installation and may need to enable installation from this source. No silent installation. A failed or interrupted download is not installed. The rolling tag may briefly expose mixed assets during upload; the manifest is uploaded last and verification rejects mismatches. Retry after publication completes. Updater and Android installation have not yet been device tested.

## First login and use

1. Get your own application API ID and hash at https://my.telegram.org (API development tools). Do not share the hash, QR, session or login codes. Relay accepts the credentials at runtime, stored in the app's private data, or uses optional build-time application credentials (see below). Use an existing Telegram account. Some authentication challenges may require an official client or are not implemented in this preview.
2. Relay automatically requests a login QR on a fresh setup. Scan it using the official Telegram app on a second device (Settings → Devices → Link Desktop Device). The QR is refreshed when TDLib supplies a new link. To use the phone number on the same device, choose `Use phone number instead` and confirm cancellation of the pending unauthenticated QR session; Relay restarts in phone mode. This only resets the local pending login instance, not a ready account session. Two-step password and basic email prompts are present. No password is persisted by Relay. The TDLib DB key is random and stored in app-private preferences; this is not a hardware-backed security guarantee.
3. Pick a chat or channel from the main chat list. If it is a forum, choose its topic (first 100 topics in this version). `Scan older` loads up to five history pages and groups files in the loaded history; `Search` filters the loaded catalog only. `More chats` requests additional main-list chats. Archives/folders are not yet browsable.
4. Select a media file to play. Binary parts must be named `Movie.mkv.001`, `Movie.mkv.002`, etc. Grouping rejects gaps or duplicate part numbers that can be detected; it cannot detect an absent trailing volume or a differently named release. It prompts before playing a numbered group. RAR/7z/ZIP are not treated as raw video parts.
5. Tap the video for controls, or use the TV remote. `DBG` (or MENU key) displays diagnostic information. Resume state is saved when leaving the player.

## Verification

Run `./test-core.sh` with Kotlin compiler and Java installed (Linux/macOS/WSL), or `gradle :core:verifyCore`. The standalone test suite exercises SHA-256 integrity, header/trailer slicing, 2,000 random seeks, boundaries, EOF, invalid input, grouping and 64-bit addressing including actual sparse-file reads. See `TEST-RESULTS.txt` for the execution log from this delivery.

Recommended first physical tests: single small self-owned MP4; binary split of the same file; seek across a boundary; large raw split with >4 GiB virtual position; phone portrait/landscape; remote navigation; logout/relogin. Compare memory with `adb shell dumpsys meminfo relay.app`. Use a small test file before attempting a UHD remux.

## Known limitations / next gates

- v0.1.2 Android build, revised login flow and updater have not been executed in this environment. Raw multipart playback works in initial phone tests; Android TV, cross-part seeks and low-RAM performance still need systematic device testing. No claim of production readiness.
- Only one playback session, one active TDLib file request, no cross-part prefetch, no throughput-adaptive scheduling. Buffer target is not a strict memory limit.
- TDLib manages the on-disk file cache. A finite download request does **not** imply a bounded total disk footprint; prior ranges may be retained. No eviction or low-storage guarantee yet. Stop cancels active downloads; clean storage using Android app management if needed (clear data also deletes the login).
- No FFmpeg audio extension yet, so codec support depends on Media3 and device decoders. No mpv, external HTTP, RAR/7z/ZIP parsing, advanced gestures, incremental persistent catalog or global search yet.
- TDLib connection states and network lifecycle are not yet tracked; resume after background/Doze can delay requests. Main list chat loading and forum pagination are basic; large chats may require multiple scans. File grouping is by chat/topic and exact basename; ambiguous same-name uploads are not resolved automatically.
- No authenticated server, no bypass of Telegram access controls, no scraping of proprietary TeveFlipe services. This project contains no TeveFlipe source or APK resources.

## References / third-party dependencies

- TDLib (Boost Software License 1.0): https://github.com/tdlib/td — https://core.telegram.org/tdlib/getting-started
- Android AAR distribution (community-maintained): https://github.com/AkashPriyadarshii/tdlib-android — https://tdlib-android.vercel.app/setup
- Media3 (Apache 2.0): https://github.com/androidx/media
- ZXing (Apache 2.0), used only for authentication QR: https://github.com/zxing/zxing

Source-only development preview. No license for redistribution of Relay's own source has been selected yet; choose one before publishing. Retain all applicable upstream notices and licenses when distributing binaries.
