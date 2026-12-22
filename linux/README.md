# Relay for Linux (experimental)

Initial target: AArch64 handhelds running KNULLI, starting with the Anbernic
RG35XX 2024 (H700) and TrimUI Smart Pro (A133 Plus). Development belongs on
`experimental/linux-portmaster`. The Android app and its version are unchanged.

## Stage 0: Relay Probe

A first, dependency-light diagnostic package, written in POSIX shell so it can
run before the real C++/SDL2 application has a verified build/runtime baseline.
It inventories kernel, userspace, memory, graphics/display, decoder interfaces,
multimedia libraries, audio/input enumeration, storage, and passive network
readiness. Optional commands are bounded by a timeout when available.

The resulting report contains possible capabilities, not proof of actual
video decoding or end-to-end playback. No account, external server, network
connection or root command is required. No settings are changed. Only the
local report is written. Review it before sharing.

### Package

From the repository root:

```sh
sh linux/tests/probe-smoke.sh
python3 linux/package-probe.py
```

This creates `linux/dist/relay-probe-v0.1.0.zip` by default. CI can choose a
different output path. Extract the ZIP directly into the KNULLI SHARE
partition's `roms/ports/` directory, then refresh EmulationStation's game
list and launch **Relay Probe**. Retrieve the report from
`roms/ports/relay-probe/relay-probe-report.txt`. A rerun overwrites the
report; preserve a copy for each device. The launcher also works via
`sh "/userdata/roms/ports/Relay Probe.sh"` in an optional SSH session.

The ZIP is a manually installable PortMaster-style port, not registered in
the official PortMaster catalogue. The probe does not depend on PortMaster
runtimes or firmware modifications. It supports extraction on exFAT
(no symbolic links or executable bits required when invoked through sh).

## Next milestones

1. Build a minimal native SDL2 display/input/audio probe and verify a local
   H.264/HEVC playback path with actual decoder statistics on both consoles.
2. Integrate TDLib authentication and browsing.
3. Port the range-based binary multipart streaming logic and bounded cache.
4. Reuse Android-compatible history/progress synchronization and diagnostics.
5. Package and validate releases independently of Android.

These are planned milestones, not implemented playback features.

## Stage 1: Relay Playback Probe

The initial TrimUI Smart Pro report from KNULLI (Buildroot 2024.11, AArch64,
glibc 2.40) confirms native SDL2, FFmpeg 7.1.1, MPV, ALSA and the Cedar,
ION, disp and G2D kernel device nodes. FFmpeg advertises no hardware
acceleration methods; V4L2 decoder wrappers alone do not prove that the
hardware can be used. The first test therefore uses the existing media
tools rather than bundling another engine.

Generate a manually installable playback test package on a development
system with Python 3, FFmpeg with libx264/libx265/AAC, and ffprobe:

```sh
python3 linux/package-playback-probe.py
```

Extract `linux/dist/relay-playback-probe-v0.2.1.zip` into `roms/ports`.
Run **Relay Playback Probe**. It first benchmarks software decoding of
four generated H.264 / HEVC clips (720p and 1080p, 30 fps, 180 frames
each), then attempts real-time video and audio playback in the firmware's
MPV using automatic hardware decoding selection. SDL output is preferred
if MPV advertises it. Each test is time-limited. No firmware or Telegram
session is modified. The resulting `relay-playback-report.txt` records
the actual FFmpeg benchmark, MPV output and decoder/drop properties when
available, and checks for possible Cedar userspace libraries. Report
individual visual/audio observations along with the TXT.

The clips are synthetic (not representative of all real media). The ZIP
contains the generated MP4s, but repository source contains only their
generator. The native SDL2/Cedar backend is not yet implemented.

### KNULLI MPV compatibility hotfix (0.2.1)

The first report on TrimUI Smart Pro confirmed all four FFmpeg software
decodes, but MPV 0.40.0 failed during option parsing because the firmware
does not support `--no-osc`. Avoid this option, inspect `--list-options`
before enabling optional diagnostics, and keep the existing samples.
A hotfix-only ZIP can overwrite the probe script and README without
replacing the MP4s. The volume is increased slightly to make the quiet
synthetic tone easier to hear.

## Stage 2: Relay Linux 0.3.1 (networked prototype)

A native C++17 SDL2/SDL_ttf client with QR login, chats and forum topics,
one page of individual videos and video documents, and local MPV
integration. The AArch64 workflow is restricted to this experimental
branch; Android is not modified. It compiles the pinned upstream TDLib
revision on a GitHub-hosted Ubuntu 22.04 ARM runner and packages the
needed TDLib and QR library alongside Relay. The display, TTF, audio and
MPV runtime come from KNULLI.

The workflow uses the existing RELAY_API_ID/RELAY_API_HASH secrets; as
in Android, these application credentials are embedded in the binary
and can be extracted. They do not authenticate a Telegram account.
A build without them can start but cannot sign in.

Get the Relay Linux experimental Actions artifact (the inner ZIP), extract
it into the SHARE partition's roms/ports directory, refresh the game
list and launch Relay Linux. See the package README for input, session
storage, diagnostics and the current limitations.

For now streaming is limited to individual files of known size. An
ephemeral listener bound to loopback serves one selected video only; it
validates single HTTP byte ranges and reads downloaded data using TDLib.
Download windows are 16 MiB, with up to 256 KiB read per block. The
player confirms contiguous downloaded ranges through TDLib, then reads
the local regular cache file directly. It falls back to TDLib's
readFilePart API if the local path is not available or readable. It
does not read beyond a confirmed range. IPC sampling is batched, and
the local HTTP socket tolerates brief periods of reader backpressure. The
initial client retains the temporary TDLib file during playback, which
may grow to the full file size; it requests local deletion after playback.
It does not expose a LAN service, send Telegram messages, upload progress,
or support binary multipart files yet.

The account database is encrypted with a randomly generated key stored
alongside it on the device; Linux has no Android Keystore equivalent.
Do not share the database, cached media, session.key or an SD card with
a logged-in session. Revocation is available in Telegram Devices.
The first implementation supports QR and common ASCII 2FA passwords.

### Smart Pro playback and diagnostics

The first on-device tests confirmed smooth software playback of a
768x576 HEVC 8-bit/E-AC3 stereo clip for ten seconds; a 1080p HEVC
10-bit/E-AC3 5.1 clip had extensive frame drops despite a full buffer.
These are preliminary observations, not general codec support guarantees.

Y opens settings. Nintendo A/B is the default; change to SDL if needed.
At the chat-list root, B opens an exit confirmation and START confirms.
The renderer is SDL by default. GPU is an experiment with SDL fallback;
KNULLI's available GPU contexts are firmware-dependent, and GPU rendering
does not enable hardware decoding. If GPU playback fails, restore SDL.
The Light profile requests MPV's fast profile and stereo output, without
transcoding or changing the source. Normal is the default.

For comparisons, replay the same file with SDL + Normal, then change
only the renderer or only the profile. X displays DBG; exported logs
include CPU (100% = one core), RSS, decoder/rendering mode, dropped
frames, cache duration, direct/fallback reads and HTTP range timings.
Use Settings > Export diagnostics to copy the four allowed log files
to SHARE/roms/ports/relay-linux/diagnostics/. Each playback overwrites
the playback logs, so export and retain each test separately. Review
media metadata before sharing; no account database or session key is
copied. Neither Cedar nor multipart support is implemented yet.
