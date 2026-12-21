# Relay

Relay is an independent, text-first Android and Android TV media browser for files available to your own Telegram account. No metadata service, Firebase, analytics, cover art or proprietary app credentials. Use only material you are authorized to access.

**Experimental software — a secondary Telegram account is recommended during development.** Relay is not affiliated with Telegram and has not undergone an independent security audit. Login grants a full Telegram cloud session, not a read-only permission. Read [Privacy and TDLib access](PRIVACY.md), [Security and vulnerability reporting](SECURITY.md), and the [Telegram API terms](https://core.telegram.org/api/terms) before connecting. Only play content you are legally authorized to access; users are responsible for their use. Unofficial clients must follow Telegram’s terms, and violations may lead to account or API restrictions.

**Current stable release:** [latest stable](https://github.com/stranno/Relay/releases/latest). Phone and Android TV playback, raw binary splits, QR login, history synchronization, picture-in-picture and touch gestures have been tested. Initial tests of v0.1.18 on a 1 GB Fire TV Stick confirm responsive navigation and smooth video streaming of files up to approximately 8 GB. AC-3/E-AC-3 audio compatibility issues were observed on that device and an Anbernic RG Cube; the latter played an AAC conversion correctly. The v0.1.19 FFmpeg audio fallback is intended to address these issues and needs device validation. See [CHANGELOG.md](CHANGELOG.md) for version history.

## Download and installation

Android 8.0 (API 26) or later is required.

- **Android / Android TV:** [Download the latest stable APK (universal)](https://github.com/stranno/Relay/releases/latest/download/relay-universal.apk).
- **Architecture-specific APKs:** [Latest stable release](https://github.com/stranno/Relay/releases/latest) (ARM64, ARM32, x86 and x86-64).
- **Development builds:** [Nightly pre-release](https://github.com/stranno/Relay/releases/tag/nightly).

GitHub Releases is the official binary distribution source. From v0.1.18, signed builds include SHA-256 checksums. Verify the APK against its published checksum and signing certificate using [the release verification guide](RELEASING.md). Older releases may not have a separate checksum file.

### Android TV / Fire TV via Downloader

**Downloader code: [`7045098`](https://go.aftvnews.com/7045098)**

1. Install Downloader by AFTVnews on your device.
2. Enter **`7045098`** in Downloader.
3. Select **Go**, allow installation from Downloader if Android prompts you, and install Relay.
4. Delete the downloaded APK from Downloader after installation to reclaim disk space.

Downloader is an optional third-party shortcut to the official GitHub asset, not a separate APK distributor. Alternatively, enter the [permanent APK download URL](https://github.com/stranno/Relay/releases/latest/download/relay-universal.apk) directly. The code points to this URL, which serves the universal APK of the latest stable release, provided the asset name stays unchanged. Relay includes its own updater; open **Updates** and select **Stable** to follow stable releases, or **Nightly** for development builds. From v0.1.18, new/unset channel preferences default to Stable; an existing explicit choice is preserved.

**Supported media:** individual media files and raw binary splits such as `Movie.mkv.001`, `Movie.mkv.002`, etc. RAR, 7z and ZIP archives are not supported yet. Initial low-memory Fire TV navigation and large-file video streaming have been verified by the maintainer; sustained playback, storage pressure and the new software audio fallback require further tests.

## Design

- Kotlin, native Android Views/ListView, no Compose/WebView. One application for remote, touch, tablet and phone, two-pane layout at 720 dp and wider; single-pane otherwise. In two-pane mode, the left panel shows chats while browsing topics (or files in a non-forum chat), and topics while browsing files in a forum topic. The open chat or topic is marked independently of remote focus; selecting another topic switches its file list, and Back returns to the preceding level. Entering a chat or topic moves D-pad focus to the content list when populated.
- TDLib official upstream Java/JNI API, via pinned community-built `io.github.tdlib-android:core:0.1.4` (no KTX wrapper). Minimum Android 8 (API 26), ARM32/ARM64/x86/x86-64 builds plus universal.
- A standalone JVM core: `PieceMap`, `VirtualMedia.readAt` and `RangeReader`. Physical slices can omit container headers; the initial catalog supports raw splits only. No assembly of a complete file in memory or on disk.
- Media3 1.6.1 progressive source with custom `DataSource`. Reads are limited to 64 KiB, TDLib requests up to 16 MiB per window, Media3 buffers 6–30 seconds with a compressed sample allocator target of 48 MiB, or 24 MiB when Android reports low RAM or total memory is at most 2 GiB (not a hard RAM cap). Time is subordinate to the byte target; startup requires up to 1 second and recovery after rebuffering up to 3 seconds. Direct reading from TDLib's local file, not a second application-level cache.
- Native platform audio decoding and passthrough remain the default. The official Media3 FFmpeg audio renderer is available as a fallback for AC-3, E-AC-3, DTS/DTS-HD, TrueHD and ALAC (audio only; no video decoder, general FFmpeg CLI or server). Unsupported profiles, output routes and damaged tracks can still fail.
- Normal Android PlayerView controls for touch and remote, with immersive system-bar hiding during playback. Resume and recent playback history in private local preferences, with opt-in Telegram synchronization. Optional diagnostic overlay (DBG) reports codec, decoder, frame rate, bitrate, dropped frames, sampled PSS/peak, RX throughput, read part, physical file/byte, allocated TDLib storage and rebuffering statistics.

- On supported non-TV devices, native picture-in-picture (PiP) automatically opens when leaving an actively requested video for Home; disable it in **Playback settings → Picture-in-picture on Home**. Paused/ended videos do not automatically enter PiP. The floating window uses the existing Media3 player, hides DBG/clock/controls and keeps local history checkpoints. Tap the PiP window for native rewind 10 seconds, play/pause and forward 10 seconds actions; Android controls the appearance and number of action slots. Seek actions depend on player capabilities. Android may disable or restrict PiP. No extra player or background service.
- Back navigates the catalog hierarchy as before; Back at the root explicitly closes Relay, gives history synchronization up to 2.5 seconds, requests TDLib Close (not LogOut), releases playback and unregisters network callbacks. The task is removed after TDLib closes or a 5-second close deadline; Android may retain an inactive cached process. Pending history remains local for the next launch. Home/app switching does not close TDLib.

## Build on GitHub (no credentials in the repository)

1. Fork or upload this repository, including `.github/workflows/android.yml`. A public repository is required for anonymous in-app updates. Never commit Telegram credentials, session files or signing keys.
2. Open **Actions → Android release build** and select **Run workflow** if needed. CI builds the pinned audio decoder from source for all four ABIs using Android NDK and CMake, runs core checks and verifies that the release APKs package the native library.
3. A trusted default-branch build with the persistent signing key and certificate pin configured produces the **relay-update-assets** artifact. It contains five signed, non-debuggable APKs, the manifest, checksums, exact Relay source snapshot including corresponding FFmpeg source, and dependency inventory. Build outputs without configured signing are development artifacts only and must not be published.
4. Install the signed APK matching the device, or the universal APK. Follow [RELEASING.md](RELEASING.md) to verify it and promote a tested build to a stable release without rebuilding.

Local alternative (Linux/WSL): Android Studio with JDK 17, Android SDK 36, Build Tools 35.0.0, NDK 27.2.12479018, CMake 3.22.1, Gradle 8.11.1, Git and GNU Make. No Gradle wrapper binary is bundled; use installed Gradle or generate one with `gradle wrapper --gradle-version 8.11.1`. With ANDROID_HOME set, run:

```sh
sdkmanager 'platforms;android-36' 'build-tools;35.0.0' 'ndk;27.2.12479018' 'cmake;3.22.1'
bash .github/scripts/build_ffmpeg.sh
gradle :core:verifyCore :app:assembleDebug
```

The build only downloads the pinned FFmpeg source once and keeps generated files under ignored `.relay-ffmpeg/`. Android APK builds fail if any of the four native audio libraries is missing; the standalone JVM checks do not need native libraries. Debug APKs use a development signing key and are not intended for distribution. See [third-party notices](licenses/NOTICE.md) for provenance and license details.

## Optional: QR-first builds without manual API entry

For development or distribution builds, obtain Relay's own Telegram application credentials from https://my.telegram.org. In GitHub, go to **Settings → Secrets and variables → Actions → New repository secret** and add `RELAY_API_ID` (decimal ID) and `RELAY_API_HASH` (32 hexadecimal characters). Both are optional as a pair. The workflow passes them as environment variables to Gradle; local builds can set the same environment variables. If neither is configured, manual credential entry remains available. Existing locally stored credentials and sessions take precedence.

These are application identifiers, not a user's login codes or session keys. The values are embedded in the resulting APK and can be extracted from it. GitHub Secrets keep them out of source control, not out of the binary. Publishing APKs on a public repository makes the application credentials extractable by anyone. Never embed personal login tokens or session files. A public release requires its own appropriate application credentials and review of Telegram's API terms.

## In-app updates from GitHub Actions

This is opt-in publication, for public GitHub repositories only. Once `RELAY_PUBLISH_NIGHTLY=true` is set and persistent signing and the certificate fingerprint are configured, each successful default-branch build publishes a rolling `nightly` pre-release after the tests pass. Ordinary Actions artifacts remain available. No GitHub PAT or other GitHub credentials are embedded in Relay. A private repository requires a different authenticated distribution method; this client does not support one yet.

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

Use the **existing** keystore (do not generate another one) to obtain the certificate fingerprint:

```sh
keytool -list -v -keystore relay-signing.jks -alias relay
```

Copy only the certificate's SHA256 fingerprint (colons are accepted) to repository Actions **variable** `RELAY_SIGNING_CERT_SHA256`. It is public certificate metadata, not a secret. The workflow requires this pin for nightly publication, compares it with the certificate in the decoded keystore and verifies all five APKs with Android Build Tools `apksigner`. CI now builds non-debuggable release APKs directly with the persistent signing key and fails if the signer, application ID, version code or debuggable status does not match expectations. It never silently re-signs an unexpected build. The Actions summary reports the certificate fingerprint; the manifest records it and subsequent verified nightly publications reject changes to it. Do not change the pin to work around an unexplained mismatch.

If the installed APK was signed with a different key, Android will refuse an in-place update. You may need to uninstall it and log in one last time, losing local app data. If you have the exact old private signing key, reuse it instead. Keep the same key and application ID for all later builds. Debug builds are for development; do not treat them as production releases.

### Updating

Install the first persistently signed build manually. The app checks for updates after successful authentication on launch (can be disabled). The chat menu has `Updates` for manual checks, channel selection and automatic check settings. For new/unset preferences the default is Stable; existing explicit channel selections are unchanged. Stable reads the latest non-prerelease GitHub Release. Nightly is a rolling test channel. To publish stable releases, promote the complete nine-file `relay-update-assets` bundle from a tested signed build; see [RELEASING.md](RELEASING.md). Stable cannot downgrade a newer nightly. CI version codes increase with workflow run number/attempt, independent of the display version; keep the same workflow identity and use the same signing key for future stable releases. Do not distribute unsigned or differently signed APKs under the updater manifest.

Relay selects a compatible ABI, downloads to a private cache, verifies declared size and SHA-256, APK package/version, non-debuggable status and the declared and actual signing certificate against the running app, then invokes Android's package installer. The user must confirm installation and may need to enable installation from this source. No silent installation. A failed or interrupted download is not installed. The rolling tag may briefly expose mixed assets during upload; the manifest is uploaded last and verification rejects mismatches. Retry after publication completes. In-app updates have been reported working; further testing across devices and release channels is recommended.

### Troubleshooting APK certificate inspection

On some Android firmware the modern archive-signature API can return no certificate even for a correctly signed APK. Starting with v0.1.20, Relay requests both compatible certificate-reading flags and still requires exactly one APK signer matching the installed certificate, in addition to the existing checksum, package and version verification. It distinguishes missing certificate information from a genuine mismatch. See Android issues [159537841](https://issuetracker.google.com/issues/159537841) and [243324820](https://issuetracker.google.com/issues/243324820).

If v0.1.18 or v0.1.19 rejects an otherwise valid update with the old generic signing-certificate message, verify the official new APK's checksum and signing certificate using [RELEASING.md](RELEASING.md) and install it over the existing installation using the Android installer. Do not uninstall, change the signing key, or proceed with an unexpected signer. Test the next in-app update once v0.1.20 or newer is installed.

### Troubleshooting HTTP 404

- The repository must be public for anonymous in-app update checks. Changing visibility alone does not publish an APK. GitHub Actions artifacts are not GitHub Releases assets.
- In **Settings → Secrets and variables → Actions → Variables**, add repository variable `RELAY_PUBLISH_NIGHTLY` with value `true` (not a secret or environment-scoped variable). Configure the signing secrets above. Run a fresh workflow from the default branch and confirm that the separate `publish` job succeeds, rather than being skipped.
- Open `https://github.com/OWNER/REPO/releases/tag/nightly` in a signed-out browser. The pre-release must contain `relay-update.json` and `relay-arm64-v8a.apk`, `relay-armeabi-v7a.apk`, `relay-x86.apk`, `relay-x86_64.apk`, `relay-universal.apk`. Confirm the JSON can be downloaded without authentication.
- Check the repository API at `https://api.github.com/repos/OWNER/REPO` and the nightly release API at `https://api.github.com/repos/OWNER/REPO/releases/tags/nightly`. Replace OWNER/REPO with the actual repository name. `https://api.github.com/repos/OWNER/REPO/releases/latest` returns 404 until a non-draft, non-prerelease release exists. This is expected; use Nightly during development.
- If a release exists but its manifest is missing, verify the publish job and wait until all uploads are finished. If GitHub release immutability prevents replacing nightly assets, the rolling release workflow cannot be used unchanged.
- The Updates dialog in v0.1.4 shows the configured repository and distinguishes inaccessible repositories, unpublished channels and missing manifests. APK integrity, version and signing checks are unchanged. Existing v0.1.2/v0.1.3 installations can update once valid assets are published; no manual installation is needed solely to repair missing assets.

### Publishing stable releases (maintainers)

After a series of smaller changes and successful device tests, choose a stable candidate and publish its cumulative [changelog](CHANGELOG.md). Do not rebuild it: promote the exact nine files from that run’s `relay-update-assets` artifact, tag that run’s commit and mark the regular release as Latest. Keep the nightly tag separate and the universal asset name unchanged, so the existing Downloader code continues to work. Review the release gates and step-by-step [release guide](RELEASING.md) first, including API terms and dependency notices. Nightlies are not automatically promoted to stable.

## First login and use

1. Review the privacy notice and choose whether to continue. Official configured APKs already contain the application's API ID/hash; they do not require your own developer credentials. If building independently without configured application credentials, obtain them at https://my.telegram.org (API development tools) and enter them in Relay. Never share login QR codes, session files or login codes. Use an existing Telegram account. Some authentication challenges may require an official client or are not implemented in this preview.
2. Relay automatically requests a login QR on a fresh setup. Scan it using the official Telegram app on a second device (Settings → Devices → Link Desktop Device). The QR is refreshed when TDLib supplies a new link. To use the phone number on the same device, choose `Use phone number instead` and confirm cancellation of the pending unauthenticated QR session; Relay restarts in phone mode. This only resets the local pending login instance, not a ready account session. Two-step password and basic email prompts are present. No password is persisted by Relay. The existing TDLib database key and locally saved API hash are now encrypted with a non-exportable Android Keystore AES-256/GCM key. Existing sessions migrate without replacing their database key. Hardware backing is device-dependent; an unavailable key causes a recovery warning, not silent database deletion. Read [PRIVACY.md](PRIVACY.md) for limitations.
3. Pick a chat or channel from the main chat list. If it is a forum, choose its topic (first 100 topics in this version). `Scan older` loads up to five history pages and groups files in the loaded history; `Search` filters the loaded catalog only. `More chats` requests additional main-list chats. Archives/folders are not yet browsable.
4. Select a media file to play. Binary parts must be named `Movie.mkv.001`, `Movie.mkv.002`, etc. Grouping rejects gaps or duplicate part numbers that can be detected; it cannot detect an absent trailing volume or a differently named release. It prompts before playing a numbered group. RAR/7z/ZIP are not treated as raw video parts.
5. Tap the video for controls, or use the TV remote. Use **Playback settings** in the main chat menu to independently enable or disable **Diagnostics (DBG)** and **Clock**. Both settings persist locally and apply to subsequent playback. There are no overlay toggle buttons during playback. Resume state is saved every 30 seconds during playback and when leaving the player.

### Playback clock and connection recovery

- The optional clock shows the device's local time, estimated remaining playback time and projected finish time (including a day offset after midnight). Both overlays are off by default, persist per installation and can be enabled independently. The clock updates once per second only when enabled. Its three white text lines use 19.5sp (50% larger than the original 13sp clock), no background or icons, and top/end margins. The estimate uses the current playback speed and position; while paused or buffering the finish time remains a projection assuming immediate uninterrupted resumption. Unknown durations show placeholders. No network request or extra media buffer is needed. The clock uses the system Droid Sans Mono font when available, falling back to Android monospace on other devices; no font is bundled.
- Relay observes TDLib connection state and Android default-network changes. When returning after a pause of at least 1.5 seconds, or when TDLib is not ready to communicate, it reannounces the current network with `SetNetworkType`, which asks TDLib to reopen its connections. It also reacts to actual network changes, including switching between two Wi-Fi networks. This uses the normal `ACCESS_NETWORK_STATE` permission, not a foreground service, wake lock or polling keepalive.
- Read-only catalog tasks retry once after a TDLib request timeout if a default network is available. The chat list skips `LoadChats` when the requested number of chats is already known to TDLib. A `Reconnect` action in the chat menu requests reconnection without logging out or deleting data. Failures include the last reported connection state. The original 12-second per-request timeout is unchanged; one retry can increase total wait time. A stuck native client or OS restriction may still require an app restart. Test on a phone after screen-off/Doze and network changes; see `adb logcat -s RelayNetwork` for reconnection events.


## Playback history and device synchronization (experimental)

- Open **History** in the chat list and choose **Enable sync** on each device logged into the same Telegram account. Without this opt-in, history remains local. The history dialog lists the 100 most recent entries; it is not yet a playable library.
- Relay uses a versioned UTF-8 JSON document named `relay-history-<device-id>.json` in the user's own **Saved Messages**, with the exact caption `RelayHistoryV1 <device-id>`. Each installation owns its document and normally edits it instead of creating a message for every playback event. Documents contain filenames, hashed media identities, positions, durations, completion flags, timestamps and a random installation identifier. The opt-in dialog explains these fields before enabling synchronization. No media bytes, authentication tokens or credentials are included. Saved Messages are Telegram cloud storage, not end-to-end-encrypted secret chats. Relay does not add its own encryption. Disabling sync stops network synchronization; it does not erase previously uploaded files or local history. Delete unwanted history documents in Saved Messages manually.
- File listings and History show a thin green progress bar and percentage from local/merged history. Completed files show 100%; files without tracked progress show an empty bar. Unknown durations show a saved timestamp without a fabricated percentage. File rows refresh from the local history snapshot on return from playback and when a cloud merge changes it; no catalog reload or per-row Telegram request is needed. The History dialog shows a snapshot when opened.
- Media identity is based on the chat ID plus ordered message IDs and physical sizes, rather than TDLib's device-local file IDs. Reposts are separate entries. Existing local resume positions remain usable and enter portable history after subsequent playback.
- Progress is checkpointed locally every 30 seconds, on player exit and completion. Cloud synchronization is attempted at startup/foreground return, TDLib reconnection, before playback (up to two seconds' wait), every two minutes during playback and on exit. **History → Sync now** retries manually. Pending changes are kept locally; Android may suspend or kill the process, so immediate upload on shutdown cannot be guaranteed. A slow sync never seeks a video already playing.
- Each installation retains up to 2,000 recent distinct media entries; merge uses the newest timestamp per media (including rewinds/completion), with a deterministic tie-break. Device clocks must be reasonably synchronized. The cloud scan is bounded to 32 other installations and 10 search pages; large or corrupted documents are ignored. First-time upload/search-index delays may produce duplicate snapshots; Relay does not automatically delete any Saved Messages. This is a developmental feature and live TDLib document upload, editing, search and cross-device resumption still need testing.

## Playback diagnostics (DBG)

- Video/audio codec, declared frame rate, profile and track average bitrate where available; unavailable values are shown as `—`. The estimated whole-file bitrate is virtual file bytes divided by media duration (including audio and container overhead).
- Audio diagnostics show detected tracks (up to three listed, including unsupported ones), selected count, MIME type, sample rate, channels, bitrate, decoder name, initialization duration, first audio-advancing callback latency, last sink/codec error class, and the FFmpeg version/selection mode. Enumerated available Android audio outputs are not proof of the actual active route. A missing decoder name can also occur during direct passthrough.
- Actual video decoder name, hardware/software designation when exposed by Android 10+; older devices show unknown rather than assuming acceleration. Dropped video frames are accumulated from Media3 analytics.
- PSS and sampled peak PSS: sampled roughly every two seconds over the active player instance, not a continuous maximum. RX current/average rates are app-UID received network bytes over the sample interval and session, not a measurement of file bitrate or TDLib-only traffic. They include other Relay network activity. Both use a monotonic clock.
- `Part (read)` is the loader's current virtual read position, which can run ahead of the displayed video; the existing TDLib reader status shows its last observed physical file and range.
- `TDLib files (allocated)` is the allocated disk space of regular files under `tdlib/files`, including complete and partial files from earlier sessions. Counts Linux 512-byte allocation blocks, not logical file lengths; excludes database files outside this directory. The background traversal runs at most every ten seconds while the overlay is visible and is approximate if files change during scanning. The optional stream-cache policy uses the same TDLib files; it does not allocate another media cache.
- `Stalls` counts buffering while playback is requested after playback first begins, excluding initial startup, explicit seeks and paused buffering. Totals include an active stall. The counters reset when the player instance is recreated (including on return from background).
- Diagnostics add one scheduled sampling thread per active player, released on stop. No extra TDLib requests, no new media buffers and no changes to download priorities or player settings.

## Audio compatibility

By default, Media3 selects native decoding or passthrough when supported, otherwise using the FFmpeg audio renderer for the compiled formats. This is format/track-selection fallback, not an automatic player restart after every runtime decoder or HDMI error. If a device incorrectly advertises native support, enable **Prefer FFmpeg audio (compatibility)** in Playback settings (on mobile: **Overlays, audio, gestures and cache**) and reopen playback. This prefers the FFmpeg renderer for supported formats; other formats still use MediaCodec. FFmpeg decodes audio to PCM, not a Dolby Atmos or DTS:X object-audio renderer. There is no change to video hardware acceleration or buffering.

## Playback screen, touch gestures and disk cache

- **Playback settings → Screen mode** (mobile only): **Immersive** hides both system bars as before; **Show status bar** keeps the real Android status bar while hiding navigation; **Use display cutout** (Android 9+) allows the video into the camera-cutout area and keeps controls, DBG and clock outside the cutout. **Overlay status bar** draws the video edge-to-edge underneath the real transparent Android status bar, while keeping playback controls, clock and diagnostics clear of the bar and camera cutout. OEM camera/cutout settings can still override the window policy. Reopen playback after changing settings. TV remains immersive; no system status bar simulation or extra permissions.
- **Playback settings → Seek controls** (mobile only): **Native player buttons** is the default. **Double-tap seek** replaces only rewind/forward buttons with short, nearby repeated taps in the left/right third when controls are hidden; the amounts match the Media3 commands (5 seconds back, 15 seconds forward by default). Additional nearby taps continue the same direction with cumulative on-screen feedback. A single side tap opens controls after the system double-tap timeout; the center tap opens controls immediately. Visible controls, the progress bar, brightness/volume gestures, TV and PiP remain independent. Double-tap mode works even when vertical gestures are disabled.
- On mobile, the remaining playback checkboxes are under **Playback settings → Overlays, audio, gestures and cache**; on TV they remain directly in Playback settings.

- **Playback settings → Touch brightness / volume gestures** (default on for touchscreen, non-TV devices): swipe vertically in the left or right third while the playback controls are hidden. The center and visible Media3 controls remain available; with native buttons enabled, taps and horizontal gestures retain their original handling. PiP and TV are excluded. The short-lived overlay shows a vertical level bar and percentage on the opposite side of the screen from the gesture. Brightness changes only the player window; dragging below the minimum restores the system setting (`AUTO`, adaptive only if enabled in Android). Volume changes the Android music stream, not digital gain; fixed-volume routes are left alone. No settings-write permission is requested. The manifest adds the normal `MODIFY_AUDIO_SETTINGS` permission for multimedia volume.
- **Playback settings → Limit streaming disk cache** (default on): favor playback latency. Recycle the active partial file only when free disk space drops below 512 MiB and its allocated bytes reach 64 MiB, on a cache miss before a new range request. The active file can grow beyond 256 MiB when space is available. At least ten seconds between attempts per active file; a complete file or currently readable range is not recycled mid-playback. The existing 16 MiB TDLib request window and Media3 buffer targets are unchanged. When changing parts or releasing playback, close the read handle, cancel the download and request eviction of eligible media.
- TDLib must report the media locally deletable and remotely downloadable, not uploading, and within its own files directory. A cleanup of the requested file or a manual bulk cleanup is acknowledged before further reads; unrelated files no longer block a new volume. A stalled same-file cleanup can cause a bounded playback error instead of racing a late deletion. Media3 samples already buffered are not deleted by the eviction. Backward seeking may require another download. These thresholds do not guarantee a maximum total cache size or free-space reserve.
- **Clean media cache** in the main menu explicitly requests TDLib OptimizeStorage for cached documents, video and audio while no playback is active. Saved Messages and unassigned files are excluded from this bulk operation. The result is the amount TDLib reports removed; it is not a physical disk measurement. No Telegram messages, login database or playback history are deleted. This is useful for data accumulated in previous versions. Automatic recycling can be disabled independently.

- **Legacy aggressive cache (benchmark only)** (default off): with Limit streaming disk cache enabled, restores the v0.1.14 thresholds (64/128/256 MiB) and all-file cleanup barrier. Disable Limit streaming disk cache for a baseline resembling v0.1.13. Reopen playback after changing settings. DBG shows `Cache balanced/legacy/off`, range requests, recycle attempts, cumulative cache waiting, first rendered frame from player preparation and the last seek-to-ready interval (not necessarily first frame after seeking). Capture timing events via `adb logcat -s RelayTiming`. For comparisons use the same video, device, connection, starting point and seek targets; alternate modes and repeat after manual cache cleanup between trials, comparing medians and outliers. Do not equate server latency with app overhead.

## Chat organization

All loaded chats are visible by default. Relay no longer searches message metadata or classifies chats in the background. Long press a chat on mobile or use **Manage chats** on any device to pin/unpin or hide/restore chats. **General settings → Manage hidden chats** also opens the hide/restore list; uncheck a hidden chat and save to restore it. Hidden chats are listed first in that dialog, including IDs outside the loaded page (last known titles are display labels only; if unavailable, the ID is shown). Restored chats outside the current page become visible when loaded through normal pagination. Existing pins survive the upgrade; obsolete automatic-filter hints and settings are removed on first use of each account. Pin and hide preferences use the signed 64-bit TDLib chat ID, scoped by account, never the chat title. Hiding a pinned chat unpins it; restoring a chat does not pin it. Favorites appear first in their existing list order, and Relay attempts to retrieve explicitly pinned chats outside the loaded page. No Telegram-side changes or cross-device synchronization of chat preferences.

## Verification

Run `./test-core.sh` with Kotlin compiler and Java installed (Linux/macOS/WSL), or `gradle :core:verifyCore`. The standalone test suite exercises SHA-256 integrity, header/trailer slicing, 2,000 random seeks, boundaries, EOF, invalid input, grouping and 64-bit addressing including actual sparse-file reads, plus RX rate and rebuffer counter tests. See `TEST-RESULTS.txt` for recorded results and outstanding checks.

Recommended first physical tests: single small self-owned MP4; binary split of the same file; seek across a boundary; large raw split with >4 GiB virtual position; phone portrait/landscape; remote navigation; logout/relogin. Compare memory with `adb shell dumpsys meminfo relay.app`. Use a small test file before attempting a UHD remux.

## Known limitations / next gates

- v0.1.19 retains the 31 standalone JVM core checks. Android compilation, native audio compilation and the JVM suite were not run in the patch-preparation environment; packaging-script fixtures were checked. See [TEST-RESULTS.txt](TEST-RESULTS.txt). QR/phone login, session migration, recovery, history, signed upgrades and playback modes remain regression-test targets.
- Previous phone playback, Android TV navigation, QR login, history synchronization and binary split streaming have been reported working. Initial 1 GB Fire TV Stick testing of v0.1.18 confirmed responsive navigation and video streaming of approximately 8 GB media; Anbernic RG Cube video and AAC audio also worked. The new FFmpeg renderer still needs physical validation (especially AC-3/E-AC-3, HDMI and low-memory use). Long-form playback under sustained storage pressure, systematic cross-device history and deep-sleep recovery remain unverified. No independent audit or claim of production readiness.
- API terms compliance and exact corresponding source/notice obligations for prebuilt native dependencies require review before broader stable distribution; see [RELEASING.md](RELEASING.md) and [third-party notices](licenses/NOTICE.md).
- Only one playback session, one active TDLib file request, no cross-part prefetch, no throughput-adaptive scheduling. Buffer target is not a strict memory limit.
- TDLib owns the on-disk cache. Relay requests eligible media eviction through TDLib, never by unlinking cache files. The per-active-file recycling threshold is a best-effort trigger, not a hard cap on all stored bytes; old cache files, complete files during playback and files TDLib refuses to delete may remain. Use **Clean media cache** to recover eligible historical media. Seeking backward or reopening an evicted file may require downloading again.
- Video decoding still depends on platform MediaCodec support. The FFmpeg extension covers only the selected audio formats, not all codecs or containers. No mpv, external HTTP, RAR/7z/ZIP parsing, incremental persistent catalog or global search yet.
- TDLib connection states and network lifecycle are now tracked, with bounded catalog retries; recovery from deep sleep or a stuck native client is not yet verified on physical hardware. Main list chat loading and forum pagination are basic; large chats may require multiple scans. File grouping is by chat/topic and exact basename; ambiguous same-name uploads are not resolved automatically.
- No authenticated server, no bypass of Telegram access controls, no scraping of proprietary TeveFlipe services. This project contains no TeveFlipe source or APK resources.

## References / third-party dependencies

- TDLib (Boost Software License 1.0): https://github.com/tdlib/td — https://core.telegram.org/tdlib/getting-started
- Android AAR distribution (community-maintained): https://github.com/AkashPriyadarshii/tdlib-android — https://tdlib-android.vercel.app/setup
- Media3 (Apache 2.0): https://github.com/androidx/media
- ZXing (Apache 2.0), used only for authentication QR: https://github.com/zxing/zxing
- FFmpeg 6.1.7 audio-only build (GPLv3+ configuration) and the official Media3 1.6.1 FFmpeg audio extension (Apache 2.0): see [third-party notices](licenses/NOTICE.md).

Relay’s own source is licensed under the [GNU General Public License, version 3 only (GPL-3.0-only)](LICENSE). Third-party components retain their own licenses; see [third-party notices](licenses/NOTICE.md) and the [release guide](RELEASING.md).
