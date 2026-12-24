#!/usr/bin/env python3
"""A short look at Aluminium and Files. Usage: tests/web.py PICTURES
Opens real websites, uses the menus, puts a piece of a website on the home screen, and walks through Files. Goes on after a mistake, so one run shows all of them."""
import html, os, re, subprocess, sys, tempfile, time
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True); shots = 0; bad = []; WEB, FILES = "com.expstudio.atlarilic.aluminium", "com.expstudio.atlarilic.harbor"
def adb(*a, t=60): return subprocess.run(["adb", *a], capture_output=True, timeout=t).stdout.decode(errors="replace").strip()
def sh(c, t=60): return adb("shell", c, t=t)
def shot(name):
    global shots; shots += 1
    with tempfile.TemporaryDirectory() as d:
        adb("emu", "screenrecord", "screenshot", d); time.sleep(.7)
        for x in os.listdir(d): os.replace(os.path.join(d, x), f"{OUT}/web-{shots:02d}-{name}.png")
def screen():
    for _ in range(5):
        r = []
        for m in re.finditer(r"<node [^>]*>", adb("exec-out", "uiautomator", "dump", "/dev/tty")):
            g = lambda k: html.unescape((re.search(k + r'="([^"]*)"', m.group(0)) or [0, ""])[1]); b = [int(x) for x in re.findall(r"\d+", g("bounds"))]
            for t in {g("text"), g("content-desc")} - {""}:
                if len(b) == 4 and b[3] > b[1]: r.append((t, (b[0] + b[2]) // 2, (b[1] + b[3]) // 2))
        if r: return r
        time.sleep(1)
    return []
def find(t):
    s = screen(); return next((x for x in s if x[0] == t), None) or next((x for x in s if x[0].startswith(t)), None)
def tap(t, tries=8, hold=False, scroll=True):
    for n in range(tries):
        if (h := find(t)) and h[2] < 2280: sh(f"input swipe {h[1]} {h[2]} {h[1]} {h[2]} 900" if hold else f"input tap {h[1]} {h[2]}"); time.sleep(1.3); return
        if n and scroll: sh("input swipe 540 1700 540 900 300")
        time.sleep(.8)
    raise RuntimeError(f"no '{t}'. On screen: {[x[0][:40] for x in screen()][:40]}")
def wait(t, secs=25):
    end = time.time() + secs
    while time.time() < end:
        if find(t): return
        time.sleep(1)
    raise RuntimeError(f"'{t}' did not come. On screen: {[x[0][:40] for x in screen()][:40]}")
def top(): return (re.search(r"topResumedActivity=ActivityRecord\{\S+ \S+ (\S+)", sh("dumpsys activity activities")) or [0, ""])[1]
def step(name, f):
    try: f(); print("ok  ", name, flush=True)
    except (RuntimeError, AssertionError) as e: bad.append(name); print("BAD ", name, "-", str(e)[:900], flush=True)
    except subprocess.TimeoutExpired: bad.append(name); print("BAD ", name, "- the phone did not answer", flush=True)
    shot(re.sub(r"\W+", "-", name.lower()))
def go(u): sh(f"am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d '{u}'"); time.sleep(3)
def check(c, t):
    if not c: raise RuntimeError(t)
alive = sh("pidof system_server")
if "Welcome" in " ".join(x[0] for x in screen()) or find("Get started"):
  for t in ("Get started", "Next", "Next", "Next", "Next", "Go on without", "Next", "Next", "Next", "Go to my home"): tap(t, 14)
sh("settings delete global overlay_display_devices; input keyevent HOME"); time.sleep(3); step("Aluminium is on the home screen", lambda: wait("Aluminium", 10))
def first(): tap("Aluminium"); wait("Search or type an address"); check(WEB in top(), top())
step("the first page opens", first)
def site(): go("https://example.com"); check(WEB in top(), top()); wait("Example Domain", 40)
step("a link opens in Aluminium", site)
def wiki(): go("https://en.wikipedia.org/wiki/Aluminium"); wait("Aluminium", 40); time.sleep(4)
step("a big page", wiki)
step("the menu", lambda: (tap("Menu", scroll=False), wait("Reading view", 8)))
step("reading view", lambda: (tap("Reading view"), time.sleep(3), check(WEB in top(), top()))); sh("input keyevent BACK"); time.sleep(1)
step("all tabs", lambda: (tap("Tabs", scroll=False), time.sleep(1), wait("Example Domain", 8))); sh("input keyevent BACK"); time.sleep(1)
def typed(): tap("Search or type", scroll=False) if find("Search or type") else tap("en.wikipedia.org", scroll=False); sh("input text heise.de"); time.sleep(1.5); shot("typing"); sh("input keyevent ENTER"); time.sleep(9); check(any("heise" in x[0].lower() for x in screen()), "the address does not show")
step("typing an address, with ads and a cookie question", typed)
def piece():
    go("https://en.wikipedia.org/wiki/Main_Page"); time.sleep(6); tap("Menu", scroll=False); tap("Put it on the home screen"); time.sleep(2); shot("frame"); tap("Put it on", scroll=False); wait("Add it", 12); shot("question"); tap("Add it", scroll=False); time.sleep(2); sh("input keyevent HOME"); time.sleep(2)
    end = time.time() + 60
    while find("Loading…") and time.time() < end: time.sleep(2)
    check(not find("Loading…") and not find("This page does not answer"), "the widget stays empty"); check(any("Wikipedia" in x[0] for x in screen()), "no picture of the page")
step("a piece of a website on the home screen", piece)
def app(): go("https://en.m.wikipedia.org/wiki/Rust"); time.sleep(5); tap("Menu", scroll=False); tap("Turn it into an app"); time.sleep(2); tap("Put it on the home screen", scroll=False); wait("Add it", 12); shot("app-question"); tap("Add it", scroll=False); time.sleep(1); sh("input keyevent HOME"); time.sleep(2); wait("Rust", 8)
step("a website as an app", app)
HOME = "com.expstudio.atlarilic.shore"
def maker(): return "com.expstudio.maker" in sh("pm list packages --user 0 com.expstudio.maker")
def remove(): check(maker(), "Maker was not there"); tap("Maker", hold=True, scroll=False); tap("Uninstall"); tap("Remove", scroll=False); time.sleep(4); check(not maker(), "Maker is still there"); check(not find("Maker"), "its icon is still there")
step("Maker can be removed", remove)
def again(): sh(f"am start -n {HOME}/.Helm"); time.sleep(3); tap("Bring Maker back", 14); time.sleep(4); check(maker(), "Maker did not come back")
step("and brought back", again); sh("input keyevent HOME"); time.sleep(1)
def private(): sh(f"am start -n {WEB}/.Main"); time.sleep(2); tap("Menu", scroll=False); tap("New private tab"); time.sleep(4); check("Private" in top(), top())
step("private tabs", private); sh("input keyevent HOME"); time.sleep(1)
def options(): sh(f"am start -n {WEB}/.Main"); time.sleep(2); tap("Menu", scroll=False); tap("Options"); time.sleep(2); check("Shelves" in top(), top())
step("options", options); sh("input keyevent HOME"); time.sleep(1)
# Files, with something in it to look at.
sh("cd /sdcard && mkdir -p Download/Trip/Day1 Download/Trip/Day2 Documents && for i in 1 2 3 4 5 6 7 8; do echo hello $i > Download/note$i.txt; done; echo x > Download/Trip/a.txt; screencap -p Download/picture.png; echo a,b > Documents/table.csv")
def files(): sh(f"am start -n {FILES}/.Main --es dir /sdcard/Download"); wait("note1.txt", 20)
step("Files shows a folder", files)
def side(): tap("Menu of places", scroll=False); wait("This phone", 6)
step("the list of places", side); sh("input keyevent BACK"); time.sleep(1)
step("selecting and the command bar", lambda: (tap("note2.txt", hold=True, scroll=False), wait("1 selected", 6), tap("Copy", scroll=False)))
step("into a folder and paste", lambda: (tap("Trip", scroll=False), wait("Day1", 8), tap("Paste", scroll=False), wait("note2.txt", 12)))
step("undo", lambda: (tap("More", scroll=False), tap("Undo"), time.sleep(3), check(not find("note2.txt"), "it is still there")))
step("a new tab", lambda: (tap("More", scroll=False), tap("New tab"), time.sleep(2)))
def wide(): sh("wm size 2340x1080; wm density 200"); time.sleep(4); sh(f"am start -n {FILES}/.Main --es dir /sdcard/Download"); time.sleep(4); check("harbor" in top(), top())
step("Files on a wide screen", wide)
step("a file with its preview", lambda: (tap("picture.png", hold=True, scroll=False), time.sleep(2)))
sh("wm size reset; wm density reset"); time.sleep(3)
step("Android kept running", lambda: check(sh("pidof system_server") == alive, "it restarted"))
crash = adb("logcat", "-d", "-b", "crash"); print(crash[-6000:] if "com.expstudio" in crash else "no crash of our apps"); print("\n".join(x for x in adb("logcat", "-d").splitlines() if "avc: " in x and "expstudio" in x)[-2500:])
if "com.expstudio" in crash: bad.append("a crash")
raise SystemExit(f"{len(bad)} things are wrong: {', '.join(bad)}" if bad else 0)
