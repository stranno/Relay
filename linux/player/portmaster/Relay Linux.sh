#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
set -u
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 1
app="$base/relay-linux"
state="/userdata/system/configs/relay-linux"
umask 077
mkdir -p "$state" || exit 1
chmod 700 "$state" 2>/dev/null || true
export LD_LIBRARY_PATH="$app/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
export PATH="/usr/bin:/bin:/usr/sbin:/sbin:${PATH:-}"
cd "$app" || exit 1
exec "$app/relay-linux" "$app" "$state" > "$state/relay-launch.txt" 2>&1
