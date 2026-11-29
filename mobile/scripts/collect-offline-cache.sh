#!/usr/bin/env bash
# Collect caches already present on this machine. This script never accesses the network.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
OUT="${1:-$ROOT/offline-cache-bundle}"
mkdir -p "$OUT"
copy_dir(){ local src="$1" dst="$2"; if [[ -d "$src" ]]; then mkdir -p "$(dirname "$OUT/$dst")"; cp -a "$src" "$OUT/$dst"; echo "COPIED $src"; else echo "ABSENT $src"; fi; }
copy_dir "$HOME/.gradle/caches" "gradle/caches"
copy_dir "$HOME/.gradle/wrapper/dists" "gradle/wrapper/dists"
copy_dir "$HOME/.npm" "npm/cache"
copy_dir "$HOME/.cargo/registry" "cargo/registry"
copy_dir "$HOME/.cargo/git" "cargo/git"
copy_dir "$HOME/.rustup/toolchains" "rustup/toolchains"
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [[ -n "$sdk" && -d "$sdk" ]]; then
  for part in platforms build-tools platform-tools; do copy_dir "$sdk/$part" "android-sdk/$part"; done
else echo 'ABSENT ANDROID_SDK_ROOT/ANDROID_HOME'; fi
cat > "$OUT/CACHE_BUNDLE_README.txt" <<'TXT'
MeshNet offline cache bundle

This bundle contains only caches/toolchains that existed on the machine where
collect-offline-cache.sh was run. It is not proof that every artifact needed by
this exact project version is present. Keep release keystores, signing passwords,
.env files, wallet seed phrases, and private keys OUT of this bundle.

Restore caches to the matching user's Gradle/npm/Cargo/Rust/Android SDK locations,
then run mobile/scripts/verify-offline-bundle.sh and perform actual offline builds.
TXT
printf 'Cache collection finished at: %s\n' "$OUT"
