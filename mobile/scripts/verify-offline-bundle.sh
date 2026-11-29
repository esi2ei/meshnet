#!/usr/bin/env bash
# Strict, network-free readiness check for the MeshNet source bundle.
set -u
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
MOBILE="$ROOT/mobile"
missing=0
notice=0
ok(){ printf 'OK       %s\n' "$1"; }
miss(){ printf 'MISSING  %s\n' "$1"; missing=$((missing+1)); }
note(){ printf 'NOTICE   %s\n' "$1"; notice=$((notice+1)); }

if command -v java >/dev/null 2>&1; then
  v="$(java -version 2>&1 | head -n1)"; ok "Java runtime: $v"
else miss 'Java/JDK 17+'; fi
if command -v gradle >/dev/null 2>&1; then
  gv="$(gradle --version 2>/dev/null | awk '/^Gradle /{print $2;exit}')"
  [[ "$gv" == 9.3.1 ]] && ok 'Gradle 9.3.1' || note "Gradle $gv found; project CI pins 9.3.1"
else miss 'Gradle 9.3.1 executable (or a complete Gradle Wrapper distribution)'; fi
[[ -f "$MOBILE/gradle/wrapper/gradle-wrapper.properties" ]] && ok 'Gradle Wrapper distribution properties' || miss 'Gradle Wrapper properties'
[[ -f "$MOBILE/gradle/wrapper/gradle-wrapper.jar" ]] && ok 'Gradle Wrapper JAR' || miss 'Gradle Wrapper JAR (not fabricated; generate/provision from trusted Gradle installation)'

sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [[ -n "$sdk" && -f "$sdk/platforms/android-37/android.jar" ]]; then ok 'Android SDK Platform 37'
else miss 'Android SDK Platform 37 (ANDROID_SDK_ROOT/ANDROID_HOME)'; fi
if [[ -n "$sdk" ]] && compgen -G "$sdk/build-tools/37.*" >/dev/null; then ok 'Android Build Tools 37.x'; else miss 'Android Build Tools 37.x'; fi

if command -v node >/dev/null 2>&1 && node -e 'process.exit(+process.versions.node.split(".")[0] >= 22 ? 0 : 1)'; then ok "Node.js $(node --version)"; else miss 'Node.js 22+'; fi
if command -v npm >/dev/null 2>&1; then ok "npm $(npm --version)"; else miss 'npm'; fi
[[ -f "$ROOT/package-lock.json" ]] && ok 'npm package-lock.json' || miss 'package-lock.json (must be generated from verified npm metadata)'
[[ -x "$ROOT/node_modules/.bin/vite" ]] && ok 'Installed npm dependencies (Vite)' || miss 'node_modules (or a populated npm cache plus lockfile)'
[[ -d "$HOME/.gradle/caches/modules-2/files-2.1" ]] && ok 'Gradle dependency cache directory' || miss 'Gradle dependency cache'
[[ -f "$ROOT/solana/Cargo.lock" ]] && ok 'Solana Cargo.lock' || miss 'solana/Cargo.lock'
if command -v cargo >/dev/null 2>&1; then ok "Cargo $(cargo --version)"; else note 'Cargo/Rust toolchain not installed'; fi
[[ -d "$HOME/.cargo/registry/src" ]] && ok 'Cargo registry source cache' || note 'Cargo registry cache absent (required for offline Solana build)'

printf '\nResult: %d missing item(s), %d notice(s).\n' "$missing" "$notice"
if (( missing )); then echo 'This archive is not yet a self-contained offline build kit.'; exit 1; fi
echo 'Prerequisite presence checks passed. A real build and test run is still required.'
