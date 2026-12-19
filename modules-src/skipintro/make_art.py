"""Draws Skip Intro's package artwork into <output-dir>: icon.png (192x192)
and banner.png (960x360), a white skip-forward glyph on the module accent,
plus assets/skip.png (48x48, white on transparent) for the player's tool
button. Stdlib only. Usage: python -I make_art.py <output-dir>"""
import os
import struct
import sys
import zlib

ACCENT = (0x7A, 0x5C, 0xFA)
WHITE = (255, 255, 255)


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


def in_glyph(x, y):
    """Skip-forward glyph in unit coordinates (-1..1 both ways): two
    right-pointing triangles and a bar."""
    if abs(y) > 0.62:
        return False
    for x0 in (-0.76, -0.12):
        # triangle from x0 to x0 + 0.62, tip at the right
        if x0 <= x <= x0 + 0.62 and abs(y) <= 0.62 * (1 - (x - x0) / 0.62):
            return True
    return 0.56 <= x <= 0.76


def glyph_at(px, py, cx, cy, r):
    return in_glyph((px + 0.5 - cx) / r, (py + 0.5 - cy) / r)


def solid(w, h, cx, cy, r):
    rows = []
    for y in range(h):
        row = []
        for x in range(w):
            row += list(WHITE if glyph_at(x, y, cx, cy, r) else ACCENT)
        rows.append(row)
    return png(w, h, rows, False)


def transparent(n):
    rows = []
    for y in range(n):
        row = []
        for x in range(n):
            row += [255, 255, 255, 255] if glyph_at(x, y, n / 2, n / 2, n * 0.42) else [0, 0, 0, 0]
        rows.append(row)
    return png(n, n, rows, True)


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else "."
    os.makedirs(os.path.join(out, "assets"), exist_ok=True)
    files = {
        "icon.png": solid(192, 192, 96, 96, 62),
        "banner.png": solid(960, 360, 480, 180, 110),
        os.path.join("assets", "skip.png"): transparent(48),
    }
    for name, data in files.items():
        with open(os.path.join(out, name), "wb") as f:
            f.write(data)
        print("wrote", name)


if __name__ == "__main__":
    main()
