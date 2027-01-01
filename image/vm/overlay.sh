#!/bin/bash
# overlay.sh OUT.apk: the settings a virtual machine starts with. No lock screen and no moving windows, because every picture costs the processor there. Our Antivirus keeps checking new apps.
set -euo pipefail; out=$(realpath -m "$1"); T=$(ls -d "${ANDROID_HOME:?}"/build-tools/* | sort -V | tail -1); J=$(ls "$ANDROID_HOME"/platforms/android-*/android.jar | sort -V | tail -1); w=$(mktemp -d); mkdir -p "$w/res/values"
cat > "$w/AndroidManifest.xml" <<'F'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.expstudio.atlarilic.vm"><uses-sdk android:minSdkVersion="34" android:targetSdkVersion="35"/><application android:hasCode="false"/>
<overlay android:targetPackage="com.android.providers.settings" android:isStatic="true" android:priority="5"/></manifest>
F
cat > "$w/res/values/v.xml" <<'F'
<resources><bool name="def_lockscreen_disabled">true</bool><bool name="def_stay_on_while_plugged_in">true</bool><bool name="def_package_verifier_enable">true</bool><bool name="def_install_non_market_apps">false</bool>
<fraction name="def_window_animation_scale">0%</fraction><fraction name="def_window_transition_scale">0%</fraction></resources>
F
"$T/aapt2" compile --dir "$w/res" -o "$w/r.zip"; "$T/aapt2" link --no-resource-removal -I "$J" --manifest "$w/AndroidManifest.xml" -o "$w/a.apk" "$w/r.zip"
# The key is made here and thrown away. Nobody needs it again: this small file never gets updates.
keytool -genkeypair -keystore "$w/k" -storepass once-only -keypass once-only -alias k -keyalg RSA -keysize 2048 -dname CN=vm -validity 9000 2>/dev/null
"$T/zipalign" -f 4 "$w/a.apk" "$w/b.apk"; "$T/apksigner" sign --ks "$w/k" --ks-pass pass:once-only --out "$out" "$w/b.apk"; rm -r "${w:?}"; rm -f "$out.idsig"
