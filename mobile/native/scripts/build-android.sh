#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CRATE_DIR="$(cd "${SCRIPT_DIR}/../meshnet-e2ee" && pwd)"
OUTPUT_DIR="${1:-${SCRIPT_DIR}/../build/generated/meshnet-jniLibs}"

command -v cargo >/dev/null 2>&1 || { echo "Rust/Cargo 1.89.0 is required to build the MeshNet E2EE JNI library." >&2; exit 20; }
command -v cargo-ndk >/dev/null 2>&1 || { echo "Install cargo-ndk: cargo install cargo-ndk --locked" >&2; exit 21; }

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
  if [[ -z "$sdk_root" || ! -d "$sdk_root/ndk" ]]; then
    echo "Set ANDROID_NDK_HOME or install an NDK under ANDROID_SDK_ROOT/ndk." >&2
    exit 22
  fi
  ndk_path="$(find "$sdk_root/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n1)"
  [[ -n "$ndk_path" ]] || { echo "No Android NDK installation found." >&2; exit 23; }
  export ANDROID_NDK_HOME="$ndk_path"
fi

mkdir -p "$OUTPUT_DIR"
cd "$CRATE_DIR" # Rustup discovers rust-toolchain.toml from the crate working directory.
cargo ndk -t arm64-v8a -t x86_64 -o "$OUTPUT_DIR" build --release

echo "Built meshnet_e2ee for arm64-v8a and x86_64 into $OUTPUT_DIR"
