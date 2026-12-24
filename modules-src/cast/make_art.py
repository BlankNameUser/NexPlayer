"""Draws Cast's package artwork into <output-dir>: icon.png (96x96
alpha mask the host loads and tints with the theme),
assets/cast.png (96x96 outline glyph; connected state is
the same glyph blue-tinted by the host, 5.4.18 — the old
filled glyph read as a solid blue square).
Minimal cast icon: a screen with Wi-Fi arcs from the
bottom-left corner. No accent colour is baked in. Stdlib only.
Usage: python -I make_art.py <output-dir>"""
import math
import os
import struct
import sys
import zlib

SUPERSAMPLE = 4


def png(w, h, rows):
    raw = b"".join(b"\x00" + bytes(r) for r in rows)

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def in_cast(x, y, filled=False):
    """Screen outline (filled: solid screen); arcs + dot from
    the bottom-left corner. Coordinates in -1..1, y down."""
    if -0.78 <= x <= 0.78 and -0.62 <= y <= 0.62:
        if filled:
            return True
        inner = -0.62 <= x <= 0.62 and -0.46 <= y <= 0.46
        if not inner:
            # leave the bottom-left corner open for the arcs
            if x < -0.30 and y > 0.18:
                pass
            else:
                return True
    # arcs centred on the bottom-left dot at (-0.52, 0.38)
    dx, dy = x + 0.52, y - 0.38
    d = math.hypot(dx, dy)
    if d <= 0.11:
        return True
    if dx >= -0.02 and dy <= 0.02:  # upper-right quadrant
        for r in (0.30, 0.52):
            if r - 0.075 <= d <= r + 0.075:
                return True
    return False


def coverage(px, py, n, filled=False):
    hits = 0
    r = n * 0.44
    for sy in range(SUPERSAMPLE):
        for sx in range(SUPERSAMPLE):
            x = (px + (sx + 0.5) / SUPERSAMPLE - n / 2) / r
            y = (py + (sy + 0.5) / SUPERSAMPLE - n / 2) / r
            if in_cast(x, y, filled):
                hits += 1
    return hits / (SUPERSAMPLE * SUPERSAMPLE)


def mask(n, filled=False):
    rows = []
    for py in range(n):
        row = []
        for px in range(n):
            row += [255, 255, 255, round(255 * coverage(px, py, n, filled))]
        rows.append(row)
    return png(n, n, rows)


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else "."
    os.makedirs(os.path.join(out, "assets"), exist_ok=True)
    with open(os.path.join(out, "icon.png"), "wb") as f:
        f.write(mask(96))
    print("wrote icon.png")
    with open(os.path.join(out, "assets", "cast.png"), "wb") as f:
        f.write(mask(96))
    print("wrote assets/cast.png")


if __name__ == "__main__":
    main()
