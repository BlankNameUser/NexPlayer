"""Draws A-B Repeat's package artwork into <output-dir>: icon.png (192x192)
and banner.png (960x360), a white repeat loop on the module accent, plus
96x96 white-on-transparent tool icons for the player (drawn at 24dp,
72-96 px on phones, so they are never stretched): assets/ab.png (the
loop), assets/prev_frame.png (bar + left triangle) and
assets/next_frame.png (right triangle + bar). Every pixel is sampled
SUPERSAMPLE x SUPERSAMPLE times for smooth edges. Stdlib only.
Usage: python -I make_art.py <output-dir>"""
import math
import os
import struct
import sys
import zlib

ACCENT = (0xE0, 0x70, 0x3A)
WHITE = (255, 255, 255)
TOOL_PX = 96
SUPERSAMPLE = 4


def png(w, h, rows, alpha):
    raw = b"".join(b"\x00" + bytes(r) for r in rows)

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))
    ctype = 6 if alpha else 2
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, ctype, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def in_tri(x, y, a, b, c):
    def side(p, q, r):
        return (p[0] - r[0]) * (q[1] - r[1]) - (q[0] - r[0]) * (p[1] - r[1])
    d1, d2, d3 = side((x, y), a, b), side((x, y), b, c), side((x, y), c, a)
    neg = d1 < 0 or d2 < 0 or d3 < 0
    pos = d1 > 0 or d2 > 0 or d3 > 0
    return not (neg and pos)


# Repeat loop: a ring with a gap at the upper right and an arrowhead at
# the gap's lower end, pointing up into the gap (unit coords, y down).
GAP_FROM, GAP_TO = math.radians(20), math.radians(75)
_A = GAP_FROM
_P = (0.6 * math.cos(_A), -0.6 * math.sin(_A))
_T = (-math.sin(_A), -math.cos(_A))          # counter-clockwise tangent
_N = (math.cos(_A), -math.sin(_A))           # outward normal
ARROW = ((_P[0] + 0.34 * _T[0], _P[1] + 0.34 * _T[1]),
         (_P[0] + 0.24 * _N[0], _P[1] + 0.24 * _N[1]),
         (_P[0] - 0.24 * _N[0], _P[1] - 0.24 * _N[1]))


def in_loop(x, y):
    d = math.hypot(x, y)
    ang = math.atan2(-y, x) % (2 * math.pi)
    if 0.47 <= d <= 0.73 and not (GAP_FROM < ang < GAP_TO):
        return True
    return in_tri(x, y, *ARROW)


def in_next(x, y):
    if abs(y) > 0.6:
        return False
    if -0.6 <= x <= 0.3 and abs(y) <= 0.6 * (0.3 - x) / 0.9:
        return True
    return 0.42 <= x <= 0.62


def in_prev(x, y):
    return in_next(-x, y)


def coverage(shape, px, py, cx, cy, r):
    """Fraction of the pixel (px, py) inside the shape, 0.0-1.0."""
    n = SUPERSAMPLE
    hits = 0
    for sy in range(n):
        for sx in range(n):
            x = (px + (sx + 0.5) / n - cx) / r
            y = (py + (sy + 0.5) / n - cy) / r
            if shape(x, y):
                hits += 1
    return hits / (n * n)


def solid(w, h, cx, cy, r, shape):
    rows = []
    for py in range(h):
        row = []
        for px in range(w):
            c = coverage(shape, px, py, cx, cy, r)
            row += [round(ACCENT[i] + (WHITE[i] - ACCENT[i]) * c) for i in range(3)]
        rows.append(row)
    return png(w, h, rows, False)


def transparent(n, shape):
    rows = []
    r = n * 0.42
    for py in range(n):
        row = []
        for px in range(n):
            row += [255, 255, 255, round(255 * coverage(shape, px, py, n / 2, n / 2, r))]
        rows.append(row)
    return png(n, n, rows, True)


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else "."
    os.makedirs(os.path.join(out, "assets"), exist_ok=True)
    files = {
        "icon.png": solid(192, 192, 96, 96, 70, in_loop),
        "banner.png": solid(960, 360, 480, 180, 130, in_loop),
        os.path.join("assets", "ab.png"): transparent(TOOL_PX, in_loop),
        os.path.join("assets", "prev_frame.png"): transparent(TOOL_PX, in_prev),
        os.path.join("assets", "next_frame.png"): transparent(TOOL_PX, in_next),
    }
    for name, data in files.items():
        with open(os.path.join(out, name), "wb") as f:
            f.write(data)
        print("wrote", name)


if __name__ == "__main__":
    main()
