#!/usr/bin/env python3
"""python3 -I spec_check.py : spec.md against the rendered frames, today's keyboard constants, and the content of every before."""
import json, re, sys
sys.dont_write_bytecode = True
from pathlib import Path
ROOT = Path(__file__).resolve().parents[5]  # repository root
FOUNDATION = Path(__file__).resolve().parents[2] / 'foundation'
W = Path(__file__).resolve().parent.parent
SPEC = (W/'spec.md').read_text(); PNG = W/'png'; BEF = W/'before'
M = json.loads((W/'tools/measures.json').read_text()); INDEX = json.loads((W/'tools/index.json').read_text())
STATES = json.loads((W/'tools/states.json').read_text())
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


def el(frame, name): return next((e for e in M[frame]['els'] if e['m'] == name), None)
def css_vars(frame):
    t = (PNG/(frame+'.html')).read_text(); st = re.search(r"<div id='phone' style='([^']*)'", t)[1]
    return dict(re.findall(r'--(\w+):([^;]+)', st))

# 1. tables
for head, rows in tables():
    if head[:4] == ['frame', 'element', 'property', 'value']:
        for fr, name, prop, val in rows:
            e = el(fr, name)
            if e is None: check(False, f'{fr}: no element {name}'); continue
            if prop.startswith('gap:'):
                o = el(fr, prop[4:]); got = None if o is None else e['y'] - (o['y'] + o['h'])
            else: got = e[prop]
            check(got is not None and abs(got - float(val)) <= 0.6, f'{fr} {name} {prop}: spec {val}, rendered {got}')
    if head == ['token', 'light', 'dark']:
        lv, dv = css_vars('set1-d'), css_vars('set1-n')
        for tok, l, d in rows:
            check(lv.get(tok, '').upper() == l, f'token {tok} light {l} != {lv.get(tok)}')
            check(dv.get(tok, '').upper() == d, f'token {tok} dark {d} != {dv.get(tok)}')
    if head[:6] == ['role', 'font', 'weight', 'width', 'size', 'line']:
        css = (PNG/'set1-d.html').read_text()
        for role, font, wt, wd, size, line, _ in rows:
            m = re.search(r'\.' + role + r"\{([^}]*)\}", css)
            ok = bool(m) and f'*{size}px' in m[1] and f'*{line}px' in m[1] and f'font-weight:{wt};' in m[1] and f'font-family:{font};' in m[1]
            check(ok, f'role {role} differs from the frame CSS: {m[1] if m else None}')

# 2. every frame: status bar, nothing clipped, nothing wider than the phone
names = [x for v in INDEX.values() for x in v]
for name in names:
    m = M[name]
    check(any(e['m'] == 'statusbar' and e['h'] == 40 for e in m['els']), f'{name}: no status bar')
    for e in m['els']:
        if e['clip']: check(False, f"{name}: {e['m']} clipped sideways")
    if m['scroll']: check(m['scroll'][2] <= m['scroll'][3] + 1, f'{name}: scrolls sideways')
    check((PNG/(name+'.png')).exists() and (W/'before-framed'/(name+'.png')).exists(), f'{name}: png missing')

# 3. every state in every variant, with a before
for st in STATES:
    for v in ('d', 'n', 's', 'sn'):
        check(bool(INDEX.get(f'{st}-{v}')), f'{st}-{v}: no frame')

# 4. keyboards: key set, labels and rectangles against SecureKeyboard.kt
kb_frames = 0
for name in names:
    keys = [e for e in M[name]['els'] if e['m'] == 'key']
    if not keys: continue
    kb_frames += 1
    v = name.split('-')[1]; large = v in ('s', 'sn')
    width, H, dens = (360, 840, 2.0) if large else (411.43, 954.29, 1.75)
    model, total = key_model(width, dens)
    got = {e['k']: e for e in keys}
    check(sorted(got) == sorted(k for k, *_ in model), f'{name}: key set differs: missing {sorted(set(k for k, *_ in model) - set(got))}')
    top = min(e['y'] for e in keys) - model[0][2]
    for k, x, y, w, h in model:
        e = got.get(k)
        if not e: continue
        check(abs(e['x'] - x) <= 1.0 and abs(e['w'] - w) <= 1.0 and abs(e['h'] - h) <= 1.0 and abs(e['y'] - top - y) <= 1.0,
              f"{name} key {k}: got {e['x']},{e['y'] - top:.1f},{e['w']},{e['h']} want {x:.1f},{y:.1f},{w:.1f},{h}")
    check(max(e['y'] + e['h'] for e in keys) <= H + 0.5, f'{name}: keyboard off screen')

# 5. content: every text of the before is in the after
def texts(txt):
    return [m[1].replace(chr(92)+'n', ' ') for m in re.finditer(r'\] (?:CLICK )?T=(.*?) size=', txt)]
missing = {}
for name in names:
    dump = BEF/(name+'.txt')
    if not dump.exists(): continue
    state = name.split('-')[0]
    after = norm(M[name]['text'])
    for t in texts(dump.read_text()):
        if norm(t) and norm(t) not in after: missing.setdefault((state, t), []).append(name)
print('keyboard frames', kb_frames, '| frames', len(names))
json.dump([[s, t, len(f), f[:3]] for (s, t), f in missing.items()], open(W/'tools/missing.json', 'w'), indent=1)
print('before texts absent from an after:', len(missing))
# 6. icons: the foundation's check (no screenshot crop, every icon centred) on every frame
import asyncio
sys.path.insert(0, str(FOUNDATION / 'tools')); sys.dont_write_bytecode = True
from centring import problems
async def centring():
    from playwright.async_api import async_playwright
    out = []; seen = 0
    async with async_playwright() as p:
        b = await p.chromium.launch()
        pages = {d: await (await b.new_context(viewport={'width': 420, 'height': 970}, device_scale_factor=d)).new_page() for d in (1.75, 2.0)}
        for name in names:
            pg = pages[2.0 if name.split('-')[1] in ('s', 'sn') else 1.75]
            await pg.goto((PNG/(name+'.html')).as_uri()); await pg.evaluate('document.fonts.ready')
            o, k = await problems(pg, name); out += o; seen += k
        await b.close()
    return out, seen
icon_bad, icons = asyncio.run(centring())
check(not icon_bad, f'{len(icon_bad)} centring problems, e.g. ' + '; '.join(icon_bad[:12]))
print(f'{icons} icons measured on {len(names)} frames, {len(icon_bad)} centring problems')
print(f'{n} checks, {len(bad)} mismatches')
for b in bad[:60]: print(' ', b)
