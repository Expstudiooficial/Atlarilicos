#!/usr/bin/env python3
"""Atlarilic's apps on an ordinary Android, as in a virtual phone. Usage: tests/vm.py PICTURES TRY.apk
Installs them like a person would, makes ours the home screen and opens every app."""
import pathlib, sys
APK = sys.argv.pop(2)
exec(pathlib.Path(__file__).with_name("web.py").read_text().split("alive = ")[0])  # The same helpers.
A = "com.expstudio.atlarilic."; ids = "shore reef harbor aluminium tide planner people shutter fathom beacon".split()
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
step("everything installs", put)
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
def water():
    sh(f"settings put secure enabled_accessibility_services {A}shore/{A}shore.Hands; settings put secure accessibility_enabled 1; input keyevent HOME"); time.sleep(3); sh("logcat -b crash -c")
    def panel(): tap("Open the side panel", scroll=False); tap("Water panel", scroll=False); wait("Brightness", 10)
    panel(); shot("water panel"); tap("Dark", scroll=False); sh("input swipe 120 700 120 520 250"); time.sleep(.3); shot("water moves"); time.sleep(2); sh("input keyevent BACK"); time.sleep(1); shot("home dark")
    panel(); tap("Dark", scroll=False); tap("Timer", scroll=False); wait("Minutes", 10); shot("timer"); tap("Start"); time.sleep(2); shot("timer runs"); tap("Stop"); sh("input keyevent HOME"); time.sleep(1); panel(); tap("Level", scroll=False); time.sleep(2); shot("level")
    sh(f"am start -n {A}shore/.Helm"); tap("Looks and home screen"); tap("Water"); time.sleep(1); shot("water options"); crash = sh("logcat -d -b crash"); check("com.expstudio" not in crash, crash[:1500])
step("the water look", water)
raise SystemExit(f"{len(bad)} things are wrong: {', '.join(bad)}" if bad else 0)
