#!/usr/bin/env bash
# Run the Android debug build and local tests without resolving dependencies online.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
MOBILE="$ROOT/mobile"

if [[ "${1:-}" == "--connected" ]]; then
  tasks=(":app:assembleDebug" ":app:testDebugUnitTest" ":app:connectedDebugAndroidTest")
else
  tasks=(":app:assembleDebug" ":app:testDebugUnitTest")
fi

# Refuse to start if this checkout cannot even meet the declared offline prerequisites.
"$MOBILE/scripts/verify-offline-bundle.sh"

if [[ -x "$MOBILE/gradlew" ]]; then
  GRADLE="$MOBILE/gradlew"
elif command -v gradle >/dev/null 2>&1; then
  GRADLE="$(command -v gradle)"
else
  echo "ERROR: no Gradle executable or complete Gradle Wrapper is available." >&2
  exit 2
fi

if [[ ! -x "$ROOT/node_modules/.bin/vite" && "${MESHNET_PREBUILT_WEB_ASSETS:-false}" != "true" ]]; then
  echo "ERROR: dashboard dependencies are missing. Provision node_modules from the exact lockfile or provide a verified dist/ bundle and set MESHNET_PREBUILT_WEB_ASSETS=true." >&2
  exit 2
fi

cd "$MOBILE"
exec "$GRADLE" --offline --no-daemon "${tasks[@]}"
