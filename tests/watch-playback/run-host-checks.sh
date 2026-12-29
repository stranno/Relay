#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
classes="$(mktemp -d)"
trap 'rm -rf "$classes"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -d "$classes" \
    app/src/main/java/relay/remote/PlaybackWire.java \
    app/src/main/java/relay/remote/TrackWire.java \
    app/src/main/java/androidx/media3/extractor/mkv/RelayMatroskaChapters.java \
    tests/watch-playback/PlaybackChecks.java
java -cp "$classes" relay.remote.PlaybackChecks
