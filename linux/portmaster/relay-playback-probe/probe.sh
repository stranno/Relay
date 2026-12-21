#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Local synthetic-media test; never connects to Telegram or the Internet.
set -u
export LC_ALL=C
PATH="/usr/bin:/bin:/usr/sbin:/sbin:${PATH:-}"
export PATH
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 1
report="$base/relay-playback-report.txt"
umask 077
if [ -L "$report" ] || { [ -e "$report" ] && [ ! -f "$report" ]; }; then
    printf '%s\n' 'Refusing unexpected report path.' >&2
    exit 1
fi
printf 'Relay Playback Probe: writing %s\n' "$report"
exec > "$report" 2>&1 || exit 1
section() { printf '\n========== %s ==========\n' "$1"; }
bounded() {
    seconds=$1; shift
    printf '$'
    printf ' %s' "$@"
    printf '\n'
    if ! command -v "$1" >/dev/null 2>&1; then
        printf '[not installed]\n'; return 127
    fi
    if ! command -v timeout >/dev/null 2>&1; then
        printf '[skipped: timeout unavailable]\n'; return 125
    fi
    # Bound stuck media processes; BusyBox and GNU timeout support -k.
    timeout -k 3 "$seconds" "$@"
    status=$?
    printf '[exit %s]\n' "$status"
    return "$status"
}
printf 'Relay Playback Probe 0.2.0\nReport format: 1\n'
printf 'UTC: '; date -u '+%Y-%m-%dT%H:%M:%SZ' || true
printf 'Architecture: '; uname -m
printf 'Kernel: '; uname -r
printf 'User ID: '; id -u
printf 'Local media only. No configuration edits, no network requests.\n'
if ! command -v timeout >/dev/null 2>&1; then
    printf 'RESULT: skipped; timeout unavailable\n'
    exit 1
fi

section 'Firmware media tools and possible Cedar libraries'
bounded 8 ffmpeg -hide_banner -version || true
bounded 8 ffmpeg -hide_banner -hwaccels || true
bounded 8 mpv --no-config --version || true
bounded 8 mpv --no-config --hwdec=help || true
bounded 8 mpv --no-config --vo=help || true
bounded 8 mpv --no-config --ao=help || true
bounded 8 mpv --no-config --gpu-context=help || true
if command -v ldd >/dev/null 2>&1 && command -v mpv >/dev/null 2>&1; then
    bounded 8 ldd "$(command -v mpv)" || true
fi
# Search only firmware library directories; never scan user data.
for dir in /usr/lib /usr/local/lib /opt; do
    [ -d "$dir" ] || continue
    bounded 6 find "$dir" -maxdepth 4 \( -name 'libcedar*.so*' -o -name 'libCedar*.so*' -o \
        -name 'libvdecoder*.so*' -o -name 'libvideoengine*.so*' -o -name 'lib*MemAdapter*.so*' -o \
        -name 'lib*memadapter*.so*' -o -name 'libVE*.so*' -o -name 'libaw*vdec*.so*' -o \
        -name 'lib*omx*.so*' -o -name 'libOmx*.so*' \) -print || true
done
if command -v gst-inspect-1.0 >/dev/null 2>&1; then
    printf 'GStreamer possible hardware decoding elements:\n'
    tmp_registry=$(mktemp -d 2>/dev/null || true)
    if [ -n "$tmp_registry" ]; then
        GST_REGISTRY="$tmp_registry/registry.bin" timeout -k 3 8 gst-inspect-1.0 2>&1 | grep -Ei 'cedar|cedrus|v4l2.*dec|omx.*dec|sunxi' || true
        rm -f "$tmp_registry/registry.bin"
        rmdir "$tmp_registry" 2>/dev/null || true
    fi
fi

section 'FFmpeg software decoding benchmarks'
printf 'Video-only, no display, no audio, four threads, no hardware acceleration.\n'
printf 'Compare final frame count, speed, rtime and maxrss; all clips are 180 frames.\n'
for clip in h264-720p hevc-720p h264-1080p hevc-1080p; do
    file="$base/samples/$clip.mp4"
    printf '\n----- %s -----\n' "$clip"
    if [ ! -s "$file" ]; then
        printf 'MISSING SAMPLE\n'
        continue
    fi
    bounded 30 ffmpeg -hide_banner -nostdin -loglevel info -stats -benchmark \
        -hwaccel none -threads 4 -i "$file" -map 0:v:0 -an -sn -dn -f null - || true
done

section 'MPV playback, auto hardware decoder'
printf 'Four 6-second clips; video and quiet audio should be visible/audible.\n'
printf 'If output is unavailable, the report records the error and the next clip is attempted.\n'
if command -v mpv >/dev/null 2>&1; then
    # Prefer SDL when built into the firmware player; it uses the handheld's
    # existing SDL display backend rather than assuming a desktop/X11.
    vo_help=$(timeout -k 3 8 mpv --no-config --vo=help 2>&1 || true)
    if printf '%s\n' "$vo_help" | grep -Eq '^[[:space:]]*sdl[[:space:]]'; then
        # A trailing comma lets mpv try its normal VO alternatives if SDL fails.
        set -- '--vo=sdl,'
        printf 'Video output preference: SDL, then automatic fallback\n'
    else
        set --
        printf 'Video output preference: firmware automatic selection\n'
    fi
    # These are mpv property expansions, not shell variables.
    playing='PROBE start codec=${video-codec} hwdec=${hwdec-current} vo=${current-vo} ao=${current-ao}'
    status_line='PROBE pos=${=playback-time} hwdec=${hwdec-current} vo=${current-vo} ao=${current-ao} dropped=${frame-drop-count} decoder_dropped=${decoder-frame-drop-count} avsync=${avsync}'
    for clip in h264-720p hevc-720p h264-1080p hevc-1080p; do
        file="$base/samples/$clip.mp4"
        printf '\n----- %s -----\n' "$clip"
        if [ ! -s "$file" ]; then
            printf 'MISSING SAMPLE\n'
            continue
        fi
        bounded 20 mpv --no-config --no-resume-playback --save-position-on-quit=no \
            --hwdec=auto --fullscreen --no-osc --no-input-terminal --volume=35 \
            --msg-level=all=info --terminal=yes --term-osd=force \
            "--term-playing-msg=$playing" "--term-status-msg=$status_line" \
            "$@" "$file" || true
        sleep 1
    done
else
    printf 'mpv not installed; visually test later using a native player.\n'
fi
section 'Completion'
printf 'RESULT: completed (individual test exit codes above)\n'
printf 'Hardware usage is proven only by successful playback with an active hardware decoder, not a list of supported options.\n'
exit 0
