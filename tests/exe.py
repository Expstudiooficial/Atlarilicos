"""Opens real .exe programs through the real Forge service and checks that they show a window, hear keys and touches, and play sound.
usage: exe.py FORGE_BINARY FORGE_DIR hello.exe [more.exe ...]      Needs root. FORGE_DIR/root holds Alpine with wine, tigervnc, socat and pulseaudio."""
import json, os, socket, struct, subprocess, sys, threading, time
HERE = os.path.dirname(os.path.abspath(__file__)); SOCK = "/tmp/exe-test.sock"; BOX = 7

def frame(s, k, b): s.sendall(bytes([k]) + struct.pack(">I", len(b)) + b)
def take(s, n):
    b = b""
    while len(b) < n:
        x = s.recv(n - len(b))
        if not x: raise EOFError
        b += x
    return b
class Job:
    """One question to Forge. What the program prints is kept in `out`."""
    def __init__(j, q, body=None):
        j.s = socket.socket(socket.AF_UNIX); j.s.connect(SOCK); j.out = bytearray(); j.err = bytearray(); j.end = None; j.more = threading.Condition(); frame(j.s, 0, json.dumps(q).encode())
        if body is not None:
            for i in range(0, len(body), 1 << 18): frame(j.s, 4, body[i:i + (1 << 18)])
            frame(j.s, 5, b"")
        threading.Thread(target=j.listen, daemon=True).start()
    def listen(j):
        try:
            while j.end is None:
                k = take(j.s, 1)[0]; b = take(j.s, struct.unpack(">I", take(j.s, 4))[0])
                with j.more:
                    if k == 3: j.end = json.loads(b)
                    else: (j.err if k == 2 else j.out).extend(b)
                    j.more.notify_all()
        except (EOFError, OSError):
            with j.more: j.end = {"error": "hung up"}; j.more.notify_all()
    def wait(j, s=60):
        with j.more: j.more.wait_for(lambda: j.end is not None, s)
        return j.end
    def read(j, n, s=90):
        with j.more:
            if not j.more.wait_for(lambda: len(j.out) >= n or j.end is not None, s): raise TimeoutError
            if len(j.out) < n: raise EOFError(f"{j.end} {bytes(j.err[-600:]).decode(errors='replace')}")
            b = bytes(j.out[:n]); del j.out[:n]; return b
    def say(j, b): frame(j.s, 4, b)
    def close(j): j.s.close()
class Glass:
    """The other side of the invisible screen."""
    def __init__(g, j):
        g.j = j; j.read(12); j.say(b"RFB 003.008\n"); j.read(j.read(1)[0]); j.say(b"\1"); j.read(4); j.say(b"\1"); g.w, g.h = struct.unpack(">HH", j.read(4)); j.read(16); j.read(struct.unpack(">I", j.read(4))[0])
        j.say(struct.pack(">BxxxBBBBHHHBBBxxx", 0, 32, 24, 0, 1, 255, 255, 255, 0, 8, 16) + struct.pack(">BxHi", 2, 1, 0)); g.px = bytearray(g.w * g.h * 4)
    def look(g, full=True):
        g.j.say(struct.pack(">BBHHHH", 3, 0 if full else 1, 0, 0, g.w, g.h))
        while True:
            t = g.j.read(1)[0]
            if t == 3: g.j.read(3); g.j.read(struct.unpack(">I", g.j.read(4))[0])
            if t == 0:
                g.j.read(1)
                for _ in range(struct.unpack(">H", g.j.read(2))[0]):
                    x, y, w, h, _e = struct.unpack(">HHHHi", g.j.read(12)); b = g.j.read(w * h * 4)
                    for r in range(h): i = ((y + r) * g.w + x) * 4; g.px[i:i + w * 4] = b[r * w * 4:(r + 1) * w * 4]
                return
    def colour(g, rgb):
        """How many dots have this colour, and its left and top edge. The fourth byte of a dot means nothing."""
        want = bytes(rgb) + b"\0"; n = 0; x0 = y0 = 1 << 30
        for y in range(0, g.h, 4):
            row = g.px[y * g.w * 4:(y + 1) * g.w * 4]; row[3::4] = bytes(g.w); c = row.count(want * 4)
            if c: n += c * 4; x0 = min(x0, row.find(want * 4) // 4); y0 = min(y0, y)
        return n, x0, y0
    def click(g, x, y):
        for b in (0, 1, 0): g.j.say(struct.pack(">BBHH", 5, b, x, y)); time.sleep(.1)
    def type(g, t):
        for c in t:
            for d in (1, 0): g.j.say(struct.pack(">BBxxI", 4, d, ord(c)))
            time.sleep(.03)
    def save(g, name):
        rows = b"".join(b"\0" + bytes(v for i in range(g.w) for v in g.px[(y * g.w + i) * 4:(y * g.w + i) * 4 + 3]) for y in range(g.h)); import zlib
        def part(k, b): return struct.pack(">I", len(b)) + k + b + struct.pack(">I", zlib.crc32(k + b))
        open(name, "wb").write(b"\x89PNG\r\n\x1a\n" + part(b"IHDR", struct.pack(">IIBBBBB", g.w, g.h, 8, 2, 0, 0, 0)) + part(b"IDAT", zlib.compress(rows, 1)) + part(b"IEND", b""))

def ask(**q): return Job(q).wait()
def put(name, b, run=False): r = Job({"cmd": "put", "box": BOX, "path": name, "exec": run}, b).wait(); assert "ok" in r, r
def start(**env): return Job({"cmd": "run", "box": BOX, "argv": ["sh", "start.sh"], "env": env, "secs": 3600, "mem": 6 << 30, "files": 4 << 30, "max": 1 << 50, "chip": True})

def main():
    forge, where, *exes = sys.argv[1:]; bad = 0; service = subprocess.Popen([forge, "--dir", where, "--socket", SOCK]); shots = os.environ.get("SHOTS")
    try:
        time.sleep(.5); ask(cmd="wipe", box=BOX); put("start.sh", open(os.path.join(HERE, "../android/porthole/src/main/assets/start.sh"), "rb").read())
        if os.environ.get("FEX"):
            for r, _, fs in os.walk(os.environ["FEX"]):
                for f in fs: p = os.path.join(r, f); put("fex/" + os.path.relpath(p, os.environ["FEX"]), open(p, "rb").read(), True)
        for e in exes:
            n = os.path.basename(e); d = n.rsplit(".", 1)[0]; put(f"apps/{d}/{n}", open(e, "rb").read(), True); t = time.time(); step = "start"
            j = start(PROGRAM=f"apps/{d}/{n}", SCREEN="1024x600", SOUND="1")
            try:
                g = Glass(j); step = "show its window"
                while True:
                    g.look(); c, x, y = g.colour((200, 0, 0))
                    if c > 2000: break
                    if time.time() - t > float(os.environ.get("PATIENCE", 150)): raise TimeoutError
                    time.sleep(.5)
                shown = time.time() - t; step = "hear keys and touches"; sound = Job({"cmd": "run", "box": BOX, "argv": ["cat", ".x/sound"], "secs": 60, "max": 1 << 40}); g.click(x + 60, y + 34); g.type("Hi 123"); time.sleep(.5); g.click(x + 100, y + 110)
                for _ in range(40):
                    time.sleep(.5); g.look(); c, _, _ = g.colour((0, 200, 0))
                    if c > 2000: break
                else: raise TimeoutError
                r = Job({"cmd": "get", "box": BOX, "path": f"apps/{d}/said.txt"}); r.wait(); assert bytes(r.out) == b"Hi 123", bytes(r.out)
                step = "play sound"; time.sleep(3); b = bytes(sound.out); loud = max(abs(v) for v in struct.unpack(f"<{len(b) // 2}h", b[:len(b) // 2 * 2])) if b else 0; sound.close(); assert loud > 5000 and len(b) < 44100 * 4 * 30, f"loudest {loud} of {len(b)} bytes"
                print(f"ok    {n}: window after {shown:.0f} s, keys, touches and sound work", flush=True)
            except Exception as x: bad += 1; print(f"BAD   {n} could not {step}: {type(x).__name__} {x} {bytes(j.err[-900:]).decode(errors='replace')}", flush=True)
            if shots:
                try: g.save(os.path.join(shots, d + ".png"))
                except Exception as x: print("no picture", x)
            j.close(); time.sleep(1); ask(cmd="kill", box=BOX)
        if bad and os.environ.get("FEX") and os.path.exists(os.path.join(HERE, "exe/why.sh")):
            if os.path.exists("trap.exe"): put("apps/trap/trap.exe", open("trap.exe", "rb").read(), True)
            put("why.sh", open(os.path.join(HERE, "exe/why.sh"), "rb").read()); j = Job({"cmd": "run", "box": BOX, "chip": True, "secs": 170, "mem": 6 << 30, "argv": ["sh", "why.sh"] + [f"apps/{os.path.basename(e).rsplit('.', 1)[0]}/{os.path.basename(e)}" for e in exes]}); j.wait(175); print((j.out + j.err).decode(errors="replace"), flush=True)
        ps = subprocess.run(["ps", "-eo", "uid,args"], capture_output=True, text=True).stdout; left = [l for l in ps.splitlines() if l.strip().startswith(str(2_000_100_000 + BOX)) and '<defunct>' not in l]
        if left: bad += 1; print("BAD   programs are still running:", *left, sep="\n")
        if os.listdir(where + "/tmp"): bad += 1; print("BAD   temporary files are left")
    finally: service.terminate()
    sys.exit(1 if bad else 0)
main()
