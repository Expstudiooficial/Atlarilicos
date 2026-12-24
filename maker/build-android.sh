#!/bin/bash
# Builds Maker for Android. Usage: ANDROID_HOME=/path/to/sdk ./build-android.sh [arm64-v8a|x86_64 ...]
set -euo pipefail
cd "$(dirname "$0")"
NDK=${ANDROID_NDK_HOME:-$(ls -d "${ANDROID_HOME:?set ANDROID_HOME}"/ndk/* | sort -V | tail -1)}; BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin; export PATH=$BIN:$PATH
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$BIN/aarch64-linux-android28-clang CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER=$BIN/x86_64-linux-android28-clang
export CC_aarch64_linux_android=$BIN/aarch64-linux-android28-clang CC_x86_64_linux_android=$BIN/x86_64-linux-android28-clang AR_aarch64_linux_android=$BIN/llvm-ar AR_x86_64_linux_android=$BIN/llvm-ar
[ -f ui/engine.wasm ] && [ -z "$(find engine/src engine/fonts -newer ui/engine.wasm -print -quit)" ] || ./build-ui.sh
rm -rf target/jni
for abi in "${@:-arm64-v8a x86_64}"; do for abi in $abi; do
  case $abi in arm64-v8a) t=aarch64-linux-android;; x86_64) t=x86_64-linux-android;; *) echo "unknown: $abi"; exit 1;; esac
  RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" cargo build -q --release -p maker-printer --features android --target $t
  mkdir -p target/jni/$abi; cp target/$t/release/libmaker_printer.so target/jni/$abi/
done; done
(cd android; ${GRADLE:-gradle} :app:assembleRelease ${MAKER_TEST:+:app:assembleDebug} --console=plain -q)
mkdir -p dist; [ -z "${MAKER_TEST:-}" ] || cp android/app/build/outputs/apk/debug/app-debug.apk dist/Maker-test.apk; cp android/app/build/outputs/apk/release/app-release.apk dist/Maker.apk; ls -l dist/Maker.apk
