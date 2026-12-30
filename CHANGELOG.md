# Changelog

## 0.2.2 — Playback timing and history

- Resolve live forum topics during History and TV playback and manage saved defaults from settings.
- Keep recent progress in an account-specific journal. Compact it off the player thread and exercise history and library merges in CI.
- Offer opt-in device audio and subtitle timing offsets applied at the next player start.

## 0.2.1 — Play on TV preview

- Keep English by default. Offer a partial Spanish interface and system locale selection.
- Add bidirectional episode navigation, TV-confirmed remote requests and separately authorized library sync.
- Send a bounded media locator to a paired TV in an explicit receive window. Confirm lookup and playback locally.

## 0.2.0 — Relay Remote preview

- Add local file favorites and a last-session diagnostics summary.
- Pair up to eight local controllers, retaining the existing watch. Control TV playback, supported tracks, position, chapters and speed from Android.
- Wake waiting reads on matching TDLib file updates and retain the polling fallback.

## 0.1.31 — Catalog and history

- Add Continue watching and natural file ordering. Reuse account-scoped history snapshots and catalog identity indexes.

## 0.1.30 — Playback defaults

- Add local audio and subtitle defaults by file, series and forum topic. Support explicit subtitle deactivation and configurable global language tags.

## 0.1.29 — Regional languages

- Preserve Matroska LanguageBCP47 tags. Use conservative Spanish track name hints for generic tags and watch menus.

## 0.1.28 — Playback checks and prefetch

- Run remote launch and Matroska checks before native builds. Retry cancelled episode prefetch with a three-second cooldown.

## 0.1.27 — Watch audio and subtitle selection

- REmote Watch 0.1.17 can request supported audio or subtitle tracks on demand, change one track or turn subtitles off. Existing watch pairings, playback controls and app links are unchanged.
- Reject stale selections after player, track list or selection changes. The watch receives bounded metadata only (up to 120 tracks per type).

## 0.1.26 — Optional paired Watch playback

- General settings → Watch playback: compare a 64-bit displayed fingerprint prefix and enter a six-digit, five-attempt PIN during a two-minute pairing window. The watch pins the full TLS public-key SHA-256 identity; Relay stores only the random credential hash. Re-pair replaces the previous watch; revoke removes the authorization.
- A bounded, private Wi-Fi/Ethernet TLS listener on port 8794 runs only while pairing or while the paired player exists. Read elapsed position, duration, state, rate and seekability; explicit play, pause and known chapter seek are scoped to a random playback session. No account IDs, source IDs, media names, messages, file downloads, shell commands or arbitrary seeks are exposed. No new service, wake lock or permission.
- Parse up to 128 KiB of Matroska Chapters encountered during normal reads, with up to 64 visible, enabled top-level chapter timestamps in a simple edition. No extra reads/seeks, chapter titles, ordered/nested/external chapters or MP4 chapter support; chapters elsewhere in an unread file may not be available. Existing playback and subtitle behavior remains unchanged when no watch is paired.
- Host checks cover bounded wire, state estimates and synthetic EBML chapter markers. Android/TLS/device validation pending.

## 0.1.25 — Optional local remote app launch links

- Add `relay://open` to open Relay normally. An independent, exported, short-lived activity handles only the exact open and launch link formats.
- General settings → Remote app launches allows explicit opt-in and a local per-app allowlist for `relay://launch?id=<package>`; prefer the Leanback launcher activity and fall back to the standard launcher activity.
- No listener, background service, new permission, Telegram API operation, catalog transmission or intent extras forwarding. Other apps on the same Android device can invoke the public deep link, but only authorized launcher targets may be opened; disable the option anytime.
- Add host-side strict URI / authorization tests. Android build and hardware validation pending.

## 0.1.24 — Matroska compressed subtitles

- Backport Media3 zlib subtitle support (AndroidX Media3 PR #3595) to the pinned 1.6.1 Matroska extractor. Supports compressed PGS and other already-supported subtitle codecs without remuxing or downloading the whole MKV.
- Bound each compressed subtitle sample to 2 MiB input and 1 MiB output; allocate lazily, skip invalid or oversized samples, preserve header stripping and subtitle duration/lacing behavior. Do not enable zlib compression for video or audio.
- Preserve the default extractor order, Media3 version, native audio fallback, TDLib range/cache strategy and playback UI. Add synthetic EBML regression checks; Android build and real-device validation pending.

## 0.1.23 — Next episode and stored archives (experimental)

- Add a native next-episode prompt with Off / Manual / Automatic modes, configurable 5 / 15 / 30 second end window, Play now / Cancel and a bounded same-topic consecutive episode queue. Optional low-priority 512 KiB preloading avoids a second player or scan.
- Stream uncompressed RAR4/RAR5, 7z Copy, ZIP/ZIP64 Store and TAR directly from bounded archive metadata and virtual physical slices, including native volumes and numbered binary parts. Decode only bounded 7z metadata when necessary; no compressed-media decompression or extraction.
- Integrate archive playback with the existing history identity, remote/touch UI and diagnostic timing; retain the raw binary streaming and Media3 buffer policy. Add format, grouping, rejection, 64-bit seek and episode queue checks. On-device and signed APK validation pending.

## 0.1.22 — Playable history and foldable layouts

- Resume directly from History and add long-press actions for resuming, restarting or removing progress. Store validated local chat/message locators on playback; resolve exact message IDs for single and raw multipart files without catalog scans. Legacy hash-only records become playable when their original file is known.
- Synchronize progress removal using reset markers with last-event-wins merging; keep optional raw source identifier sharing separate from existing Saved Messages progress consent, disabled by default. Preserve the existing V1 JSON format and bounded retention.
- Detect separating fold geometry with AndroidX WindowManager, adapt adjacent catalog panels in book mode and place video/DBG above native Media3 controls and the optional clock in tabletop mode. Reuse the active playback instance; preserve ordinary screen, TV and PiP layout behavior.
- Add bounded local playback error reports and five JVM checks for locator validation, reset merging, legacy locator handling, fold geometry and error diagnostics. No changes to stream ranges, buffering, FFmpeg selection, updater or signing. Android build and device validation pending.

## 0.1.21 — Startup diagnostics

- Trace player preparation, first source open/byte, track discovery, audio/video decoder initialization, READY, initial playback and buffer at READY on a common monotonic clock. Capture reader bytes and app UID receive delta at the first-frame callback.
- Record startup GetFile count/latency and the first four TDLib range acknowledgement/first-data delays. Freeze reader counters at first frame and keep detailed range offsets in local timing logs. No new requests, no additional media buffers, and no changes to buffering, cache or FFmpeg selection.
- Document confirmed Fire TV and RG Cube E-AC-3 fallback playback and the reported Fire TV startup latency discrepancy. Add three JVM checks for startup instrumentation.

## 0.1.20 — Android updater certificate compatibility

- Request both modern and legacy certificate-reading flags when inspecting a downloaded APK. Use the modern current-signer result whenever available, falling back only to legacy certificate metadata where necessary; require exactly one signer with the same SHA-256 fingerprint as the installed app. Preserve all manifest, checksum, package, version and Android-installer checks.
- Distinguish unreadable signing certificates from actual certificate mismatches. Address the reported v0.1.18/v0.1.19 updater failure on Fire TV and RG Cube (the OnePlus mobile update succeeded); device validation still required. A verified manual in-place upgrade may be needed once to install the fixed updater.

## 0.1.19 — Audio compatibility and low-memory validation

- Add the official Media3 FFmpeg audio renderer (pinned 1.6.1 source, FFmpeg 6.1.7 built for all four ABIs) as a native-first fallback for AC-3, E-AC-3, DTS/DTS-HD, TrueHD and ALAC. Optional Prefer FFmpeg audio setting for devices reporting unusable native support; no video decoder change.
- Expand DBG with detected and selected audio tracks, support status, format, decoder, audio initialization/advancing latency, available output types, FFmpeg availability and last audio error class.
- Keep existing TDLib download, buffering, cache, history and video playback behavior. Record successful initial low-memory Fire TV testing (responsive navigation and video streaming of approximately 8 GB files) and the Anbernic AAC confirmation.
- Build the minimal audio extension from pinned source in both Android and CodeQL workflows, verify per-ABI packaging, include corresponding FFmpeg source in the distribution source archive and document licensing and remaining device validation. Release artifacts and signing identity stay unchanged.

## 0.1.18 — Session protection, verified distribution and edge-to-edge status bar

- Wrap TDLib's existing random database key and locally stored API hash with a non-exportable Android Keystore AES-256/GCM key. Verify migration before removing plaintext preference entries; fail closed on protection errors without silently rotating keys or deleting local data. Hardware backing is device-dependent.
- Add a pre-login privacy notice, account/session revocation guidance, secure verification-input dialogs and explicit Saved Messages consent. Preserve existing sync settings and the unencrypted JSON format; no new account scopes, server or history metadata.
- Add native mobile **Overlay status bar** mode: edge-to-edge video behind the transparent system status bar, navigation hidden, controls/DBG/clock inset away from system indicators and cutouts. Preserve the prior three modes, TV and PiP.
- Distribute non-debuggable release APKs signed with the existing persistent key; reject unexpected signer, wrong package/version, unsigned or debuggable artifacts. Keep version codes, official URLs and Downloader code unchanged. Publish checksums, exact tracked source, dependency inventory and the updater manifest with matching APKs. Default unset update-channel preferences to Stable; keep explicit preferences.
- Document actual TDLib operations and full session capability, experimental status, Telegram independence/terms, authorized content, known audit/dependency limits, signature verification, stable promotion and private vulnerability reporting. License Relay's own source GPL-3.0-only; include third-party notices and license texts. Add CodeQL and Dependabot configuration.
- Add three standalone core session-key tests (31 total); Android build, JVM checks, Android Keystore migration and live distribution still require validation. Nightly only; stable promotion is manual after review and device tests.

## 0.1.17 — Mobile screen modes and double-tap seeking

- Add persistent mobile playback screen modes: Immersive (default), Show status bar (native indicators with navigation hidden), and Use display cutout (Android 9+, OEM permitting). Keep video edge-to-edge in cutout mode while applying safe insets to controls and overlays.
- Add an optional mobile Double-tap seek mode, replacing only Media3 rewind/forward buttons. Left/right outer thirds invoke the existing Media3 seek commands (default 5 seconds back, 15 forward); successive nearby taps accumulate feedback. A single outer tap opens controls after the system double-tap window, while center taps, visible controls, and vertical brightness/volume gestures retain their behavior.
- Keep native controls and immersive mode on TV, and existing PiP actions, player engine, buffering, streaming, history, authentication, signing and updater unchanged. Android build and device validation pending.

## 0.1.16 — Manual chat organization

- Remove automatic media classification, background message searches and heuristic-result caching; migrate obsolete per-account filter settings while retaining existing pins.
- Add local hide/restore management alongside pin/unpin, with long-press and remote-friendly bulk dialogs. Store both sets by signed 64-bit TDLib chat ID per account; display names are labels only. Hiding unpins; restoring does not pin.
- Keep explicit pinned-chat retrieval outside the loaded page; no scanning of ordinary chat contents. Document stable APK distribution using Downloader. Playback, cache policy, history and updater behavior are unchanged.

## 0.1.15 — Catalog favorites, gesture feedback and streaming latency

- Show a vertical gesture level indicator on the opposite side of the screen from the touching finger; retain existing sensitivity and system-brightness fallback.
- Prefer playback latency: recycle active partial files only below 512 MiB free, retain eviction of finished parts and on player release, and wait only for deletion of the requested file or a bulk operation. Optional legacy aggressive cache mode reproduces the previous policy for A/B tests.
- Report first-frame latency, last seek-to-ready latency, range requests, active-file recycle attempts and cumulative cache wait in DBG and timing logs.
- Default media chat filter checks bounded video/document search metadata (20 MB or greater), preserves unknown chats on errors and keeps Saved Messages visible. Cache classification locally by account and last message for up to 12 hours. General settings can restore all chats; refresh rechecks classification.
- Pin/unpin chats through long press or a remote-friendly menu. Local account-specific pins stay at the top and bypass the filter.

## 0.1.14 — Touch gestures and streaming disk cache

- Add native vertical brightness/volume gestures in the outer thirds of the mobile player with temporary percentage feedback and a system-brightness fallback below the minimum. Protect visible Media3 controls, taps, horizontal gestures, TV and PiP. Add a persistent switch under Playback settings.
- Add opt-out best-effort TDLib cache recycling on part transitions, player release and new range requests for large partial files. Select 64/128/256 MiB thresholds based on free storage; preserve the active read and buffered samples, wait for deletion acknowledgement and keep the original RAM targets.
- Add an explicit Clean media cache action for eligible documents/audio/video through OptimizeStorage, excluding Saved Messages and unassigned files. No raw file unlinking, message deletion or changes to history, signing, updater or PiP actions.
- Add three JVM policy checks. Android compilation, live gestures and real TDLib cache reclamation remain pending.

## 0.1.13 — Native PiP playback actions

- Add native PiP rewind 10 seconds, play/pause and forward 10 seconds through RemoteAction and immutable PendingIntent callbacks to the existing Media3 player. Update actions when playback state or available commands change; prioritize play/pause on devices with fewer action slots.
- Scope the non-exported receiver to the active player instance and release it on destruction. Support Android 8–11 manual entry and Android 12+ auto-entry. No additional permissions, services or dependencies.
- Preserve the existing buffer policy, TV behavior, history sync, streaming, signing and updater. Storage cleanup and touch gestures are not included in this release.

## 0.1.12 — Adaptive buffering, explicit exit and mobile PiP

- Increase Media3 buffering to 6–30 seconds (1 second startup, 3 seconds after rebuffering). Target 48 MiB of sample data on normal devices and preserve 24 MiB on low-RAM devices or devices with at most 2 GiB. Keep byte-target prioritization, the 16 MiB TDLib request window and zero back buffer.
- Back at the browser root releases playback, allows a bounded history-sync opportunity, closes TDLib without logging out, unregisters connectivity callbacks and removes the task. Home/app switching keeps the session alive; Android can cache an inactive process.
- Add optional automatic native PiP on supported non-TV devices (enabled by default, configurable from Playback overlays); hide overlays/controls in PiP and retain playback history. Use Android 12 auto-enter or the legacy callback on Android 8–11.
- No changes to the multipart range reader, history JSON, signing or updater. Android build and device validation pending.
## 0.1.11 — Adjacent browser panels and smaller clock

- Show chats and topics, then topics and files, in the existing two-pane layout. Retain chats and files for non-forum chats and the single-column layout on narrow screens. Mark the active topic independently of D-pad focus; selecting another topic opens it directly, while selecting the current topic preserves the loaded index. Back restores the preceding level.
- Reduce the clock from 26sp to 19.5sp (50% larger than the original 13sp), retaining its white, background-free Droid Sans Mono styling.
- Prevent topic changes during an active catalog request. No changes to playback, streaming, TDLib, history sync, signing or updater.

## 0.1.10 — Playback overlay preferences

- Add independent persistent DBG and Clock switches to the main chat menu (Playback overlays). Remove both in-player toggle buttons and the old MENU-key DBG shortcut.
- Render the clock in white system Droid Sans Mono (with native monospace fallback) at 26sp, without a background or icons, with top/end margins. Retain the current time, remaining time and projected finish time, including midnight rollover.
- Leave TV browser focus behavior unchanged pending a reproduction video. No changes to streaming, Media3 configuration, history, network recovery, signing or updater. Android UI validation pending.

## 0.1.9 — TV browser focus

- Identify the open chat by its Telegram chat ID and mark it independently of D-pad focus in the two-pane browser.
- Focus the topics or files panel on navigation, including after the first asynchronous scan; restore the selected chat/topic on Back and retain the primary selection during list refresh.
- Keep touch navigation and playback, streaming, history sync and updater unchanged. Android TV focus behavior requires device validation.

## 0.1.8 — Playback clock and TDLib network recovery

- Add an optional persistent playback clock with local time, remaining wall-clock playback time and projected finish time, accounting for playback speed, seeks, unknown duration and midnight rollover. Toggle it independently of DBG while the player controls are visible. Use system Droid Sans Mono for the clock, with a native monospace fallback and no bundled font.
- Observe TDLib connection state and Android default-network changes, and refresh TDLib network connections after background/resume. Add a manual Reconnect action without deleting the session.
- Retry read-only catalog tasks once after request timeout when a network is available; avoid unnecessary LoadChats requests when enough chat IDs are already known. Include connection state in catalog errors. No periodic pings or wake locks.
- Keep streaming buffers, history format and sync writes, Media3, signing and updater unchanged. 18 standalone core checks passed; Android compilation and actual sleep/reconnect behavior pending.

## 0.1.7 — Immersive playback and history indicators

- Explicitly hide both Android system bars during playback, with transient swipe reveal and restoration on resume, window focus and configuration changes. Keep Media3 aspect ratio behavior unchanged.
- Show a thin progress bar, percentage and saved position in media rows and the History dialog; distinguish completed, untracked and unknown-duration entries.
- Refresh visible catalog progress from the active account’s local/merged history on resume and preference changes, without reloading Telegram or rebuilding the catalog.
- Keep the history format, synchronization protocol, streaming engine, Media3, signing and updater unchanged. 16 standalone core checks passed; Android UI and compilation pending.

## 0.1.6 — Cross-device playback history (experimental)

- Add portable media identities based on chat/message IDs and ordered volume sizes. Preserve legacy local resume fallback.
- Checkpoint local progress during playback and on exit/completion; add a recent History dialog.
- Add opt-in Saved Messages synchronization using versioned JSON documents per installation and per-entry last-write-wins merge. Keep pending local changes, retry on foreground and connection recovery, and bound the pre-play sync wait.
- Do not change streaming buffers, Media3, QR login, APK signing or updater. 15 standalone core checks passed. The TDLib InputDocument compatibility fix was applied; the user confirmed compilation, synchronization and Saved Messages JSON creation on a phone. Cross-device resume still needs a systematic test.

## 0.1.5 — Persistent signing enforcement

- Require the local certificate SHA-256 pin for nightly publication.
- Verify all five APKs against the configured keystore; re-sign unexpected Gradle outputs and verify again before artifact upload.
- Report certificate fingerprints in CI and include the verified signer in the update manifest. Reject subsequent nightly signer changes.
- Document signing setup and the one-time migration from mismatched certificates. No streaming or player changes. Live Android signing and publication still require validation.

## 0.1.4 — Update publication diagnostics

- Distinguish inaccessible repositories, unpublished stable/nightly channels and missing release manifests. Show the configured repository in Updates.
- Report skipped nightly publication in the CI job summary; document public repository and release asset requirements.
- Preserve streaming, QR login, Media3, APK signing and integrity checks. Android compilation and live publication remain unverified.

## 0.1.3 — Expanded playback diagnostics

- Add video/audio codec, profile, declared frame rate and bitrate, actual decoder name, hardware/software flag where supported, and dropped-frame counts.
- Add sampled PSS and peak, app-UID RX throughput and session average, virtual read part, estimated whole-file bitrate, allocated TDLib media storage, buffering state and unplanned stall count/duration.
- Sample resource metrics off the UI thread; no extra TDLib requests, playback buffer changes, cache policy changes or updater changes.
- QR-first login and raw split playback confirmed by user on phone. First in-app update from 0.1.2, Android build and TV validation pending.
- 12 standalone core checks passed, including two new diagnostic counter checks.

## 0.1.2 — GitHub updater

- Includes all QR-first changes from 0.1.1 and prior fixes.
- Nightly publication from successful default-branch CI builds, opt-in via repository variable; ordinary artifacts preserved.
- Persistent APK signing configuration, monotonically increasing CI version codes, public GitHub repository detection.
- In-app update checks, stable/nightly channel selection, ABI selection, size/SHA-256 and signing certificate checks, Android installer confirmation.
- Raw split playback confirmed by user on a phone. No changes to streaming, DBG or connection lifecycle.
- Android build, updater, QR and TV validation pending.

## 0.1.1 — QR-first login

- Request a Telegram login QR automatically on fresh setup; display updated QR tokens at native pixel size.
- Optional CI-supplied application API ID/hash; manual entry remains available and existing sessions take precedence.
- Explicit cancellation of a pending QR login to switch to phone authentication.
- Include previous SDK workflow and ListView focus/selector fixes.
- Android build, QR and TV validation pending. Streaming code unchanged.

## 0.1.0 — initial development preview

- Independent Kotlin byte-range streaming core and raw multipart catalog.
- Android/TV textual browser, Telegram account authentication UI, initial topic navigation.
- Experimental TDLib range reader and direct Media3 DataSource adapter.
- Playback resume, basic telemetry, build workflow and JVM regression checks.
- Android compilation and device tests pending; compressed formats, mpv and low-storage eviction planned but not implemented.
