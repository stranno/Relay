#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Build a PortMaster-style diagnostic with locally generated synthetic clips."""
from pathlib import Path
import argparse
import json
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent
PORT = ROOT / "portmaster"
PORT_DIR = "relay-playback-probe"
FILES = (
    "Relay Playback Probe.sh",
    f"{PORT_DIR}/probe.sh",
    f"{PORT_DIR}/README.txt",
)
CLIPS = (
    ("h264-720p", "h264", 1280, 720),
    ("hevc-720p", "hevc", 1280, 720),
    ("h264-1080p", "h264", 1920, 1080),
    ("hevc-1080p", "hevc", 1920, 1080),
)


def generate(path, name, codec, width, height):
    pattern = f"testsrc2=size={width}x{height}:rate=30:duration=6"
    # Label each video using the host's DejaVu font when available.
    font = Path("/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf")
    video_filter = [
        "-vf",
        f"drawtext=fontfile={font}:text=Relay {name}:fontsize=40:"
        "fontcolor=white:box=1:boxcolor=black@0.8:x=24:y=24",
    ] if font.is_file() else []
    video_options = (
        ["-c:v", "libx264", "-preset", "veryfast", "-crf", "21",
         "-profile:v", "high", "-threads", "4", "-g", "60"]
        if codec == "h264" else
        ["-c:v", "libx265", "-preset", "veryfast", "-crf", "24",
         "-profile:v", "main", "-threads", "4",
         "-x265-params", "pools=2:frame-threads=2:log-level=error:keyint=60",
         "-tag:v", "hvc1"]
    )
    subprocess.run(
        ["ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
         "-filter_threads", "1",
         "-f", "lavfi", "-i", pattern,
         "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=6",
         *video_filter, *video_options, "-pix_fmt", "yuv420p",
         "-c:a", "aac", "-b:a", "96k", "-ac", "2",
         "-af", "volume=0.25", "-t", "6", "-movflags", "+faststart",
         str(path)],
        check=True,
    )
    info = json.loads(subprocess.check_output(
        ["ffprobe", "-v", "error", "-show_streams", "-of", "json", str(path)]
    ))
    video = next(s for s in info["streams"] if s["codec_type"] == "video")
    audio = next(s for s in info["streams"] if s["codec_type"] == "audio")
    assert video["codec_name"] == codec, video
    assert (video["width"], video["height"]) == (width, height), video
    assert video["avg_frame_rate"] == "30/1", video
    assert video["nb_frames"] == "180", video
    assert video["pix_fmt"] == "yuv420p", video
    assert audio["codec_name"] == "aac", audio
    print(f"{name}: {path.stat().st_size} bytes, 180 frames, AAC", flush=True)


def add(archive, name, data):
    info = zipfile.ZipInfo(name, date_time=(2026, 12, 22, 0, 0, 0))
    info.create_system = 3
    info.external_attr = (0o100755 if name.endswith(".sh") else 0o100644) << 16
    archive.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path,
                        default=ROOT / "dist/relay-playback-probe-v0.2.1.zip")
    args = parser.parse_args()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as temp:
        temp = Path(temp)
        for name, codec, width, height in CLIPS:
            generate(temp / f"{name}.mp4", name, codec, width, height)
        with zipfile.ZipFile(args.output, "w") as archive:
            for name in FILES:
                add(archive, name, (PORT / name).read_bytes())
            for name, *_ in CLIPS:
                add(archive, f"{PORT_DIR}/samples/{name}.mp4",
                    (temp / f"{name}.mp4").read_bytes())
    with zipfile.ZipFile(args.output) as archive:
        assert len(archive.namelist()) == len(FILES) + len(CLIPS)
        assert archive.testzip() is None
    print(args.output)


if __name__ == "__main__":
    main()
