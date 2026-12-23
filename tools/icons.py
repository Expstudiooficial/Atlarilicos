#!/usr/bin/env python3
"""Writes the icon set as vector drawables. Line icons on a 24 grid, plus one app icon per app."""
import pathlib
ROOT = pathlib.Path(__file__).resolve().parent.parent / "android"
L = {
 "back": "M15 5l-7 7 7 7", "check": "M5 12.5l4.5 4.5L19 7.5", "close": "M6 6l12 12M18 6L6 18", "more": "M12 5v.01M12 12v.01M12 19v.01", "plus": "M12 5v14M5 12h14",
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
}
# App marks: (path, stroke width) drawn on a 108 grid, in the sea family.
A = {
 "shore": ("#0B6E78", ["M34 62c7-7 13-7 20 0s13 7 20 0", "M34 73c7-7 13-7 20 0s13 7 20 0", "M41 50a13 13 0 0 1 26 0"]),
 "harbor": ("#2F6FDE", ["M54 44v32M44 51h20M36 62c1 10 9 14 18 14s17-4 18-14", "M54 34a5 5 0 1 0 0 10a5 5 0 1 0 0-10"]),
 "reef": ("#D9573B", ["M54 76V56M54 66c-10 0-14-6-14-15M54 60c9 0 13-5 13-13M54 56V36M40 51c-4-1-6-5-6-9M40 51c3-3 4-7 3-11M67 47c-2-3-2-7-1-10M67 47c4-1 7-4 7-8"]),
 "tide": ("#1E8E7A", ["M34 46c8-9 15-9 21-2s11 7 19 0", "M34 58c8-9 15-9 21-2s11 7 19 0", "M34 70c8-9 15-9 21-2s11 7 19 0"]),
 "fathom": ("#16324F", ["M54 34a20 20 0 1 0 0 40a20 20 0 1 0 0-40", "M54 42a12 12 0 1 0 0 24a12 12 0 1 0 0-24", "M54 50a4 4 0 1 0 0 8a4 4 0 1 0 0-8"]),
 "beacon": ("#D98E04", ["M48 76l3-26h6l3 26zM49 50v-7h10v7M50 43l4-5 4 5M47 62h14", "M42 44l-9-3M42 49l-9 3M66 44l9-3M66 49l9 3"]),
 "helm": ("#0B6E78", ["M54 41a13 13 0 1 0 0 26a13 13 0 1 0 0-26M54 33v42M33 54h42M39.200 39.200l29.600 29.600M68.800 39.200L39.200 68.800"]),
}
NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'
def vec(size, view, paths, color, w):
    p = "".join(f'<path android:pathData="{d}" android:strokeColor="{color}" android:strokeWidth="{w}" android:strokeLineCap="round" android:strokeLineJoin="round"/>' for d in paths)
    return f'<vector {NS} android:width="{size}dp" android:height="{size}dp" android:viewportWidth="{view}" android:viewportHeight="{view}">{p}</vector>\n'
out = ROOT / "kit/src/main/res/drawable"; out.mkdir(parents=True, exist_ok=True)
for n, d in L.items(): (out / f"ic_{n}.xml").write_text(vec(24, 24, [d], "#FF000000", 1.9))
for n, (c, ps) in A.items():
    r = ROOT / ("shore" if n == "helm" else n) / "src/main/res"
    for d in ("drawable", "mipmap-anydpi"): (r / d).mkdir(parents=True, exist_ok=True)
    (r / f"drawable/mark_{n}.xml").write_text(vec(108, 108, ps, c, 4.2))
    (r / f"drawable/pearl_{n}.xml").write_text(f'<shape {NS}><gradient android:type="linear" android:angle="315" android:startColor="#FFFFFFFF" android:centerColor="#FFFBFCFB" android:endColor="#FFE9F0EF"/></shape>\n')
    (r / f"mipmap-anydpi/icon_{n}.xml").write_text(f'<adaptive-icon {NS}><background android:drawable="@drawable/pearl_{n}"/><foreground android:drawable="@drawable/mark_{n}"/><monochrome android:drawable="@drawable/mark_{n}"/></adaptive-icon>\n')
