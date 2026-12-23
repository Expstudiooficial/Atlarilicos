#!/usr/bin/env python3
"""Shrinks Android's emoji font: one 128 pixel picture per emoji with 256 colours, not four full-colour ones.
Usage: emoji.py IN OUT"""
import io, sys
from multiprocessing import Pool
from fontTools.ttLib import TTFont
from PIL import Image

def small(png):
    im = Image.open(io.BytesIO(png)).convert("RGBA").quantize(256, Image.Quantize.FASTOCTREE, dither=Image.Dither.NONE)
    out = io.BytesIO(); im.save(out, "PNG", optimize=True)
    return min(out.getvalue(), png, key=len)

if __name__ == "__main__":
    font = TTFont(sys.argv[1]); strikes = font["sbix"].strikes
    keep = min((s for s in strikes if s >= 100), default=max(strikes))
    for s in [s for s in strikes if s != keep]: del strikes[s]
    glyphs = [g for g in strikes[keep].glyphs.values() if g.imageData and g.graphicType.strip() == "png"]
    with Pool() as pool: pictures = pool.map(small, [g.imageData for g in glyphs], 64)
    for g, p in zip(glyphs, pictures): g.imageData = p; g.rawdata = None
    font.save(sys.argv[2])
