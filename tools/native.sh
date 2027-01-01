#!/bin/bash
# Builds the Rust engines for the phone. Usage: tools/native.sh [apps] [abis]
set -euo pipefail
cd "$(dirname "$0")/.."
NDK=${ANDROID_NDK_HOME:-$(ls -d "${ANDROID_HOME:?set ANDROID_HOME}"/ndk/* | sort -V | tail -1)}
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$BIN/aarch64-linux-android26-clang CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER=$BIN/x86_64-linux-android26-clang
for app in ${1:-shore harbor reef tide fathom beacon macros forge aluminium calls texts planner people shutter porthole}; do for abi in ${2:-arm64-v8a x86_64}; do
  case $abi in arm64-v8a) t=aarch64-linux-android;; x86_64) t=x86_64-linux-android;; *) echo "unknown abi $abi"; exit 1;; esac
  f=shore; [ "$app" = shore ] || [ "$app" = trial ] || f=shore,$app
  cargo build -q --release -p bridge --lib --target $t --no-default-features --features $f
  mkdir -p android/$app/src/main/jniLibs/$abi && cp target/$t/release/libbridge.so android/$app/src/main/jniLibs/$abi/
  echo "$app $abi $(stat -c %s android/$app/src/main/jniLibs/$abi/libbridge.so)"
done; done
