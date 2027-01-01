#!/bin/bash
# Builds the Atlarilic OS system image from Google's open-source Android 17 image.
#   sudo image/build.sh --abi x86_64|arm64 [--fs erofs|ext4] [--gapps apps.zip] [--no-google] [--out DIR] [--cache DIR] [--open-adb]
# Needs: rsync, attr, secilc, erofs-utils, e2fsprogs, unzip, python3 with fonttools and pillow, and the APKs and Keel already
# built (tools/apps.sh, tools/maker.sh). --gapps adds Google Play from a package you supply; this project may not ship Google's apps.
# microG, a free rebuild of Google's services, comes along unless --gapps or --no-google is given. It needs Java.
# --open-adb skips the "allow debugging" question. For testing only.
set -euo pipefail
cd "$(dirname "$0")/.."; ROOT=$PWD
VERSION=$(sed -n 's/^version = "\(.*\)"/\1/p' Cargo.toml | head -1)
abi=x86_64 fs="" gapps="" google=1 out=$ROOT/out cache=$ROOT/out/cache open=""
while [ $# -gt 0 ]; do case $1 in
  --abi) abi=$2; shift 2;; --fs) fs=$2; shift 2;; --gapps) gapps=$(realpath "$2") google=""; shift 2;; --no-google) google=""; shift;; --out) out=$2; shift 2;;
  --cache) cache=$2; shift 2;; --open-adb) open=1; shift;; *) sed -n 2,9p "$0"; exit 2;; esac; done
[ "$(id -u)" = 0 ] || { echo "Run this as root: it mounts disk images."; exit 1; }
base=https://dl.google.com/developers/android/cinnamonbun/images/gsi
case $abi in
  x86_64) zip=aosp_x86_64-exp-CP4A.261205.010-16984108-9fef21da.zip; sum=9fef21da48ffb88a2556ac8e47402901ea53fe0aac31d036865ddd5b9ef3d8fc; lib=x86_64; target=x86_64-unknown-linux-musl; fs=${fs:-erofs};;
  arm64) zip=aosp_arm64-exp-CP4A.261205.010-16984108-d7a143cd.zip; sum=d7a143cd766466469078c68bad82ab4e97d0276b4c6da5059875692108ce98db; lib=arm64-v8a; target=aarch64-unknown-linux-musl; fs=${fs:-ext4};;
  *) echo "Unknown phone type $abi"; exit 2;; esac
say() { echo "[$(date +%T)] $*"; }
mkdir -p "$out" "$cache"; out=$(realpath "$out"); cache=$(realpath "$cache"); work=$(mktemp -d "$out/work.XXXX"); mkdir "$work"/{base,new,pycmd}
cleanup() { mountpoint -q "$work/base" && umount "$work/base"; mountpoint -q "$work/new" && umount "$work/new"; mountpoint -q "$work/fit" && umount "$work/fit"; rm -rf --one-file-system "$work"; }
trap cleanup EXIT

say "Getting Android"
[ -f "$cache/$zip" ] || { curl -fL --retry 4 -o "$cache/$zip.part" "$base/$zip"; mv "$cache/$zip.part" "$cache/$zip"; }
echo "$sum  $cache/$zip" | sha256sum -c --quiet
unzip -q "$cache/$zip" system.img -d "$work"

say "Getting the newest PyCmd"
feed=https://raw.githubusercontent.com/expstudiooficial/pycmd/claude/python-mobile-cmd-android-dj1ixb/dist/latest.json
curl -fsSL --retry 4 "$feed" -o "$work/latest.json"
read -r url psum pver < <(python3 -I -c 'import json,sys; o=json.load(open(sys.argv[1])); print(o["url"], o["sha256"], o["versionName"])' "$work/latest.json")
case $url in https://*) ;; *) echo "The PyCmd address is not secure"; exit 1;; esac
curl -fsSL --retry 4 "$url" -o "$work/pycmd/PyCmd.apk"; echo "$psum  $work/pycmd/PyCmd.apk" | sha256sum -c --quiet
unzip -q "$work/pycmd/PyCmd.apk" "lib/$lib/*" -d "$work/pycmd"

say "Unpacking"
mount -o loop,ro "$work/system.img" "$work/base"
room=650; [ -z "$gapps" ] || room=2900; truncate -s "$(($(du -sm "$work/base" | cut -f1) + room))M" "$work/new.img"
# Only features that old phone kernels know too.
mkfs.ext4 -q -b 4096 -I 256 -m 0 -N 16000 -O ^has_journal,^metadata_csum,^64bit,^orphan_file,^resize_inode -E lazy_itable_init=0 -L / -M / "$work/new.img"
mount -o loop "$work/new.img" "$work/new"
N=$work/new; S=$N/system
# Apps that Atlarilic replaces or that nobody needs.
rsync -aHAX --exclude='/lost+found' --exclude='/system/app/'{EasterEgg,Traceur} --exclude='/system/product/app/'{PhotoTable,QuickSearchBox,WebViewShell,Browser2} \
  --exclude='/system/fonts/NotoColorEmoji.ttf' "$work/base/" "$N/"

# Texts, People, Planner and Shutter take the place of these. Android's phone app stays, unseen: it steps in for emergency calls if ours ever fails.
for a in messaging Contacts Calendar Camera2; do d=$(find "$S" -type d -path "*app/$a" -prune); [ -n "$d" ] && [ "$(wc -l <<< "$d")" = 1 ] || { echo "Where is Android's $a now? Found: $d"; exit 1; }; rm -rf "$d"; done

# put MODE LABEL SOURCE TARGET: adds a file with the owner and security label Android expects.
put() { mkdir -p "$(dirname "$4")"; install -o 0 -g "${5:-0}" -m "$1" "$3" "$4"; setfattr -n security.selinux -v "u:object_r:$2:s0" "$4"; }
dirs() { find "$1" -type d -exec chmod 755 {} + -exec chown 0:0 {} + -exec setfattr -n security.selinux -v u:object_r:system_file:s0 {} +; }

say "Shrinking the emoji font"
emoji=$cache/emoji-$(sha256sum "$ROOT/image/emoji.py" | cut -c1-8)-${sum:0:8}.ttf
[ -f "$emoji" ] || { python3 image/emoji.py "$work/base/system/fonts/NotoColorEmoji.ttf" "$emoji.part"; mv "$emoji.part" "$emoji"; }
put 644 system_file "$emoji" "$S/fonts/NotoColorEmoji.ttf"

say "Adding Atlarilic"
for a in shore reef tide harbor beacon fathom macros forge aluminium calls texts planner people shutter porthole; do
  apk=out/apks/$a-$lib.apk; [ -f "$apk" ] || { echo "Missing $apk: run tools/apps.sh first"; exit 1; }
  d=$S/priv-app/Atlarilic${a^}; put 644 system_file "$apk" "$d/Atlarilic${a^}.apk"; dirs "$d"
done
[ -f out/apks/maker.apk ] || { echo "Missing Maker: run tools/maker.sh first"; exit 1; }
d=$S/product/app/Maker; put 644 system_file out/apks/maker.apk "$d/Maker.apk"; dirs "$d"
d=$S/product/app/PyCmd; put 644 system_file "$work/pycmd/PyCmd.apk" "$d/PyCmd.apk"
case $lib in arm64-v8a) short=arm64;; *) short=$lib;; esac
for f in "$work/pycmd/lib/$lib"/*; do put 755 system_file "$f" "$d/lib/$short/$(basename "$f")"; done; dirs "$d"
put 755 keel_exec "target/$target/release/keel" "$S/bin/keel" 2000
put 755 forge_exec "target/$target/release/forge" "$S/bin/forge" 2000
put 755 atlarilic_setup_exec image/files/atlarilic-setup "$S/bin/atlarilic-setup" 2000
for f in keel forge; do put 644 system_file image/files/$f.rc "$S/etc/init/$f.rc"; done
IFS=. read -r v1 v2 v3 <<< "$VERSION"; sed "s/@VERSION@/$((v1 * 10000 + v2 * 100 + v3))/" image/files/permissions.xml > "$work/permissions.xml"; put 644 system_file "$work/permissions.xml" "$S/etc/permissions/atlarilic.xml"
put 644 system_file image/files/default-permissions.xml "$S/etc/default-permissions/atlarilic.xml"
put 644 system_file image/files/started.xml "$S/etc/sysconfig/atlarilic.xml"
python3 image/art.py "$work"; put 644 system_file "$work/bootanimation.zip" "$S/media/bootanimation.zip"; dirs "$S/media"
put 644 system_file "$work/wallpaper.png" "$S/product/media/wallpaper.png"
# Android settings that only a system overlay can change.
A=$(ls -d "${ANDROID_HOME:?Point ANDROID_HOME to the Android SDK}"/build-tools/* | sort -V | tail -1)
"$A/aapt2" compile --dir image/overlay/res -o "$work/overlay.zip"
"$A/aapt2" link -o "$work/overlay.apk" --manifest image/overlay/AndroidManifest.xml -I "$S/framework/framework-res.apk" --min-sdk-version 37 --target-sdk-version 37 "$work/overlay.zip"
"$A/apksigner" sign --ks "${ATLARILIC_KEYSTORE:?No signing key}" --ks-pass env:ATLARILIC_KEYSTORE_PASSWORD "$work/overlay.apk"
put 644 system_file "$work/overlay.apk" "$S/product/overlay/AtlarilicSystem.apk"
if [ -n "$google" ]; then
  say "Adding Google's services from microG"; image/google/add.sh "$S" "$cache" "$work" "$lib"
  for d in "$S"/product/priv-app/{GmsCore,FakeStore}; do find "$d" -type f -exec chmod 644 {} + -exec chown 0:0 {} + -exec setfattr -n security.selinux -v u:object_r:system_file:s0 {} +; dirs "$d"; done
  for f in "$S"/etc/microg.xml "$S"/product/etc/{permissions,default-permissions,sysconfig}/microg.xml "$S/framework/services.jar"; do chmod 644 "$f"; chown 0:0 "$f"; setfattr -n security.selinux -v u:object_r:system_file:s0 "$f"; done
  for d in "$S"/product/etc/{permissions,default-permissions,sysconfig}; do chmod 755 "$d"; setfattr -n security.selinux -v u:object_r:system_file:s0 "$d"; done
fi
if [ -n "$gapps" ]; then
  say "Adding your Google package"; mkdir "$work/gapps"; unzip -q "$gapps" 'system/*' -d "$work/gapps"
  find "$work/gapps/system" -type f | while read -r f; do put 644 system_file "$f" "$S/${f#"$work/gapps/system/"}"; done
fi

say "Security policy"
P=$S/etc/selinux; cat image/files/keel.cil image/files/forge.cil >> "$P/plat_sepolicy.cil"
# For finding missing rules while developing: names of domains that may break them. Never set this for a release.
[ -z "${ATLARILIC_LEARN:-}" ] || for d in $ATLARILIC_LEARN; do echo "(typepermissive $d)" >> "$P/plat_sepolicy.cil"; done
printf '%s\n' '/system/bin/keel	u:object_r:keel_exec:s0' '/system/bin/atlarilic-setup	u:object_r:atlarilic_setup_exec:s0' '/data/keel(/.*)?	u:object_r:keel_data_file:s0' '/data/keel/ask(/.*)?	u:object_r:keel_ask_file:s0' '/system/bin/forge	u:object_r:forge_exec:s0' '/data/forge(/.*)?	u:object_r:forge_data_file:s0' '/dev/socket/forge	u:object_r:forge_socket:s0' >> "$P/plat_file_contexts"
# Every app may ask which version this is. The word for talking to the PC program is for the system only.
printf '%s\n' 'ro.atlarilic.	u:object_r:build_prop:s0 prefix string' 'ro.boot.atlarilic	u:object_r:default_prop:s0 exact string' 'persist.windowing_	u:object_r:build_prop:s0 prefix string' >> "$P/plat_property_contexts"
map=$(ls "$P/mapping" | grep -E '^[0-9.]+\.cil$' | sort -V | tail -1)
# A new fingerprint makes the phone rebuild its policy instead of using the vendor's ready-made one.
cat "$P/plat_sepolicy.cil" "$P/mapping/$map" | sha256sum | cut -d' ' -f1 > "$work/sum"; put 644 system_file "$work/sum" "$P/plat_sepolicy_and_mapping.sha256"
x=$S/system_ext/etc/selinux; y=$S/product/etc/selinux
files=("$P/plat_sepolicy.cil" "$P/mapping/$map" "$x/system_ext_sepolicy.cil" "$y/product_sepolicy.cil"); for f in "$x/mapping/$map" "$y/mapping/$map" "$(ls "$P"/plat_sepolicy_genfs_*.cil 2>/dev/null | sort -V | tail -1)"; do [ -s "$f" ] && files+=("$f"); done
# This check runs on the PC, whose policy compiler may not know Android's newest rule kinds or kernel feature flags. Those lines are left out of the check only.
mkdir "$work/check"; for f in "${files[@]}"; do grep -vE '\(nlmsg |^\(policycap ' "$f" > "$work/check/$(echo "${f#"$S"}" | tr / _)" || true; done
secilc -m -M true -G -N -c 30 "$work"/check/* -o "$work/policy" -f /dev/null || { echo "The security policy does not compile"; exit 1; }

B=$S/build.prop
# Android remembers what it read from system apps until this fingerprint changes, so every build gets its own.
sed -i -E "s#^(ro.system.build.fingerprint=.*)/[0-9]+:#\1/$(date +%s):#" "$B"
sed -i "s/^ro.build.display.id=.*/ro.build.display.id=Atlarilic OS $VERSION/" "$B" "$S/product/etc/build.prop"
cat >> "$B" <<P

# Atlarilic OS
ro.atlarilic.name=Atlarilic OS
ro.atlarilic.version=$VERSION
ro.atlarilic.forge=1
ro.config.wallpaper=/system/product/media/wallpaper.png
P
# PCs without virtual machine support start slowly. Give them time instead of restarting halfway.
[ $abi != x86_64 ] || printf 'ro.hw_timeout_multiplier=10\n' >> "$B"
# Android explains its window handle with a purple bubble over every app. Its waiting time is ten years now.
printf 'persist.windowing_app_handle_education_delay=315360000000\npersist.windowing_shared_app_handle_education_delay=315360000000\n' >> "$B"
[ -z "$open" ] || printf 'ro.adb.secure=0\npersist.sys.usb.config=adb\n' >> "$B"

# Editing a file in place drops its label.
setfattr -n security.selinux -v u:object_r:system_file:s0 "$S/build.prop" "$S/product/etc/build.prop"
bare=$(find "$N" -mindepth 1 ! -name lost+found -print0 | xargs -0 getfattr -h -n security.selinux 2>&1 > /dev/null | grep 'No such' || true); [ -z "$bare" ] || { echo "Files without a security label: $bare"; exit 1; }

say "Packing"
name=$out/atlarilic-$VERSION-$abi.img; rm -f "$name"
if [ "$fs" = erofs ]; then mkfs.erofs -zlz4hc -C65536 -T1230768000 --mount-point=/ "$name" "$N" > /dev/null
else
  # ext4 images shrink badly, so the files move once more into one that fits them exactly.
  mb=$(($(stat -f -c '(%b - %f) * %S / 1048576 + 32' "$N"))); rm -rf "$N/lost+found"; mkdir "$work/fit"
  truncate -s "${mb}M" "$name"; mkfs.ext4 -q -b 4096 -I 256 -m 0 -N 8000 -O ^has_journal,^metadata_csum,^64bit,^orphan_file,^resize_inode -E lazy_itable_init=0 -L / -M / "$name"
  mount -o loop "$name" "$work/fit"; rsync -aHAX --exclude=/lost+found "$N/" "$work/fit/"; umount "$work/fit"; e2fsck -fy "$name" > /dev/null || [ $? -le 1 ]
fi
say "Done: $name, $(($(stat -c %s "$name") >> 20)) MB, PyCmd $pver, was $(($(stat -c %s "$work/system.img") >> 20)) MB"
