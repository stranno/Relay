#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Relay Probe v0.1.0: local, read-only hardware discovery.
# Writes only the report beside this script; never uses the network.
set -u
export LC_ALL=C
PATH="/usr/bin:/bin:/usr/sbin:/sbin:${PATH:-}"
export PATH
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 1
report="$base/relay-probe-report.txt"
umask 077
# Do not follow an existing report symlink or special file.
if [ -L "$report" ] || { [ -e "$report" ] && [ ! -f "$report" ]; }; then
    printf '%s\n' 'Refusing to overwrite an unexpected report path.' >&2
    exit 1
fi
printf 'Relay Probe: writing %s\n' "$report"
exec > "$report" 2>&1 || exit 1

section() { printf '\n========== %s ==========\n' "$1"; }
read_text() {
    if [ -r "$1" ]; then
        printf '%s: ' "$1"
        cat "$1"
        printf '\n'
    fi
}
read_dt() {
    if [ -r "$1" ]; then
        printf '%s: ' "$1"
        tr '\000' ' ' < "$1"
        printf '\n'
    fi
}
exists() { [ -e "$1" ] || [ -L "$1" ]; }
path_info() {
    for entry in "$@"; do
        if exists "$entry"; then
            ls -ld "$entry"
        fi
    done
}
# Optional programs can block on old drivers. No calls without a timeout.
bounded() {
    if ! command -v "$1" >/dev/null 2>&1; then
        printf '%s: not installed\n' "$1"
        return 0
    fi
    if ! command -v timeout >/dev/null 2>&1; then
        printf '%s: skipped (timeout unavailable)\n' "$1"
        return 0
    fi
    printf '$'
    printf ' %s' "$@"
    printf '\n'
    timeout 6 "$@"
    result=$?
    printf '[exit %s]\n' "$result"
    return 0
}
printf 'Relay Probe 0.1.0\nReport format: 1\n'
printf 'Scope: local hardware discovery only; no account or network access.\n'
printf 'Timestamp UTC: '
date -u '+%Y-%m-%dT%H:%M:%SZ' || true

section 'Firmware and architecture'
for file in /etc/os-release /usr/lib/os-release; do
    if [ -r "$file" ]; then
        printf '%s\n' "$file"
        # Deliberately do not dump arbitrary config or hostnames.
        grep -E '^(NAME|PRETTY_NAME|ID|ID_LIKE|VERSION|VERSION_ID|BUILD_ID|OS_NAME|OS_VERSION|OS_DATE)=' "$file" || true
        break
    fi
done
read_text /usr/share/batocera/batocera.version
read_text /usr/share/batocera/batocera.arch
printf 'Machine: '; uname -m
printf 'Kernel: '; uname -r
printf 'Kernel build: '; uname -v
read_dt /proc/device-tree/model
read_dt /proc/device-tree/compatible
read_dt /sys/firmware/devicetree/base/model
if command -v getconf >/dev/null 2>&1; then
    printf 'Userspace bits: '; getconf LONG_BIT || true
    printf 'libc: '; getconf GNU_LIBC_VERSION || true
fi
if command -v file >/dev/null 2>&1; then
    bounded file -L /bin/sh
fi
path_info /lib/ld-linux-aarch64.so.1 /lib64/ld-linux-aarch64.so.1 \
    /lib/ld-linux-armhf.so.3 /lib/ld-musl-aarch64.so.1

section 'CPU and memory'
if [ -r /proc/cpuinfo ]; then
    # Exclude Serial, Hardware IDs and other irrelevant values.
    grep -E '^(processor|model name|Processor|CPU architecture|CPU implementer|CPU part|CPU revision|Features|Hardware)[[:space:]]*:' /proc/cpuinfo || true
fi
if [ -r /proc/meminfo ]; then
    grep -E '^(MemTotal|MemFree|MemAvailable|Buffers|Cached|SwapTotal|SwapFree|CmaTotal|CmaFree):' /proc/meminfo || true
fi
for file in /sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq \
            /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor \
            /sys/devices/system/cpu/online; do
    read_text "$file"
done

section 'Display and graphics'
path_info /dev/fb* /dev/disp /dev/g2d /dev/mali* /dev/pvrsrvkm /dev/dri/card* /dev/dri/renderD*
for fb in /sys/class/graphics/fb[0-9]*; do
    [ -d "$fb" ] || continue
    for name in name virtual_size bits_per_pixel stride mode modes rotate; do
        read_text "$fb/$name"
    done
done
for connector in /sys/class/drm/card*-*; do
    [ -d "$connector" ] || continue
    for name in status enabled modes; do
        read_text "$connector/$name"
    done
done
if [ -r /proc/modules ]; then
    printf 'Relevant loaded kernel modules:\n'
    grep -Ei '^(sunxi|sun[0-9]|cedar|cedrus|v4l2|videobuf|videodev|vcodec|mali|pvrsrv|pvr|drm|g2d|ion|dma_heap|snd)' /proc/modules || true
fi

section 'Video decoder interfaces'
path_info /dev/cedar* /dev/ve /dev/ve_* /dev/ion /dev/dma_heap/* \
    /dev/video[0-9]* /dev/media[0-9]* /dev/v4l-subdev* /dev/vcodec* /dev/tecedar*
for node in /sys/class/video4linux/*; do
    [ -d "$node" ] || continue
    read_text "$node/name"
    if exists "$node/device/driver"; then
        path_info "$node/device/driver"
    fi
done
# Only query capability metadata, do not start a capture or decode.
if command -v v4l2-ctl >/dev/null 2>&1; then
    for node in /dev/video[0-9]*; do
        [ -c "$node" ] || continue
        bounded v4l2-ctl -d "$node" --info
    done
else
    printf 'v4l2-ctl: not installed\n'
fi

section 'Multimedia libraries and tools'
# A bounded set of library names in common firmware/PortMaster paths.
# No recursive search of user data.
for dir in /lib /lib64 /usr/lib /usr/lib64 /usr/local/lib \
           /lib/aarch64-linux-gnu /usr/lib/aarch64-linux-gnu \
           /lib/arm-linux-gnueabihf /usr/lib/arm-linux-gnueabihf \
           /usr/lib/arm-linux-gnueabi /usr/lib/mali /usr/lib/cedar \
           /usr/lib/cedarx /usr/lib/cedarX /usr/lib/libcedarc \
           /usr/lib/egl /usr/lib/gles /usr/lib/pvr /usr/lib/ffmpeg \
           /userdata/system/.local/share/PortMaster/lib \
           /userdata/roms/ports/PortMaster/lib; do
    [ -d "$dir" ] || continue
    printf '%s\n' "$dir"
    path_info "$dir"/libSDL2*.so* "$dir"/libEGL*.so* "$dir"/libGLES*.so* \
              "$dir"/libgbm*.so* "$dir"/libdrm*.so* "$dir"/libmali*.so* \
              "$dir"/libpvr*.so* "$dir"/libPVR*.so* "$dir"/libIMG*.so* \
              "$dir"/libcedar*.so* "$dir"/libCedar*.so* "$dir"/libvdecoder*.so* \
              "$dir"/libVE*.so* "$dir"/libve*.so* "$dir"/libMemAdapter*.so* \
              "$dir"/lib*memadapter*.so* "$dir"/lib*ion*.so* "$dir"/libvideoengine*.so* \
              "$dir"/libaw*.so* "$dir"/libOmx*.so* "$dir"/libOMX*.so* \
              "$dir"/libavcodec*.so* "$dir"/libavformat*.so* "$dir"/libavutil*.so* \
              "$dir"/libswscale*.so* "$dir"/libswresample*.so* "$dir"/libmpv*.so* \
              "$dir"/libasound*.so* "$dir"/libpulse*.so*
done
for tool in ffmpeg ffprobe mpv vlc sdl2-config aplay pactl gst-launch-1.0 gst-inspect-1.0 v4l2-ctl; do
    if command -v "$tool" >/dev/null 2>&1; then
        printf '%s: %s\n' "$tool" "$(command -v "$tool")"
    else
        printf '%s: not installed\n' "$tool"
    fi
done
bounded ffmpeg -hide_banner -version
bounded ffmpeg -hide_banner -hwaccels
bounded sdl2-config --version
# Decoder listing is compile-time capability, not a successful hardware test.
if command -v ffmpeg >/dev/null 2>&1 && command -v timeout >/dev/null 2>&1; then
    printf 'Selected FFmpeg decoder names (advertised, not tested):\n'
    timeout 6 ffmpeg -hide_banner -decoders 2>&1 | grep -Ei 'h264|hevc|av1|vp8|vp9|mpeg2video|mpeg4|vc1|v4l2|cedar|aac|ac3|opus|dts|flac' || true
fi

section 'Audio'
path_info /dev/snd/*
read_text /proc/asound/cards
read_text /proc/asound/pcm
read_text /proc/asound/version
bounded aplay -l

section 'Input devices'
# Names, handlers and capabilities only: omit unique IDs and physical paths.
if [ -r /proc/bus/input/devices ]; then
    grep -E '^(N: Name=|H: Handlers=|B: (EV|KEY|REL|ABS)=|$)' /proc/bus/input/devices || true
fi
path_info /dev/input/event* /dev/input/js*

section 'Storage'
printf 'Port filesystem capacity (KiB):\n'
df -Pk "$base" || true
if command -v stat >/dev/null 2>&1; then
    stat -f -c 'Filesystem type: %T' "$base" 2>/dev/null || true
fi

section 'Network readiness (passive)'
# No IP, MAC, SSID, gateway address, network probes or account data.
for net in /sys/class/net/*; do
    [ -d "$net" ] || continue
    printf 'Interface: %s\n' "${net##*/}"
    [ -d "$net/wireless" ] && printf '  Type: wireless\n'
    for name in operstate carrier; do
        if [ -r "$net/$name" ]; then
            printf '  %s: ' "$name"
            cat "$net/$name" 2>/dev/null || printf 'unavailable\n'
        fi
    done
done
if [ -r /proc/net/route ]; then
    if awk '$2 == "00000000" {found=1} END {exit !found}' /proc/net/route; then
        printf 'IPv4 default route: present\n'
    else
        printf 'IPv4 default route: absent\n'
    fi
fi

section 'Completion'
printf 'RESULT: completed\n'
printf 'No active playback, audio, input or internet connectivity test was performed.\n'
printf 'Driver nodes and library names indicate possible capabilities, not verified support.\n'
exit 0
