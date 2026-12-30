#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Requires JDK 17+ and a classpath of the pinned Media3 1.6.1 classes,
# transitive Java libraries and Android framework signatures/runtime classes.
# The framework jar must not shadow the JDK's java.* classes.
set -euo pipefail
: "${MEDIA3_CHECK_CLASSPATH:?Set the Media3/Android host test classpath}"
root="$(cd "$(dirname "$0")/../.." && pwd)"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
base="$root/app/src/main/java"
test="$root/tests/matroska"
javac --release 17 -cp "$MEDIA3_CHECK_CLASSPATH" -d "$out" \
    "$base/androidx/media3/extractor/mkv/RelayMatroskaExtractor.java" \
    "$base/androidx/media3/extractor/mkv/RelayMatroskaChapters.java" \
    "$base/relay/remote/PlaybackWire.java" \
    "$base/androidx/media3/extractor/mkv/RelayZlibSubtitleInflater.java" \
    "$base/relay/app/RelayExtractorsFactory.java" \
    "$test/RelayMatroskaChecks.java" \
    $(find "$test/host-stubs" -name '*.java')
java -cp "$out:$MEDIA3_CHECK_CLASSPATH" androidx.media3.extractor.mkv.RelayMatroskaChecks
