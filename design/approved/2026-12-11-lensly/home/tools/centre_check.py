#!/usr/bin/env python3
"""python3 -I centre_check.py [frame.html ...] : every glyph in a circle or tile sits in its centre, and no icon or logo is a
screenshot crop. Without arguments it checks every frame of this folder."""
import sys, asyncio
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / 'png'
# glyphs whose drawing is off centre inside its own 24 dp box in the app (ProfileIcons.kt:378, 408, 462, 496). The mockup
# draws the app's vector, so these are reported, not failed.
APP_GLYPHS = {'Coffee', 'Bed', 'Gift', 'Bicycle'}
JS = r'''([exporting, appGlyphs]) => { const P=document.getElementById('phone'), bad=[], own=[]; let shapes=0;
 const mid=r=>[r.x+r.width/2, r.y+r.height/2];
 for (const im of P.querySelectorAll('img'))
   if (!['chart','qr'].includes(im.dataset.m)) bad.push('cut from a screenshot: img '+(im.dataset.m||'(no name)'));
 const qr=P.querySelector('img[data-m=qr]');
 if (qr && exporting) { const l=P.querySelector('[data-m=qr-logo]');
   if (!l) bad.push('export QR: centre logo is not the vector asset');
   else { const a=mid(l.getBoundingClientRect()), b=mid(qr.getBoundingClientRect());
     if (Math.abs(a[0]-b[0])>.5||Math.abs(a[1]-b[1])>.5) bad.push('export QR: logo off centre'); } }
 for (const e of P.querySelectorAll('div,span')) {
   const r=e.getBoundingClientRect(), c=getComputedStyle(e);
   if (r.width<14||r.width>64||Math.abs(r.width-r.height)>1||!(parseFloat(c.borderTopLeftRadius)>0)) continue;
   if (c.backgroundColor==='rgba(0, 0, 0, 0)' && !(parseFloat(c.borderTopWidth)>0)) continue;
   const g=e.querySelectorAll('svg'); if (g.length!==1 || e.textContent.trim()) continue;
   shapes++;
   const o=mid(r), b=mid(g[0].getBoundingClientRect()), who=(e.dataset.m||g[0].dataset.logo||'tile')+' '+(g[0].dataset.glyph||g[0].dataset.logo||'')+' '+Math.round(r.width)+'dp';
   let x0=1e9,y0=1e9,x1=-1e9,y1=-1e9;
   for (const s of g[0].querySelectorAll('path,circle,rect')) { if (s.closest('defs,clipPath')) continue;
     const q=s.getBBox(), m=s.getScreenCTM();
     for (const [x,y] of [[q.x,q.y],[q.x+q.width,q.y],[q.x,q.y+q.height],[q.x+q.width,q.y+q.height]]) {
       const p=new DOMPoint(x,y).matrixTransform(m); x0=Math.min(x0,p.x); x1=Math.max(x1,p.x); y0=Math.min(y0,p.y); y1=Math.max(y1,p.y); } }
   const box=[b[0]-o[0], b[1]-o[1]], ink=[(x0+x1)/2-o[0], (y0+y1)/2-o[1]];
   if (Math.max(...box.map(Math.abs))>.5) bad.push(who+': glyph box off centre by '+box.map(v=>v.toFixed(2)));
   else if (Math.max(...ink.map(Math.abs))>1.25) (appGlyphs.includes(g[0].dataset.glyph)?own:bad).push(who+': glyph drawing off centre by '+ink.map(v=>v.toFixed(2)));
 }
 return {shapes, bad, own}; }'''

async def run(files):
    from playwright.async_api import async_playwright
    shapes, bad, own = 0, [], set()
    async with async_playwright() as p:
        b = await p.chromium.launch(); pg = await (await b.new_context(viewport={'width': 420, 'height': 970})).new_page()
        for f in files:
            await pg.goto(f.as_uri()); await pg.evaluate('document.fonts.ready')
            r = await pg.evaluate(JS, [f.name.startswith('export') and not f.name.startswith(('exporttext', 'exportpw')), sorted(APP_GLYPHS)])
            shapes += r['shapes']; bad += [f'{f.stem} {x}' for x in r['bad']]; own |= set(r['own'])
        await b.close()
    return shapes, bad, own

if __name__ == '__main__':
    files = [Path(a).resolve() for a in sys.argv[1:]] or sorted(OUT.glob('*.html'))
    shapes, bad, own = asyncio.run(run(files))
    print(f'centring: {len(files)} frames, {shapes} circles and tiles, {len(bad)} failures')
    seen = {}
    for x in bad:
        k = x.split(' ', 1)[1]; seen[k] = seen.get(k, 0) + 1
    for k, n in sorted(seen.items(), key=lambda kv: -kv[1])[:25]: print(f'  {n:4d} x {k}')
    for k in sorted(own): print(f'  app draws it off centre: {k}')
    sys.exit(1 if bad else 0)
