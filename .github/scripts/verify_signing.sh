#!/usr/bin/env bash
# Verify the actual APK signer; if Gradle chose another key, replace the signature.
set -euo pipefail
export LC_ALL=C
: "${RELAY_SIGNING_PATH:?Missing signing keystore}"
: "${RELAY_KEYSTORE_PASSWORD:?Missing store password}"
: "${RELAY_KEY_ALIAS:?Missing key alias}"
: "${RELAY_KEY_PASSWORD:?Missing key password}"
: "${GITHUB_ENV:?Missing workflow environment file}"
: "${GITHUB_STEP_SUMMARY:?Missing workflow summary file}"
apksigner="${ANDROID_HOME:?Missing Android SDK}/build-tools/35.0.0/apksigner"
expected=$(keytool -exportcert -keystore "$RELAY_SIGNING_PATH" \
    -storepass:env RELAY_KEYSTORE_PASSWORD -alias "$RELAY_KEY_ALIAS" | sha256sum | cut -d ' ' -f1)
[[ "$expected" =~ ^[0-9a-f]{64}$ ]] || { echo '::error::Invalid keystore fingerprint'; exit 1; }
if [[ -n "${EXPECTED_CERT:-}" ]]; then
    pin=$(printf '%s' "$EXPECTED_CERT" | tr -d ':[:space:]' | tr '[:upper:]' '[:lower:]')
    [[ "$pin" =~ ^[0-9a-f]{64}$ && "$pin" == "$expected" ]] || {
        echo '::error::Configured certificate fingerprint does not match the signing keystore'
        echo "Keystore certificate SHA-256: $expected"
        exit 1
    }
fi
fingerprint() {
    local report
    report=$("$apksigner" verify --print-certs "$1") || return 1
    # Require exactly one signer; do not mistake source-stamp or other digests for a signer.
    printf '%s\n' "$report" | awk '/^Signer #[0-9]+ certificate SHA-256 digest: / { print tolower($NF); n++ } END { if (n != 1) exit 1 }'
}
{
    echo '### APK signing verification'
    echo "Expected certificate SHA-256: \`$expected\`"
} >> "$GITHUB_STEP_SUMMARY"
for abi in arm64-v8a armeabi-v7a x86 x86_64 universal; do
    apk="$1/app-$abi-debug.apk"
    [[ -f "$apk" ]] || { echo "::error::Missing $apk"; exit 1; }
    actual=$(fingerprint "$apk") || actual=unverified
    echo "$abi: Gradle output signer = $actual; keystore signer = $expected"
    if [[ "$actual" != "$expected" ]]; then
        echo "::warning::Replacing unexpected APK signature for $abi"
        "$apksigner" sign --ks "$RELAY_SIGNING_PATH" --ks-key-alias "$RELAY_KEY_ALIAS" \
            --ks-pass env:RELAY_KEYSTORE_PASSWORD --key-pass env:RELAY_KEY_PASSWORD \
            --v4-signing-enabled false --out "$apk.resigned" "$apk"
        actual=$(fingerprint "$apk.resigned") || { echo '::error::Re-signed APK did not verify'; exit 1; }
        [[ "$actual" == "$expected" ]] || { echo '::error::Re-signed APK has unexpected signer'; exit 1; }
        mv "$apk.resigned" "$apk"
        rm -f "$apk.idsig"
    fi
    [[ "$actual" == "$expected" ]] || exit 1
    echo "- $abi: \`$actual\`" >> "$GITHUB_STEP_SUMMARY"
done
echo "RELAY_VERIFIED_CERT_SHA256=$expected" >> "$GITHUB_ENV"
