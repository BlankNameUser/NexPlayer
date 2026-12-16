"""Draws Hook Probe's two extra tool-button glyphs (white on transparent,
48x48 PNG) into assets/. Stdlib only. Test module, not for release."""
import os
import struct
import sys
import zlib

N = 48


def png(pixels):
    raw = b"".join(b"\x00" + bytes(row) for row in pixels)

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", N, N, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


def draw(inside):
    rows = []
    for y in range(N):
        row = []
        for x in range(N):
            row += [255, 255, 255, 255] if inside(x, y) else [0, 0, 0, 0]
        rows.append(row)
    return png(rows)


def seek(x, y):
    # two right-pointing triangles (fast forward)
    for x0 in (8, 24):
        if x0 <= x < x0 + 16 and abs(y - 24) <= (x - x0) * -1 + 16 and abs(y - 24) <= 14:
            return True
    return False


def sub(x, y):
    frame = 6 <= x < 42 and 10 <= y < 38 and not (9 <= x < 39 and 13 <= y < 35)
    lines = (13 <= x < 35 and 22 <= y < 25) or (13 <= x < 28 and 28 <= y < 31)
    return frame or lines


out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "assets")
os.makedirs(out, exist_ok=True)
for name, fn in (("probe_seek.png", seek), ("probe_sub.png", sub)):
    with open(os.path.join(out, name), "wb") as f:
        f.write(draw(fn))
    print("wrote", name)
