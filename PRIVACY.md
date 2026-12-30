# Privacy and Telegram account access

Relay is an independent, experimental media browser using the Telegram API via TDLib, not affiliated with or endorsed by Telegram. It does not provide content sources. Use only material you are authorized to access and reproduce. Read the [Telegram API terms](https://core.telegram.org/api/terms), [Telegram terms](https://telegram.org/tos) and [Telegram privacy policy](https://telegram.org/privacy).

**A login is a full Telegram cloud-client session, not a read-only token.** TDLib can receive ordinary account updates and cache user, chat, message and file information beyond the items that Relay displays. The table below describes the application code's implemented operations, not restrictions imposed by Telegram on the session. Secret chats are disabled. The use of a third-party client is permitted subject to Telegram's terms; violations can affect API access and accounts. Relay has not completed an independent security audit. Until review and broader device testing are complete, we recommend a secondary test account. The app displays this warning before the first connection (including after this upgrade).

## What the app accesses

| Purpose | Current TDLib requests / behavior | Information and effects |
| --- | --- | --- |
| Authentication / session | `GetAuthorizationState`, `SetTdlibParameters`, `RequestQrCodeAuthentication`, `SetAuthenticationPhoneNumber`, `CheckAuthenticationCode`, `CheckAuthenticationPassword`, `SetAuthenticationEmailAddress`, `CheckAuthenticationEmailCode`, `GetMe` | Telegram handles QR, phone, verification and two-step authentication. Relay receives account ID and authorization state; TDLib maintains the session. QR and verification inputs are not sent to another backend. Do not share a login QR, code or password. |
| Catalog | `LoadChats`, `GetChats`, `GetChat`, `GetSupergroup`, `GetForumTopics`, `GetChatHistory`, `GetForumTopicHistory` or legacy `GetMessageThreadHistory` | Lists main-list chats, forum topics and messages in browsed histories, uses IDs, titles and media/document/audio/video file metadata. Whole message objects (including text and other content metadata) can be returned by TDLib, even when Relay only uses file fields. Pins and hidden chats are local per account. |
| Direct history playback | `GetMessage` | On explicit playback from a history entry, resolves its exact original chat/message IDs and validates the current file metadata. No extra chat scan. |
| Streaming | `GetFile`, `DownloadFile`, `CancelDownloadFile` | Downloads selected media byte ranges and stored-archive headers into TDLib's app-private cache, reads them for playback; no whole-file assembly. Optional next-episode preload requests at most 512 KiB of the first file of an already-loaded candidate in the same topic. No additional account scope, catalog scan or history data is sent. |
| Disk cleanup | `DeleteFile`, `OptimizeStorage` | Requests deletion of eligible local media through TDLib. Does not delete Telegram messages; the user's Saved Messages are excluded from manual bulk cleanup. |
| Playback history (opt-in) | `CreatePrivateChat` for the authenticated account, `SearchChatMessages`, `GetMessage`, `DownloadFile`, `SendMessage`, `EditMessageMedia` | Searches for Relay-specific JSON documents in the user's own Saved Messages; sends or updates a document for this installation only. No sending to other users or chats is implemented. |
| Lifecycle and network | `SetNetworkType`, `SetLogVerbosityLevel`, `Close`, `LogOut`, `Destroy` | Tracks connectivity, minimizes TDLib logs, closes the client on exit without logout, logs out on request; `Destroy` is used only to cancel a still-pending, unauthenticated QR login when switching to phone. |
| Not implemented | No explicit calls to enumerate/import phone contacts, send ordinary messages to others, upload media to other chats, read location, microphone, SMS or camera; secret chats disabled | Relay does not request corresponding Android permissions. These are statements about current source, not a capability restriction on a fully authenticated Telegram client. |

The manifest declares Internet, network state (connection recovery), modify audio settings (volume gestures), and request package installation (user-confirmed APK updates). These are Android permissions, not TDLib scopes. Relay displays a locally generated QR for another Telegram device to scan; there is no camera permission. The current source does not implement an analytics SDK, a Relay backend, external metadata/cover lookup or ads of its own. Telegram and GitHub receive normal network connection information as service providers. The app's update checks contact the configured public GitHub repository without a GitHub access token; they send no account information, history or login tokens. Debug metrics are local; logs or screenshots shared by a user may reveal information and should be redacted.

## On-device storage and session protection

TDLib uses its private database and media cache. From v0.1.18, the random 256-bit TDLib database encryption key and locally saved application API hash are stored as authenticated AES-GCM envelopes, protected by a non-exportable Android Keystore AES key. Hardware backing is device-dependent; no biometric prompt is required for normal operation. Existing database keys are wrapped without rotating them. Migration checks that the encrypted value can be opened before committing one preferences transaction that removes the legacy plaintext field. If protection fails, the app does not silently generate a replacement database key or erase the database. Restart/retry after unlocking the device; if recovery fails, revoke Relay in Telegram Settings > Devices and only then clear Relay app data and sign in again. Clearing data removes local preferences, cache and history. App backups are disabled. Android Keystore protects stored keys, not a compromised running application or operating system; existing flash copies from old installations cannot be guaranteed to have been securely erased. Private cache files and ordinary playback/catalog preferences are not additionally encrypted by Relay.

The application API ID/hash are Telegram developer identifiers, not a user's login code or session token. Official builds can contain the project's application identifiers in their binary; these are not secrets guaranteed to remain private after distribution. Build credentials must never contain a user's session, password, login code or signing private key. Manual API credentials and login inputs go directly to TDLib; login input dialogs opt out of autofill and personalized keyboard learning and use Android's secure-window flag. QR display remains available for regular Telegram pairing.

## History synchronization

History is local by default. Choose Enable sync in History on each device to opt in. A versioned UTF-8 JSON document per installation is uploaded to your own Telegram Saved Messages: `relay-history-<random-installation-id>.json`, caption `RelayHistoryV1 <random-installation-id>`. It includes:

- File names and hashed media identities derived from chat/message identifiers and part sizes (not an anonymity guarantee).
- Playback positions and durations, completion/reset flags and update timestamps.
- A randomly generated installation identifier and schema version.

New playback records also store exact source identifiers locally (original chat ID, ordered message IDs and part sizes, up to 64 parts). Sharing these identifiers in Saved Messages requires the separate **History → Sync settings → Share source identifiers** opt-in, off by default even if progress sync was already enabled. These identifiers can reveal the original source to other logged-in devices. Turning this setting off stops future identifier uploads (an already-issued request may still complete); it does not erase existing cloud documents or locally received identifiers. Removing progress stores and optionally syncs a reset marker; it does not delete media or previous cloud documents.

No video/audio bytes, Telegram login tokens, phone numbers, passwords or API credentials are included in these JSON documents. Relay does not add encryption to this JSON. Telegram cloud chats, including Saved Messages, are not end-to-end encrypted like Secret Chats. They are stored by Telegram under its cloud privacy policy. Other logged-in devices can access these documents. Sync stops after disabling it (an already-issued request may still complete); local history and previously uploaded documents remain. Delete those documents manually from Saved Messages if desired. Previously enabled sync remains enabled after upgrading; review or disable it in History. Logout revokes the active TDLib session but does not automatically erase existing Saved Messages documents or all account-scoped local history.

## Optional remote app launches

`relay://open` is a public Android deep link that opens Relay's normal front
door without passing any parameters. In General settings → Remote app launches,
you can separately authorize opening launcher activities from other installed
apps through `relay://launch?id=<package>`. This feature is **off by default**;
only the packages explicitly selected on that device may be launched. The list
uses the Android launcher/Leanback package queries, not broad package visibility;
the labels and identifiers stay on that device and are never transmitted to the
watch, Telegram or another server. The setting is device-local, not tied to
Telegram account identity, and persists until changed or app data is cleared.

Any app on the same Android device can invoke these public URI handlers; the
allowlist is action authorization, not caller authentication. The handler
accepts only a valid package ID, requires the opt-in and allowlist for third-party
launches, and opens an ordinary launcher entry point without forwarding,
processing or disclosing any caller-supplied extras, file paths, URLs,
Telegram messages, account information or tokens. No new network listener,
service or permission is introduced. Disable the option to revoke all remote
third-party launches without deleting your selections.

## Optional paired playback

The separate **General settings → Remote devices** feature is unpaired/off by
default. Pairing temporarily binds a TLS listener to the active private IPv4
Wi-Fi or Ethernet address on port 8794 (two-minute window, five incorrect PIN
attempts allowed). Compare the displayed fingerprint with the watch and enter
the one-time PIN only if it matches. The watch pins the full SHA-256 server
public-key fingerprint and receives a random 256-bit bearer credential over
that TLS connection. The server's EC key remains in Android Keystore and only
a hash of the bearer credential is stored locally. Revoke an individual device to
invalidate its credential. Pairing adds a slot, up to eight including the original watch.
Neither certificate private keys nor bearer credentials are logged or sent to
Telegram.

While paired and the foreground/PiP player exists, Relay binds the same
private-LAN TLS endpoint. An authenticated controller can read only playback state,
elapsed position, duration, speed, seekability, numeric chapter markers, and on request, supported audio and subtitle metadata
(language, format, channel count, role flags and selection). Track titles and
subtitle content are excluded. The controller can select a supported track, disable
subtitles, play, pause, change speed or seek within the known duration or to a chapter in
the same random player session. No media names, content, Telegram account data,
chat identifiers, messages, network credentials or file paths are exposed.
The listener closes when playback stops; no persistent background service or
cloud is used. Pairing is separate from TV remote keys and the optional public
launch link allowlist. It is device-local and not synchronized.

## Account control and terms

To revoke Relay from another device, open the official Telegram client's Settings > Devices / Active Sessions, identify the Relay device and terminate that session. You can also use Relay's Logout. Uninstalling or clearing local data alone is not a substitute for server-side revocation. Telegram may change its API terms or limit access. Its terms include required support for official sponsored messages when accessing channels (section 3.3), which is not implemented in the current media-focused catalog; see the [release checklist](RELEASING.md). Relay does not claim Telegram approval. Report privacy and security concerns using [SECURITY.md](SECURITY.md).

Relay Remote on Android stores the private IP and pinned TV fingerprint locally. Its credential is wrapped using Android Keystore. It polls playback only with the remote screen open. Forgetting the TV removes the local connection. Revoke its numbered slot on the TV to invalidate access. Pairing grants playback controls including seeking and speed changes. Local track defaults can retain language, normalized track labels, series names and source scopes for the active account. These preferences stay on the device unless library synchronization is enabled.

Local file favorites store names, chat and message identifiers and sizes separately from progress. Removing progress leaves favorites intact. Remove a bookmark from Favorites to delete its local locator. Last playback statistics remain in memory and exclude media names.

## Optional Play on TV

Selecting **Receive from phone** opens a separate two-minute, single-request window on the TV. A paired phone can send a private chat ID, message IDs and sizes over pinned TLS after a send confirmation. A TV confirmation is required before looking up the messages, and a second confirmation before playback. No lookup result, title, access status, media bytes or credentials are returned to the phone. The normal playback listener rejects handoffs.

Library sync requires separate opt-in in addition to history sync and source identifiers. It merges favorites, series and topic preferences, language tags, labels, track characteristics and modification timestamps in Saved Messages, which are not end-to-end encrypted. Source scopes may identify chats and topics. Turning off source sharing also disables library sync. Turning off synchronization does not delete old documents or local preferences. Remote requests to save defaults or change episodes require TV confirmation.
