#!/usr/bin/env python3
"""Generate the Rabbit Client module icon set: a dark tile with a purple neon frame and glyph."""
import os, re, subprocess

OUT = "app/src/main/res/drawable"
BASE = "https://raw.githubusercontent.com/google/material-design-icons/master/symbols/web/{n}/materialsymbolsrounded/{n}_24px.svg"

TILE = "M6.5,1.5 H17.5 A5,5 0 0 1 22.5,6.5 V17.5 A5,5 0 0 1 17.5,22.5 H6.5 A5,5 0 0 1 1.5,17.5 V6.5 A5,5 0 0 1 6.5,1.5 Z"
STRIPE_A = "M2.5,14.5 L14.5,2.5 H17.5 L2.5,17.5 Z"
STRIPE_B = "M6.5,21.5 L21.5,6.5 V9.5 L9.5,21.5 Z"

# Neon glyph colours on the dark purple tile.
LILAC = "#D8B4FE"
TEAL = "#7DF3E1"
AMBER = "#FFD166"
PINK = "#FF9EDB"
CHICK = "#FFC83D"

ICONS = [
    ("quick_drop", "south", LILAC),
    ("camera", "photo_camera", LILAC),
    ("hud", "visibility", LILAC),
    ("sprint", "bolt", LILAC),
    ("chick", "flutter_dash", CHICK),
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
    ("gyro", "screen_rotation", LILAC),
    ("controls", "sports_esports", LILAC),
    ("more_buttons", "widgets", LILAC),
    ("hotbar", "grid_view", LILAC),
    ("compass", "explore", LILAC),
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
        '        android:fillColor="#1B0E3A"',
        '        android:strokeColor="#338B5CF6"',
        '        android:strokeWidth="3"',
        '        android:pathData="%s" />' % TILE,
        '    <path',
        '        android:fillColor="#33C084FC"',
        '        android:pathData="%s" />' % STRIPE_A,
        '    <path',
        '        android:fillColor="#33C084FC"',
        '        android:pathData="%s" />' % STRIPE_B,
        '    <path',
        '        android:fillColor="#00000000"',
        '        android:strokeColor="#B57BFF"',
        '        android:strokeWidth="1.3"',
        '        android:pathData="%s" />' % TILE,
        '    <group android:translateY="960" android:scaleX="0.8" android:scaleY="0.8"',
        '        android:pivotX="480" android:pivotY="480">',
    ]
    for d, rule in glyphs:
        lines.append('        <path')
        lines.append('            android:fillColor="%s"' % color)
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
