#!/usr/bin/env bash
# Fail closed: verify signed production APKs without re-signing unexpected outputs.
set -euo pipefail
export LC_ALL=C
: "${RELAY_SIGNING_PATH:?Missing signing keystore}"
: "${RELAY_KEYSTORE_PASSWORD:?Missing store password}"
: "${RELAY_KEY_ALIAS:?Missing key alias}"
: "${EXPECTED_CERT:?Missing pinned certificate SHA-256}"
: "${RELAY_BUILD_CODE:?Missing build code}"
: "${GITHUB_ENV:?Missing workflow environment file}"
: "${GITHUB_STEP_SUMMARY:?Missing workflow summary file}"
apksigner="${ANDROID_HOME:?Missing Android SDK}/build-tools/35.0.0/apksigner"
apkanalyzer=$(command -v apkanalyzer)
expected=$(keytool -exportcert -keystore "$RELAY_SIGNING_PATH" \
    -storepass:env RELAY_KEYSTORE_PASSWORD -alias "$RELAY_KEY_ALIAS" | sha256sum | cut -d ' ' -f1)
pin=$(printf '%s' "$EXPECTED_CERT" | tr -d ':[:space:]' | tr '[:upper:]' '[:lower:]')
[[ "$expected" =~ ^[0-9a-f]{64}$ && "$pin" == "$expected" ]] || {
    echo '::error::Configured certificate fingerprint does not match the signing keystore'; exit 1;
}
fingerprint() {
    local report
    report=$("$apksigner" verify --print-certs "$1") || return 1
    printf '%s\n' "$report" | awk '/^Signer #[0-9]+ certificate SHA-256 digest: / { print tolower($NF); n++ } END { if (n != 1) exit 1 }'
}
{
    echo '### Production APK verification'
    echo "Expected certificate SHA-256: \`$expected\`"
} >> "$GITHUB_STEP_SUMMARY"
for abi in arm64-v8a armeabi-v7a x86 x86_64 universal; do
    apk="$1/app-$abi-release.apk"
    [[ -f "$apk" ]] || { echo "::error::Missing signed release APK: $apk"; exit 1; }
    actual=$(fingerprint "$apk") || { echo '::error::APK signature failed verification'; exit 1; }
    [[ "$actual" == "$expected" ]] || { echo "::error::Unexpected signer for $abi"; exit 1; }
    [[ $("$apkanalyzer" manifest debuggable "$apk") == false ]] || {
        echo "::error::Refusing APK that is debuggable or cannot be inspected: $abi"; exit 1;
    }
    [[ $("$apkanalyzer" manifest application-id "$apk") == relay.app && $("$apkanalyzer" manifest version-code "$apk") == "$RELAY_BUILD_CODE" ]] || {
        echo "::error::Incorrect application ID or version code: $abi"; exit 1;
    }
    echo "- $abi: non-debuggable, certificate \`$actual\`" >> "$GITHUB_STEP_SUMMARY"
done
echo "RELAY_VERIFIED_CERT_SHA256=$expected" >> "$GITHUB_ENV"
