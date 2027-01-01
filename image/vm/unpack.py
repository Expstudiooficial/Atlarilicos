#!/usr/bin/env python3
"""unpack.py DIR: takes Google's public virtual phone apart. Needs super.raw, boot.img, init_boot.img and vendor_boot.img in DIR."""
import os, struct, sys
os.chdir(sys.argv[1])
up = lambda n, p: (n + p - 1) // p * p
def rd(n): return open(n, "rb").read()
def wr(n, b): open(n, "wb").write(b)
# The big partition holds the small ones. Its table says where.
with open("super.raw", "rb") as f:
    f.seek(4096 + 8192); h = f.read(65536); assert h[:4] == b"0PLA"; hs, = struct.unpack("<I", h[8:12]); t = h[hs:]
    (po, pn, ps), (eo, en, es) = (struct.unpack("<III", h[80 + i * 12:92 + i * 12]) for i in range(2))
    for i in range(pn):
        p = t[po + i * ps:po + i * ps + ps]; name = p[:36].rstrip(b"\0").decode().removesuffix("_a"); first, n = struct.unpack("<II", p[40:48])
        if not n or name not in ("vendor", "odm", "vendor_dlkm", "odm_dlkm", "system_dlkm"): continue
        with open(name + ".img", "wb") as o:
            for e in range(first, first + n):
                sectors, kind, at, _ = struct.unpack("<QIQI", t[eo + e * es:eo + e * es + 24]); assert kind == 0; f.seek(at * 512); left = sectors * 512
                while left: b = f.read(min(left, 1 << 22)); o.write(b); left -= len(b)
b = rd("boot.img"); assert b[:8] == b"ANDROID!"; wr("kernel", b[4096:4096 + struct.unpack("<I", b[8:12])[0]])
b = rd("init_boot.img"); k, r = struct.unpack("<II", b[8:16]); wr("init.rd", b[4096 + up(k, 4096):][:r])
b = rd("vendor_boot.img"); assert b[:8] == b"VNDRBOOT"; page, = struct.unpack("<I", b[12:16]); r, = struct.unpack("<I", b[24:28]); hs, = struct.unpack("<I", b[2096:2100]); wr("vendor.rd", b[up(hs, page):][:r])
