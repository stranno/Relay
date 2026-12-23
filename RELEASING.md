# Distribution and release checklist

## Official source and verification

Official binaries: https://github.com/stranno/Relay/releases. The optional Downloader code 7045098 is a third-party redirect to the official universal APK at https://github.com/stranno/Relay/releases/latest/download/relay-universal.apk, not a separate APK distributor. Its destination can change outside the app; use the direct official URL if unsure. No change to the Downloader code or asset names.

Official signing certificate SHA-256 (maintainer-provided fingerprint for the existing key):

```
EC:A9:63:33:38:45:04:C8:63:D5:D9:8D:7B:6F:19:64:00:16:54:47:8C:63:CA:25:88:3E:99:FA:E2:DF:62:D8
```

This is the public certificate fingerprint, not a private key. Verify it against the existing keystore before the first production build and do not change it to bypass a mismatch. A fork needs its own application credentials and signing identity.

From v0.1.18, each signed distribution bundle contains five APKs, `relay-update.json`, `SHA256SUMS.txt`, `relay-source.zip` (exact tracked Relay source; since v0.1.19 also includes the corresponding FFmpeg source and native build metadata) and `DEPENDENCIES.txt` (resolved Gradle runtime dependency inventory and native build metadata). The manifest contains hashes, byte sizes, version code and commit. To check a downloaded APK on PowerShell:

```powershell
Get-FileHash .\relay-universal.apk -Algorithm SHA256
apksigner verify --print-certs .\relay-universal.apk
```

Compare the hash against the corresponding entry in SHA256SUMS.txt; check the signer's SHA-256 certificate fingerprint against the pinned fingerprint above. On Linux/WSL, run `sha256sum --check SHA256SUMS.txt` in the complete extracted bundle. SDK Build Tools provide apksigner. A hash from the same download origin is useful for integrity, not independent proof of authenticity; the signing certificate and Android's installation verification are the trust anchor. The in-app updater checks size, SHA-256, package, higher version code and signer against the installed app; starting with v0.1.18 it also checks the declared manifest certificate and refuses debuggable updates. Android still requires the user's installation confirmation. Signed builds are not evidence of an audit or independently reproducible builds.

## Nightly development builds

1. Keep the existing signing key and Actions secrets/variables. The existing `.github/workflows/android.yml` and monotonic version-code calculation are preserved. The workflow display name changes to **Android release build**; use `assembleRelease`, not `assembleDebug`, with `debuggable=false`. Debug builds are local development only and use a separate debug key.
2. Push a normal code commit. The workflow builds the audio-only FFmpeg library from pinned source with NDK/CMake for every ABI, runs core checks, compiles the non-debuggable release variant and inspects native audio library packaging. Pull requests and non-default branches compile without distribution credentials; no official signed APK assets are published from them. For the configured default branch, signed builds must pass package/version, certificate and non-debuggable checks. Any incorrect signer fails, rather than automatically re-signing a suspect artifact.
3. The workflow publishes a single Actions artifact named **relay-update-assets**, even if nightly publication is disabled, whenever the production key and pin are configured. With `RELAY_PUBLISH_NIGHTLY=true`, it also updates the rolling `nightly` pre-release. The manifest is uploaded last. The exact source bundle and commit in the manifest identify the build; the rolling tag's automatic GitHub source archive is not the authoritative source snapshot.
4. Test devices select **Updates → Nightly** explicitly. New/unset preferences default to **Stable**; previously saved channel choices are preserved. Nightly builds are experimental, not a promise of stability. Download the matching artifact from a specific successful run for long-term promotion; the rolling release may change, and Actions artifacts currently expire after 30 days.

## Promote a tested build to stable (manual, no rebuild)

Stable means a selected, tested checkpoint, not a new binary built from scratch and not a security certification. After several minor versions, review the accumulated changes and tests before promoting. Do not promote automatically on every commit.

1. Pick the exact successful Actions run you actually tested on a device. Download and extract its `relay-update-assets` artifact. Test the correct ABI and universal APK where possible, including upgrade without logout. Run checksum and certificate verification. Check `relay-update.json` for `versionName`, `versionCode`, and full `commit`.
2. Review the [promotion gates](#promotion-gates). In GitHub Releases, choose **Draft a new release**, create `v<versionName>` at the exact manifest commit (not the latest commit unless identical), and use that version in the title. Do not mark the release as a prerelease. Keep the existing `nightly` release separate.
3. Use a cumulative release note covering every CHANGELOG section since the prior stable release, newest first. Include the applicable test status and remaining limitations, and the public certificate fingerprint. Attach **all nine** files from that one bundle (five `relay-*.apk`, `relay-update.json`, `SHA256SUMS.txt`, `relay-source.zip`, `DEPENDENCIES.txt`). Do not rename files, mix runs, rebuild, or replace a tested manifest. Save as a draft until all assets are attached, then publish as Latest Release.
4. Confirm the latest release URL and the permanent universal APK URL work signed out; check the stable channel on a test device. Downloader remains unchanged. Stable updates will not downgrade a device that has a newer nightly version code. Use the same application ID and signing key, or Android will refuse an in-place update.
5. Update the README's stable version link only after that release is actually live. The changelog tracks all development versions, including nightlies. Never call a development build the latest stable before publishing.

## Promotion gates

- Successful Android compilation, JVM checks, release verification, and review of CodeQL/Dependabot results.
- On actual test devices, check login/relogin, legacy-to-Keystore migration without logout, key failure recovery (using only a disposable test install), history opt-in, direct resume (including binary splits), reset across devices, separate source-identifier consent, foldable book/tabletop transitions with active playback, updater from previous stable, raw binary multipart streaming, PiP, touch/remote, status bar modes and Fire TV low-memory regressions. Initial v0.1.18 Fire TV testing (1 GB RAM) confirmed smooth navigation and video streaming of approximately 8 GB files; AC-3/E-AC-3 audio was missing. Since v0.1.19, the maintainer has verified E-AC-3 fallback playback on both that Fire TV and the Anbernic RG Cube; native AAC also works. Fire TV startup was slow on one E-AC-3 sample and fast on a different AAC sample. Test matched source/remux variants with clean caches and the v0.1.21 startup trace; continue validating other audio formats, audio switching, long playback and storage pressure. Do not claim tests that were not run.
- Review [Telegram API terms](https://core.telegram.org/api/terms), including section 3.3 and [official sponsored-message requirements](https://core.telegram.org/api/sponsored-messages). Relay's media catalog does not implement sponsored messages yet; this is a real unresolved distribution/compliance issue, not waived by a disclaimer. Resolve applicability/implementation with Telegram before treating the project as compliant or promoting a broadly distributed stable build.
- Review the resolved dependencies and exact native AAR provenance, applicable license texts/NOTICE obligations and corresponding source (including native libraries); see [third-party notices](licenses/NOTICE.md). The principal direct permissive licenses are GPLv3-compatible, but the native and transitive review remains incomplete. Source bundles and dependency inventories aid review; they are not alone proof of GPL compliance for every included component. FFmpeg is built from pinned source with GPLv3+ enabled and the distributed archive includes its corresponding source; codec patent obligations, which are distinct from copyright licensing, still need review for applicable jurisdictions.
- Invite independent security review and enable private reporting as described in [SECURITY.md](SECURITY.md). Never claim independent audit or formal certification if none has occurred.
