#!/usr/bin/env python3
"""python3 -I centring.py : every icon in a circle or tile, and every logo, sits in the centre, and none is a crop of a screenshot.
spec_check.py runs the same test on each frame (problems())."""
import io, asyncio, sys
from collections import Counter
from pathlib import Path
from PIL import Image

TOL = 1.0    # dp between the centre of the glyph's drawn pixels and the centre of its circle (the Material star sits 0.4 dp high by design)

FIND = '''() => { const P=document.getElementById('phone'); let k=0; const out=[];
  P.querySelectorAll('*').forEach(el=>{ if(el.closest('[data-m=statusbar],[data-m=keyboard],[data-m=qr-card]')) return;
    const r=el.getBoundingClientRect(); if(Math.abs(r.width-r.height)>1 || r.width<16 || r.width>64) return;
    const img=el.tagName==='IMG', br=getComputedStyle(el).borderTopLeftRadius;
    const round=(br.endsWith('%')?parseFloat(br)/100*r.width:parseFloat(br))>=r.width/2-1;
    const child=el.querySelector(':scope > svg, :scope > img');
    if(!img && !(round && child)) return;
    if(el.parentElement.dataset.centre) return;
    el.dataset.centre=++k; const c=child&&child.getBoundingClientRect();
    out.push({k, img, logo:el.dataset.m==='logo', dx:c?(c.x+c.width/2)-(r.x+r.width/2):0, dy:c?(c.y+c.height/2)-(r.y+r.height/2):0}) });
  return {items:out, rasters:[...P.querySelectorAll('img')].filter(i=>!i.closest('[data-m=qr-card]')).length} }'''

def offset(png, dpr):
    im = Image.open(io.BytesIO(png)).convert('RGB'); n = min(im.size); c = (n - 1) / 2
    px = [(x, y, im.getpixel((x, y))) for x in range(n) for y in range(n)]
    ring = [p for x, y, p in px if 0.70 * c <= ((x - c) ** 2 + (y - c) ** 2) ** .5 <= 0.82 * c]
    disc = Counter(ring).most_common(1)[0][0]
    ink = [(x, y) for x, y, p in px if ((x - c) ** 2 + (y - c) ** 2) ** .5 <= 0.82 * c and sum(abs(a - b) for a, b in zip(p, disc)) > 60]
    if not ink: return None
    xs, ys = [x for x, _ in ink], [y for _, y in ink]
    return (min(xs) + max(xs)) / 2 / dpr - c / dpr, (min(ys) + max(ys)) / 2 / dpr - c / dpr

async def problems(pg, name):
    "Call last for a page: element screenshots scroll it."
    found = await pg.evaluate(FIND); out = []; dpr = await pg.evaluate('devicePixelRatio')
    if found['rasters']: out.append(f"{name}: {found['rasters']} raster image(s) cut from a screenshot")
    for it in found['items']:
        if it['logo']:   # logos overlap their neighbours, so the boxes are measured, as the app centres the drawable's box
            off = (it['dx'], it['dy'])
        else:
            off = offset(await pg.locator(f"[data-centre='{it['k']}']").screenshot(), dpr)
        if off is None: out.append(f"{name}: icon {it['k']}: nothing drawn")
        elif max(abs(off[0]), abs(off[1])) > TOL: out.append(f"{name}: icon {it['k']} off centre by {off[0]:+.2f}, {off[1]:+.2f} dp")
    return out, len(found['items'])

async def main():
    from playwright.async_api import async_playwright
    png = Path(__file__).resolve().parent.parent / 'png'; bad = []; seen = 0
    async with async_playwright() as p:
        b = await p.chromium.launch()
        pages = {d: await (await b.new_context(viewport={'width': 420, 'height': 970}, device_scale_factor=d)).new_page() for d in (1.75, 2.0)}
        for f in sorted(png.glob('*.html')):
            if f.name.startswith('before-'): continue
            pg = pages[2.0 if f.stem.split('-')[1] in ('s', 'sn') else 1.75]
            await pg.goto(f.as_uri()); await pg.evaluate('document.fonts.ready')
            o, k = await problems(pg, f.stem); bad += o; seen += k
        await b.close()
    for l in bad[:int(sys.argv[1]) if len(sys.argv) > 1 else 40]: print('  ', l)
    print(f'{seen} icons measured, {len(bad)} centring problems, in {len({l.split(":")[0] for l in bad})} frames')
    return len(bad)

if __name__ == '__main__': sys.exit(1 if asyncio.run(main()) else 0)
