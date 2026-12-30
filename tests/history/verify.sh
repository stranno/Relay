#!/usr/bin/env bash
# Host-only. Network calls in HistorySync are replaced by a failing test stub.
set -euo pipefail
cd "$(dirname "$0")/../.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
base=https://repo.maven.apache.org/maven2
fetch() { curl --fail --silent --show-error --location --retry 3 "$1" -o "$work/$2"; }
fetch "$base/io/github/tdlib-android/core/0.1.4/core-0.1.4.aar" td.aar
fetch "$base/org/robolectric/android-all/12.1-robolectric-8229987/android-all-12.1-robolectric-8229987.jar" android.jar
fetch https://github.com/JetBrains/kotlin/releases/download/v2.1.21/kotlin-compiler-2.1.21.zip kotlin.zip
(cd "$work"; sha256sum -c - <<'SUMS'
e83cfc2766f3e10d39e5c38bec247ba587489bb2dcc83245a7dfd38a69eb1c3e  td.aar
75e7ac8ad3817d4cdfa24c8479ea8244b752575b03122d79d1e5a4f6e4f33879  android.jar
1ba08a8b45da99339a0601134cc037b54cf85e9bc0edbe76dcbd27c2d684a977  kotlin.zip
SUMS
unzip -q kotlin.zip
unzip -p td.aar classes.jar >td.jar)
cp="$work/td.jar:$work/android.jar"
"$work/kotlinc/bin/kotlinc" -cp "$cp" -jvm-target 17 tests/history/HistoryCheck.kt \
    core/src/main/kotlin/relay/core/{Catalog,VirtualMedia,NaturalOrder,History}.kt \
    app/src/main/java/relay/app/{HistorySync,LibrarySync,Favorites}.kt -d "$work/out"
"$work/kotlinc/bin/kotlin" -classpath "$work/out:$cp" relay.app.HistoryCheckKt
