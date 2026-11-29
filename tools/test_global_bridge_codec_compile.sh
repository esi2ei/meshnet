#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
if ! command -v kotlinc >/dev/null 2>&1; then
  echo "SKIP: global bridge Kotlin source compile check (kotlinc unavailable)"
  exit 0
fi
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
kotlinc \
  tools/e2ee-source-compile-check/src/android/util/Base64.kt \
  tools/e2ee-source-compile-check/src/org/json/JSONObject.kt \
  tools/global-bridge-compile-check/src/com/meshnet/app/GlobalBridgeStubs.kt \
  tools/global-bridge-compile-check/src/com/meshnet/app/roadmap/RouteAdvertisementStubs.kt \
  mobile/app/src/main/java/com/meshnet/app/MeshGlobalBridge.kt \
  -d "$OUT/global-bridge-check.jar"
echo "PASS: MeshGlobalBridge Kotlin source compiles against test-only Android/JSON/protocol shims"
echo "NOTE: this is a source syntax/type-shape check, not Android runtime or instrumentation validation"
