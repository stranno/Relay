#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
classes="$(mktemp -d)"
trap 'rm -rf "$classes"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -d "$classes" \
    app/src/main/java/relay/app/RemoteLaunchPolicy.java \
    tests/remote-launch/RemoteLaunchPolicyChecks.java
java -cp "$classes" relay.app.RemoteLaunchPolicyChecks
