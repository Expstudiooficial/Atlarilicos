#!/usr/bin/env python3
"""Atla with a pretend AI on this computer, so nothing costs money. Usage: tests/atla.py PICTURES [eyes]
The pretend AI opens Planner, types, scrolls, asks before something important, and ends. "eyes" is for Androids that are not Atlarilic OS."""
import http.server, json, pathlib, sys, threading
EYES = "eyes" in sys.argv[2:]
exec(pathlib.Path(__file__).with_name("web.py").read_text().split("alive = ")[0])  # The same helpers.
A = "com.expstudio.atlarilic."; APP = A + "fathom"; talk = []; done = threading.Event(); faults = []
def last(m):  # Newest words of the phone, and how many pictures came with them.
    t, n = "", 0
    for x in reversed(m):
        if x["role"] == "assistant": break
        c = x["content"]; c = [{"type": "text", "text": c}] if isinstance(c, str) else c
        t = "\n".join(p["text"] for p in c if p["type"] == "text") + "\n" + t; n += sum(p["type"] == "image_url" for p in c)
    return t, n
def num(t, kind, name=""): m = re.search(rf'\[(\d+)\] {kind}[^\n]*{name}', t); return int(m[1]) if m else None
SDK = int(sh("getprop ro.build.version.sdk")); SEES = SDK >= 30  # Older Androids give nobody a picture of the screen.
def need(c, t):
    if not c: faults.append(t)
def play():  # Each yield is one thing the AI does. It gets back what the phone said.
    t, n = yield
    need(n >= 1 or not SEES, "no picture with the question"); need("Open Planner" in t, "the question did not arrive")
    t, n = yield "open_app", {"name": "Planner"}
    need("planner]" in t, "Planner is not open"); need(n >= 1 or not SEES, "no picture of Planner")
    k = num(t, "button", "To do") or num(t, "text", "To do"); need(k, "no To do: " + t[:1500])
    t, n = yield "tap", {"number": k or 1}
    if not num(t, "field"): t, n = yield "wait", {"seconds": 1}
    k = num(t, "field"); need(k, "no field: " + t[:1500])
    t, n = yield "type", {"text": "Atla was here", "number": k or 1}
    need("Atla was here" in t, "the text is not in the field: " + t[:1500]); threading.Thread(target=shot, args=("typed",)).start()
    t, n = yield "watch", {"seconds": 2}
    need(not SEES or n >= (2 if not EYES else 1), f"only {n} pictures of the film")
    t, n = yield "key", {"name": "home"}
    need("planner]" not in t, "home did not work")
    t, n = yield "auto_scroll", {"minutes": .1, "every": 2, "direction": "down"}
    need("crolled" in t, "no scrolling: " + t[:300])
    t, n = yield "key", {"name": "home"}
    threading.Timer(4, yes).start(); t, n = yield "tap", {"x": 500, "y": 300, "important": True}
    need("did not" not in t and "said no" not in t, "the yes did not arrive: " + t[:400])
    t, n = yield "close_app", {"name": "Planner"}
    yield None, "All done, boss. Planner is closed again."
def yes():
    shot("asks first"); w, h = map(int, re.search(r"(\d+)x(\d+)", sh("wm size").split(":")[-1]).groups()); d = int(re.findall(r"\d+", sh("wm density"))[-1]) / 160
    sh(f"input tap {w * 3 // 4} {int(h - (84 if EYES else 136) * d)}")
game = play(); next(game)
class Ai(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self): self.out({"data": [{"id": "pretend-1"}, {"id": "pretend-2"}]})
    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"]))); t, n = last(b["messages"]); talk.append((t, n)); print(f"     heard: {n} pictures, {t[:160]!r}", flush=True)
        try: name, a = game.send((t, n))
        except StopIteration: name, a = None, "Nothing left"
        if name: m = {"role": "assistant", "content": None, "tool_calls": [{"id": f"c{len(talk)}", "type": "function", "function": {"name": name, "arguments": json.dumps(a)}}]}; print("     does:", name, a, flush=True)
        else: m = {"role": "assistant", "content": a}; done.set()
        self.out({"choices": [{"message": m, "finish_reason": "tool_calls" if name else "stop"}]})
    def out(self, o): d = json.dumps(o).encode(); self.send_response(200); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(d))); self.end_headers(); self.wfile.write(d)
s = http.server.ThreadingHTTPServer(("0.0.0.0", 8099), Ai); threading.Thread(target=s.serve_forever, daemon=True).start()
def eyes():
    if EYES: sh(f"settings put secure enabled_accessibility_services {APP}/{APP}.Eyes; settings put secure accessibility_enabled 1"); time.sleep(4)
def setup():
    try: press()
    except RuntimeError as e:
        # On Android 9 uiautomator does not notice a window over another one, so the settings are written by hand there.
        if not EYES or SDK >= 30: raise
        print("     by hand:", str(e)[:120]); print("    ", adb("root")); time.sleep(4); d = f"/data/data/{APP}/shared_prefs"; x = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>" + "".join(f"<string name=\"{k}\">{v}</string>" for k, v in {"a_service": "My_server", "a_url": "http://10.0.2.2:8099/v1", "data.model.own": "pretend-2"}.items()) + "</map>"
        sh(f"am force-stop {APP}"); subprocess.run(["adb", "shell", f"mkdir -p {d}; cat > {d}/settings.xml; chown -R $(stat -c %u:%g /data/data/{APP}) {d}; restorecon -R {d}"], input=x.encode(), timeout=20); sh(f"am start -f 0x14008000 -n {APP}/.Main --es page atla"); wait("Ready.", 15)
def press():
    sh("logcat -b crash -c; input keyevent HOME"); sh(f"pm grant {APP} android.permission.RECORD_AUDIO; for p in READ_CALENDAR WRITE_CALENDAR READ_CONTACTS POST_NOTIFICATIONS; do pm grant {A}planner android.permission.$p; pm grant {APP} android.permission.$p; done 2>/dev/null; am start -f 0x14008000 -n {APP}/.Main --es page atla"); wait("The AI behind Atla", 20); shot("settings")
    tap("The AI behind Atla"); tap("My server"); tap("Address of my server"); sh("input text http://10.0.2.2:8099/v1"); tap("Save"); time.sleep(1); tap("Model"); tap("pretend-2"); time.sleep(1); shot("ready"); wait("Ready.", 10)
def task():
    sh(f"am start -n {APP}/.Pop --es text 'Open Planner and write something'"); time.sleep(6 if SEES else 12); shot("pop-up"); w, h = map(int, re.search(r"(\d+)x(\d+)", sh("wm size").split(":")[-1]).groups()); b = find("Send") or (0, w * 87 // 100, h * 87 // 100); eyes(); sh(f"input tap {b[1]} {b[2]}")
    end = time.time() + 110
    while time.time() < end and not done.is_set(): time.sleep(.5)
    time.sleep(2.5); shot("answer"); crash = sh("logcat -d -b crash"); check("com.expstudio" not in crash, crash[:2500])
    check(done.is_set(), f"it stopped after {len(talk)} steps. {faults} {[x[0][:60] for x in screen()][:25]} " + sh("logcat -d | grep -iE 'atlarilic.fathom|AndroidRuntime|atlarilic.crew' | tail -15")); check(not faults, " | ".join(faults))
    # uiautomator switches accessibility services off, and the card with them. What was said stays in the pop-up.
    if EYES: sh(f"input keyevent HOME; am start -n {APP}/.Pop"); time.sleep(2); shot("pop-up later")
    if not EYES or SEES: wait("All done, boss", 10)
    if not EYES: tap("Close", scroll=False)
step("Atla is set up", setup); step("Atla does a task", task)
sys.exit(1 if bad else 0)
