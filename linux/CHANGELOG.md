# Linux experimental changelog

## Relay Linux 0.3.1 (experimental)

- Read TDLib-confirmed byte ranges directly from its local media cache, with readFilePart fallback.
- Reduce repeated prefix requests and tolerate temporary HTTP reader backpressure; trace range/window timings.
- Batch MPV IPC diagnostics, add CPU/RSS, actual renderer/decoder, dropped frames, cache and transfer counters.
- Add persisted Nintendo/SDL A/B mapping, root exit confirmation and a settings menu.
- Add optional GPU renderer experiment and MPV Light profile; retain SDL/Normal defaults.
- Export only the four diagnostic logs to the PortMaster directory.
- Extend the simulated TDLib/loopback tests for direct reads, short verified prefixes and fallback.

## Relay Linux 0.3.0 (experimental)

- Introduce native SDL2 navigation, Telegram QR login and basic 2FA entry.
- List main chats, forum topics, and the first video/document search results.
- Serve a selected individual video over session-local HTTP byte ranges to MPV.
- Add a dedicated AArch64 Actions artifact workflow and range unit test.
- Provide playback controls and basic diagnostics; no multipart support yet.

## Relay Playback Probe 0.2.1

- Avoid the unsupported MPV OSC flag in the Smart Pro KNULLI build.
- Detect optional MPV command-line arguments before enabling them.
- Increase playback volume slightly for the quiet test tone.
- Reuse the identical four synthetic media samples.

## Relay Playback Probe 0.2.0

- Add a separate, local media test using KNULLI's existing FFmpeg and MPV.
- Generate four synthetic six-second H.264 and HEVC 720p/1080p clips with AAC.
- Measure software decode speed, peak memory and frame count, then run
  actual video/audio playback with hardware-decoder selection and diagnostics.
- Inspect advertised MPV drivers and possible Cedar library locations.
- Record bounded per-test results; leave Android and the original probe unchanged.

## Relay Probe 0.1.0

- Add a dependency-light diagnostic launcher for KNULLI's Ports menu.
- Inventory platform, display, decoder interfaces, multimedia libraries,
  audio, controllers, memory, storage and passive network readiness.
- Write a local report without authenticating or performing network requests.
- Add a smoke test and a reproducible ZIP packaging script.
- Keep Android source, version and release assets unchanged.
