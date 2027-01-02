#!/bin/bash
# Builds everything that goes into a release, into out/release. Usage: tools/release.sh [download address of the release]
# Needs what image/build.sh and tools/apps.sh need, plus gcc-mingw-w64-x86-64 for the Windows program.
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION=$(sed -n 's/^version = "\(.*\)"/\1/p' Cargo.toml | head -1); R=out/release; rm -rf "$R"; mkdir -p "$R"
if [ -z "${ATLARILIC_KEYSTORE:-}" ]; then
  echo "No signing key given: making one for this release only. The phone keeps the data of its own apps when the next system comes with another key. The loose .apk files have to be removed and installed again."
  mkdir -p out/key; export ATLARILIC_KEYSTORE=$PWD/out/key/key.jks ATLARILIC_KEYSTORE_PASSWORD; ATLARILIC_KEYSTORE_PASSWORD=$(head -c 24 /dev/urandom | base64 | tr -d '/+=')
  rm -f "$ATLARILIC_KEYSTORE"; keytool -genkeypair -keystore "$ATLARILIC_KEYSTORE" -alias atlarilic -keyalg RSA -keysize 4096 -validity 12000 -dname "CN=Atlarilic OS, O=Exp_Studio" -storepass:env ATLARILIC_KEYSTORE_PASSWORD
fi
[ -n "${SKIP_APPS:-}" ] || { tools/apps.sh x86_64 arm64-v8a; tools/maker.sh; }
# Our own virus scanner must not mind our own apps.
cargo run -q --release -p reef --example scan -- out/apks/*.apk
SUDO=""; [ "$(id -u)" = 0 ] || SUDO="sudo -E env PATH=$PATH"
$SUDO image/build.sh --abi x86_64; $SUDO image/build.sh --abi arm64; [ -z "$SUDO" ] || sudo chown -R "$(id -u)" out
mv "out/atlarilic-$VERSION-x86_64.img" "$R/"
xz -T0 -3 -c "out/atlarilic-$VERSION-arm64.img" > "$R/atlarilic-$VERSION-arm64.img.xz"; rm "out/atlarilic-$VERSION-arm64.img"
# The Windows program accepts only this exact system.
img=$R/atlarilic-$VERSION-x86_64.img; from=${1:-https://github.com/Expstudiooficial/Atlarilicos/releases/latest/download/}
ATLARILIC_IMAGE_SHA256=$(sha256sum "$img" | cut -d' ' -f1) ATLARILIC_IMAGE_SIZE=$(stat -c %s "$img") ATLARILIC_RELEASE_URL="$from" cargo build -q --release -p pc --target x86_64-pc-windows-gnu
cp target/x86_64-pc-windows-gnu/release/AtlarilicOS.exe "$R/"
# Macros, Code and PC Apps need parts of the system, so they are not offered alone.
declare -A name=([shore]=Home-and-Control [harbor]=Files [reef]=Antivirus [tide]=Cleaner [fathom]=AI-Chat [beacon]=Server [aluminium]=Aluminium [shutter]=Camera)
for a in "${!name[@]}"; do cp "out/apks/$a-arm64-v8a.apk" "$R/${name[$a]}-$VERSION.apk"; done
cp out/apks/trial-arm64-v8a.apk "$R/Try-Atlarilic-$VERSION.apk"
# Running systems read this to find out about the new version. The program in it brings the right system along.
printf '{"version":"%s","windows":{"url":"%sAtlarilicOS.exe","sha256":"%s","size":%s}}\n' "$VERSION" "$from" "$(sha256sum "$R/AtlarilicOS.exe" | cut -d' ' -f1)" "$(stat -c %s "$R/AtlarilicOS.exe")" > "$R/update.json"
python3 -m json.tool "$R/update.json" > /dev/null
for f in "$R"/*; do [ "$(stat -c %s "$f")" -lt 2147483648 ] || { echo "$f is over GitHub's 2 GB limit"; exit 1; }; done
(cd "$R"; sha256sum -- * > SHA256SUMS); ls -la "$R"
