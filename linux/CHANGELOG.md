# Linux experimental changelog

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
