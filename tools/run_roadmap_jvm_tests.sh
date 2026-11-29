#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HARNESS="$ROOT/tools/roadmap-jvm-harness"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

command -v kotlinc >/dev/null || { echo "kotlinc is required" >&2; exit 2; }
command -v javac >/dev/null || { echo "javac is required" >&2; exit 2; }
command -v python3 >/dev/null || { echo "python3 is required" >&2; exit 2; }

find "$HARNESS/stubs" -name '*.java' -print0 | xargs -0 javac -d "$TMP/stubs"

mapfile -t MAIN_SOURCES < <(find "$ROOT/roadmap-scaffold" -name '*.kt' \
  ! -path '*/tests/*' ! -name '*Test.kt' ! -name '*Tests.kt' | sort)
mapfile -t TEST_SOURCES < <(find "$ROOT/roadmap-scaffold" -name '*.kt' \
  \( -path '*/tests/*' -o -name '*Test.kt' -o -name '*Tests.kt' \) | sort)
APP_SOURCES=(
  "$ROOT/mobile/app/src/main/java/com/meshnet/app/MeshIpPacketRouter.kt"
  "$ROOT/mobile/app/src/main/java/com/meshnet/app/MeshAddressClaimCodec.kt"
  "$ROOT/mobile/app/src/main/java/com/meshnet/app/MeshVpnDiagnostics.kt"
  "$ROOT/mobile/app/src/main/java/com/meshnet/app/MeshLinkQualityRegistry.kt"
  "$ROOT/mobile/app/src/main/java/com/meshnet/app/MeshRouteRegistry.kt"
  "$ROOT/mobile/app/src/main/java/com/meshnet/app/MeshGlobalBridgeInboxGate.kt"
)
APP_TEST_SOURCES=(
  "$ROOT/mobile/app/src/androidTest/java/com/meshnet/app/MeshIpPacketRouterTest.kt"
  "$ROOT/mobile/app/src/androidTest/java/com/meshnet/app/MeshRouteRegistryTest.kt"
  "$ROOT/mobile/app/src/androidTest/java/com/meshnet/app/MeshGlobalBridgeInboxGateTest.kt"
  "$ROOT/mobile/app/src/androidTest/java/com/meshnet/app/MeshDnsWireTest.kt"
)
mapfile -t TEST_CLASSES < <(python3 - "$ROOT/roadmap-scaffold" <<'PY'
import re, sys
from pathlib import Path
root=Path(sys.argv[1])
for p in sorted(root.rglob('*.kt')):
    if not (('/tests/' in p.as_posix()) or p.name.endswith(('Test.kt','Tests.kt'))): continue
    if p.name in {'SqliteGroupOutboxTest.kt','SqliteRoadmapPersistenceTest.kt'}: continue
    text=p.read_text(encoding='utf-8')
    m=re.search(r'(?m)^(?:public |internal |private )?class ([A-Za-z0-9_]+)', text)
    if m: print('com.meshnet.app.roadmap.'+m.group(1))
PY
)

kotlinc -classpath "$TMP/stubs" -d "$TMP/roadmap-tests.jar" \
  "${MAIN_SOURCES[@]}" "${TEST_SOURCES[@]}" "${APP_SOURCES[@]}" "${APP_TEST_SOURCES[@]}" \
  "$HARNESS/runner/LocalJvmTestRunner.kt"

kotlin -classpath "$TMP/stubs:$TMP/roadmap-tests.jar" local.meshnet.test.LocalJvmTestRunnerKt "${TEST_CLASSES[@]}" com.meshnet.app.MeshRouteRegistryTest com.meshnet.app.MeshIpPacketRouterTest com.meshnet.app.MeshGlobalBridgeInboxGateTest com.meshnet.app.MeshDnsWireTest
