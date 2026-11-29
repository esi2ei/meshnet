#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
if ! command -v kotlinc >/dev/null 2>&1; then
  echo "SKIP: private file-transfer source compile check (kotlinc unavailable)"
  exit 0
fi
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
kotlinc \
  tools/file-transfer-compile-check/src/android/content/Context.kt \
  tools/file-transfer-compile-check/src/android/database/Cursor.kt \
  tools/file-transfer-compile-check/src/android/net/Uri.kt \
  tools/file-transfer-compile-check/src/android/provider/OpenableColumns.kt \
  tools/file-transfer-compile-check/src/android/util/Base64.kt \
  tools/file-transfer-compile-check/src/org/json/JSONObject.kt \
  roadmap-scaffold/P0/CORE/RoadmapPrimitives.kt \
  roadmap-scaffold/FEATURES/ISSUE-22-DistributedStorage/PrivateContentEncryption.kt \
  mobile/app/src/main/java/com/meshnet/app/MeshFileTransfer.kt \
  -d "$OUT/private-file-transfer.jar"
echo "PASS: MeshFileTransfer, private E2EE envelope codec and core primitives compile against test-only Android/JSON shims"
echo "NOTE: this is source compilation only; Android framework behavior and instrumentation tests remain unrun"
