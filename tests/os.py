#!/usr/bin/env python3
"""Uses Atlarilic OS like a person on a phone that adb can reach. Usage: tests/os.py PICTURES [package ...]
Goes through first start, installs apps from the checklist for real, and looks whether they arrived."""
import html, os, re, subprocess, sys, tempfile, time
OUT, WANT = sys.argv[1], sys.argv[2:] or ["org.fossify.notes", "net.thunderbird.android", "org.mozilla.fennec_fdroid", "com.aurora.store"]
SPOILED = os.environ.get("SPOILED")  # An app whose key in the list was made wrong on purpose. It must not get in.
os.makedirs(OUT, exist_ok=True); shots = 0; REEF = "com.expstudio.atlarilic.reef"

def adb(*a, t=60): return subprocess.run(["adb", *a], capture_output=True, timeout=t).stdout
def sh(c, t=60): return adb("shell", c, t=t).decode(errors="replace").strip()
def shot(name):
    # The emulator takes the picture itself: on some of them the phone's own tool stops with an error.
    global shots; shots += 1; to = f"{OUT}/{shots:02d}-{name}.png"
    with tempfile.TemporaryDirectory() as d:
        adb("emu", "screenrecord", "screenshot", d); time.sleep(.5); got = [os.path.join(d, x) for x in os.listdir(d)]
        b = open(got[0], "rb").read() if got else adb("exec-out", "screencap", "-p")
    if b[:4] == b"\x89PNG": open(to, "wb").write(b)
def screen():
    for _ in range(6):
        s = adb("exec-out", "uiautomator", "dump", "/dev/tty").decode(errors="replace"); r = []
        for m in re.finditer(r"<node [^>]*>", s):
            g = lambda k: html.unescape((re.search(k + r'="([^"]*)"', m.group(0)) or [0, ""])[1]); t = g("text") or g("content-desc"); b = [int(x) for x in re.findall(r"\d+", g("bounds"))]
            if t and len(b) == 4: r.append((t, (b[0] + b[2]) // 2, (b[1] + b[3]) // 2, b[3] - b[1]))
        if r: return r
        time.sleep(1)
    return []
def find(text, exact=False):
    hits = [x for x in screen() if (x[0] == text if exact else text.lower() in x[0].lower()) and x[3] > 0]
    return hits[0] if hits else None
def wait(text, secs=30):
    end = time.time() + secs
    while time.time() < end:
        if (h := find(text)): return h
        time.sleep(1)
    shot("missing"); raise SystemExit(f"FAILED: '{text}' did not appear. On screen: {[x[0] for x in screen()]}")
def swipe(up=True): a, b = (1650, 750) if up else (750, 1650); sh(f"input swipe 540 {a} 540 {b} 350"); time.sleep(.8)
def tap(text, exact=False):
    for k in range(14):
        h = find(text, exact)
        if h and h[2] < 2180: sh(f"input tap {h[1]} {h[2]}"); time.sleep(1.2); return
        swipe()
    shot("missing"); raise SystemExit(f"FAILED: nothing to tap named '{text}'. On screen: {[x[0] for x in screen()]}")
def ok(t): print("ok  ", t, flush=True)
def need(c, t): 
    if not c: shot("wrong"); raise SystemExit("FAILED: " + t)
    ok(t)

alive = sh("pidof system_server")
wait("Get started", 120); shot("hello"); time.sleep(6)
for k in range(4):  # Right after the start, while every app wakes up, a touch can get lost.
    if find("Get started", True): tap("Get started", True); time.sleep(2)
wait("Go online"); need(find("You are online"), "first start sees the internet"); shot("internet"); tap("Next", True)
wait("Choose a look"); shot("look"); tap("Next", True)
wait("Easy to read"); tap("Large text", True); time.sleep(4); need(sh("settings get system font_scale").startswith("1.15"), "text size changes"); need(find("Easy to read"), "first start stays where it was after a change"); shot("read"); tap("Normal text", True); time.sleep(3); tap("Next", True)
wait("How much fits"); shot("home"); tap("Next", True)
wait("Google services?"); shot("google"); tap("Next", True)
wait("Get your apps"); shot("apps"); tap("Open the checklist"); wait("Good to have"); time.sleep(1); shot("checklist")
# Only the wanted ones: the list remembers what was ticked, so the ticks are read from the switches.
names = {l.split("\t")[1]: l.rstrip("\n").split("\t") for l in open(os.path.join(os.path.dirname(__file__), "../android/reef/src/main/assets/apps.tsv")) if l[0] != "#"}
want = WANT + ([SPOILED] if SPOILED else [])
for p, x in names.items():
    if (x[4] == "yes") != (p in want) and x[6] != "arm": tap(x[2], True)
while not find("Install what I ticked"): swipe()
shot("ticked"); tap("Install what I ticked")
if find("You are not on Wi-Fi"): shot("costs"); tap("Download now", True); ok("asks before it uses mobile data")
wait("Websites as apps"); for_sites = ["Gmail", "YouTube"]
for s in for_sites: tap(s, True)
shot("sites"); tap("Next", True)
wait("Keep others out"); shot("safe"); tap("Next", True)
wait("Finishing touches"); shot("finish"); tap("Next", True)
wait("You're set"); shot("end"); tap("Go to my home screen"); time.sleep(4); shot("home-screen"); need(find("Gmail") and find("YouTube"), "websites sit on the home screen")
last = time.time(); left = set(WANT)
while left and time.time() < last + 240:  # Stops when nothing new came for four minutes.
    now = {p for p in WANT if not sh(f"pm path {p}")}; last = time.time() if now != left else last; left = now; time.sleep(3)
sh(f"am start -n {REEF}/.Picks"); time.sleep(4); shot("arrived")
if left: print("The list says:", [x[0] for x in screen()], "\nNetwork:", sh("dumpsys connectivity | grep -m2 'NetworkAgentInfo{'")[:900])
need(not left, "all wanted apps arrived: " + ", ".join(names[p][2] for p in WANT) + (f". Missing: {left}" if left else ""))
for p in WANT: need(f"installerPackageName={REEF}" in sh(f"dumpsys package {p}"), f"{names[p][2]} came through Antivirus")
if SPOILED:
    for _ in range(40):
        if "signature does not match" in str(screen()): break
        swipe()
    shot("refused"); need(not sh(f"pm path {SPOILED}") and "signature does not match" in str(screen()), "an app with a wrong signature is refused")
need(not sh("run-as nobody true 2>/dev/null; ls /data/data/%s/cache/shop 2>/dev/null" % REEF), "nothing is left over")
# The store itself: search, a page with pictures, and an app from the big list.
sh("input keyevent HOME"); sh(f"am start -n {REEF}/.Starter"); wait("apps", 20); time.sleep(4); shot("atlarium"); tap("Search "); sh("input text antimine"); wait("Minesweeper", 15); wait("Through Aurora Store", 15); ok("the search offers Google Play too"); shot("search"); sh("input keyevent BACK"); time.sleep(1)
# BACK closes the keyboard, but when the keyboard was already down it empties the search. Then search again.
if not find("Minesweeper"): tap("Search "); sh("input text antimine"); wait("Minesweeper", 15)
tap("Minesweeper"); wait("Install", 15); time.sleep(5); shot("app-page"); tap("Install", True); time.sleep(2)
if find("You are not on Wi-Fi"): tap("Download now", True)
for _ in range(40):
    if find("Uninstall", True): break
    time.sleep(3)
need(sh("pm list packages dev.lucanlm.antimine"), "an app from the big list installs"); shot("installed")
sh("am start -a android.intent.action.VIEW -d 'market://details?id=com.whatsapp' com.expstudio.atlarilic.reef"); time.sleep(8); shot("play-link"); need("com.aurora.store" in sh("dumpsys activity activities | grep -m1 topResumedActivity"), "links to Google Play open in Aurora Store")
# Google's services: there, running, and accepted by apps. Their own page says so.
need("com.google.android.gms" in sh("pm list packages -s") and "com.android.vending" in sh("pm list packages -s"), "Google services are part of the system")
sh("am start -n com.google.android.gms/org.microg.gms.ui.SettingsActivity"); time.sleep(6); shot("microg"); tap("Self-Check"); time.sleep(4); shot("self-check")
ui = adb("exec-out", "uiautomator", "dump", "/dev/tty").decode(errors="replace"); marks = []
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?checkable="(true|false)" checked="(true|false)"', ui): marks.append((html.unescape(m[1]), m[2], m[3]))
print("microG says:", [x for x in marks if x[0] or x[1] == "true"]); print("its services:", sh("dumpsys package com.google.android.gms | grep -c 'granted=true'"), "permissions granted")
def steady(t): need(sh("pidof system_server") == alive, "Android kept running while " + t)
steady("the apps came in")
for k in range(3):
    for a in ("reef/.Starter", "harbor/.Main", "shore/.Helm", "tide/.Main"): sh(f"am start -n com.expstudio.atlarilic.{a}"); time.sleep(1.5); sh("input keyevent HOME"); time.sleep(1)
steady("apps were opened and closed twelve times")
sh("input keyevent HOME"); time.sleep(2); tap("YouTube", True); time.sleep(9); shot("website"); need("atlarilic.shore" not in sh("dumpsys activity activities | grep -m1 topResumedActivity"), "a website opens in the browser")
need("aluminium" in sh("dumpsys activity activities | grep -m1 topResumedActivity"), "websites from the home screen get a window of their own in Aluminium")
steady("a website was open")
# The water look: the panel that opens over everything, its switches, and the small tools.
def panel(): sh("input keyevent HOME"); sh("am start -n com.expstudio.atlarilic.shore/.Helm"); time.sleep(2); tap("Water panel", True); wait("Brightness", 10)
panel(); shot("water-panel"); tap("Dark", True); time.sleep(2); shot("water-dark"); tap("Dark", True); time.sleep(2); tap("Vibrate", True); time.sleep(3); need("VIBRATE" in sh("dumpsys audio | grep -m1 'mode (internal)'").upper(), "a switch in the water panel works"); tap("Vibrate", True)
tap("Airplane", True); time.sleep(4); need(sh("settings get global airplane_mode_on") == "1", "airplane mode goes on without Android's settings"); tap("Airplane", True); time.sleep(4); need(sh("settings get global airplane_mode_on") == "0", "and off again")
sh("input swipe 150 800 150 620 250"); time.sleep(1); shot("water-slider"); tap("Timer", True); wait("Minutes", 10); tap("Start", True); time.sleep(2); shot("water-timer"); tap("Stop", True)
panel(); tap("Level", True); time.sleep(2); shot("water-level"); sh("am start -n com.expstudio.atlarilic.shore/.Helm"); tap("Looks and home screen"); tap("Water", True); time.sleep(1); shot("water-options")
crash = adb("logcat", "-d", "-b", "crash").decode(errors="replace"); need("com.expstudio" not in crash, "no crash of our apps" + ("" if "com.expstudio" not in crash else ":\n" + crash[-3000:]))
print("All good.")
