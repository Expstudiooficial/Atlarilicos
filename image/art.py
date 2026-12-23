#!/usr/bin/env python3
"""Draws the start-up animation and the default wallpaper. Usage: art.py OUT_DIR"""
import colorsys, io, math, sys, zipfile
from PIL import Image, ImageDraw, ImageFilter
out = sys.argv[1]; INK = (24, 38, 52)

def pearl(a, l=0.86, s=0.42): return tuple(int(255 * c) for c in colorsys.hls_to_rgb(a % 1, l, s))
def ring(size, turn, grow):
    """A white disc whose edge catches the light like mother-of-pearl."""
    k = 2; n = size * k; im = Image.new("RGB", (n, n), "white"); d = ImageDraw.Draw(im); r = n * 0.36 * grow; w = n * 0.028; c = n / 2
    sh = Image.new("RGB", (n, n), "white"); ImageDraw.Draw(sh).ellipse((c - r, c - r + n * .03, c + r, c + r + n * .03), fill=(222, 228, 236)); im.paste(sh.filter(ImageFilter.GaussianBlur(n * .03))); d = ImageDraw.Draw(im)
    for i in range(180): a = i * 2; d.pieslice((c - r, c - r, c + r, c + r), a, a + 3, fill=pearl(i / 180 + turn, 0.80 + 0.1 * math.sin(math.radians(a) * 2 + turn * 6.283)))
    d.ellipse((c - r + w, c - r + w, c + r - w, c + r - w), fill="white")
    # The mark: three swells, the last one short.
    for j, (y, x) in enumerate(((-.09, .19), (0, .23), (.09, .15))):
        pts = [(c + n * t * grow, c + n * (y + .022 * math.sin((t / .075 + turn * 2) * math.pi)) * grow) for t in [x * (i / 40 * 2 - 1) for i in range(41)]]
        d.line(pts, fill=(11, 111, 120) if j == 1 else INK, width=max(2, int(n * .022 * grow)), joint="curve")
        for p in (pts[0], pts[-1]): q = n * .011 * grow; d.ellipse((p[0] - q, p[1] - q, p[0] + q, p[1] + q), fill=(11, 111, 120) if j == 1 else INK)
    return im.resize((size, size), Image.Resampling.LANCZOS)

if len(sys.argv) > 2:  # art.py OUT_DIR icon: the Windows program's icon only
    big = ring(1024, 0.05, 1.33); mask = Image.new("L", (1024, 1024), 0); r = 1024 * .36 * 1.33; ImageDraw.Draw(mask).ellipse((512 - r, 512 - r, 512 + r, 512 + r), fill=255); big = big.convert("RGBA"); big.putalpha(mask)
    big.resize((256, 256), Image.Resampling.LANCZOS).save(f"{out}/app.ico", sizes=[(s, s) for s in (16, 24, 32, 48, 64, 128, 256)]); sys.exit()
S = 480
with zipfile.ZipFile(f"{out}/bootanimation.zip", "w", zipfile.ZIP_STORED) as z:
    # "c" lets the part play out fully, so the ring never jumps when the system is ready.
    # Android stretches the picture over the whole screen, so it has a phone's shape.
    T = S * 13 // 6
    z.writestr("desc.txt", f"{S} {T} 30\nc 1 0 part0 #FFFFFF\nc 0 0 part1 #FFFFFF\n")
    def add(part, i, im): b = io.BytesIO(); tall = Image.new("RGB", (S, T), "white"); tall.paste(im, (0, (T - S) // 2)); tall.quantize(200, dither=Image.Dither.NONE).save(b, "PNG", optimize=True); z.writestr(f"{part}/{i:03}.png", b.getvalue())
    for i in range(16): t = i / 15; add("part0", i, ring(S, 0, .12 + .88 * (1 - (1 - t) ** 3)))
    for i in range(60): add("part1", i, ring(S, i / 60, 1))

W, H = 1440, 3120
im = Image.new("RGB", (W // 8, H // 8), (244, 246, 249)); d = ImageDraw.Draw(im)
for x, y, r, a in ((.05, .06, .5, .52), (1, .48, .55, .9), (.3, .98, .5, .13), (.7, .8, .3, .7)): d.ellipse(((x - r) * W / 8, y * H / 8 - r * W / 8, (x + r) * W / 8, y * H / 8 + r * W / 8), fill=pearl(a, .93, .5))
im = im.filter(ImageFilter.GaussianBlur(34)).resize((W, H), Image.Resampling.BICUBIC); d = ImageDraw.Draw(im, "RGBA")
for i in range(16): r = 260 + i * 232; d.ellipse((W / 2 - r * 1.25, H + 200 - r, W / 2 + r * 1.25, H + 200 + r), outline=(120, 140, 160, 26), width=3)
im.save(f"{out}/wallpaper.png", optimize=True)
