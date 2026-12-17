"""Draws the Subtitles module's package artwork: icon.png (192x192) and
banner.png (960x360), a white speech bubble with two text lines on the
module accent. Stdlib only. Usage: python -I make_art.py <output-dir>"""
import os
import struct
import sys
import zlib

ACCENT = (0xE0, 0x7A, 0x5F)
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
    """Unit-sized speech bubble centred on (0,0); text lines cut out."""
    bubble = in_rounded_box(x, y + 0.1, 1.0, 0.65, 0.25)
    # tail: small triangle under the bubble's left half
    tail = 0.55 <= y <= 0.95 and -0.55 <= x <= -0.15 and (x + 0.55) >= (y - 0.55) * 1.0
    if not (bubble or tail):
        return False
    for ly, lw in ((-0.25, 0.65), (0.15, 0.45)):
        if abs(y - ly) <= 0.08 and abs(x) <= lw:
            return False
    return True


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
