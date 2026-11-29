#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
for tool in javac kotlinc kotlin; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "SKIP: v23 focused JVM regressions require $tool" >&2
    exit 2
  fi
done
TMP="$(mktemp -d "${TMPDIR:-/tmp}/meshnet-v23-focused.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/stubs"
find tools/roadmap-jvm-harness/stubs -name '*.java' -print0 | xargs -0 javac -d "$TMP/stubs"
kotlinc -classpath "$TMP/stubs" -d "$TMP/tests.jar" \
  mobile/app/src/main/java/com/meshnet/app/MeshVpnDiagnostics.kt \
  mobile/app/src/main/java/com/meshnet/app/MeshGlobalBridgeInboxGate.kt \
  mobile/app/src/androidTest/java/com/meshnet/app/MeshGlobalBridgeInboxGateTest.kt \
  mobile/app/src/androidTest/java/com/meshnet/app/MeshDnsWireTest.kt \
  tools/roadmap-jvm-harness/runner/LocalJvmTestRunner.kt
kotlin -classpath "$TMP/stubs:$TMP/tests.jar" local.meshnet.test.LocalJvmTestRunnerKt \
  com.meshnet.app.MeshGlobalBridgeInboxGateTest \
  com.meshnet.app.MeshDnsWireTest
