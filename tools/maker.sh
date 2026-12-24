#!/bin/bash
# Builds Maker, the 3D printing app, for the system image. It lives on the branch "maker" of this repository, and the image
# takes its newest released version from there and from nowhere else. Usage: [MAKER=tag] tools/maker.sh [arm64-v8a|x86_64 ...]
set -euo pipefail
cd "$(dirname "$0")/.."; ROOT=$PWD; from=https://github.com/Expstudiooficial/Atlarilicos
tag=${MAKER:-$(git ls-remote --tags --refs "$from" 'maker-v*' | sed 's#.*refs/tags/##' | sort -V | tail -1)}; [ -n "$tag" ] || { echo "No version of Maker was found"; exit 1; }
rm -rf out/maker; mkdir -p out/apks; git clone -q --depth 1 -b "$tag" "$from" out/maker
# It gets the key of the system's other apps: it is part of the system and is renewed with it.
export MAKER_KEYSTORE=${ATLARILIC_KEYSTORE:?No signing key} MAKER_KEYSTORE_PASSWORD=${ATLARILIC_KEYSTORE_PASSWORD:?} MAKER_KEY_ALIAS=atlarilic MAKER_TEST=
(cd out/maker; ./build-android.sh "$@"); cp out/maker/dist/Maker.apk "$ROOT/out/apks/maker.apk"; echo "Maker: $tag"
