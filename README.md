# Relay

Relay is an independent, text-first Android and Android TV media browser for files available to your own Telegram account. No metadata service, Firebase, analytics, cover art or proprietary app credentials. Use only material you are authorized to access.

**Experimental software — a secondary Telegram account is recommended during development.** Relay is not affiliated with Telegram and has not undergone an independent security audit. Login grants a full Telegram cloud session, not a read-only permission. Read [Privacy and TDLib access](PRIVACY.md), [Security and vulnerability reporting](SECURITY.md), and the [Telegram API terms](https://core.telegram.org/api/terms) before connecting. Only play content you are legally authorized to access; users are responsible for their use. Unofficial clients must follow Telegram’s terms, and violations may lead to account or API restrictions.

**Current stable release:** [latest stable](https://github.com/stranno/Relay/releases/latest). Phone and Android TV playback, raw binary splits, QR login, history synchronization, picture-in-picture and touch gestures have been tested. Initial tests of v0.1.18 on a 1 GB Fire TV Stick confirm responsive navigation and smooth video streaming of files up to approximately 8 GB. AC-3/E-AC-3 audio compatibility issues were observed on that device and an Anbernic RG Cube; the latter played an AAC conversion correctly. Since the v0.1.19 FFmpeg integration, the maintainer has confirmed E-AC-3 audio playback on both devices, including the Fire TV HDMI setup. The maintainer subsequently reported markedly faster Fire TV starts in v0.1.21; startup diagnostics remain available for investigating variable latency. See [CHANGELOG.md](CHANGELOG.md) for version history.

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

**Supported media:** individual media files, raw binary splits such as `Movie.mkv.001`, `Movie.mkv.002`, and experimental streaming from stored (uncompressed) RAR4/RAR5, 7z, ZIP/ZIP64 and TAR archives. See [Stored archives](#stored-archives-experimental). Initial low-memory Fire TV navigation and large-file video streaming have been verified by the maintainer; initial E-AC-3 fallback playback is confirmed, but sustained playback, storage pressure, startup latency and other audio formats require further tests.

## Design

- Kotlin, native Android Views/ListView, no Compose/WebView. One application for remote, touch, tablet and phone, two-pane layout at 720 dp and wider; single-pane otherwise. In two-pane mode, the left panel shows chats while browsing topics (or files in a non-forum chat), and topics while browsing files in a forum topic. The open chat or topic is marked independently of remote focus; selecting another topic switches its file list, and Back returns to the preceding level. Entering a chat or topic moves D-pad focus to the content list when populated.
- TDLib official upstream Java/JNI API, via pinned community-built `io.github.tdlib-android:core:0.1.4` (no KTX wrapper). Minimum Android 8 (API 26), ARM32/ARM64/x86/x86-64 builds plus universal.
- A standalone JVM core: `PieceMap`, `VirtualMedia.readAt` and `RangeReader`. Physical slices omit stored-archive headers and padding, exposing only the selected media payload. No assembly of a complete file in memory or on disk.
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
3. Pick a chat or channel from the main chat list. If it is a forum, choose its topic (first 100 topics in this version). `Scan older` loads up to five history pages and groups files in the loaded history; `Search` filters the loaded catalog only. `More chats` requests additional main-list chats. Archive contents are not browsable; the stored-archive parser selects a single playable media entry at playback time.
4. Select a media file to play. Binary parts must be named `Movie.mkv.001`, `Movie.mkv.002`, etc. Grouping rejects gaps or duplicate part numbers that can be detected; it cannot detect an absent trailing volume or a differently named release. It prompts before playing a numbered group. Stored archives use their own header parser and volume validation, not raw concatenation of archive bytes.
5. Tap the video for controls, or use the TV remote. Use **Playback settings** in the main chat menu to independently enable or disable **Diagnostics (DBG)** and **Clock**. Both settings persist locally and apply to subsequent playback. There are no overlay toggle buttons during playback. Resume state is saved every 30 seconds during playback and when leaving the player.

### Playback clock and connection recovery

- The optional clock shows the device's local time, estimated remaining playback time and projected finish time (including a day offset after midnight). Both overlays are off by default, persist per installation and can be enabled independently. The clock updates once per second only when enabled. Its three white text lines use 19.5sp (50% larger than the original 13sp clock), no background or icons, and top/end margins. The estimate uses the current playback speed and position; while paused or buffering the finish time remains a projection assuming immediate uninterrupted resumption. Unknown durations show placeholders. No network request or extra media buffer is needed. The clock uses the system Droid Sans Mono font when available, falling back to Android monospace on other devices; no font is bundled.
- Relay observes TDLib connection state and Android default-network changes. When returning after a pause of at least 1.5 seconds, or when TDLib is not ready to communicate, it reannounces the current network with `SetNetworkType`, which asks TDLib to reopen its connections. It also reacts to actual network changes, including switching between two Wi-Fi networks. This uses the normal `ACCESS_NETWORK_STATE` permission, not a foreground service, wake lock or polling keepalive.
- Read-only catalog tasks retry once after a TDLib request timeout if a default network is available. The chat list skips `LoadChats` when the requested number of chats is already known to TDLib. A `Reconnect` action in the chat menu requests reconnection without logging out or deleting data. Failures include the last reported connection state. The original 12-second per-request timeout is unchanged; one retry can increase total wait time. A stuck native client or OS restriction may still require an app restart. Test on a phone after screen-off/Doze and network changes; see `adb logcat -s RelayNetwork` for reconnection events.


## Next episode

- Open **Playback settings → Next episode** to choose Off, Manual (default), or Automatic, and a 5, 15 (default), or 30 second end window. A small text-first overlay displays the next filename, a media-time countdown, **Play now** and **Cancel**. Pause/buffering freezes the media-time countdown; playback speed is accounted for.
- Automatic mode advances only after actual end of foreground playback, rather than cutting credits off when the card appears. Play now skips the remainder and marks the current episode completed; Cancel suppresses the prompt/autoplay for that playback. PiP and background playback never auto-advance.
- Recognizes consecutive `S01E02`, `1x02`, `Episode 2` / `Episodio 2` / `Ep 2` / `Capítulo 2` filenames in the same loaded forum topic. Prefix/season must match and ambiguous duplicates or missing numbers stop the queue. No guessing across seasons, other chats, incomplete multipart groups or unloaded history; use Scan older when needed. A History launch uses a next-episode queue only if its exact entry is already available in the selected topic. Queue snapshots are bounded to 24 episodes and 256 physical files.
- Optional preload (default on) makes one low-priority request for up to 512 KiB at the beginning of the first file of the next episode, only while the prompt is active and the playing episode is safely buffered. No second decoder/player, no full episode download, no external metadata or extra catalog scan. A pause, stall, seek, cancellation or backgrounding cancels the request; cached bytes may remain in TDLib. Some containers require metadata from other offsets before starting, so preload is not a guarantee of instant playback. Existing buffer policy is unchanged.

## Stored archives (experimental)

| Format | Single file | Multipart names |
| --- | --- | --- |
| RAR4 / RAR5 Store (method 0) | `Episode.rar` | `Episode.part01.rar`, `Episode.part02.rar`; legacy `Episode.rar`, `Episode.r00`, `Episode.r01`; binary `Episode.rar.001`, `.002` |
| 7z Copy | `Episode.7z` | `Episode.7z.001`, `.002` |
| ZIP / ZIP64 Store | `Episode.zip` | `Episode.z01`, `Episode.z02`, final `Episode.zip`; binary `Episode.zip.001`, `.002` |
| TAR (uncompressed) | `Episode.tar` | `Episode.tar.001`, `.002` |

Create the archive with **Store / Copy / compression level 0**, with one non-empty supported media file (ordinary sidecar files are allowed). Relay reads bounded archive metadata through TDLib, validates the header layout, and builds a 64-bit virtual map of stored payload slices. Media3 reads those offsets directly, including seeks across volumes; no extracted video, full-file temporary copy, or payload decompression is performed. It may read headers at the end of distant volumes before playback starts. DBG shows archive metadata inspection time separately from the player's first frame.

Only the selected media must be stored; actual compressed media, encrypted archives, SFX archives, linked/sparse media, multi-media archives and complex 7z coder chains are not supported. 7z's own metadata may be LZMA/LZMA2 compressed even in Copy archives; only that bounded header is decoded by XZ for Java (2 MiB metadata and 16 MiB dictionary limits). Header walks are limited to 64 volumes, up to 512 archive entries/blocks per parser walk, 8 MiB cumulative metadata reads and 4096 read calls. ZIP64 and all virtual offsets are 64-bit. Header validation is not a full-media CRC/hash check; it cannot detect every missing/corrupt payload without downloading it. The existing raw binary reader is unchanged. Actual compressed-media streaming and efficient seek indexes remain a separate future experiment.

## Playback history and device synchronization (experimental)

- Open **History** in the chat list to resume one of the 100 most recent entries directly. Long-press a history or file row for **Resume playback**, **Play from beginning** or **Remove progress**. Removal resets the saved position and hides the entry, not the Telegram media. Enable progress sync in **History → Sync settings** on each device if desired; otherwise history remains local.
- Relay uses a versioned UTF-8 JSON document named `relay-history-<device-id>.json` in the user's own **Saved Messages**, with the exact caption `RelayHistoryV1 <device-id>`. Each installation owns its document and normally edits it instead of creating a message for every playback event. Documents contain filenames, hashed media identities, positions, durations, completion/reset flags, timestamps and a random installation identifier. The opt-in dialog explains these fields before enabling synchronization. **Share source identifiers** is a separate, off-by-default setting: optionally include original chat IDs, ordered message IDs and part sizes so other updated Relay installations can resume directly from History. Turning it off stops future identifier uploads but does not guarantee removal of previously uploaded or downloaded identifiers. No media bytes, authentication tokens or credentials are included. Saved Messages are Telegram cloud storage, not end-to-end-encrypted secret chats. Relay does not add its own encryption. Disabling sync stops network synchronization; it does not erase previously uploaded files or local history. Delete unwanted history documents in Saved Messages manually.
- File listings and History show a thin green progress bar and percentage from local/merged history. Completed files show 100%; files without tracked progress show an empty bar. Unknown durations show a saved timestamp without a fabricated percentage. File rows refresh from the local history snapshot on return from playback and when a cloud merge changes it; no catalog reload or per-row Telegram request is needed. The History dialog shows a snapshot when opened.
- Media identity is based on the chat ID plus ordered message IDs and physical sizes, rather than TDLib's device-local file IDs. Reposts are separate entries. Existing local resume positions remain usable and enter portable history after subsequent playback. Old hash-only records have no reversible source locator: if the file is not in the currently loaded catalog, open it once from its original chat. New playback records capture a validated local locator (up to 64 parts); direct playback resolves only those exact messages, without scanning chats.
- Progress is checkpointed locally every 30 seconds, on player exit and completion. Cloud synchronization is attempted at startup/foreground return, TDLib reconnection, before playback (up to two seconds' wait), every two minutes during playback and on exit. **History → Sync now** retries manually. Pending changes are kept locally; Android may suspend or kill the process, so immediate upload on shutdown cannot be guaranteed. A slow sync never seeks a video already playing.
- Each installation retains up to 2,000 recent distinct media entries (within a 2 MiB JSON limit); merge uses the newest timestamp per media (including rewinds, completion and reset), with a deterministic tie-break. Reset markers suppress older saved positions and history rows; upgrade all devices, since older versions can display a reset as zero progress rather than interpreting removal. A newer playback can create a new entry, and retention is bounded. Device clocks must be reasonably synchronized. The cloud scan is bounded to 32 other installations and 10 search pages; large or corrupted documents are ignored. First-time upload/search-index delays may produce duplicate snapshots; Relay does not automatically delete any Saved Messages. Direct cross-device playback and synchronized removal are new experimental changes in v0.1.22 and need device validation.

## Foldable displays (experimental)

- On compatible touch devices, AndroidX WindowManager detects a separating fold or physical hinge. Book-mode catalog navigation places adjacent levels in the two usable regions when both are wide enough; otherwise it uses the larger safe region. Unfolded, ordinary phone, tablet and TV layouts keep their regular behavior.
- **Playback settings → Foldables: tabletop playback** is on by default. With a separating horizontal fold and at least 240 dp on either side, the upper region shows the video/DBG and the lower region shows the title, optional clock and stock Media3 playback controls. The same player and media source stay attached during layout changes within the activity. Other separating folds use the larger safe region. Custom touch gestures are suspended while a fold separates the display; native seek buttons remain available. PiP retains the normal layout. Physical devices and OEM lifecycle behavior still need testing.

## Playback diagnostics (DBG)

- Video/audio codec, declared frame rate, profile and track average bitrate where available; unavailable values are shown as `—`. The estimated whole-file bitrate is virtual file bytes divided by media duration (including audio and container overhead).
- Audio diagnostics show detected tracks (up to three listed, including unsupported ones), selected count, MIME type, sample rate, channels, bitrate, decoder name, initialization duration, first audio-advancing callback latency, last sink/codec error class, and the FFmpeg version/selection mode. Enumerated available Android audio outputs are not proof of the actual active route. A missing decoder name can also occur during direct passthrough.
- Startup tracing (v0.1.21): `Start ms` reports prepare, first data-source open, first successful physical read and first non-empty track callback; `At ms` reports first video/audio decoder-initialized, READY and is-playing callbacks. All are elapsed milliseconds since beginning player construction; callback times include delivery latency. First frame and audio advancing use the same origin. `Start read` counts bytes delivered by the reader (including cached, repeated and metadata reads), while RX is the app-UID counter delta from diagnostics initialization to the first-frame callback (not file-only bytes). I/O counters freeze at that callback; READY buffer is the duration observed at the first READY callback. Before the frame, RX at frame is unavailable. `Start I/O` reports data-source opens, completed GetFile calls and their summed latency, and range requests; `R ack/data ms` shows milliseconds from each of the first four range requests to TDLib acknowledgement and the first read served within that range. Unavailable timings remain `—`; more range details (including offsets and elapsed times) are in `adb logcat -s RelayTiming`. No additional TDLib requests or media buffers are introduced.
- Playback failures retain a bounded error code, exception-class chain and Relay/Media3 code locations in memory for the current process. The error dialog and DBG can display this report; raw exception messages and URLs are omitted from this report.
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

- **Legacy aggressive cache (benchmark only)** (default off): with Limit streaming disk cache enabled, restores the v0.1.14 thresholds (64/128/256 MiB) and all-file cleanup barrier. Disable Limit streaming disk cache for a baseline resembling v0.1.13. Reopen playback after changing settings. DBG shows `Cache balanced/legacy/off`, range requests, recycle attempts, cumulative cache waiting, first rendered frame from the start of player construction and the last seek-to-ready interval (not necessarily first frame after seeking). Capture timing events via `adb logcat -s RelayTiming`. For comparisons use the same video, device, connection, starting point and seek targets; alternate modes and repeat after manual cache cleanup between trials, comparing medians and outliers. Do not equate server latency with app overhead.

## Chat organization

All loaded chats are visible by default. Relay no longer searches message metadata or classifies chats in the background. Long press a chat on mobile or use **Manage chats** on any device to pin/unpin or hide/restore chats. **General settings → Manage hidden chats** also opens the hide/restore list; uncheck a hidden chat and save to restore it. Hidden chats are listed first in that dialog, including IDs outside the loaded page (last known titles are display labels only; if unavailable, the ID is shown). Restored chats outside the current page become visible when loaded through normal pagination. Existing pins survive the upgrade; obsolete automatic-filter hints and settings are removed on first use of each account. Pin and hide preferences use the signed 64-bit TDLib chat ID, scoped by account, never the chat title. Hiding a pinned chat unpins it; restoring a chat does not pin it. Favorites appear first in their existing list order, and Relay attempts to retrieve explicitly pinned chats outside the loaded page. No Telegram-side changes or cross-device synchronization of chat preferences.

## Verification

Run `./test-core.sh` with Kotlin compiler and Java installed (Linux/macOS/WSL), or `gradle :core:verifyCore`. The standalone test suite exercises SHA-256 integrity, header/trailer slicing, 2,000 random seeks, boundaries, EOF, invalid input, grouping and 64-bit addressing including actual sparse-file reads, plus RX rate and rebuffer counter tests. See `TEST-RESULTS.txt` for recorded results and outstanding checks.

Recommended first physical tests: single small self-owned MP4; binary split of the same file; seek across a boundary; large raw split with >4 GiB virtual position; phone portrait/landscape; remote navigation; logout/relogin. Compare memory with `adb shell dumpsys meminfo relay.app`. Use a small test file before attempting a UHD remux.

## Known limitations / next gates

- v0.1.23 adds stored-archive and episode-selection checks (50 standalone JVM core checks in total). Local JVM checks and byte-for-byte stored archive tests passed; the new patch still needs signed APK CI and physical testing. See [TEST-RESULTS.txt](TEST-RESULTS.txt). QR/phone login, session migration, recovery, history, signed upgrades and playback modes remain regression-test targets.
- Previous phone playback, Android TV navigation, QR login, history synchronization and binary split streaming have been reported working. Initial 1 GB Fire TV Stick testing of v0.1.18 confirmed responsive navigation and video streaming of approximately 8 GB media; Anbernic RG Cube video and AAC audio also worked. FFmpeg E-AC-3 fallback has since played correctly on the RG Cube and Fire TV; the latter showed a slow E-AC-3 start on one sample (32.2 s) and a fast native AAC start on a different file (1.76 s). Different containers, durations, bitrates and routes make this suggestive rather than a controlled codec comparison. Other formats, audio switching, repeated startup tests and sustained HDMI/low-memory use remain validation targets. Long-form playback under sustained storage pressure, systematic cross-device history and deep-sleep recovery remain unverified. No independent audit or claim of production readiness.
- API terms compliance and exact corresponding source/notice obligations for prebuilt native dependencies require review before broader stable distribution; see [RELEASING.md](RELEASING.md) and [third-party notices](licenses/NOTICE.md).
- Only one playback session; the current stream uses one active TDLib file range, plus an optional small next-episode request. No cross-part prefetch or throughput-adaptive scheduling. Buffer target is not a strict memory limit.
- TDLib owns the on-disk cache. Relay requests eligible media eviction through TDLib, never by unlinking cache files. The per-active-file recycling threshold is a best-effort trigger, not a hard cap on all stored bytes; old cache files, complete files during playback and files TDLib refuses to delete may remain. Use **Clean media cache** to recover eligible historical media. Seeking backward or reopening an evicted file may require downloading again.
- Video decoding still depends on platform MediaCodec support. The FFmpeg extension covers only the selected audio formats, not all codecs or containers. No mpv, external HTTP, compressed archive payload decoding, incremental persistent catalog or global search yet.
- TDLib connection states and network lifecycle are now tracked, with bounded catalog retries; recovery from deep sleep or a stuck native client is not yet verified on physical hardware. Main list chat loading and forum pagination are basic; large chats may require multiple scans. File grouping is by chat/topic and exact basename; ambiguous same-name uploads are not resolved automatically.
- No authenticated server, no bypass of Telegram access controls, no scraping of proprietary TeveFlipe services. This project contains no TeveFlipe source or APK resources.

## References / third-party dependencies

- TDLib (Boost Software License 1.0): https://github.com/tdlib/td — https://core.telegram.org/tdlib/getting-started
- Android AAR distribution (community-maintained): https://github.com/AkashPriyadarshii/tdlib-android — https://tdlib-android.vercel.app/setup
- Media3 (Apache 2.0): https://github.com/androidx/media
- ZXing (Apache 2.0), used only for authentication QR: https://github.com/zxing/zxing
- FFmpeg 6.1.7 audio-only build (GPLv3+ configuration) and the official Media3 1.6.1 FFmpeg audio extension (Apache 2.0): see [third-party notices](licenses/NOTICE.md).

Relay’s own source is licensed under the [GNU General Public License, version 3 only (GPL-3.0-only)](LICENSE). Third-party components retain their own licenses; see [third-party notices](licenses/NOTICE.md) and the [release guide](RELEASING.md).

### Audio and subtitle defaults

Use **Playback settings → Playback defaults** to choose language tags and a subtitle mode. For **When audio differs**, set a subtitle language. The comparison uses the base language. In the player, open the preferences icon to select tracks and save audio, subtitles or both. **Off** disables forced subtitles too. Reset a scope to inherit the next applicable rule. Changes to saved defaults take effect on the next player start.

File settings take precedence over a recognized series in the same chat and topic, then the topic and global settings. Series matching uses the normalized title before the episode number across seasons. Use topic defaults for unnamed episodes. Direct History and TV handoff use the live forum topic from Telegram. Use Saved track defaults to review or reset individual rules. Rules are local by default. See optional library sync below.

Regional Matroska tags take precedence over Spanish name hints. Generic Spanish can match either preference. Explicit Spain and Latin America tags do not substitute for each other. Missing audio falls back to Media3. Missing requested subtitles stay off. The selector checks supported tracks, roles, label, channels and codec before using the previous ordinal as a tie breaker. Identical unlabelled tracks may require manual selection.

### Relay Remote (preview)

1. On the TV, open **General settings → Remote devices → Pair a device**. Note the slot number for revocation.
2. On the phone, open **Relay Remote → Pair a TV** on the same trusted private network. Enter the displayed IPv4 address, 16 fingerprint characters and PIN. The app verifies the prefix before sending the PIN and pins the full public key for future connections.
3. Start playback on the TV. Select its address on the phone and **Connect**. Use play/pause, chapters, tracks, seeking or speed. The TV listener only runs during pairing, explicit reception and playback. Refresh after an episode change if the connection drops.

Use **Forget TV** on the phone and revoke the corresponding device on the TV to unpair. Eight slots are available. An existing REmote Watch uses slot 1. All paired controllers have playback access. Neither Telegram credentials nor media contents pass through this channel.

### Play on TV

On the paired TV, choose **Receive from phone** in the chat browser. On Android, long-press a playable file, choose **Play on TV**, select its address and confirm. Confirm the lookup and file on the TV. Both devices need access to the same Telegram media. The TV resolves the exact messages and streams directly. Supports up to 64 parts with a valid history locator. Personal Saved Messages may have different identifiers across accounts.

### Optional library synchronization

In **History → Sync settings**, enable progress sync, source sharing and then library sync on each device. Favorites and saved language and track choices merge during history sync. A device needs local playback history to publish its changes. Origin hints, decoder settings, TV credentials and performance settings remain local. The newest change per setting wins, including resets. A snapshot is limited to 1,000 library keys, 384 KiB of library data and 2 MiB total. Oversized snapshots are left pending. Turn off library sync to continue syncing progress independently.

**Previous episode** and **Next episode** appear in the track menu for consecutive, unambiguous episodes loaded in the same forum topic and season with Next episode enabled. Manual navigation preserves progress. Remote episode navigation and saving series defaults require confirmation on the TV.

**General settings → Interface language** defaults to English. Spanish is a partial preview covering the browser menus, playback defaults and common remote controls. System default follows device preferences with English fallback. This setting is independent of audio and subtitle languages.

**Playback defaults → Audio delay / Subtitle delay** sets experimental device-specific sample timestamp offsets, effective on the next player start. Positive delays move a track later. Set both to zero to restore the original extractor path. Audio ranges from −2 to +2 seconds and subtitles from −5 to +5 seconds. Cues near the start or end may be clipped. Decoder, embedded cue timing and HDMI behavior can vary.
