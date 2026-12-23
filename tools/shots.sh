#!/bin/bash
# Opens apps on a connected phone or emulator and saves a picture of each. Usage: tools/shots.sh OUT app/.Activity...
A=${ADB:-adb}; out=$1; shift
for x in "$@"; do n=$(echo "$x" | tr -c 'a-zA-Z\n' _)
  timeout 20 "$A" shell am start -n "com.expstudio.atlarilic.$x" >/dev/null; sleep "${WAIT:-8}"; timeout 30 "$A" exec-out screencap -p > "$out/$n.png"
done
"$A" logcat -d -b crash | grep -A14 'expstudio' | head -60
