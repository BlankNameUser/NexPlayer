"""Draws DLNA's package artwork into <output-dir>: icon.png (192x192)
and banner.png (960x360), a white screen with a play triangle and
three Wi-Fi arcs above it, on the module accent (the module lives in
Network, so it has no tool icon). Every pixel is sampled SUPERSAMPLE x SUPERSAMPLE times for
smooth edges. Stdlib only. Usage: python -I make_art.py <output-dir>"""
import math
import os
import struct
import sys
import zlib

ACCENT = (0x3D, 0x8B, 0xFD)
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


def in_dlna(x, y):
    """A screen outline with a play triangle, Wi-Fi arcs above it."""
    # screen: rounded-ish rectangle outline, lower part of the art
    if -0.72 <= x <= 0.72 and -0.02 <= y <= 0.70:
        inner = -0.60 <= x <= 0.60 and 0.10 <= y <= 0.58
        if not inner:
            return True
        # play triangle inside the screen
        tx, ty = x + 0.10, y - 0.34
        if -0.14 <= tx <= 0.22 and abs(ty) <= (0.22 - tx) * 0.62:
            return True
        return False
    # Wi-Fi arcs above the screen, centred at (0, -0.10)
    d = math.hypot(x, y + 0.10)
    if y + 0.10 < -0.02 and abs(x) < -(y + 0.10) * 1.25:
        for r in (0.30, 0.52, 0.74):
            if r - 0.07 <= d <= r + 0.07:
                return True
    return False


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
        "icon.png": solid(192, 192, 96, 96, 70, in_dlna),
        "banner.png": solid(960, 360, 480, 180, 130, in_dlna),
    }
    for name, data in files.items():
        with open(os.path.join(out, name), "wb") as f:
            f.write(data)
        print("wrote", name)


if __name__ == "__main__":
    main()
