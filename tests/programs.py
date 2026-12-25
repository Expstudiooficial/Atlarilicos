#!/usr/bin/env python3
"""A short look at Windows programs on the phone. Usage: tests/programs.py PICTURES HELLO.exe
Switches them on in Control, installs Wine through Code, opens a program and moves one of its buttons."""
import pathlib
import sys
EXE = sys.argv.pop(2)
exec(pathlib.Path(__file__).with_name("web.py").read_text().split("alive = ")[0])  # The same helpers.
A = "com.expstudio.atlarilic."; alive = sh("pidof system_server"); APP = A + "porthole"
if not alive or not screen(): raise SystemExit("Android does not run")
if "Welcome" in " ".join(x[0] for x in screen()) or find("Get started"):
  for t in ("Get started", "Next", "Next", "Next", "Next", "Go on without", "Next", "Next", "Next", "Go to my home"): tap(t, 14)
sh("input keyevent HOME"); time.sleep(2); adb("push", EXE, "/sdcard/Download/hello.exe")
def off(): sh(f"am start -n {APP}/.Main"); time.sleep(3); shot("off"); check(find("Open Control"), "it is not off at first"); tap("Open Control"); time.sleep(2)
step("off until switched on", off)
def on(): tap("Open Windows programs", scroll=False); time.sleep(2); check(sh("settings get global atlarilic_exe") == "1", "the switch did nothing"); shot("switch"); tap("Open PC Apps"); time.sleep(3)
step("the switch in Control", on)
def allow():
    for t in ("Allow", "Always"):
        if find(t): tap(t, scroll=False); time.sleep(2)
def setup():
    tap("Set it up", 14); time.sleep(3); shot("code asks"); allow(); tap("Install", scroll=False)
    for i in range(80):
        time.sleep(4); s = " ".join(x[0] for x in screen())
        if "Installed" in s or "language ready" in s or "languages ready" in s: print("     installed after", 4 * i, "s or a bit more"); break
    shot("installed"); sh(f"am start -n {APP}/.Main"); time.sleep(3); wait("No programs yet", 15)
step("Wine is installed through Code", setup)
def run():
    sh("content call --uri content://media --method scan_volume --arg external_primary"); i = re.search(r"_id=(\d+)", sh("content query --uri content://media/external/file --projection _id --where \"_display_name='hello.exe'\""))
    check(i, "the file is not in the media list"); sh(f"am start -a android.intent.action.VIEW -t application/vnd.microsoft.portable-executable -d content://media/external/file/{i[1]} --grant-read-uri-permission -n {APP}/.Main"); time.sleep(4); shot("asked"); allow(); shot("allowed")
    for k in range(24):
        time.sleep(3)
        if k % 5 == 4: shot(f"start {k}")
        if find("Let PC Apps"): allow()
        if ".Play" in top() and not find("Setting up") and not find("Opening") and not find("Starting"): break
    check(".Play" in top(), top()); time.sleep(3); shot("running")
    if find("Got it"): tap("Got it", scroll=False)
    sh("input tap 300 361"); time.sleep(3); shot("pressed")
step("a program opens", run)
def move(): tap("Menu", scroll=False); time.sleep(1); shot("menu"); tap("Arrange the buttons"); time.sleep(1); sh("input swipe 2200 890 1500 500 700"); shot("arrange"); tap("Done", scroll=False); check(".Play" in top(), top())
step("the buttons move", move)
def close(): tap("Menu", scroll=False); time.sleep(1); tap("Close the program"); time.sleep(3); check(".Play" not in top(), top()); shot("list")
step("closing it", close)
step("Android kept running", lambda: check(sh("pidof system_server") == alive, "it restarted"))
print("\n".join(x[:400] for x in adb("logcat", "-d").splitlines() if "PCApps" in x or "SecurityException" in x or " E AndroidRuntime" in x)[-6000:]); crash = adb("logcat", "-d", "-b", "crash"); print(crash[-5000:] if "com.expstudio" in crash else "no crash of our apps"); print("\n".join(sorted({re.sub(r"^.*?avc: |pid=\d+ |ino=\d+ |comm=\S+ ", "", x)[:260] for x in adb("logcat", "-d").splitlines() + sh("dmesg").splitlines() if "avc: " in x and ("forge" in x or "porthole" in x)})[:40]))
raise SystemExit(f"{len(bad)} things are wrong: {', '.join(bad)}" if bad else 0)
