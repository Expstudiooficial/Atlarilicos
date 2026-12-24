#!/usr/bin/env python3
"""A short look at computer mode, on a phone that was started with androidboot.atlarilic=PORT.WORD. Usage: tests/desk.py PICTURES PORT WORD
Stands in for the program on the PC: tells the phone to become a computer and back, then plugs in a second screen."""
import json, os, re, socket, subprocess, sys, tempfile, threading, time
OUT, PORT, WORD = sys.argv[1], int(sys.argv[2]), sys.argv[3]; os.makedirs(OUT, exist_ok=True); shots = 0; on, n, bell = False, 1, threading.Condition()
def adb(*a, t=60): return subprocess.run(["adb", *a], capture_output=True, timeout=t).stdout.decode(errors="replace").strip()
def sh(c, t=60): return adb("shell", c, t=t)
def shot(name, screen=0):
    global shots; shots += 1
    with tempfile.TemporaryDirectory() as d:
        adb("emu", "screenrecord", "screenshot", *(["--display", str(screen)] if screen else []), d); time.sleep(.7)
        for x in os.listdir(d): os.replace(os.path.join(d, x), f"{OUT}/desk-{shots:02d}-{name}.png")
bad = []; fits = []
def look(c, t): print("ok  " if c else "BAD ", t, flush=True); None if c else bad.append(t)
def until(f, secs=25):
    end = time.time() + secs
    while time.time() < end:
        if f(): return True
        time.sleep(1)
    return False
def news(c):
    global on, n
    try:
        w, q = c.makefile().readline().strip().split(" ", 1)
        if w != WORD: return
        if q.startswith("wait"):
            with bell: bell.wait_for(lambda: n != int(q[5:]), 40); a = {"state": "news", "on": on, "n": n, "shape": 16 / 9 if on else 0}
        elif q.startswith("fits"): fits.append(q[5:]); a = {"state": "done", "fits": True}
        elif q.startswith("desk"): turn(q == "desk on"); a = {"state": "done"}
        else: a = {"state": "idle"}
        c.sendall((json.dumps(a) + "\n").encode())
    except (OSError, ValueError): pass
    finally: c.close()
def turn(yes):
    global on, n
    with bell:
        if on != yes: on, n = yes, n + 1; bell.notify_all()
    for _ in range(4):
        x, y = [float(v) for v in re.search(r"= ([-\d.e]+):([-\d.e]+)", adb("emu", "sensor", "get", "acceleration")).groups()]
        if (x < -7) if yes else (y > 7): break
        adb("emu", "rotate"); time.sleep(.9)
s = socket.create_server(("127.0.0.1", PORT)); threading.Thread(target=lambda: [threading.Thread(target=news, args=(s.accept()[0],), daemon=True).start() for _ in iter(int, 1)], daemon=True).start()
def top(d=0): m = re.search(rf"Display #{d} .*?topResumedActivity=ActivityRecord\{{\S+ \S+ (\S+)", sh("dumpsys activity activities"), re.S); return m.group(1) if m else ""
def bars(): return len(set(re.findall(r"Window\{(\w+) u0 Atlarilic taskbar\}", sh("dumpsys window windows"))))
def tap(t):
    for _ in range(12):
        d = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        for m in re.finditer(r"<node [^>]*>", d):
            g = lambda k: (re.search(k + r'="([^"]*)"', m.group(0)) or [0, ""])[1]
            if (g("text") or g("content-desc")).startswith(t):
                x = [int(v) for v in re.findall(r"\d+", g("bounds"))]
                if x[3] - x[1] > 20 and (x[1] + x[3]) // 2 < 2180: sh(f"input tap {(x[0]+x[2])//2} {(x[1]+x[3])//2}"); time.sleep(1.2); return
        if "<node" in d: sh("input swipe 540 1650 540 750 350")
        time.sleep(.8)
    shot("stuck"); raise SystemExit(f"FAILED: no '{t}'")
alive = sh("pidof system_server"); size = sh("wm density")
for t in ("Get started", "Next", "Next", "Next", "Next", "Go on without", "Next", "Next", "Next", "Go to my home"): tap(t)
until(lambda: ".Home" in top(), 15); shot("phone")
# Many people switch turning off, and computer mode has to work all the same.
sh("settings put system accelerometer_rotation 0"); time.sleep(1)
turn(True); look(until(lambda: ".Desk" in top()), "the phone becomes a computer"); look(until(lambda: bars() == 1, 10), "it has one taskbar"); look("240" in sh("wm density"), "things get smaller"); look(until(lambda: re.search(r"mCurrentRotation=ROTATION_(90|270)|rotation=[13]\b", sh("dumpsys window displays")), 5), "it lies on its side"); look("1080x1920" in sh("wm size") and bool(until(lambda: fits, 10)), "the desktop has the shape of the monitor"); time.sleep(3); shot("computer")
sh("input tap 51 1038"); time.sleep(3); shot("start-menu"); sh("input text files"); time.sleep(2); shot("search"); sh("input keyevent ENTER"); look(until(lambda: "harbor" in top(), 15), "the start menu opens Files"); time.sleep(3); shot("files")
look("mode=freeform" in sh("dumpsys activity activities | grep 'Task{.*harbor'"), "Files is in a window"); sh("input keyevent HOME"); look(until(lambda: ".Desk" in top(), 10), "Home leads to the desktop"); look(bars() == 1, "still one taskbar"); shot("home-key")
turn(False); look(until(lambda: ".Home" in top()), "it becomes a phone again"); look(until(lambda: bars() == 0, 10), "the taskbar is gone"); look(until(lambda: sh("wm density") == size, 10), "things have their old size"); look(until(lambda: "Override" not in sh("wm size"), 5), "the screen has its old shape"); look(sh("settings get system accelerometer_rotation") == "0", "turning is off, as before"); time.sleep(2); shot("phone-again")
sh("settings put global overlay_display_devices 1920x1080/160,should_show_system_decorations"); ids = lambda: [int(x) for x in re.findall(r"Display #(\d+) ", sh("dumpsys activity activities"))]
look(until(lambda: any(".Desk" in top(d) for d in ids() if d)), "a second screen gets the desktop"); print("     screens:", {d: top(d) for d in ids()}); look(until(lambda: bars() == 1, 10), "with a taskbar"); time.sleep(3); shot("phone-with-second-screen")
look(sh("pidof system_server") == alive, "Android kept running"); crash = adb("logcat", "-d", "-b", "crash"); look("com.expstudio" not in crash, "no crash of our apps"); print(crash[-3500:] if "com.expstudio" in crash else "")
raise SystemExit(f"{len(bad)} things are wrong" if bad else 0)
