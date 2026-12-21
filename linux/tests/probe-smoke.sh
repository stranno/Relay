#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
set -eu
root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT HUP INT TERM
mkdir "$tmp/SHARE with spaces"
cp -R "$root/portmaster/." "$tmp/SHARE with spaces/"
launcher="$tmp/SHARE with spaces/Relay Probe.sh"
report="$tmp/SHARE with spaces/relay-probe/relay-probe-report.txt"
sh -n "$launcher"
sh -n "$tmp/SHARE with spaces/relay-probe/probe.sh"
# Match exFAT-style manual installation: scripts need no executable bit.
chmod -x "$launcher" "$tmp/SHARE with spaces/relay-probe/probe.sh"
(cd / && sh "$launcher")
test -s "$report"
for marker in 'Relay Probe 0.1.0' 'Report format: 1' 'Firmware and architecture' \
              'CPU and memory' 'Display and graphics' 'Video decoder interfaces' \
              'Multimedia libraries and tools' 'Audio' 'Input devices' 'Storage' \
              'Network readiness (passive)' 'RESULT: completed'; do
    grep -F "$marker" "$report" >/dev/null
done
# Ensure rerunning replaces rather than appends.
printf 'STALE_REPORT_MARKER\n' >> "$report"
sh "$launcher"
if grep -F 'STALE_REPORT_MARKER' "$report" >/dev/null; then
    printf 'Old report was not replaced.\n' >&2
    exit 1
fi
# Prevent accidental overwrite through a pre-existing symlink.
rm "$report"
printf 'sentinel\n' > "$tmp/sentinel"
ln -s "$tmp/sentinel" "$report"
if sh "$launcher"; then
    printf 'Report symlink was unexpectedly accepted.\n' >&2
    exit 1
fi
test "$(cat "$tmp/sentinel")" = sentinel
printf 'PASS: syntax, spaces, non-executable scripts, report sections, rerun, symlink guard\n'
