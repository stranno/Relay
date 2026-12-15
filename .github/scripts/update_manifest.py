"""Create the exact asset names and SHA256 metadata consumed by Relay."""
import hashlib
import json
import os
import pathlib
import re
import shutil
import sys

src, out = map(pathlib.Path, sys.argv[1:3])
out.mkdir(parents=True, exist_ok=True)
assets = {}
for abi in ('arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86', 'universal'):
    source = src / f'app-{abi}-debug.apk'
    if not source.is_file():
        raise SystemExit(f'Missing expected APK: {source}')
    target = out / f'relay-{abi}.apk'
    shutil.copyfile(source, target)
    digest = hashlib.sha256()
    with target.open('rb') as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b''):
            digest.update(chunk)
    assets[abi] = {'name': target.name, 'size': target.stat().st_size, 'sha256': digest.hexdigest()}
cert = os.environ['RELAY_VERIFIED_CERT_SHA256']
if not re.fullmatch(r'[0-9a-f]{64}', cert):
    raise SystemExit('Missing or invalid verified signing certificate fingerprint')
metadata = {'signingCertSha256': cert, 'schema': 1, 'package': 'relay.app', 'versionCode': int(os.environ['RELAY_BUILD_CODE']),
            'versionName': re.search(r'versionName\s*=\s*"([^"]+)"', pathlib.Path('app/build.gradle.kts').read_text()).group(1), 'commit': os.environ['GITHUB_SHA'], 'assets': assets}
(out / 'relay-update.json').write_text(json.dumps(metadata, indent=2) + '\n', encoding='utf-8')
