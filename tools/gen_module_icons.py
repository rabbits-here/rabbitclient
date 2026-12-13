#!/usr/bin/env python3
"""Generate the Rabbit Client module icon set: a rounded badge with a white glyph."""
import os, re, subprocess

OUT = "app/src/main/res/drawable"
BASE = "https://raw.githubusercontent.com/google/material-design-icons/master/symbols/web/{n}/materialsymbolsrounded/{n}_24px.svg"

BADGE = "M9,2 L15,2 A7,7 0 0 1 22,9 L22,15 A7,7 0 0 1 15,22 L9,22 A7,7 0 0 1 2,15 L2,9 A7,7 0 0 1 9,2 Z"

LILAC = "#7C5CFF"
TEAL = "#0FA3A3"
AMBER = "#E39A16"
PINK = "#E85C8A"

ICONS = [
    ("quick_drop", "south", LILAC),
    ("camera", "photo_camera", LILAC),
    ("hud", "visibility", LILAC),
    ("sprint", "bolt", LILAC),
    ("chick", "flutter_dash", LILAC),
    ("zoom", "zoom_in", AMBER),
    ("fps", "speed", TEAL),
    ("cps", "ads_click", TEAL),
    ("system", "monitor", TEAL),
    ("crosshair", "center_focus_strong", TEAL),
    ("ping", "signal_cellular_alt", TEAL),
    ("screenshot", "screenshot", AMBER),
    ("coordinates", "location_on", TEAL),
    ("fullbright", "light_mode", AMBER),
    ("fov", "zoom_out_map", AMBER),
    ("stopwatch", "timer", AMBER),
    ("snaplook", "undo", LILAC),
    ("cursor", "near_me", LILAC),
    ("gyro", "screen_rotation", AMBER),
    ("controls", "sports_esports", LILAC),
    ("more_buttons", "widgets", LILAC),
    ("hotbar", "grid_view", LILAC),
    ("compass", "explore", TEAL),
    ("bell", "notifications", PINK),
    ("gallery", "photo_library", PINK),
    ("palette", "palette", PINK),
    ("layers", "layers", PINK),
    ("diagnostics", "monitor_heart", PINK),
]


def fetch(name):
    path = "/tmp/symbol_%s.svg" % name
    if not os.path.exists(path):
        subprocess.call(["curl", "-sf", "-o", path, BASE.format(n=name)])
    return open(path, encoding="utf-8").read() if os.path.exists(path) else None


def paths(svg):
    out = []
    for m in re.finditer(r"<path([^>]*)/>", svg):
        attrs = m.group(1)
        d = re.search(r'd="([^"]+)"', attrs)
        if not d:
            continue
        rule = re.search(r'fill-rule="([^"]+)"', attrs)
        out.append((d.group(1), rule.group(1) if rule else None))
    return out


def build(icon, symbol, color):
    svg = fetch(symbol)
    if svg is None:
        print("MISSING", symbol)
        return False
    glyphs = paths(svg)
    if not glyphs:
        print("NO PATHS", symbol)
        return False
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        '    android:width="24dp"',
        '    android:height="24dp"',
        '    android:viewportWidth="24"',
        '    android:viewportHeight="24">',
        '    <path',
        '        android:fillColor="%s"' % color,
        '        android:pathData="%s" />' % BADGE,
        '    <group android:translateY="960" android:scaleX="0.86" android:scaleY="0.86"',
        '        android:pivotX="480" android:pivotY="480">',
    ]
    for d, rule in glyphs:
        lines.append('        <path')
        lines.append('            android:fillColor="#FFFFFF"')
        if rule:
            lines.append('            android:fillType="%s"' % ("evenOdd" if rule == "evenodd" else "nonZero"))
        lines.append('            android:pathData="%s" />' % d)
    lines += ['    </group>', '</vector>', '']
    with open(os.path.join(OUT, "ic_rc_%s.xml" % icon), "w", encoding="utf-8") as f:
        f.write("\n".join(lines))
    return True


ok = 0
for icon, symbol, color in ICONS:
    if build(icon, symbol, color):
        ok += 1
print("wrote %d/%d" % (ok, len(ICONS)))
