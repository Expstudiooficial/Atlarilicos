#!/bin/bash
# Builds the engines, apps and Keel. Usage: tools/apps.sh [arm64-v8a|x86_64 ...]
set -euo pipefail
cd "$(dirname "$0")/.."
NDK=${ANDROID_NDK_HOME:-$(ls -d "${ANDROID_HOME:?set ANDROID_HOME}"/ndk/* | sort -V | tail -1)}; BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_MUSL_LINKER=rust-lld CARGO_TARGET_X86_64_UNKNOWN_LINUX_MUSL_LINKER=rust-lld
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$BIN/aarch64-linux-android26-clang CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER=$BIN/x86_64-linux-android26-clang
apps="shore harbor reef tide fathom beacon macros forge aluminium calls texts planner people shutter porthole"
for abi in "${@:-arm64-v8a x86_64}"; do for abi in $abi; do
  tools/native.sh "$apps" "$abi"
  case $abi in arm64-v8a) t=aarch64;; *) t=x86_64;; esac
  # Keel and Forge are self-contained files, so they run the same on every Android version.
  cargo build -q --release -p keel -p forge --target $t-unknown-linux-musl
  (cd android; ${GRADLE:-gradle} $(printf ':%s:assembleRelease ' $apps) -Pabis="$abi" --console=plain -q)
  mkdir -p out/apks; for a in $apps; do cp "android/$a/build/outputs/apk/release/$a-release.apk" "out/apks/$a-$abi.apk"; done
done; done
