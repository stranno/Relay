"""Add corresponding FFmpeg source and its build inventory to the Relay source asset."""
import pathlib
import sys
import zipfile

root = pathlib.Path(__file__).resolve().parents[2]
native = root / ".relay-ffmpeg"
with zipfile.ZipFile(sys.argv[1], "a", compression=zipfile.ZIP_DEFLATED) as archive:
    for source in ("ffmpeg-source.tar.gz", "BUILD-INFO.txt"):
        path = native / source
        if not path.is_file() or path.stat().st_size == 0:
            raise SystemExit(f"Missing corresponding FFmpeg source/build metadata: {path}")
        target = f"Relay-source/third-party/ffmpeg/{source}"
        if target in archive.namelist():
            raise SystemExit(f"Duplicate source asset: {target}")
        archive.write(path, target)
