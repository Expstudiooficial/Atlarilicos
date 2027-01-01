#!/bin/bash
# Adds Google's services to a system image, as made anew by the free microG project, and lets apps accept them.
#   image/google/add.sh SYSTEM_DIR CACHE_DIR WORK_DIR ABI
# Called by image/build.sh, which gives every new file its owner and its security label afterwards.
set -euo pipefail
S=$1 cache=$2/google work=$3/google lib=$4; here=$(cd "$(dirname "$0")" && pwd); mkdir -p "$cache" "$work"
SDK=${ANDROID_HOME:?Point ANDROID_HOME to the Android SDK}; A=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
jobs=(); while read -r sum url; do f=$cache/$(basename "$url"); ( echo "$sum  $f" | sha256sum -c --quiet 2> /dev/null > /dev/null || { curl -fsSL --retry 4 "$url" -o "$f.part"; echo "$sum  $f.part" | sha256sum -c --quiet; mv "$f.part" "$f"; } ) & jobs+=($!); done < "$here/files.txt"
for j in "${jobs[@]}"; do wait "$j"; done

# The apps, just as their makers signed them.
case $lib in arm64-v8a) short=arm64;; *) short=$lib;; esac
d=$S/product/priv-app/GmsCore; mkdir -p "$d/lib/$short" "$S/product/priv-app/FakeStore" "$work/lib"; cp "$cache"/com.google.android.gms-[0-9]*.apk "$d/GmsCore.apk"; cp "$cache"/com.android.vending-*.apk "$S/product/priv-app/FakeStore/FakeStore.apk"
unzip -q "$d/GmsCore.apk" "lib/$lib/*" -d "$work/lib"; cp "$work/lib/lib/$lib"/* "$d/lib/$short/"
mkdir -p "$S"/product/etc/{permissions,default-permissions,sysconfig}; for k in permissions default-permissions sysconfig; do cp "$here/$k.xml" "$S/product/etc/$k/microg.xml"; done; cp "$here/microg.xml" "$S/etc/microg.xml"

# Apps ask Android who signed Google's services. Google.java answers, for these two packages only.
J=$S/framework/services.jar; T=(java -Xmx2g -cp "$(while read -r _ url; do case $url in *.jar) printf %s: "$cache/$(basename "$url")";; esac; done < "$here/files.txt")"); mkdir -p "$work"/{java,dex,new}
( javac -nowarn -d "$work/java" -cp "$(ls -d "$SDK"/platforms/android-37* | sort -V | tail -1)/android.jar" "$here/Google.java"; "$A/d8" --release --min-api 34 --output "$work/dex" "$work/java/com/android/server/pm/Google.class" ) & own=$!
parts=(); for e in $(unzip -Z1 "$J" | grep -E '^classes[0-9]*\.dex$' | sort -V); do
  # One file can hold several parts. Their number is in the file itself.
  for n in $(unzip -p "$J" "$e" | python3 -I -c 'import sys,struct; b=sys.stdin.buffer.read(); i=n=0
while i<len(b): print(n); n+=1; i+=struct.unpack_from("<I",b,i+32)[0]'); do parts+=("$e/$n"); done; done
jobs=(); i=0; for p in "${parts[@]}"; do ( "${T[@]}" com.android.tools.smali.baksmali.Main disassemble --output "$work/smali$i" "$J/$p"
  c=$work/smali$i/com/android/server/pm/ComputerEngine.smali; [ ! -f "$c" ] || python3 -I "$here/hook.py" "$c"
  "${T[@]}" com.android.tools.smali.smali.Main assemble --api 34 --output "$work/new/$i.dex" "$work/smali$i"; rm -rf "$work/smali$i" ) & jobs+=($!); i=$((i + 1)); done
for j in "${jobs[@]}" $own; do wait "$j"; done; cp "$work/dex/classes.dex" "$work/new/$i.dex"
python3 -I - "$J" "$work/new" "$work/services.jar" <<'P'
import sys, zipfile, re, os
old, new, out = sys.argv[1:]; d = sorted(os.listdir(new), key=lambda n: int(n.split(".")[0]))
with zipfile.ZipFile(old) as a, zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
    for i, n in enumerate(d): z.write(os.path.join(new, n), "classes%s.dex" % ("" if i == 0 else i + 1))
    for n in a.namelist():
        if not re.fullmatch(r"classes\d*\.dex", n): z.writestr(zipfile.ZipInfo(n), a.read(n))
    hits = sum(b"Lcom/android/server/pm/Google;" in open(os.path.join(new, n), "rb").read() for n in d)
    assert hits == 2, "the answer is not connected"
P
"$A/zipalign" -f -p 4 "$work/services.jar" "$work/aligned.jar"; cat "$work/aligned.jar" > "$J"
# What was compiled for the old file is of no use now. Android compiles the new one on its first start.
find "${S:?}/framework/oat" -type f -name 'services.*' -print -delete
find "${S:?}/framework" -maxdepth 1 -type f -name 'services.jar.*' -print -delete
