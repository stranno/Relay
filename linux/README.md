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
