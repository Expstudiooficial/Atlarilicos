#!/usr/bin/env python3
"""Writes the icon set as vector drawables. Line icons on a 24 grid, plus one app icon per app."""
import pathlib
ROOT = pathlib.Path(__file__).resolve().parent.parent / "android"
L = {
 "back": "M15 5l-7 7 7 7", "check": "M5 12.5l4.5 4.5L19 7.5", "close": "M6 6l12 12M18 6L6 18", "more": "M12 5v.01M12 12v.01M12 19v.01", "plus": "M12 5v14M5 12h14",
 "forward": "M9 5l7 7-7 7", "up": "M12 19V6M6.500 11L12 5.500 17.500 11", "down": "M12 5v13M6.500 13L12 18.500 17.500 13", "book": "M12 6.500C10 5 7 4.500 3 5v13.500c4-.5 7 0 9 1.500 2-1.500 5-2 9-1.500V5c-4-.5-7 0-9 1.500zM12 6.500V20", "pin": "M9 3.500h6M10 3.500V10l-3.500 4h11L14 10V3.500M12 14v6.500", "qr": "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2.500v2.500M20 14v.01M14 20h2.500M20 17.500V20", "mic": "M12 3.500a2.800 2.800 0 0 1 2.800 2.800v5a2.800 2.800 0 0 1-5.600 0v-5A2.800 2.800 0 0 1 12 3.500zM5.500 11a6.500 6.500 0 0 0 13 0M12 17.500v3.500", "key": "M8 11a4 4 0 1 0 0 8a4 4 0 1 0 0-8M11 12.200L20 4M16.500 7.200l3 3", "mask": "M3 8.500c3-1.500 6-1 9 .5 3-1.500 6-2 9-.5-.3 5-2.300 7.500-5 7.500-2 0-2.600-2-4-2s-2 2-4 2c-2.700 0-4.700-2.500-5-7.500zM7.500 11h2M14.500 11h2", "text": "M5 6V4.500h14V6M12 4.500V19.500M9 19.500h6", "translate": "M3 6h10M8 3.500V6c0 4-2 7-5 8.500M5.500 9c1 2.500 3 4.500 6 5.500M12 20.500l4.500-11 4.500 11M13.500 17h6", "history": "M4 5v4.500h4.500M4.300 9.500A8.500 8.500 0 1 1 3.500 12M12 7.500V12l3.500 2", "layout": "M3.500 4.500h17v15h-17zM9 4.500v15M9 9.500h11.500",
 "sliders": "M4 7h9M19 7h1M4 17h1M11 17h9M16 4.5v5M8 14.5v5", "search": "M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14M16 16l4.5 4.5", "folder": "M3 7a2 2 0 0 1 2-2h4l2.5 2.5H19a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
 "file": "M6 3h8l4 4v14H6zM14 3v4h4", "image": "M4 5h16v14H4zM4 16l5-5 4 4 2.5-2.5L20 17M15.5 9v.01", "video": "M3 6h12v12H3zM15 10.5l6-3.5v10l-6-3.5", "audio": "M9 18V5l11-2v13M9 18a3 3 0 1 1-6 0a3 3 0 0 1 6 0M20 16a3 3 0 1 1-6 0a3 3 0 0 1 6 0",
 "archive": "M4 4h16v5H4zM5.5 9v11h13V9M10 13h4", "app": "M7 8.5h10V18H7zM7 8.5a5 5 0 0 1 10 0M8.5 4L7.5 2.5M15.5 4l1-1.5M10 6v.01M14 6v.01", "code": "M8 7l-5 5 5 5M16 7l5 5-5 5", "trash": "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5M14 11v5",
 "copy": "M9 9h11v11H9zM5 15H4V4h11v1", "cut": "M6 15a3 3 0 1 0 0 6a3 3 0 0 0 0-6M18 15a3 3 0 1 0 0 6a3 3 0 0 0 0-6M8 15.5L18 3M16 15.5L6 3", "share": "M12 3v12M8 7l4-4 4 4M5 12v8h14v-8", "star": "M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1 5.9-5.2-2.8-5.2 2.8 1-5.9L3.500 9.700l5.900-.8z",
 "sort": "M7 5v14M4 16l3 3 3-3M13 6h8M13 12h6M13 18h4", "grid": "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z", "shield": "M12 3l8 3v6c0 4.500-3.200 7.800-8 9c-4.800-1.200-8-4.500-8-9V6z", "scan": "M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M4 12h16", "lock": "M6 11h12v9H6zM8.500 11V8a3.500 3.500 0 0 1 7 0v3",
 "bug": "M8 9a4 4 0 0 1 8 0v5a4 4 0 0 1-8 0zM8 12H4M20 12h-4M8.500 8L5 5.500M15.500 8L19 5.500M8.500 16L5 18.500M15.500 16l3.500 2.500M12 9v9", "wave": "M2 9c2.500-3 5-3 7 0s4.500 3 7 0c1.700-2 4-2.500 6-.500M2 16c2.500-3 5-3 7 0s4.500 3 7 0c1.700-2 4-2.500 6-.500",
 "send": "M4 12l16-8-6 16-3-6.500z", "stop": "M7 7h10v10H7z", "chip": "M7 7h10v10H7zM10 3v4M14 3v4M10 17v4M14 17v4M3 10h4M3 14h4M17 10h4M17 14h4", "server": "M4 4h16v6H4zM4 14h16v6H4zM8 7v.01M8 17v.01", "globe": "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M3 12h18M12 3c3 3 3 15 0 18M12 3c-3 3-3 15 0 18",
 "network": "M9 3h6v5H9zM3 16h6v5H3zM15 16h6v5h-6zM12 8v4M6 16v-4h12v4", "database": "M4 6c0-4 16-4 16 0s-16 4-16 0v12c0 4 16 4 16 0V6M4 12c0 4 16 4 16 0", "bell": "M6 16V11a6 6 0 0 1 12 0v5l2 2H4zM10 21h4", "power": "M12 3v8M7 6a8 8 0 1 0 10 0", "moon": "M19 14.500A8 8 0 1 1 9.500 5a6.500 6.500 0 0 0 9.500 9.500z",
 "sun": "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8M12 2v2.500M12 19.500V22M2 12h2.500M19.500 12H22M5 5l1.700 1.700M17.300 17.300L19 19M19 5l-1.700 1.700M6.700 17.300L5 19", "undo": "M4 9h10a5.500 5.500 0 0 1 0 11H9M8 5L4 9l4 4", "eye": "M2 12c5-8.500 15-8.500 20 0c-5 8.500-15 8.500-20 0M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
 "edit": "M4 20l1-4.500L16 4.500 19.500 8 8.500 19zM14 6.500l3.500 3.500", "info": "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M12 11v5.500M12 7.500v.01", "download": "M12 4v11M7.500 11l4.500 4.500 4.500-4.500M5 20h14", "clock": "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M12 7v5.500l3.500 2", "window": "M3 4h13v11H3zM8 15v5h13V9h-5M3 7.500h13", "split": "M4 4h16v16H4zM12 4v16",
 "refresh": "M20 12a8 8 0 1 1-2.500-5.800M20 3.500V8h-4.500", "play": "M7 4.500l12 7.500-12 7.500z", "drive": "M4 13l2.500-8h11L20 13v6H4zM4 13h16M16 16v.01", "warn": "M12 4l9.500 16h-19zM12 10v4.500M12 17v.01",
 "phone": "M6.500 3.500l3 .6 1.400 4.600-2.300 2c1.100 2.200 2.700 3.800 4.900 4.900l2-2.300 4.600 1.400.6 3c.2 1.600-1.300 3-2.900 2.800C10.500 19.600 4.400 13.500 3.700 6.300 3.500 4.700 4.900 3.300 6.500 3.500z", "hang": "M3 14.500c0-1.500.8-3 2.500-3.800c2-.9 4.200-1.400 6.500-1.400s4.500.5 6.500 1.400c1.700.8 2.500 2.300 2.500 3.800v1.200l-4.500 1-1.300-3.500c-2-.6-4.400-.6-6.400 0L7.500 16.700 3 15.700z",
 "pad": "M6 5v.01M12 5v.01M18 5v.01M6 11v.01M12 11v.01M18 11v.01M6 17v.01M12 17v.01M18 17v.01", "mute": "M9 9v2.500a3 3 0 0 0 5 2.200M15 11V6.500a3 3 0 0 0-5.800-1M5.500 11.500a6.500 6.500 0 0 0 10.500 5M18.500 11.500c0 1-.2 1.900-.6 2.700M12 18v3M4 4l16 16", "speaker": "M4 9.500v5h3.500L12 18.500v-13L7.500 9.500zM15.500 9a4.200 4.200 0 0 1 0 6M18 6.500a8 8 0 0 1 0 11",
 "wireless": "M7 8l10 8-5 4.500v-17L17 8 7 16", "pause": "M8.500 5v14M15.500 5v14", "merge": "M6 4c0 6 6 6 6 11v5M18 4c0 6-6 6-6 11M8.500 17.500L12 21l3.500-3.500", "swap": "M7 4v14M3.500 7.500L7 4l3.500 3.500M17 20V6M13.500 16.500L17 20l3.500-3.500", "person": "M12 4a4 4 0 1 0 0 8a4 4 0 1 0 0-8M4.500 20c.5-4 3.500-6 7.500-6s7 2 7.500 6",
 "people": "M9 5a3.500 3.500 0 1 0 0 7a3.500 3.500 0 1 0 0-7M2.500 19.500c.4-3.500 3-5 6.500-5s6.100 1.500 6.500 5M16 5.300a3.300 3.300 0 0 1 0 6.400M18 14.800c2 .6 3.200 2.200 3.500 4.700", "chat": "M4 5h16v11.500H11L6.500 20.500v-4H4z", "calendar": "M4 6h16v14H4zM4 10.500h16M8 3.500v4M16 3.500v4", "mail": "M3.500 6h17v12.500h-17zM3.500 7l8.500 6.500L20.500 7",
 "camera": "M4 7.500h3.500L9 5h6l1.500 2.500H20V19H4zM12 9.500a3.500 3.500 0 1 0 0 7a3.500 3.500 0 1 0 0-7", "flash": "M13 3L6 13.500h5L10 21l8-11h-5.500z", "block": "M12 3.500a8.500 8.500 0 1 0 0 17a8.500 8.500 0 1 0 0-17M6 6l12 12", "clip": "M19 11.500l-7 7a4.500 4.500 0 0 1-6.400-6.400l7.500-7.500a3 3 0 0 1 4.300 4.300l-7.400 7.400a1.500 1.500 0 0 1-2.100-2.100l6.500-6.500",
 "level": "M2.500 12H8M16 12h5.500M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8M12 12v.01", "cake": "M4.500 20v-7h15v7zM4.500 16.500c2 1.500 3.500 1.500 5 0s3.500-1.500 5 0 3.200 1.500 5 0M12 13V9.500M12 6v.01", "place": "M12 21c4.500-5 7-8.500 7-11.500a7 7 0 0 0-14 0C5 12.500 7.500 16 12 21zM12 7a2.500 2.500 0 1 0 0 5a2.500 2.500 0 1 0 0-5", "repeat": "M4 11V9a3 3 0 0 1 3-3h12M16 3l3 3-3 3M20 13v2a3 3 0 0 1-3 3H5M8 21l-3-3 3-3",
 "missed": "M4 6l8 8 8-8M4 6v5M4 6h5", "come": "M18 6L6 18M6 9v9h9", "gone": "M6 18L18 6M9 6h9v9",
}
# App logos: a colour fade behind, a bold white picture in front, on a 108 grid whose middle 66 always shows.
# Each part is (path, how): "f" filled, "f.5" filled at half strength, "s6" a line 6 wide.
import math
def gear(teeth, r1, r2, hole):
    p = []
    for i in range(teeth):
        a = 2 * math.pi * i / teeth; w = math.pi / teeth
        for r, d in ((r1, -.98), (r2, -.52), (r2, .52), (r1, .98)): p.append((54 + r * math.sin(a + d * w), 54 - r * math.cos(a + d * w)))
    d = "M" + "L".join(f"{x:.2f} {y:.2f}" for x, y in p) + "z"
    return d + f"M54 {54 - hole}a{hole} {hole} 0 1 0 0 {2 * hole}a{hole} {hole} 0 1 0 0-{2 * hole}z"
def disc(x, y, r): return f"M{x} {y - r}a{r} {r} 0 1 0 0 {2 * r}a{r} {r} 0 1 0 0-{2 * r}z"
def spark(x, y, r): k = r * .16; return f"M{x} {y - r}Q{x + k} {y - k} {x + r} {y}Q{x + k} {y + k} {x} {y + r}Q{x - k} {y + k} {x - r} {y}Q{x - k} {y - k} {x} {y - r}z"
def box(x, y, w, h, r): return f"M{x + r} {y}h{w - 2 * r}a{r} {r} 0 0 1 {r} {r}v{h - 2 * r}a{r} {r} 0 0 1 -{r} {r}h-{w - 2 * r}a{r} {r} 0 0 1 -{r}-{r}v-{h - 2 * r}a{r} {r} 0 0 1 {r}-{r}z"
A = {
 "shore": ("#19B8C4", "#0A6472", [("M54 31L76 50.500V72a4 4 0 0 1-4 4H60V61H48v15H36a4 4 0 0 1-4-4V50.500z", "f")]),
 "harbor": ("#45A8FF", "#1259E0", [("M31 41a5 5 0 0 1 5-5h12l6 6h18a5 5 0 0 1 5 5v5H31z", "f.55"), ("M31 50a4 4 0 0 1 4-4h38a4 4 0 0 1 4 4v18a5 5 0 0 1-5 5H36a5 5 0 0 1-5-5z", "f")]),
 "reef": ("#2FD68A", "#07865A", [("M54 30l21 8v15c0 12.500-8.500 20.500-21 25c-12.500-4.500-21-12.500-21-25V38z", "f"), ("M44.500 54l7 7L64.500 47", "x5.5")]),
 "tide": ("#36D6E0", "#0A8AA8", [(spark(50, 57, 21), "f"), (spark(70, 39, 9), "f"), (spark(71.5, 67, 5.5), "f.7")]),
 "fathom": ("#A06BFF", "#4B22CC", [("M54 34c13 0 23 8.200 23 18.500S67 71 54 71c-2.500 0-5-.3-7.200-.9L37 76l2.200-9.600C34 63 31 58 31 52.500C31 42.200 41 34 54 34z", "f"), (spark(54, 52.5, 12), "x")]),
 "beacon": ("#FFB53D", "#EE6A0C", [(box(33, 33, 42, 18.5, 5), "f"), (box(33, 56, 42, 18.5, 5), "f"), (disc(42, 42.2, 3), "x"), (disc(42, 65.2, 3), "x"), ("M52 42.200h15M52 65.200h15", "x3.6")]),
 "helm": ("#7A8CA3", "#27364A", [(gear(8, 17.5, 24.5, 8.5), "e")]),
 "macros": ("#FF6A94", "#D3165A", [("M54 32a22 22 0 1 1-19.500 11.800", "s5.6"), ("M34 34v10h10", "s5.2"), ("M50 46.500v17a1.500 1.500 0 0 0 2.300 1.300L65.500 56.300a1.500 1.500 0 0 0 0-2.600L52.300 45.200A1.500 1.500 0 0 0 50 46.500z", "f")]),
 "aluminium": ("#DCE4EB", "#5B7083", [("M31 72L45.500 36h3L63 72M36.500 59.500h21M72.500 34.500V72", "s6.4"), (spark(76, 76, 0.1), "f")]),
 "forge": ("#4C6FFF", "#1A1F6B", [("M43.500 40L30.500 54l13 14M64.500 40l13 14-13 14", "s6.2"), ("M58.500 36.500L49.500 71.500", "s6.2")]),
 "calls": ("#4BE08A", "#0A8F55", None), "texts": ("#35D0C0", "#0B7F9A", None), "planner": ("#FF8A5B", "#D8342F", None), "people": ("#5AB8FF", "#1763D6", None), "shutter": ("#56657A", "#141C28", None),
 "porthole": ("#5CC8FF", "#2447C9", [(box(30, 34, 48, 33, 6), "f"), (box(35, 39, 38, 23, 2.5), "x"), ("M46 75h16", "s5.6"), (box(40, 44, 12.5, 9, 1.5), "f"), (box(55.5, 44, 12.5, 13, 1.5), "f.7")]),
}
# Android's own apps get logos from the same family, drawn by the home screen.
S = {
 "calendar": ("#FF7A6B", "#D92F3A", [(box(33, 35, 42, 40, 6), "f"), ("M33 47.500h42", "x3"), ("M43.500 30v9M64.500 30v9", "s5"), (disc(45, 57, 2.8), "x"), (disc(54, 57, 2.8), "x"), (disc(63, 57, 2.8), "x"), (disc(45, 66, 2.8), "x"), (disc(54, 66, 2.8), "x")]),
 "camera": ("#5B6B80", "#1C2633", [("M44 38l3.500-5h13L64 38h7a6 6 0 0 1 6 6v24a6 6 0 0 1-6 6H37a6 6 0 0 1-6-6V44a6 6 0 0 1 6-6z", "f"), (disc(54, 55.5, 11.5), "x"), (disc(54, 55.5, 6.5), "f")]),
 "contacts": ("#4FC3F7", "#0277BD", [(disc(54, 44, 11), "f"), ("M33 74c0-11.500 9.400-17 21-17s21 5.500 21 17a2 2 0 0 1-2 2H35a2 2 0 0 1-2-2z", "f")]),
 "clock": ("#8E7CFF", "#3A2BB0", [(disc(54, 54, 23), "f"), ("M54 41v13.500l9 6", "x5")]),
 "phone": ("#5BE37D", "#119944", [("M42.500 33.500l6.500 1.200 3 11-5.500 4.800c2.500 5.300 6 8.800 11.200 11.200l4.800-5.500 11 3 1.200 6.500c.6 4-3.200 8.600-7.700 8.100C48.500 72 36.200 59.500 34.400 41.200c-.5-4.500 4.100-8.300 8.100-7.700z", "f")]),
 "photos": ("#FFC94D", "#E8622A", [(box(31, 35, 46, 38, 6), "f"), ("M36 68l12-14 8 9 6-6.500L72 68z", "x"), (disc(63, 45.5, 4), "x")]),
 "messages": ("#3DDC97", "#0B8F7A", [("M37 34h34a7 7 0 0 1 7 7v20a7 7 0 0 1-7 7H52l-11 9v-9h-4a7 7 0 0 1-7-7V41a7 7 0 0 1 7-7z", "f"), ("M41 46.500h26M41 55.500h17", "x4")]),
 "browser": ("#4AB8FF", "#1540B8", [(disc(54, 54, 23), "f"), ("M31.500 54h45M54 31.500c10 9 10 36 0 45M54 31.500c-10 9-10 36 0 45", "x3.4")]),
 "music": ("#FF7EC8", "#8B2FC9", [("M45 66V37.500l28-6V60", "s5.6"), (disc(39.5, 66, 6.8), "f"), (disc(67.500, 60, 6.8), "f")]),
 "terminal": ("#3A4656", "#0C1118", [("M36 42l12 12-12 12", "s6"), ("M54 67h18", "s6")]),
}
for n, k in {"calls": "phone", "texts": "messages", "planner": "calendar", "people": "contacts", "shutter": "camera"}.items(): A[n] = (A[n][0], A[n][1], S[k][2])
NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'
def vec(size, view, paths, color, w):
    p = "".join(f'<path android:pathData="{d}" android:strokeColor="{color}" android:strokeWidth="{w}" android:strokeLineCap="round" android:strokeLineJoin="round"/>' for d in paths)
    return f'<vector {NS} android:width="{size}dp" android:height="{size}dp" android:viewportWidth="{view}" android:viewportHeight="{view}">{p}</vector>\n'
def mark(parts, dark):
    """The white picture. Parts marked x are cut out of it: they show the dark end of the fade."""
    o = ""
    for d, k in parts:
        c = "#" + format(int(255 * float(k[1:] or 1)), "02X") + "FFFFFF" if k[0] == "f" else "#FFFFFFFF" if k[0] in "se" else dark
        if k[0] == "s" or k[0] == "x" and len(k) > 1: o += f'<path android:pathData="{d}" android:strokeColor="{c}" android:strokeWidth="{k[1:]}" android:strokeLineCap="round" android:strokeLineJoin="round"/>'
        else: o += f'<path android:pathData="{d}" android:fillColor="{c}"' + (' android:fillType="evenOdd"' if k == "e" else "") + "/>"
    return f'<vector {NS} android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">{o}</vector>\n'
def fade(a, b):
    return (f'<vector {NS} xmlns:aapt="http://schemas.android.com/aapt" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108"><path android:pathData="M0 0h108v108H0z"><aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="30" android:startY="14" android:endX="78" android:endY="94" android:startColor="{a}" android:endColor="{b}"/></aapt:attr></path>'
        f'<path android:pathData="M0 0h108v40Q54 62 0 50z" android:fillColor="#1AFFFFFF"/></vector>\n')
out = ROOT / "kit/src/main/res/drawable"; out.mkdir(parents=True, exist_ok=True)
for n, d in L.items(): (out / f"ic_{n}.xml").write_text(vec(24, 24, [d], "#FF000000", 1.9))
for n, (a, b, ps) in list(A.items()) + [("sys_" + k, v) for k, v in S.items()]:
    r = ROOT / ("shore" if n == "helm" or n.startswith("sys_") else n) / "src/main/res"
    for d in ("drawable", "mipmap-anydpi"): (r / d).mkdir(parents=True, exist_ok=True)
    (r / f"drawable/mark_{n}.xml").write_text(mark(ps, b)); (r / f"drawable/fade_{n}.xml").write_text(fade(a, b))
    (r / f"mipmap-anydpi/icon_{n}.xml").write_text(f'<adaptive-icon {NS}><background android:drawable="@drawable/fade_{n}"/><foreground android:drawable="@drawable/mark_{n}"/><monochrome android:drawable="@drawable/mark_{n}"/></adaptive-icon>\n')
# A picture of them all, to look at while drawing: tools/icons.py preview.html
import sys
if len(sys.argv) > 1:
    h = "<body style='margin:30px;background:#eef2f5;display:grid;grid-template-columns:repeat(7,150px);gap:26px;font:16px sans-serif;text-align:center'>"
    for i, (n, (a, b, ps)) in enumerate(list(A.items()) + list(S.items())):
        g = "".join((f'<path d="{d}" fill="none" stroke="{"#fff" if k[0] == "s" else b}" stroke-width="{k[1:]}" stroke-linecap="round" stroke-linejoin="round"/>' if k[0] == "s" or k[0] == "x" and len(k) > 1 else f'<path d="{d}" fill="{b if k[0] == "x" else "#fff"}" fill-rule="{"evenodd" if k == "e" else "nonzero"}" opacity="{k[1:] if k[0] == "f" and k[1:] else 1}"/>') for d, k in ps)
        h += f'<div><svg width="150" height="150" viewBox="18 18 72 72"><defs><linearGradient id="g{i}" gradientUnits="userSpaceOnUse" x1="30" y1="14" x2="78" y2="94"><stop stop-color="{a}"/><stop offset="1" stop-color="{b}"/></linearGradient><clipPath id="c{i}"><rect x="18" y="18" width="72" height="72" rx="21"/></clipPath></defs><g clip-path="url(#c{i})"><path d="M0 0h108v108H0z" fill="url(#g{i})"/><path d="M0 0h108v40Q54 62 0 50z" fill="#fff" opacity=".1"/>{g}</g></svg>{n}</div>'
    pathlib.Path(sys.argv[1]).write_text(h)
