#!/bin/bash
# Builds the engines, apps and Keel. Usage: tools/apps.sh [arm64-v8a|x86_64 ...]
set -euo pipefail
cd "$(dirname "$0")/.."
NDK=${ANDROID_NDK_HOME:-$(ls -d "${ANDROID_HOME:?set ANDROID_HOME}"/ndk/* | sort -V | tail -1)}; BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_MUSL_LINKER=rust-lld CARGO_TARGET_X86_64_UNKNOWN_LINUX_MUSL_LINKER=rust-lld
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$BIN/aarch64-linux-android26-clang CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER=$BIN/x86_64-linux-android26-clang
apps="shore harbor reef tide fathom beacon macros forge aluminium calls texts planner people shutter porthole"
for abi in "${@:-arm64-v8a x86_64}"; do for abi in $abi; do
  tools/native.sh "$apps trial" "$abi"
  case $abi in arm64-v8a) t=aarch64;; *) t=x86_64;; esac
  # Keel and Forge are self-contained files, so they run the same on every Android version.
  cargo build -q --release -p keel -p forge --target $t-unknown-linux-musl
  tools/market.sh "$abi"
  (cd android; ${GRADLE:-gradle} $(printf ':%s:assembleRelease ' $apps) -Pabis="$abi" --console=plain -q)
  mkdir -p out/apks; for a in $apps; do cp "android/$a/build/outputs/apk/release/$a-release.apk" "out/apks/$a-$abi.apk"; done
  # The app for trying Atlarilic on any Android carries the others inside. It is not part of the system.
  I=android/trial/src/main/assets/apps; mkdir -p $I; for a in shore reef harbor aluminium tide planner people shutter fathom beacon calls texts; do cp "out/apks/$a-$abi.apk" "$I/$a.apk"; done
  (cd android; ${GRADLE:-gradle} :trial:assembleRelease -Pabis="$abi" --console=plain -q); cp android/trial/build/outputs/apk/release/trial-release.apk "out/apks/trial-$abi.apk"
done; done
