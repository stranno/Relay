#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
root=$PWD
deps=$(mktemp -d)
trap 'rm -rf "$deps"' EXIT
cd "$deps"
google=https://dl.google.com/dl/android/maven2/androidx
central=https://repo.maven.apache.org/maven2
fetch() { curl --fail --silent --show-error --location --retry 3 "$1" -o "$2"; }
for module in common container datasource decoder extractor; do
    fetch "$google/media3/media3-$module/1.6.1/media3-$module-1.6.1.aar" "$module.aar"
done
fetch "$google/annotation/annotation-jvm/1.9.1/annotation-jvm-1.9.1.jar" ann.jar
fetch "$central/org/robolectric/android-all/12.1-robolectric-8229987/android-all-12.1-robolectric-8229987.jar" android.jar
fetch "$central/com/google/guava/guava/33.3.1-android/guava-33.3.1-android.jar" guava.jar
fetch "$central/org/checkerframework/checker-qual/3.48.3/checker-qual-3.48.3.jar" checker.jar
sha256sum -c "$root/dependencies.sha256"
for archive in *.aar; do unzip -p "$archive" classes.jar > "${archive%.aar}.jar"; done
MEDIA3_CHECK_CLASSPATH="$(printf "%s:" "$deps"/*.jar)" bash "$root/run-host-checks.sh"
