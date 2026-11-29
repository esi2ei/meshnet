#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
if ! command -v kotlinc >/dev/null 2>&1; then
  echo "SKIP: Kotlin E2EE coordinator compile check (kotlinc unavailable)"
  exit 0
fi
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
kotlinc \
  tools/e2ee-source-compile-check/src/android/content/Context.kt \
  tools/e2ee-source-compile-check/src/android/util/Base64.kt \
  tools/e2ee-source-compile-check/src/org/json/JSONObject.kt \
  tools/e2ee-source-compile-check/src/com/meshnet/app/Stubs.kt \
  mobile/app/src/main/java/com/meshnet/app/MeshPreKeyProtocol.kt \
  mobile/app/src/main/java/com/meshnet/app/MeshControlPlaneClient.kt \
  mobile/app/src/main/java/com/meshnet/app/MeshE2eeEpochGate.kt \
  mobile/app/src/main/java/com/meshnet/app/MeshE2eeCoordinator.kt \
  roadmap-scaffold/P0/CORE/RoadmapPrimitives.kt \
  roadmap-scaffold/FEATURES/ISSUE-19-Messaging/MessageEditDeleteExpiry.kt \
  roadmap-scaffold/FEATURES/ISSUE-20-PublicGovernance/ManagerSuspensionAndReplacement.kt \
  roadmap-scaffold/FEATURES/ISSUE-22-DistributedStorage/PrivateContentEncryption.kt \
  mobile/app/src/main/java/com/meshnet/app/MeshE2eePrivateContentKeyProtector.kt \
  -d "$OUT/e2ee-coordinator-check.jar"
echo "PASS: E2EE prekey protocol, control-plane client, coordinator, private-content cipher and Olm key protector compile against test-only Android/JSON shims"
echo "NOTE: this checks Kotlin source syntax/contracts, not Android framework runtime, Gradle, JNI ABI or device behavior"
