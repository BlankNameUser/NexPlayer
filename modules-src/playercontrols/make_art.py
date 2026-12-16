"""Draws Player Controls' package artwork: icon.png (192x192) and
banner.png (960x360), a white sun and speaker on the module accent.
Stdlib only. Usage: python -I make_art.py <output-dir>"""
import math
import os
import struct
import sys
import zlib

ACCENT = (0x3F, 0x8F, 0xD2)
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


def in_sun(x, y):
    # centre (0,0), unit radius: disc plus eight rays
    d = math.hypot(x, y)
    if d <= 0.42:
        return True
    if 0.62 <= d <= 0.95:
        a = math.atan2(y, x) % (math.pi / 4)
        return min(a, math.pi / 4 - a) * d <= 0.07
    return False


def in_speaker(x, y):
    # centre (0,0), unit height: box, cone, two sound arcs
    if -0.55 <= x <= -0.25 and abs(y) <= 0.22:
        return True
    if -0.25 < x <= 0.15 and abs(y) <= 0.22 + (x + 0.25) * 1.2:
        return True
    d = math.hypot(x - 0.1, y)
    for r in (0.5, 0.78):
        if x > 0.1 and abs(d - r) <= 0.05 and abs(y) <= r * 0.7:
            return True
    return False


def render(w, h, scale, ss=3):
    """Sun left, speaker right, centred; scale is glyph radius in px."""
    cx1, cx2, cy = w / 2 - scale * 1.1, w / 2 + scale * 1.1, h / 2
    rows = []
    for py in range(h):
        row = []
        for px in range(w):
            hit = 0
            for sy in range(ss):
                for sx in range(ss):
                    fx, fy = px + (sx + .5) / ss, py + (sy + .5) / ss
                    if (in_sun((fx - cx1) / scale, (fy - cy) / scale)
                            or in_speaker((fx - cx2) / scale, (fy - cy) / scale)):
                        hit += 1
            t = hit / (ss * ss)
            row += [round(ACCENT[i] + (WHITE[i] - ACCENT[i]) * t) for i in range(3)]
        rows.append(row)
    return png(w, h, rows)


out = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.abspath(__file__))
os.makedirs(out, exist_ok=True)
for name, (w, h, s) in (("icon.png", (192, 192, 38)), ("banner.png", (960, 360, 120))):
    with open(os.path.join(out, name), "wb") as f:
        f.write(render(w, h, s))
    print("wrote", name)
