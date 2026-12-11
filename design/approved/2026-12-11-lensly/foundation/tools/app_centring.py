#!/usr/bin/env python3
"""python3 -I app_centring.py : centre of each wallet avatar glyph against its disc, measured on today's own render (before/h1five-d*.png)."""
from pathlib import Path
from PIL import Image
B = Path(__file__).resolve().parent.parent / 'before'
SWATCH = [(255, 159, 67), (255, 209, 102), (46, 196, 182)]
near = lambda a, b: sum(abs(x - y) for x, y in zip(a, b)) <= 24
for f in ('h1-d.png', 'h1-d-end.png', 'h1five-d.png'):
    im = Image.open(B / f).convert('RGB'); W, H = im.size
    for col in SWATCH:
        rows = [y for y in range(H) if sum(near(im.getpixel((x, y)), col) for x in range(0, 220)) > 6]
        runs = []
        for y in rows:
            if runs and y - runs[-1][-1] <= 1: runs[-1].append(y)
            else: runs.append([y])
        for r in runs:
            if len(r) < 50 or len(r) > 90: continue
            xs = [x for y in r for x in range(0, 220) if near(im.getpixel((x, y)), col)]
            x0, x1, y0, y1 = min(xs), max(xs), r[0], r[-1]; cx, cy, rad = (x0 + x1) / 2, (y0 + y1) / 2, (x1 - x0) / 2
            ink = [(x, y) for x in range(x0, x1 + 1) for y in range(y0, y1 + 1)
                   if ((x - cx) ** 2 + (y - cy) ** 2) ** .5 <= .8 * rad and not near(im.getpixel((x, y)), col)]
            if not ink: continue
            ix = (min(x for x, _ in ink) + max(x for x, _ in ink)) / 2; iy = (min(y for _, y in ink) + max(y for _, y in ink)) / 2
            print(f'{f}: disc {x1 - x0 + 1}x{y1 - y0 + 1} px at x {cx:.1f}; glyph off by {(ix - cx) / 1.75:+.2f}, {(iy - cy) / 1.75:+.2f} dp')
