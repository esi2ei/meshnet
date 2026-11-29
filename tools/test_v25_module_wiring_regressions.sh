#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HARNESS="$ROOT/tools/roadmap-jvm-harness"
TMP="$(mktemp -d "${TMPDIR:-/tmp}/meshnet-v25-wiring.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT
for tool in javac kotlinc kotlin; do command -v "$tool" >/dev/null || { echo "$tool is required" >&2; exit 2; }; done
find "$HARNESS/stubs" -name '*.java' -print0 | xargs -0 javac -d "$TMP/stubs"
kotlinc -classpath "$TMP/stubs" -d "$TMP/tests.jar" \
  "$ROOT/roadmap-scaffold/P0/CORE/RoadmapPrimitives.kt" \
  "$ROOT/roadmap-scaffold/P1/NET-01/address/AddressLeaseStore.kt" \
  "$ROOT/roadmap-scaffold/P1/NET-01/address/AuthenticatedAddressClaim.kt" \
  "$ROOT/roadmap-scaffold/P1/NET-01/address/AddressConflictResolver.kt" \
  "$ROOT/roadmap-scaffold/P1/NET-01/address/AddressConflictResolverTest.kt" \
  "$ROOT/roadmap-scaffold/FEATURES/ISSUE-19-Messaging/VideoCallLifecycle.kt" \
  "$ROOT/roadmap-scaffold/FEATURES/ISSUE-19-Messaging/VideoCallLifecycleTest.kt" \
  "$ROOT/roadmap-scaffold/P0/MSG-01/protocol/V6Interoperability.kt" \
  "$ROOT/roadmap-scaffold/P0/MSG-01/tests/V6InteroperabilityPolicyTest.kt" \
  "$HARNESS/runner/LocalJvmTestRunner.kt"
kotlin -classpath "$TMP/stubs:$TMP/tests.jar" local.meshnet.test.LocalJvmTestRunnerKt \
  com.meshnet.app.roadmap.AddressConflictResolverTest \
  com.meshnet.app.roadmap.VideoCallLifecycleTest \
  com.meshnet.app.roadmap.V6InteroperabilityPolicyTest
