#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Package only the explicit Relay Probe files, never any generated report."""
from pathlib import Path
import argparse
import zipfile

ROOT = Path(__file__).resolve().parent
FILES = (
    "Relay Probe.sh",
    "relay-probe/probe.sh",
    "relay-probe/README.txt",
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "dist/relay-probe-v0.1.0.zip")
    args = parser.parse_args()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.output, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        for name in FILES:
            data = (ROOT / "portmaster" / name).read_bytes()
            info = zipfile.ZipInfo(name, date_time=(2026, 12, 21, 0, 0, 0))
            info.create_system = 3
            mode = 0o100755 if name.endswith(".sh") else 0o100644
            info.external_attr = mode << 16
            archive.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED)
    with zipfile.ZipFile(args.output) as archive:
        assert archive.namelist() == list(FILES)
        assert archive.testzip() is None
    print(args.output)


if __name__ == "__main__":
    main()
