# Security policy

Relay is experimental. It is not independently security audited, and there is no guaranteed security response SLA. Use a secondary Telegram account while the project matures. The project is maintained on a best-effort basis; reports concerning the latest stable and current nightly are welcome. Older releases may not receive backports; update to the latest reviewed compatible build when available.

## Report privately

Prefer [GitHub private vulnerability reporting](https://github.com/stranno/Relay/security/advisories/new) when enabled for the repository. Include the affected version, device/Android version, impact, and the minimum reproducible information needed for a maintainer to assess the report, using your own test account and synthetic media. Do not include real Telegram session files, database keys, QR login links, passwords, phone numbers, tokens, private messages, signing keys, or unredacted logs/screenshots. If private reporting is unavailable, open a public issue asking for a private reporting channel **without** posting the vulnerability or sensitive information. Do not test against other users' accounts. Coordinate disclosure after a fix or agreed timeline.

Independent review is encouraged, particularly for TDLib initialization, local secret storage, updater verification, the native dependency supply chain and optional history writes. CodeQL and Dependabot configuration are included as automated assistance; they do not audit the prebuilt native AAR and are not a certification. The maintainer should enable GitHub private vulnerability reporting and Dependabot alerts in repository security settings and review results. See [PRIVACY.md](PRIVACY.md) for the application behavior and [RELEASING.md](RELEASING.md) for artifact integrity.

If you suspect your account session is compromised, terminate Relay in the official Telegram client's Settings > Devices, and review other active sessions. Do not send session material to the maintainer.


## Local remote link handler

The exported `RemoteLinkActivity` accepts only `ACTION_VIEW` with
`relay://open` or `relay://launch?id=<package>`. Opening Relay is equivalent
to launching it normally. Launching another app requires the device-local
opt-in and exact package allowlist; only an enabled launcher/Leanback activity
in that package is used. This public Android URI is not an authenticated
caller identity: do not authorize sensitive apps if unwanted local launches
would be a concern. No intent extras, nested intents, file paths, arbitrary
components, shell commands, Telegram operations or network API are accepted.
The handler finishes after the request and does not create a service.


## Paired playback channel

The optional playback channel accepts one bounded request per TLS connection on
the TV's active private IPv4 Wi-Fi/Ethernet address, port 8794. Pairing is a
short, explicitly opened window and uses visual comparison of a 64-bit prefix
of the EC public-key SHA-256 fingerprint, followed by a six-digit PIN with
five attempts. The watch verifies the complete fingerprint on subsequent
connections and stores the random bearer credential in its encrypted local
storage; Relay stores only its SHA-256 hash. No insecure or cleartext fallback.
Do not pair if fingerprints differ. Anyone who obtains a valid bearer token
can request playback state or the limited player actions from the local network
until revoked. Revocation and re-pairing are available on TV.

Commands are bounded and evaluated on the owning player thread, with current
player-session binding for changes. Track menus also require the same kind,
revision and current supported Media3 groups and selection. Only text tracks
can be disabled. The track list is paged in batches of 24. No app launching through this endpoint,
arbitrary intents, shell operations, content or Telegram account access. The
listener stops with its owning activity/player; up to eight independent controllers per Relay
installation. An adjacent network peer can still attempt denial-of-service.
These mechanisms have host logic tests, not an independent security audit or
completed hardware validation.

**Playback extensions.** The TV validates absolute position seeking against known duration and accepts speed changes from 0.5× to 2×. Remote navigation and series-default requests open confirmation dialogs on the TV. Play on TV requires a separate timed receive window and explicit local confirmation before looking up or playing a locator. The phone pins the complete TV key after verifying the displayed prefix. Forgetting the TV on a phone does not revoke the TV slot.
