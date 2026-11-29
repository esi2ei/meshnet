#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
command -v kotlinc >/dev/null || { echo "SKIP: kotlinc is not installed"; exit 0; }
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
kotlinc \
  "$ROOT/mobile/app/src/main/java/com/meshnet/app/MeshDeviceIdentity.kt" \
  "$ROOT/mobile/app/src/main/java/com/meshnet/app/MeshPreKeyProtocol.kt" \
  "$ROOT/tools/jvm-protocol-check/src" \
  -include-runtime -d "$TMP/meshnet-prekey-wire-check.jar"
java -jar "$TMP/meshnet-prekey-wire-check.jar"
