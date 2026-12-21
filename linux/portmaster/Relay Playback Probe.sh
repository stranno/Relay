#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
set -u
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 1
exec /bin/sh "$base/relay-playback-probe/probe.sh"
