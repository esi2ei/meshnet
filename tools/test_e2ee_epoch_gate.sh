#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
if ! command -v kotlinc >/dev/null 2>&1 || ! command -v kotlin >/dev/null 2>&1; then
  echo "SKIP: Megolm epoch gate tests (Kotlin compiler/runtime unavailable)"
  exit 0
fi
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
kotlinc mobile/app/src/main/java/com/meshnet/app/MeshE2eeEpochGate.kt \
  tools/e2ee-source-compile-check/src/com/meshnet/app/EpochGateTest.kt \
  -include-runtime -d "$OUT/epoch-gate-tests.jar"
java -jar "$OUT/epoch-gate-tests.jar"
