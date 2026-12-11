#!/usr/bin/env python3
"""python3 -I spec_check.py : every number in spec.md against the rendered frames; content of the before in the after."""
import json, re, asyncio, sys
from pathlib import Path
ROOT = Path(__file__).resolve().parents[5]  # repository root
FOUNDATION = Path(__file__).resolve().parents[2] / 'foundation'
W = Path(__file__).resolve().parent.parent
SPEC = (W/'spec.md').read_text(); PNG = W/'png'; BEF = W/'before'
bad = []; n = 0
def check(ok, msg):
    global n; n += 1
    if not ok: bad.append(msg)

def tables():
    head = None; rows = []
    for l in SPEC.splitlines() + ['']:
        if l.startswith('|'):
            c = [x.strip() for x in l.strip('|').split('|')]
            if head is None: head = c
            elif not set(''.join(c)) <= set('-: '): rows.append(c)
        elif head is not None:
            yield head, rows; head = None; rows = []

rgb = lambda h: [int(h[i:i+2], 16)/255 for i in (1,3,5)]
lum = lambda c: sum(k*(v/12.92 if v <= .04045 else ((v+.055)/1.055)**2.4) for k, v in zip((.2126,.7152,.0722), c))
def cr(a, b):
    x, y = sorted([lum(a), lum(b)], reverse=True); return (x+.05)/(y+.05)
ISOLATES = ''.join(map(chr, (0x2068, 0x2069)))
def norm(t): return re.sub('[' + ISOLATES + ' ' + chr(10) + chr(9) + chr(160) + ']+', '', t).lower()

KT_KB = (Path(str(ROOT) + '/shared/src/main/java/app/lensly/ui/components/SecureKeyboard.kt')).read_text()
def kdp(name): return float(re.search(r'val ' + name + r' = (\d+)\.dp', KT_KB)[1])
def kstr(name): return re.search(r'const val ' + name + r' = "([a-z0-9]+)"', KT_KB)[1]
KB_FRAMES = ('g1', 'g1err', 'g1mis', 'g3', 'g3busy', 'g3warn', 'set5pw')

GATE_PAD = float(re.search(r'val md: Dp = (\d+)\.dp', (Path(str(ROOT) + '/shared/src/main/java/app/lensly/ui/theme/Tokens.kt')).read_text())[1])

def weights(total, ws):
    """Compose Row weights in whole pixels: round each share, then hand the remainder out one pixel at a time from the first child."""
    unit = total / sum(ws); px = [int(unit * w + .5) for w in ws]; rest = total - sum(px)
    for i in range(abs(rest)): px[i] += 1 if rest > 0 else -1
    return px

def key_model(screen, density):
    """Today's keys from the code constants: ten slots inside the screen's LenslySpacing.md padding; a face is its slots
    minus KEY_GAP and KEY_HEIGHT high; the half-slot inset of the middle row is touch area, not face."""
    gap, rowgap, kh = kdp('KEY_GAP'), kdp('ROW_GAP'), kdp('KEY_HEIGHT')
    inset = float(re.search(r'InsetKeys\(LETTERS_MIDDLE, inset = ([0-9.]+)f', KT_KB)[1])
    wide = float(re.search(r'ShiftKey\(slots = ([0-9.]+)f', KT_KB)[1])
    space = float(re.search(r'onKey\(shift.type\(\' \'\)\) \},\s*slots = ([0-9.]+)f', KT_KB)[1])
    switch = wide; done = wide; dismiss = 10 - (switch + 1 + space + 1 + done)
    plain = lambda chars: [(c, 1, 0, 0) for c in chars]
    middle = plain(kstr('LETTERS_MIDDLE')); middle[0] = (middle[0][0], 1, inset, 0); middle[-1] = (middle[-1][0], 1, 0, inset)
    rows = [plain(kstr('NUMBER_ROW')), plain(kstr('LETTERS_TOP')), middle,
            [('shift', wide, 0, 0)] + plain(kstr('LETTERS_BOTTOM')) + [('backspace', wide, 0, 0)],
            [('dismiss', dismiss, 0, 0), ('123', switch, 0, 0), (',', 1, 0, 0), ('space', space, 0, 0), ('.', 1, 0, 0), ('done', done, 0, 0)]]
    pad = int(GATE_PAD * density + .5); inner = int(screen * density + .5) - 2 * pad; row = int((kh + rowgap) * density + .5) / density
    out = []
    for r, keys in enumerate(rows):
        x = pad
        for (k, s, lead, trail), cell in zip(keys, weights(inner, [l + s + t for _, s, l, t in keys])):
            parts = weights(cell, [p for p in (lead, s, trail) if p]); i = 1 if lead else 0
            out.append((k, (x + sum(parts[:i])) / density + gap / 2, r * row + rowgap / 2, parts[i] / density - gap, kh)); x += cell
    return out, len(rows) * row

# (frame state, variants or None for all four): what must be fully in view for the frame to show its named state
VISIBLE = {
 'g1': ['6 more to reach 12'], 'g1err': ['Needs 12+ characters'], 'g1mis': ['Does not match. Try again.'],
 'g3': ['Unlock'], 'g3busy': ['Unlocking'], 'g3warn': ['3 tries left before this vault is erased'],
 'h1': ['Seed wallet 3 accounts', 'spending wallet 12 accounts'],
 'h1five': ['Seed wallet 3 accounts', 'spending wallet 12 accounts', 'Hardware key Single key', 'Cold storage 2 accounts', 'Trip 1 account'],
 'h1backup': ['Back Up Your 24 Words'], 'h1empty': ['Create or Restore Your First Wallet'],
 's3': ['Monad Testnet'], 's3both': ['to Savings (Exchange deposit)'],
 's5': ['Looks like Exchange deposit but differs', '0x9f8F 3b21 C44d 09aE 7F1c 55D2 a8b6 E491 7d05 79A2'],
 's14': ['This request uses something this Lensly does not know.'], 's14proxy': ['This contract is an upgradeable proxy.'],
 'set5': ['Step 1 of 2'], 'set5pw': ['Step 2 of 2'], 'onb8': ['01 abandon'],
}
def wanted(sid, v):
    m = VISIBLE[sid]
    if v in ('s', 'sn'):
        if sid == 'h1five': return ['Cold storage 2 accounts', 'Trip 1 account']   # five rows do not fit one screen at 200%
        if sid in ('g1', 'g1err'): return m + ['restored from its backup.']        # D3: the screen-lock warning stays in view
    return m
BEFORE_FOCUS = {'s3both': ('s', 'sn'), 's5': ('d', 'n', 's', 'sn'), 'h1': ('s', 'sn'), 'h1five': ('d', 'n', 's', 'sn')}
BEFORE_MARK = {'s3both': ['to Savings (Exchange deposit)'],
               's5': VISIBLE['s5'], 'h1': VISIBLE['h1'], 'h1five': VISIBLE['h1five']}

def before_visible(txt, mark, density, fs):
    """The dump holds clipped bounds: a text is in view when its box is as high as its lines."""
    for l in txt.splitlines():
        m = re.match(r'\[(\d+),(\d+),(\d+),(\d+)\] (?:CLICK )?T=(.*?) size=[\d.]+\.sp lh=([\d.]+)\.sp .*lines=(\d+)', l)
        if m and norm(mark) in norm(m[5].replace(chr(92) + 'n', ' ')):
            if int(m[4]) - int(m[2]) >= 0.75 * int(m[7]) * float(m[6]) * fs * density: return True
    return False

def before_wallet(txt, mark, density, fs):
    # a wallet row is two texts (name, accounts): match them in order of the dump
    nodes = [(m[5], int(m[4]) - int(m[2])) for m in (re.match(r'\[(\d+),(\d+),(\d+),(\d+)\] (?:CLICK )?T=(.*?) size=', l) for l in txt.splitlines()) if m]
    return any(norm(mark) in norm(a + b) and ha > 20 and hb > 20 for (a, ha), (b, hb) in zip(nodes, nodes[1:]))

JS_VISIBLE = '''(mark) => { const P=document.getElementById('phone'); const norm=t=>t.replace(/[\\s\\u{2068}\\u{2069}]+/gu,'').toLowerCase();
  const w=document.createTreeWalker(P, NodeFilter.SHOW_TEXT); let n, all='', at=[];
  while(n=w.nextNode()){ for(let i=0;i<n.data.length;i++){ const c=norm(n.data[i]); if(c){ all+=c; at.push([n,i]) } } }
  const m=norm(mark); let j=all.indexOf(m);
  while(j>=0){ const r=document.createRange(); r.setStart(at[j][0], at[j][1]); r.setEnd(at[j+m.length-1][0], at[j+m.length-1][1]+1);
    let top=-1e9, bot=1e9; for(let e=at[j][0].parentElement; e && e!==P.parentElement; e=e.parentElement){ if(getComputedStyle(e).overflowY!=='visible'){ const b=e.getBoundingClientRect(); top=Math.max(top,b.top); bot=Math.min(bot,b.bottom) } }
    const rs=[...r.getClientRects()].filter(x=>x.width); if(rs.length && rs.every(x=>x.top>=top-2 && x.bottom<=bot+2)) return true;
    j=all.indexOf(m, j+1) }
  return false }'''

JS_KEYS = '''() => { const P=document.getElementById('phone'), kb=P.querySelector('[data-m=keyboard]'); if(!kb) return null;
  const o=kb.getBoundingClientRect(), p=P.getBoundingClientRect();
  return {h:o.height, w:o.width, bottom:p.bottom-o.bottom, dim:+getComputedStyle(kb.parentElement===P?kb:kb.parentElement).opacity,
    keys:[...kb.querySelectorAll('[data-m=key]')].map(k=>{const r=k.getBoundingClientRect(), s=k.querySelector('span'), g=k.querySelector('svg');
      return {k:k.dataset.k, x:r.left-o.left, y:r.top-o.top, w:r.width, h:r.height, radius:parseFloat(getComputedStyle(k).borderRadius), alpha:+getComputedStyle(k).opacity,
        text:s?s.textContent:null, fs:s?parseFloat(getComputedStyle(s).fontSize):null, font:s?getComputedStyle(s).fontFamily.split(',')[0].replace(/["']/g,''):null,
        glyph:g?g.getBoundingClientRect().width:null}})} }'''

async def keyboard_check(pg, name, sid, v):
    kb = await pg.evaluate(JS_KEYS)
    if sid not in KB_FRAMES: check(kb is None, f'{name}: unexpected keyboard'); return
    if kb is None: check(False, f'{name}: no keyboard'); return
    width, fs = (360, 2) if v in ('s', 'sn') else (411.43, 1)
    model, height = key_model(width, 2.0 if fs == 2 else 1.75)
    gate = sid != 'set5pw'
    under = 0 if gate else GATE_PAD        # LenslyScreen pads its bottom, the gate screens do not
    check(abs(kb['h'] - height - under) <= 1 and abs(kb['bottom']) <= 1, f'{name}: keyboard height {kb["h"]:.1f} bottom {kb["bottom"]:.1f}, code {height + under:.1f} 0')
    check(len(kb['keys']) == len(model), f'{name}: {len(kb["keys"])} keys, code {len(model)}')
    today = {}
    dumpf = BEF / (('set5pw-' + v if not gate else 'g3-' + v) + '.txt')
    for l in dumpf.read_text().splitlines():
        m = re.search(r'T=(.*?) size=([\d.]+)\.sp', l)
        if m and len(m[1]) <= 5: today[m[1]] = float(m[2])
    for e, (k, x, y, w, h) in zip(kb['keys'], model):
        off = max(abs(e['x'] - x), abs(e['y'] - y), abs(e['w'] - w), abs(e['h'] - h))
        check(e['k'] == k and off <= 1, f'{name}: key {k}: {e["w"]:.1f}x{e["h"]:.1f} at {e["x"]:.1f},{e["y"]:.1f}, code {w:.1f}x{h:.1f} at {x:.1f},{y:.1f}')
        check(abs(e['radius'] - kdp('KEY_CORNER')) <= .1, f'{name}: key {k} corner {e["radius"]}')
        if sid == 'g3busy': check(abs(e['alpha'] - float(re.search(r'DISABLED_ALPHA = ([0-9.]+)f', KT_KB)[1])) < .005, f'{name}: key {k} disabled alpha {e["alpha"]}')
        if k in ('shift', 'backspace', 'done', 'dismiss'):
            check(e['glyph'] is not None and abs(e['glyph'] - kdp('GLYPH_SIZE')) <= .5, f'{name}: key {k} glyph {e["glyph"]}, code {kdp("GLYPH_SIZE")}')
        else:
            label = ('SPACE' if gate else 'Space') if k == 'space' else k
            font = 'SpaceMono' if gate else ('Archivo' if k in ('123', 'space') else 'JBM')
            size = today.get(label, 0) * fs
            if k == '123': size = min(size, (w - 4) / (0.62 * len(label)))   # large text: "123" shrinks to stay inside its key (delta-2026-12-11.md)
            check(e['text'] == label and e['font'] == font and label in today and abs(e['fs'] - size) < .1,
                  f'{name}: key {k} label {e["text"]!r} {e["font"]} {e["fs"]}, today {label!r} {font} {today.get(label)}x{fs}')

async def main():
    from playwright.async_api import async_playwright
    T = {tuple(h[:2]): rows for h, rows in tables()}
    tok = {r[0]: (r[2], r[3]) for r in T[('token','Kotlin name')]}
    types = {r[0]: r for r in T[('role','family')]}
    measures = json.loads((W/'tools/measures.json').read_text())
    kt = (Path(str(ROOT) + '/shared/src/main/java/app/lensly/ui/theme/ClearAirColors.kt')).read_text()
    for pal, i in (('ClearAirPaperPalette', 0), ('ClearAirInkPalette', 1)):
        block = kt[kt.index('val '+pal):]; block = block[:block.index(chr(10)+')')]
        for r in T[('token','Kotlin name')]:
            m = re.search(r'\b' + r[1] + r' = Color\(0xFF([0-9A-F]{6})\)', block)
            check(bool(m) and '#'+m[1] == r[2+i], f'{pal}.{r[1]} differs from {r[2+i]}')
    for r in T[('pair','light')]:
        m = re.match(r'(\w+) on (\w+)( wash)?$', r[0])
        for i in (0,1):
            if m:
                fg = rgb(tok['--'+m[1]][i]); back = rgb(tok['--'+m[2]][i])
                if m[3]: back = [.16*a + .84*b for a, b in zip(back, rgb(tok['--bg'][i]))]
            else: fg, back = rgb('#2B2530'), rgb(tok['--spark'][i])
            got = cr(fg, back); check(abs(got - float(r[1+i])) < .006 and got >= 4.5, f'contrast {r[0]} {got:.2f} vs {r[1+i]}')
    async with async_playwright() as p:
        b = await p.chromium.launch(); pg = await b.new_page(viewport={'width':420,'height':970})
        sharp = await b.new_page(viewport={'width':420,'height':970}, device_scale_factor=2)   # centring is measured on pixels
        seen = set()
        for f in sorted(PNG.glob('*.html')):
            await pg.goto(f.as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(20)
            name = f.stem; sid = name.split('-')[0]
            info = await pg.evaluate('''() => { const P=document.getElementById('phone'), s=document.getElementById('scroll');
              const roles={}; ['titleXL','titleL','topBar','rowTitle','button','body','small','caption','rowValue','address','label','eyebrow'].forEach(r=>{
                roles[r]=[...document.querySelectorAll('.'+r)].filter(e=>!e.style.fontSize&&!e.style.fontFamily&&!e.style.fontWeight&&!e.style.fontVariationSettings).map(e=>{const c=getComputedStyle(e);return [parseFloat(c.fontSize),parseFloat(c.lineHeight),+c.fontWeight]})});
              const vars={}; for(const k of P.style) if(k.startsWith('--')) vars[k]=P.style.getPropertyValue(k).trim();
              const wide=[...P.querySelectorAll('div,span')].filter(e=>{const r=e.getBoundingClientRect(), q=P.getBoundingClientRect(); return r.width&&(r.right>q.right+.5||r.left<q.left-.5)}).map(e=>e.dataset.m||e.className||e.tagName);
              return {roles, vars, wide, sb:!!P.querySelector('[data-m=statusbar]'), text:P.innerText, hs:s?s.scrollWidth-s.clientWidth:0} }''')
            check(info['sb'], f'{name}: no status bar')
            kv = name.split('-')[1]
            await keyboard_check(pg, name, sid, kv)
            if not name.endswith('-end'):
                for mark in wanted(sid, kv):
                    check(await pg.evaluate(JS_VISIBLE, mark), f'{name}: named state not in view: {mark!r}')
                if kv in BEFORE_FOCUS.get(sid, ()):
                    btxt = (BEF / (name + '.txt')).read_text(); dens, bfs = (2.0, 2) if kv in ('s', 'sn') else (1.75, 1)
                    marks = ['Cold storage 2 accounts', 'Trip 1 account'] if sid == 'h1five' and bfs == 2 else BEFORE_MARK[sid]
                    for mark in marks:
                        fn = before_wallet if sid in ('h1', 'h1five') else before_visible
                        check(fn(btxt, mark, dens, bfs), f'{name}: before frame does not show: {mark!r}')
            info['wide'] = [x for x in info['wide'] if x != 'logo']   # the collage clips its rows by design (HomeCollage.kt)
            check(not info['wide'], f'{name}: leaves the screen sideways: {info["wide"][:4]}')
            check(info['hs'] <= 0, f'{name}: scrolls sideways {info["hs"]}')
            v = kv
            mode = 1 if (v in ('n','sn') or sid in ('g1','g1err','g1mis','g3','g3busy','g3warn')) else 0
            for k, val in info['vars'].items():
                if k in tok: check(val == tok[k][mode], f'{name}: {k} {val} != {tok[k][mode]}')
            if v == 'd':
                for r, els in info['roles'].items():
                    for fs, lh, w in els:
                        seen.add(r); row = types[r]
                        check(abs(fs-float(row[3])) < .01 and abs(lh-float(row[4])) < .01 and w == int(row[2]), f'{name}: .{r} {fs}/{lh} w{w} != {row[3]}/{row[4]} w{row[2]}')
            if True:
                have = norm(info['text'])
                for l in (BEF/(name + '.txt')).read_text().splitlines():
                    m = re.search(r'T=(.*?) size=', l)
                    if m and ' CLICK ' not in l and len(m[1]) > 1:
                        s = norm(m[1].replace(chr(92)+'n', ' '))
                        check(s in have, f'{name}: before string missing in after: {m[1]!r}')
            if (W/'tools/centring.py').exists():   # last: element screenshots scroll the page
                sys.path.insert(0, str(W/'tools')); from centring import problems
                await sharp.goto(f.as_uri()); await sharp.evaluate('document.fonts.ready')
                off = (await problems(sharp, name))[0]
                check(not off, '; '.join(off[:3]))
        await b.close()
    for r in types: check(r in seen, f'type role {r} not found in any frame')
    for v, wdp, hdp, dpr, fs in T[('variant','width dp')]:
        from PIL import Image
        for f in PNG.glob('g1-' + v + '.png'):
            w, h = Image.open(f).size
            check(abs(w - float(wdp)*float(dpr)) <= 1.5 and abs(h - (float(hdp)+40)*float(dpr)) <= 1.5, f'{f.name} is {w}x{h}, spec says {wdp}x{hdp}+40 at {dpr}')
    for fr, el, prop, val in T[('frame','element')]:
        els = [e for e in measures[fr]['els'] if e['m'] == el]
        if not els: check(False, f'{fr}: no element {el}'); continue
        e = els[0]
        if prop.startswith('gap:'):
            o = next(x for x in measures[fr]['els'] if x['m'] == prop[4:]); got = e['y'] - (o['y'] + o['h'])
        else: got = e[prop]
        check(abs(got - float(val)) <= .6, f'{fr} {el} {prop}: {got:.2f} != {val}')
    cells = ' '.join(c for h, rows in tables() for row in rows + [h] for c in row)
    for l in SPEC.splitlines():
        if l.startswith('|'): continue
        for h in re.findall(r'#[0-9A-F]{6}', l): check(h in cells, f'prose colour {h} not in a table')
        for x, u in re.findall(r'(\d+(?:\.\d+)?) (dp|sp)\b', l):
            check(re.search(r'(?<![\d.])' + re.escape(x) + r'(?![\d])', cells) is not None, f'prose {x} {u} not in a table')
    print(f'{n} checks, {len(bad)} mismatches')
    for m in sorted(set(bad))[:int(__import__('os').environ.get('SHOW', 60))]: print('  ', m)
    sys.exit(1 if bad else 0)
asyncio.run(main())
