#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# No PortMaster runtime or graphics initialization is required.
set -u
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 1
# Invoke via sh so execution does not rely on Unix mode bits on exFAT.
exec /bin/sh "$base/relay-probe/probe.sh"
