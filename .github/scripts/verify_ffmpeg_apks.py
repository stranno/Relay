"""Inspect native fallback packaging for all four architecture splits and universal."""
import pathlib
import struct
import sys
import zipfile

root = pathlib.Path(sys.argv[1])
# EI_CLASS and e_machine (little endian Android ELF).
abis = {"armeabi-v7a": (1, 40), "arm64-v8a": (2, 183), "x86": (1, 3), "x86_64": (2, 62)}
for split in (*abis, "universal"):
    outputs = [p for p in (root / f"app-{split}-release.apk",
                           root / f"app-{split}-release-unsigned.apk") if p.is_file()]
    if len(outputs) != 1:
        raise SystemExit(f"Missing/ambiguous release APK for {split}: {outputs}")
    with zipfile.ZipFile(outputs[0]) as apk:
        expected = set(abis if split == "universal" else [split])
        actual = {name.split("/")[1] for name in apk.namelist()
                  if name.startswith("lib/") and name.endswith("/libffmpegJNI.so")}
        if actual != expected:
            raise SystemExit(f"{split}: native audio ABIs {actual} differ from {expected}")
        for abi in expected:
            with apk.open(f"lib/{abi}/libffmpegJNI.so") as lib:
                head = lib.read(20)
            if (len(head) != 20 or head[:4] != b"\x7fELF" or head[5] != 1
                    or (head[4], struct.unpack_from("<H", head, 18)[0]) != abis[abi]):
                raise SystemExit(f"{split}: invalid ELF architecture for {abi}")
        print(f"PASS {split}: FFmpeg audio JNI for {', '.join(sorted(expected))}")
