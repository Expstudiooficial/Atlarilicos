#!/usr/bin/env python3
"""look.py MINUTES OUT.png: waits until the system in start.sh is up, then takes a picture of its screen."""
import json, socket, sys, time
end = time.time() + int(sys.argv[1]) * 60; log = lambda: open("serial.log", errors="replace").read()
while "sys.boot_completed=1" not in log():
    for bad in ("Synchronous Exception", "Kernel panic"):
        if bad in log(): print(log()[-3000:]); raise SystemExit("It broke while starting: " + bad)
    if time.time() > end: print(log()[-3000:]); raise SystemExit("It did not start in time")
    time.sleep(5)
print("started after", log().split("sys.boot_completed=1")[0].rsplit("[", 1)[-1].split("]")[0].strip(), "seconds"); time.sleep(100)
s = socket.socket(socket.AF_UNIX); s.connect("qmp.sock"); f = s.makefile("rw"); f.readline()
for c in ({"execute": "qmp_capabilities"}, {"execute": "screendump", "arguments": {"filename": sys.argv[2], "format": "png"}}):
    f.write(json.dumps(c) + "\n"); f.flush()
    while not ("return" in (r := json.loads(f.readline())) or "error" in r): pass
    if "error" in r: raise SystemExit(r)
