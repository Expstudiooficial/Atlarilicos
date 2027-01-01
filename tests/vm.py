#!/usr/bin/env python3
"""Atlarilic's apps on an ordinary Android, as in a virtual phone. Usage: tests/vm.py PICTURES TRY.apk
Installs them like a person would, makes ours the home screen and opens every app."""
import pathlib, sys
APK = sys.argv.pop(2)
exec(pathlib.Path(__file__).with_name("web.py").read_text().split("alive = ")[0])  # The same helpers.
A = "com.expstudio.atlarilic."; ids = "shore reef harbor aluminium tide planner people shutter fathom beacon calls texts".split()
def has(i): return sh(f"pm path {A}{i}").startswith("package:")
def any_of(*t):
    s = screen(); return next((x for w in t for x in s if x[0].upper() == w), None)
def put():
    print("    ", adb("install", "-g", APK, t=120)[-60:]); sh(f"appops set {A}trial REQUEST_INSTALL_PACKAGES allow"); sh(f"monkey -p {A}trial -c android.intent.category.LAUNCHER 1"); wait("Install everything"); shot("try"); tap("Install everything")
    for _ in range(90):
        if all(map(has, ids)): break
        if b := any_of("INSTALL", "CONTINUE", "UPDATE"): sh(f"input tap {b[1]} {b[2]}")
        time.sleep(1)
    check(all(map(has, ids)), "missing: " + " ".join(i for i in ids if not has(i))); wait("Make it the home screen", 20)
def put_or_say():
    sh("logcat -b crash -c")
    try: put()
    except RuntimeError as e: raise RuntimeError(str(e)[:150] + "\n" + sh("logcat -d -b crash")[:2500])
step("everything installs", put_or_say)
def home():
    sh(f"cmd package set-home-activity {A}shore/.Home; input keyevent HOME"); time.sleep(5); shot("home first")
    for t in ("Get started", "Next", "Next", "Next", "Next", "Go on without", "Next", "Next", "Next", "Go to my home"):
        try: tap(t, 6)
        except RuntimeError as e: print("     setup:", str(e)[:300])
    sh("input keyevent HOME"); time.sleep(3); check(A + "shore/.Home" in sh("dumpsys activity activities"), "our home screen is not there"); wait("Atlarium", 10)
step("our home screen", home)
def store(): tap("Atlarium", scroll=False); wait("Google Play", 15); wait("Good to have", 10)
step("the Store", store)
def opened(i, text=None):
    sh("logcat -b crash -c; input keyevent HOME"); sh(f"monkey -p {A}{i} -c android.intent.category.LAUNCHER 1"); time.sleep(5); crash = sh("logcat -d -b crash")
    check("com.expstudio" not in crash, crash[:800]); check(sh(f"pidof {A}{i}"), "it is not running"); check(screen(), "an empty screen")
for i in ids: step("opens " + i, lambda: opened(i))
# The water look: the panel with its switches, a slider page, and the small tools.
# uiautomator cuts off accessibility services, so the panel is opened from Control here.
def panel():
    sh(f"am start -f 0x14008000 -n {A}shore/.Helm"); time.sleep(2); tap("Water panel")
    try: wait("Brightness", 30)
    except RuntimeError as e: raise RuntimeError(str(e)[:200] + "\n" + sh("logcat -d -b crash")[:2500])
def water():
    sh("logcat -b crash -c")
    panel(); shot("water panel"); tap("Dark", scroll=False); sh("input swipe 120 700 120 520 250"); time.sleep(.3); shot("water moves"); time.sleep(2); shot("panel dark"); sh("input keyevent BACK"); time.sleep(2); shot("home dark")
    panel(); tap("Dark", scroll=False); tap("Timer", scroll=False); wait("Minutes", 10); shot("timer"); tap("Start"); time.sleep(2); shot("timer runs"); tap("Stop"); sh("input keyevent HOME"); time.sleep(1); panel(); tap("Level", scroll=False); time.sleep(2); shot("level")
    sh(f"am start -f 0x14008000 -n {A}shore/.Helm"); time.sleep(2); tap("Looks and home screen"); tap("Water"); time.sleep(1); shot("water options"); crash = sh("logcat -d -b crash"); check("com.expstudio" not in crash, crash[:1500])
step("the water look", water)
# What needs our system elsewhere works here too, after one yes each.
def here():
    sh("logcat -b crash -c"); sh(f"appops set {A}shore WRITE_SETTINGS allow; settings put system screen_brightness_mode 1; settings put system screen_brightness 200"); sh(f"am start -f 0x14008000 -n {A}shore/.Helm --es page allow"); wait("Quick settings", 10); shot("allowed"); panel(); b = find("Brightness"); sh(f"input swipe {b[1]} {b[2]} {b[1]} {b[2] + 170} 400"); time.sleep(1); now = sh("settings get system screen_brightness"); check(now.strip() not in ("200", "null"), "the brightness stayed at " + now); print("     brightness", now, sh("settings get system screen_brightness_mode"))
    tap("Turning", scroll=False); time.sleep(1); sh("input keyevent BACK")
    sh(f"settings put secure enabled_accessibility_services {A}shore/{A}shore.Hands; settings put secure accessibility_enabled 1"); time.sleep(4); shot("side handle"); check("Atlarilic" in sh("dumpsys accessibility") or "Hands" in sh("dumpsys accessibility"), "gestures did not start")
    check("com.expstudio" not in sh("logcat -d -b crash"), sh("logcat -d -b crash")[:1500])
# Pulling down at the top right opens our panel with the messages in it, in any app. uiautomator would switch the service off, so the window list answers.
def pull():
    sh(f"am force-stop {A}shore; cmd notification allow_listener {A}shore/{A}shore.Badges; settings put secure enabled_accessibility_services {A}shore/{A}shore.Hands; settings put secure accessibility_enabled 1"); time.sleep(3)
    sh(f"am start -f 0x14008000 -n {A}shore/.Helm --es page allow"); wait("Quick settings", 10); shot("take over"); tap("Quick settings"); time.sleep(1)
    sh(f"settings put secure enabled_accessibility_services ''; settings put secure enabled_accessibility_services {A}shore/{A}shore.Hands; settings put secure accessibility_enabled 1; cmd notification post -t Grandma one 'Dinner at seven?'; am start -a android.settings.SETTINGS -p com.android.settings"); time.sleep(6)
    w = int(re.search(r"(\d+)x", sh("wm size").split(":")[-1])[1]); sh(f"input swipe {w * 3 // 4} 8 {w * 3 // 4} 700 250"); time.sleep(3); shot("pulled down"); got = sh("dumpsys window windows")
    i = got.find("Pull for the water panel"); print("    ", re.sub(r"\s+", " ", got[i:i + 900]))
    check("Pull for the water panel" in got, "no strip at the top"); check(re.search(r"Window #\d+ Window\{\S+ \S+ Water panel\}", got), "the panel did not open")
    size = re.search(r"Water panel\}.*?Requested w=(\d+) h=(\d+)", got, re.S); print("     panel", size and size.groups()); hi = int(re.search(r"x(\d+)", sh("wm size").split(":")[-1])[1])
    for n in range(4):  # Pushing up ends at the end of the panel, and the next push takes it away.
        sh(f"input swipe {w // 2} {hi * 7 // 10} {w // 2} {hi * 3 // 10} 300"); time.sleep(2); shot(f"pushed up {n + 1}"); there = re.search(r"Window\{\S+ \S+ Water panel\}", sh("dumpsys window windows"))
        if not there: break
    check(not there, "pushing up does not close the panel")
    sh(f"input swipe {w * 3 // 4} 8 {w * 3 // 4} 700 250"); time.sleep(2); check(re.search(r"Window\{\S+ \S+ Water panel\}", sh("dumpsys window windows")), "it does not open again"); sh("input keyevent HOME"); time.sleep(2); shot("home pressed"); check(not re.search(r"Window\{\S+ \S+ Water panel\}", sh("dumpsys window windows")), "the home button leaves the panel open"); sh("am start -a android.settings.SETTINGS"); time.sleep(2)
    sh(f"input swipe {w // 5} 8 {w // 5} 900 250"); time.sleep(2); shot("Android's own on the left"); sh("input keyevent BACK")
    check("com.expstudio" not in sh("logcat -d -b crash"), sh("logcat -d -b crash")[:1500])
step("brightness and the rest on any Android", here)
step("the panel in place of quick settings", pull)
raise SystemExit(f"{len(bad)} things are wrong: {', '.join(bad)}" if bad else 0)
