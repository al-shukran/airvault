#!/usr/bin/env python3
"""python3 -I spec_check.py : spec.md numbers against the rendered frames; today's content and named state in every after."""
import json, re, asyncio, sys, os
from pathlib import Path
ROOT = Path(__file__).resolve().parents[5]  # repository root
FOUNDATION = Path(__file__).resolve().parents[2] / 'foundation'
W = Path(__file__).resolve().parent.parent
SPEC = (W/'spec.md').read_text(); PNG = W/'png'; RAW = W/'before/raw'
FOUND = W.parent/'2026-12-11-lensly-foundation'
REPO = Path(str(ROOT) + '/shared/src/main/java/app/lensly/ui')
bad = []; n = 0
def check(ok, msg):
    global n; n += 1
    if not ok: bad.append(msg)

def tables(text):
    head = None; rows = []
    for l in text.splitlines() + ['']:
        if l.startswith('|'):
            c = [x.strip() for x in l.strip('|').split('|')]
            if head is None: head = c
            elif not set(''.join(c)) <= set('-: '): rows.append(c)
        elif head is not None:
            yield head, rows; head = None; rows = []

STRIP = '[' + chr(0x2068) + chr(0x2069) + r'\s' + chr(160) + ']+'
def norm(t): return re.sub(STRIP, '', t).lower()
LINE = re.compile(r'^\[(-?\d+),(-?\d+),(-?\d+),(-?\d+)\] (.*)$')
def dump(path):
    out = []
    for l in path.read_text().splitlines():
        m = LINE.match(l.strip())
        if not m: continue
        t = re.search(r'T=(.*?) size=[\d.]+\.sp lh=([\d.]+)\.sp w=\d+ lines=(\d+)', m[5]); d = re.search(r' D=(.*?)(?: TAG=|$)', ' ' + m[5])
        out.append({'box': [int(m[i]) for i in range(1,5)], 't': t[1].replace(chr(92)+'n', ' ') if t else '', 'lh': float(t[2]) if t else 0, 'lines': int(t[3]) if t else 0, 'd': d[1] if d else ''})
    return out

def before_visible(nodes, mark, density, fs):
    """The dump holds clipped bounds: a text is in view when its box is about as high as its lines."""
    return any(norm(mark) in norm(x['t']) and x['box'][3] - x['box'][1] >= .6 * x['lines'] * x['lh'] * fs * density for x in nodes if x['t'])

def key_model(screen, density):
    kt = (REPO/'components/SecureKeyboard.kt').read_text()
    kdp = lambda name: float(re.search(r'val ' + name + r' = (\d+)\.dp', kt)[1])
    kstr = lambda name: re.search(r'const val ' + name + r' = "([a-z0-9]+)"', kt)[1]
    md = float(re.search(r'val md: Dp = (\d+)\.dp', (REPO/'theme/Tokens.kt').read_text())[1])
    gap, rowgap, kh = kdp('KEY_GAP'), kdp('ROW_GAP'), kdp('KEY_HEIGHT')
    inset = float(re.search(r'InsetKeys\(LETTERS_MIDDLE, inset = ([0-9.]+)f', kt)[1]); wide = float(re.search(r'ShiftKey\(slots = ([0-9.]+)f', kt)[1])
    space = float(re.search(r"onKey\(shift.type\(' '\)\) \},\s*slots = ([0-9.]+)f", kt)[1]); dismiss = 10 - (wide + 1 + space + 1 + wide)
    def weights(total, ws):
        unit = total / sum(ws); px = [int(unit * w + .5) for w in ws]; rest = total - sum(px)
        for i in range(abs(rest)): px[i] += 1 if rest > 0 else -1
        return px
    plain = lambda chars: [(c, 1, 0, 0) for c in chars]
    middle = plain(kstr('LETTERS_MIDDLE')); middle[0] = (middle[0][0], 1, inset, 0); middle[-1] = (middle[-1][0], 1, 0, inset)
    rows = [plain(kstr('NUMBER_ROW')), plain(kstr('LETTERS_TOP')), middle,
            [('shift', wide, 0, 0)] + plain(kstr('LETTERS_BOTTOM')) + [('backspace', wide, 0, 0)],
            [('dismiss', dismiss, 0, 0), ('123', wide, 0, 0), (',', 1, 0, 0), ('space', space, 0, 0), ('.', 1, 0, 0), ('done', wide, 0, 0)]]
    pad = int(md * density + .5); inner = int(screen * density + .5) - 2 * pad; row = int((kh + rowgap) * density + .5) / density; out = []
    for r, keys in enumerate(rows):
        x = pad
        for (k, s, lead, trail), cell in zip(keys, weights(inner, [l + s + t for _, s, l, t in keys])):
            parts = weights(cell, [p for p in (lead, s, trail) if p]); i = 1 if lead else 0
            out.append((k, (x + sum(parts[:i])) / density + gap / 2, r * row + rowgap / 2, parts[i] / density - gap, kh)); x += cell
    return out

JS_VISIBLE = '''(mark) => { const P=document.getElementById('phone'); const norm=t=>t.replace(/[\\s\\u{2068}\\u{2069}]+/gu,'').toLowerCase();
  const w=document.createTreeWalker(P, NodeFilter.SHOW_TEXT); let n, all='', at=[];
  while(n=w.nextNode()){ for(let i=0;i<n.data.length;i++){ const c=norm(n.data[i]); if(c){ all+=c; at.push([n,i]) } } }
  const m=norm(mark); let j=all.indexOf(m);
  while(j>=0){ const r=document.createRange(); r.setStart(at[j][0], at[j][1]); r.setEnd(at[j+m.length-1][0], at[j+m.length-1][1]+1);
    let top=-1e9, bot=1e9; for(let e=at[j][0].parentElement; e && e!==P.parentElement; e=e.parentElement){ if(getComputedStyle(e).overflowY!=='visible'){ const b=e.getBoundingClientRect(); top=Math.max(top,b.top); bot=Math.min(bot,b.bottom) } }
    const rs=[...r.getClientRects()].filter(x=>x.width); if(rs.length && rs[0].top>=top-3 && rs[0].bottom<=bot+3) return true;
    j=all.indexOf(m, j+1) }
  return false }'''

INFO = '''() => { const P=document.getElementById('phone'), q=P.getBoundingClientRect(), s=document.getElementById('scroll');
  const vars={}; for(const k of P.style) if(k.startsWith('--') && k!=='--fs') vars[k]=P.style.getPropertyValue(k).trim().toUpperCase();
  const wide=[...P.querySelectorAll('div,span')].filter(e=>{const r=e.getBoundingClientRect(); return r.width&&(r.right>q.right+1||r.left<q.left-1)}).map(e=>(e.dataset.m||e.className||e.tagName)+':'+(e.textContent||'').slice(0,30)+' <'+(e.parentElement.dataset.m||''));
  const w=document.createTreeWalker(P, NodeFilter.SHOW_TEXT, {acceptNode:n=>n.parentElement.closest('[data-m=statusbar],[data-m=keyboard],svg,style,script')?2:1}); let n, texts=[];
  while(n=w.nextNode()) if(n.data.trim()) texts.push(n.data);
  const spill=[...P.querySelectorAll('div,span')].filter(e=>!e.closest('[data-m=keyboard],[data-m=statusbar]')&&e.clientWidth&&e.scrollWidth>e.clientWidth+1&&getComputedStyle(e).overflowX==='visible').map(e=>(e.dataset.m||e.className||e.tagName)+':'+(e.textContent||'').slice(0,30));
  wide.push(...spill);
  return {vars, wide, sb:!!P.querySelector('[data-m=statusbar]'), texts, all:P.textContent, hs:s?s.scrollWidth-s.clientWidth:0} }'''

JS_KEYS = '''() => { const kb=document.querySelector('[data-m=keyboard]'); if(!kb) return null; const o=kb.getBoundingClientRect();
  return [...kb.querySelectorAll('[data-m=key]')].map(k=>{const r=k.getBoundingClientRect(); return {k:k.dataset.k, x:r.left-o.left, y:r.top-o.top, w:r.width, h:r.height}}) }'''

ACK = {'approve', 'approve-ticked', 'blocked', 'blocked-ticked'}
def marks(sid, pos):
    "What has to be in view for the frame to show its named state."
    if sid in ('hold-pressed', 'hold-progress') : return ['Hold to Sign']
    if sid == 'sign-both': return ['Hold to Sign Both']
    if sid.startswith('scan-'): return {'scan-decode-failed': ["Couldn't read that code"], 'scan-permission': ['Camera Access'], 'scan-refused': ['Camera Is Off'], 'scan-not-part': ['Sign Request']}.get(sid, ['Sign Request'])
    if sid.startswith('refused'): return ['Refused']
    if sid == 'confirm-warning': return ['3 tries left before this vault is erased']
    if sid == 'confirm-checking': return ['Checking']
    if sid == 'qr-animated': return ['Part 1 of']
    if pos == 'end': return ['Reject']
    if pos != 'focus': return []
    if sid == 'lookalike-own': return ['Looks like']
    if sid in ('to-book', 'to-internal'): return ['From']
    if sid == 'eip712-domain': return ['Domain']
    if sid == 'deadline': return ['Deadline']
    if sid == 'destination': return ['destination (string)']
    if sid == 'text': return ['tag (string)']
    return ['Review before Signing']

async def main():
    from playwright.async_api import async_playwright
    T = {tuple(h[:2]): rows for h, rows in tables(SPEC)}
    tok = {r[0]: (r[1], r[2]) for r in T[('token','light')]}
    found = {r[0]: r for h, rows in tables((FOUND/'spec.md').read_text()) for r in rows if r and r[0].startswith('--')}
    for k, (lt, dk) in tok.items():
        check(k in found and lt in found[k] and dk in found[k], f'token {k} {lt} {dk} differs from the foundation spec')
    types = T[('element','role')]
    measures = json.loads((W/'tools/measures.json').read_text())
    index = json.loads((W/'tools/index.json').read_text())
    for el, role, fam, wt, size, line in types:
        hit = 0
        for name, els in measures.items():
            if not re.search(r'-d-(top|end|focus)$', name) or name.startswith('optb'): continue
            for e in els:
                if e['m'] != el: continue
                hit += 1
                want = 'Archivo' if fam.startswith('Archivo') else 'JBM'
                check(abs(e['fs']-float(size)) < .01 and abs(e['lh']-float(line)) < .01 and e['fw'] == int(wt) and e['ff'] == want,
                      f"{name} {el}: {e['ff']} {e['fw']} {e['fs']}/{e['lh']}, spec {want} {wt} {size}/{line}")
        check(hit > 0, f'type table: element {el} in no frame')
    check((W/'review.html').exists(), 'no review page')
    for el, prop, val in T[('element','property')]:
        hit = 0
        for name, els in measures.items():
            if not re.search(r'-(d|n)-(top|end|focus)$', name): continue
            for e in els:
                if e['m'] != el: continue
                hit += 1; got = e[prop]; want = float(val.lstrip('>='))
                check(got >= want - .6 if val.startswith('>=') else abs(got - want) <= .6, f'{name} {el} {prop}: {got} != {val}')
        check(hit > 0, f'measure table: element {el} in no frame')
    async with async_playwright() as p:
        b = await p.chromium.launch(); pg = await b.new_page(viewport={'width':420,'height':970})
        for s in index:
            sid = s['id']
            for pos in s['pos']:
                for v in ('d','n','s','sn'):
                    name = f'{sid}-{v}-{pos}'
                    await pg.goto((PNG/(name+'.html')).as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(15)
                    info = await pg.evaluate(INFO)
                    large = v in ('s','sn'); dens, fs = (2.0, 2) if large else (1.75, 1)
                    check(info['sb'], f'{name}: no status bar')
                    check(not info['wide'] and info['hs'] <= 0, f'{name}: leaves the screen sideways: {info["wide"][:4]}')
                    for k, val in info['vars'].items():
                        if k in tok: check(val == tok[k][1 if v in ('n','sn') else 0].upper(), f'{name}: {k} {val}')
                    # today's side: the dump the before PNG was taken from
                    raw = s['files'][pos]
                    nodes = dump(RAW/v/(raw+'.txt'))
                    family = raw.split('~')[0]
                    strings = []
                    for f in (RAW/v).glob(family + '*.txt'):
                        if f.stem == family or f.stem.startswith(family + '~'): strings += [x for d in dump(f) for x in (d['t'], d['d']) if x]
                    if sid in ('presign-eth','presign-btc','presign-sol','presign-algo','permit2','v4-swap','eip712'):
                        for f in (RAW/v).glob('*.txt'):
                            if f.stem.startswith(re.sub(r'_(top|end)(_day_normal)?$|_end$', '', family)): strings += [x for d in dump(f) for x in (d['t'], d['d']) if x]
                    if any(x.endswith(', none') for x in strings): strings.append('(none)')   # the empty array row: shown as "(none)", spoken "items, none"
                    today = norm(' '.join(strings)); mine = norm(info['all'])
                    for t in set(x['t'] for x in nodes if len(x['t']) > 1):
                        check(norm(t) in mine, f'{name}: today\'s text missing in the after: {t!r}')
                    for t in set(info['texts']):
                        check(norm(t) in today, f'{name}: text that is not on today\'s screen: {t!r}')
                    # today cuts the erase warning at 200% (reported on the review page), so its before cannot show it whole
                    for mark in (['3 tries left before this vault is'] if sid == 'confirm-warning' and large else marks(sid, pos)):
                        check(await pg.evaluate(JS_VISIBLE, mark), f'{name}: after does not show {mark!r}')
                        if sid == 'confirm-warning' and large: continue
                        check(before_visible(nodes, mark, dens, fs), f'{name}: before does not show {mark!r}')
                    if sid in ACK and pos == 'focus':
                        ok = await pg.evaluate('''()=>{const s=document.getElementById('scroll'),a=document.querySelector('[data-m=ack]'); if(!s||!a) return false; const r=a.getBoundingClientRect(),q=s.getBoundingClientRect(); return r.top>=q.top-1&&r.top<q.bottom-20}''')
                        check(ok, f'{name}: the checkbox is not in view')
                    keys = await pg.evaluate(JS_KEYS)
                    if sid.startswith('confirm'):
                        model = key_model(360 if large else 411.43, dens)
                        check(keys is not None and len(keys) == len(model), f'{name}: keyboard keys {len(keys or [])} != {len(model)}')
                        for e, (k, x, y, w, h) in zip(keys or [], model):
                            off = max(abs(e['x']-x), abs(e['y']-y), abs(e['w']-w), abs(e['h']-h))
                            check(e['k'] == k and off <= 1, f'{name}: key {k} {e["w"]:.1f}x{e["h"]:.1f} at {e["x"]:.1f},{e["y"]:.1f}, code {w:.1f}x{h:.1f} at {x:.1f},{y:.1f}')
                    else: check(keys is None, f'{name}: unexpected keyboard')
        await b.close()
    cells = ' '.join(c for h, rows in tables(SPEC) for row in rows + [h] for c in row)
    for l in SPEC.splitlines():
        if l.startswith('|') or l.startswith('Frames:'): continue
        for h in re.findall(r'#[0-9A-F]{6}', l): check(h in cells, f'prose colour {h} not in a table')
        for x, u in re.findall(r'(\d+(?:\.\d+)?) (dp|sp)\b', l):
            check(re.search(r'(?<![\d.])' + re.escape(x) + r'(?!\d)', cells) is not None, f'prose {x} {u} not in a table')
    print(f'{n} checks, {len(bad)} mismatches')
    from collections import Counter
    short = Counter(re.sub(r'-(d|n|s|sn)-(top|end|focus)', '', m) for m in bad)
    for m, c in list(short.most_common())[:int(os.environ.get('SHOW', 60))]: print(f'   {c}x {m}')
    sys.exit(1 if bad else 0)
asyncio.run(main())
