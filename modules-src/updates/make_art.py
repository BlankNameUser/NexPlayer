"""Draws the Updates module's package artwork: icon.png (192x192) and
banner.png (960x360), a white down arrow into a tray on the module
accent. Stdlib only. Usage: python -I make_art.py <output-dir>"""
import os
import struct
import sys
import zlib

ACCENT = (0x3D, 0x8B, 0xFD)
WHITE = (255, 255, 255)


def png(w, h, rows):
    raw = b"".join(b"\x00" + bytes(r) for r in rows)

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def in_rounded_box(x, y, hw, hh, r):
    dx, dy = abs(x) - (hw - r), abs(y) - (hh - r)
    if dx <= 0 or dy <= 0:
        return abs(x) <= hw and abs(y) <= hh
    return dx * dx + dy * dy <= r * r


def in_glyph(x, y):
    """Unit-sized down arrow dropping into a tray, centred on (0,0)."""
    shaft = abs(x) <= 0.14 and -0.95 <= y <= 0.05
    head = 0.05 >= y - 0.45 and y <= 0.45 and abs(x) <= (0.45 - y) * 1.0 and y >= -0.05
    tray_floor = 0.68 <= y <= 0.86 and abs(x) <= 0.95
    tray_walls = 0.25 <= y <= 0.86 and 0.77 <= abs(x) <= 0.95
    return shaft or head or tray_floor or tray_walls


def render(w, h, scale, ss=3):
    cx, cy = w / 2, h / 2
    rows = []
    for py in range(h):
        row = []
        for px in range(w):
            hit = 0
            for sy in range(ss):
                for sx in range(ss):
                    fx, fy = px + (sx + .5) / ss, py + (sy + .5) / ss
                    if in_glyph((fx - cx) / scale, (fy - cy) / scale):
                        hit += 1
            t = hit / (ss * ss)
            row += [round(ACCENT[i] + (WHITE[i] - ACCENT[i]) * t) for i in range(3)]
        rows.append(row)
    return png(w, h, rows)


out = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.abspath(__file__))
os.makedirs(out, exist_ok=True)
for name, (w, h, s) in (("icon.png", (192, 192, 60)), ("banner.png", (960, 360, 120))):
    with open(os.path.join(out, name), "wb") as f:
        f.write(render(w, h, s))
    print("wrote", name)
