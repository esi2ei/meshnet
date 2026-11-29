#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HARNESS="$ROOT/tools/roadmap-jvm-harness"
TMP="$(mktemp -d "${TMPDIR:-/tmp}/meshnet-v24-revocation.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT
for tool in javac kotlinc kotlin; do command -v "$tool" >/dev/null || { echo "$tool is required" >&2; exit 2; }; done
find "$HARNESS/stubs" -name '*.java' -print0 | xargs -0 javac -d "$TMP/stubs"
kotlinc -classpath "$TMP/stubs" -d "$TMP/tests.jar" \
  "$ROOT/roadmap-scaffold/P0/CORE/RoadmapPrimitives.kt" \
  "$ROOT/roadmap-scaffold/P0/SEC-01/storage/EncryptedMembershipStore.kt" \
  "$ROOT/roadmap-scaffold/P0/CORE/PersistenceAdapters.kt" \
  "$ROOT/roadmap-scaffold/P1/DATA-01/files/PrivateFileAuthorization.kt" \
  "$ROOT/roadmap-scaffold/P1/DATA-01/files/FileGrantVersioning.kt" \
  "$ROOT/roadmap-scaffold/P1/DATA-01/files/FileRevocationPersistence.kt" \
  "$ROOT/roadmap-scaffold/P1/DATA-01/files/DurableRevocationQueue.kt" \
  "$ROOT/roadmap-scaffold/P1/DATA-01/tests/FileRevocationPersistenceTest.kt" \
  "$ROOT/roadmap-scaffold/P1/DATA-01/tests/RevocationAfterReconnectTest.kt" \
  "$ROOT/roadmap-scaffold/P1/DATA-01/tests/FileGrantVersioningTest.kt" \
  "$ROOT/roadmap-scaffold/P1/NET-01/address/AddressLeaseStore.kt" \
  "$ROOT/roadmap-scaffold/P1/NET-01/address/FileAddressLeasePersistence.kt" \
  "$ROOT/roadmap-scaffold/P1/NET-01/address/AuthenticatedAddressClaim.kt" \
  "$ROOT/roadmap-scaffold/P1/NET-01/tests/FileAddressLeasePersistenceTest.kt" \
  "$ROOT/roadmap-scaffold/P1/NET-01/tests/AuthenticatedAddressClaimTest.kt" \
  "$ROOT/roadmap-scaffold/FEATURES/ISSUE-22-DistributedStorage/PrivateContentEncryption.kt" \
  "$ROOT/roadmap-scaffold/FEATURES/ISSUE-22-DistributedStorage/tests/PrivateContentEncryptionTest.kt" \
  "$HARNESS/runner/LocalJvmTestRunner.kt"
kotlin -classpath "$TMP/stubs:$TMP/tests.jar" local.meshnet.test.LocalJvmTestRunnerKt \
  com.meshnet.app.roadmap.FileRevocationPersistenceTest \
  com.meshnet.app.roadmap.RevocationAfterReconnectTest \
  com.meshnet.app.roadmap.FileGrantVersioningTest \
  com.meshnet.app.roadmap.FileAddressLeasePersistenceTest \
  com.meshnet.app.roadmap.AuthenticatedAddressClaimTest \
  com.meshnet.app.roadmap.PrivateContentEncryptionTest
