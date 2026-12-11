#!/usr/bin/env python3
"""python3 -I spec_check.py : spec.md against the code and freshly rendered frames; today's content in the proposed frames.
Re-uses the checks of the foundation's spec_check.py in shape (tables, visible text, key faces)."""
import json, re, asyncio, sys, os
from pathlib import Path
ROOT = Path(__file__).resolve().parents[5]  # repository root
FOUNDATION = Path(__file__).resolve().parents[2] / 'foundation'
HERE = Path(__file__).resolve().parent; W = HERE.parent
REPO = ROOT; FND = W.parent/'2026-12-11-lensly-foundation'
PNG, BEF = W/'png', W/'before'
def load(name, tail):
    ns = {'__file__': str(HERE/name), '__name__': 'chk'}; exec(compile((HERE/name).read_text().replace(tail, ''), name, 'exec'), ns); return ns
G = load('gen.py', "\nif __name__ == '__main__': main()")
SPEC = (W/'spec.md').read_text()
bad = []; n = 0
def check(ok, msg):
    global n; n += 1
    if not ok: bad.append(msg)

def tables(text):
    head = None; rows = []; title = ''
    for l in text.splitlines() + ['']:
        if l.startswith('#'): title = l
        if l.startswith('|'):
            c = [x.strip() for x in l.strip('|').split('|')]
            if head is None: head = c
            elif not set(''.join(c)) <= set('-: '): rows.append(c)
        elif head is not None:
            yield title, head, rows; head = None; rows = []

T = list(tables(SPEC))
F = {tuple(h[:2]): rows for _, h, rows in tables((FND/'spec.md').read_text())}
kt = (REPO/'shared/src/main/java/app/lensly/ui/theme/ClearAirColors.kt').read_text()
tok = {r[0]: (r[1], r[2]) for _, h, rows in T if h[:2] == ['token', 'day'] for r in rows}
names = {r[0].lstrip('-'): r[1] for r in F[('token', 'Kotlin name')]}
for k, (day, night) in tok.items():
    for pal, val in (('ClearAirPaperPalette', day), ('ClearAirInkPalette', night)):
        block = kt[kt.index('val ' + pal):]; block = block[:block.index('\n)')]
        m = re.search(r'\b' + names.get(k, k) + r' = Color\(0xFF([0-9A-F]{6})\)', block)
        check(bool(m) and '#' + m[1] == val, f'token {k} {pal}: spec {val}, code {m and m[1]}')
types = {r[0]: r for _, h, rows in T if h[:2] == ['role', 'family'] for r in rows}
for r in F[('role', 'family')]:
    mine = types.get(r[0])
    check(bool(mine) and [float(mine[i]) for i in (2, 3, 4, 5)] == [float(r[i]) for i in (2, 3, 4, 5)], f'type role {r[0]} differs from the foundation')

# every file:line in the spec points at a function
for path, line in re.findall(r'\x60([\w/\-]*?\w+\.kt):(\d+)\x60', SPEC):
    hits = [REPO/path] if '/' in path else [p for root in ('app/src/main', 'shared/src/main', 'vault-gate/src/main') for p in (REPO/root).rglob(path)]
    check(any(p.exists() and 'fun ' in p.read_text().splitlines()[int(line) - 1] for p in hits), f'{path}:{line} is not a function')

KB = (REPO/'shared/src/main/java/app/lensly/ui/components/SecureKeyboard.kt').read_text()
def kdp(name): return float(re.search(r'val ' + name + r' = (\d+)\.dp', KB)[1])
MID = float(re.search(r'InsetKeys\(LETTERS_MIDDLE, inset = ([0-9.]+)f', KB)[1])
HEXKB = KB[KB.index('fun SecureHexKeyboard'):KB.index('private fun Modifier.keyboardSurface')]
HEXMID = float(re.search(r'InsetKeys\(HEX_LETTER_ROW, inset = ([0-9.]+)f', HEXKB)[1])
hslots = {k: (float(re.search(k + r'\(slots = ([0-9.]+)f', HEXKB)[1]), float((re.search(k + r'\([^)]*?trail = ([0-9.]+)f', HEXKB) or [0, 0])[1])) for k in ('DismissKey', 'DoneKey')}
HID = {'Shift': 'shift', 'Backspace': 'backspace', 'Hide keyboard': 'dismiss', 'Done': 'done', 'Symbols': '123', 'Space': 'space'}

def todays_keys(dumpf, dpr):
    """Today's key faces: each touch box of today's render, less the touch-only slots the code gives it, less KEY_GAP and ROW_GAP."""
    keys = {}
    for l in dumpf.read_text().splitlines():
        m = re.match(r'\[(\d+),(\d+),(\d+),(\d+)\] CLICK +D=(.+?) ?$', l)
        if m:
            d = m[5].strip()
            if len(d) == 1 or d in HID: keys[d] = [int(m[i]) / dpr for i in (1, 2, 3, 4)]
    qwerty = 'l' in keys; out = {}
    for d, (x0, y0, x1, y1) in keys.items():
        one = keys['b'][2] - keys['b'][0]
        if qwerty and d == 'a': x0 = x1 - (x1 - x0) / (1 + MID)
        if qwerty and d == 'l': x1 = x0 + (x1 - x0) / (1 + MID)
        if not qwerty:
            if d == 'a': x0 = x1 - (x1 - x0) / (1 + HEXMID)
            if d == 'x': x1 = x0 + (x1 - x0) / (1 + HEXMID)
            for key, desc in (('DismissKey', 'Hide keyboard'), ('DoneKey', 'Done')):
                s, t = hslots[key]
                if d == desc: x1 = x0 + (x1 - x0) * s / (s + t)
        g, r = kdp('KEY_GAP'), kdp('ROW_GAP')
        out[HID.get(d, d)] = (x0 + g / 2, y0 + r / 2 + 40, x1 - x0 - g, y1 - y0 - r)
    return out

# what must be in view for a frame to show its named state
VIS = {
 'create_password_enter_empty': ['Set Password'], 'create_password_enter_too_weak': ['Too easy to guess. Add variety.'], 'create_password_confirm': ['Re-enter to confirm'], 'create_password_creating': ['Creating Vault'],
 'confirm_password': ['Enter your Application Password to sign.'], 'confirm_password_checking': ['Checking'], 'confirm_password_warning': ['3 tries left before this vault is erased'],
 'unlock_idle': ['Unlock'], 'unlock_biometric_off': ['Biometric unlock is off. Type your password.'], 'unlock_refused': ['Unlock'],
 'unavailable_screen': ['Lensly cannot open on this device.'], 'unavailable_damaged': ['The vault files are incomplete'], 'unavailable_no_screen_lock': ['Set a screen lock first.'], 'unavailable_wallet': ['This wallet could not be read.'],
 'app_unreadable': ['This App Could Not Be Read'], 'wallet_detail_unreadable_app': ['Could not be read'], 'wallets_unreadable_app': ['Bitcoin App could not be read'],
 'home_first_run': ['Back Up Your 24 Words'], 'home_no_wallets': ['Create or Restore Your First Wallet'], 'wallet_start_screen': ['New Wallet'],
 'ceremony_choice': ['Roll Dice', 'Flip Coins'], 'ceremony_choice_expanded': ['Tap to collapse'], 'skip_warning_screen': ['Device-Generated'], 'ceremony_result': ['Compare'],
 'mnemonic_confirm_question': ['Word #7'], 'mnemonic_confirm_wrong_word': ['Wrong word. The quiz starts again.'],
 'restore_empty_screen': ['Type word 1'], 'restore_suggestions_screen': ['ability'], 'restore_no_match_screen': ['No word starts with these letters'], 'restore_longest_words_screen': ['Type word 13'],
 'restore_complete_screen': ['All 24 words entered', 'Check Words'], 'restore_invalid_checksum_screen': ['Invalid Checksum', 'Check Words'],
 'dice_entry_shuffling': ['Shuffling'], 'coin_entry_shuffling': ['Shuffling'], 'dice_entry_full_strength': ['Full 256-bit'],
 'dice_entry_minimum_reached': ['Minimum reached'], 'coin_entry_minimum_reached': ['Minimum reached'], 'dice_entry_below_minimum': ['At least 50 rolls'],
 'dice_entry_empty': ['Tap a face to start.'], 'coin_entry_empty': ['Tap a face to start.'],
 'passphrase_ask_screen': ['Part of the Backup'], 'passphrase_enter_screen': ['Passphrase'], 'passphrase_empty_enter_screen': ['Leave empty for no passphrase.'], 'passphrase_mismatch_screen': ['Does not match. Try again.'],
 'passphrase_ledger_warning_screen': ["This passphrase can't be typed on a Ledger"], 'passphrase_backup_screen': ['I wrote the passphrase down separately'],
 'wallet_name_empty_screen': ['Leave empty to use Wallet 1'], 'wallet_name_typed_screen': ['Up to 32 characters'], 'wallet_name_full_screen': ['Name is full'],
 'key_entry_empty': ['0 characters'], 'key_entry_typing': ['40 characters'], 'key_entry_refused': ['Not a private key. Check the 64 hex digits.'], 'key_address': ['0x0123 4567 89ab'],
 'key_backup_not_copied': ['I copied the key onto my backup'], 'key_backup_copied': ['I copied the key onto my backup'],
 'registry_import_idle': ['Catalog'], 'registry_import_checking': ['Checking the Package'], 'registry_import_installed': ['Installed · sequence 7'], 'registry_import_refused': ['Signature check failed.'], 'registry_import_refused_newer_lensly': ['This phone cannot read this package.'],
}

JS = '''() => { const P=document.getElementById('phone'), s=document.getElementById('scroll'), q=P.getBoundingClientRect();
  const wide=[...P.querySelectorAll('div,span')].filter(e=>{const r=e.getBoundingClientRect(); if(!r.width||(r.right<=q.right+.5&&r.left>=q.left-.5)) return false;
     for(let a=e.parentElement;a&&a!==P;a=a.parentElement){ if(getComputedStyle(a).overflowX!=='visible'){ const b=a.getBoundingClientRect(); if(b.right<=q.right+.5) return false } } return true }).map(e=>e.dataset.m||e.className||e.tagName);
  const cut=[...P.querySelectorAll('span,div')].filter(e=>!e.closest('[data-m=recent]')&&e.dataset.m!=='recent'&&[...e.childNodes].some(c=>c.nodeType===3&&c.data.trim())&&e.clientWidth&&e.scrollWidth>e.clientWidth+1&&getComputedStyle(e).overflowX!=='visible').map(e=>e.innerText.slice(0,30));
  const texts=[]; const w=document.createTreeWalker(P, NodeFilter.SHOW_TEXT); let t; while(t=w.nextNode()){ const el=t.parentElement; if(t.data.trim()&&!el.closest('[data-m=statusbar],[data-m=key],style,script')) texts.push(t.data.trim()) }
  const roles={}; ['titleXL','titleL','topBar','rowTitle','button','body','small','caption','rowValue','address','label','eyebrow'].forEach(r=>{
    roles[r]=[...document.querySelectorAll('.'+r)].filter(e=>!e.style.fontSize&&!e.style.fontWeight&&!e.style.fontFamily).map(e=>{const c=getComputedStyle(e);return [parseFloat(c.fontSize),parseFloat(c.lineHeight),+c.fontWeight]})});
  const keys=[...P.querySelectorAll('[data-m=key]')].map(k=>{const r=k.getBoundingClientRect(), sp=k.querySelector('span'); return {k:k.dataset.k,x:r.left-q.left,y:r.top-q.top,w:r.width,h:r.height,radius:parseFloat(getComputedStyle(k).borderRadius),fs:sp?parseFloat(getComputedStyle(sp).fontSize):null,text:sp?sp.textContent:null}});
  return {wide, cut, texts, roles, keys, all:P.innerText, sb:!!P.querySelector('[data-m=statusbar]'), hs:s?s.scrollWidth-s.clientWidth:0} }'''

def norm(t): return re.sub(r'[\s⁨⁩]+', '', t.replace('\\n', ' ')).lower()
def dumps(state, v):
    out = []
    for end in ('', '-end'):
        p = BEF/f'{state}-{v}{end}.txt'
        if p.exists(): out += p.read_text().splitlines()
    return out
def strings(lines):
    out = []
    for l in lines:
        m = re.search(r'\bT=(.*?) size=', l) or re.search(r'\bD=(.*?) ?$', l)
        if m: out.append(m[1])
    return out

def parse_rows():
    out = {}
    for title, h, rows in T:
        if h[:3] == ['element', 'count', 'x']: out[title.split(': ')[-1]] = rows
    return out

async def main():
    from playwright.async_api import async_playwright
    spec_rows = parse_rows()
    check(set(spec_rows) == set(G['STATES']), f'screens in section 8 differ: {set(G["STATES"]) ^ set(spec_rows)}')
    tmp = PNG/'_check.html'; count = 0
    async with async_playwright() as p:
        b = await p.chromium.launch()
        for dpr in (1.75, 2.0):
            pg = await (await b.new_context(viewport={'width': 420, 'height': 970}, device_scale_factor=dpr)).new_page()
            for state, (sid, _, force) in G['STATES'].items():
                for v, (wdp, hdp, fs, theme, d2) in G['VARIANTS'].items():
                    if d2 != dpr: continue
                    for end in (False, True):
                        name = f"{state}-{v}{'-end' if end else ''}"
                        if end and not (PNG/(name + '.png')).exists(): continue
                        count += 1
                        tmp.write_text(G['frame'](state, v, end)); await pg.goto(tmp.as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(30)
                        i = await pg.evaluate(JS)
                        check((PNG/(name + '.png')).exists(), f'{name}: no png')
                        check(i['sb'], f'{name}: no status bar')
                        check(not i['wide'] and i['hs'] <= 0, f'{name}: leaves the screen sideways {i["wide"][:4]}')
                        check(not i['cut'], f'{name}: text cut sideways {i["cut"][:4]}')
                        if not end:
                            for mark in VIS.get(state, []):
                                check(await pg.evaluate(VISIBLE_JS, mark), f'{name}: named state not in view: {mark!r}')
                        before = dumps(state, v)
                        have = norm(i['all'])
                        for s in strings([l for l in before if ' T=' in l]):
                            if len(s) > 1: check(norm(s) in have, f'{name}: today string missing: {s!r}')
                        old = norm(' '.join(strings(before)))
                        for t in i['texts']:
                            check(norm(t) in old, f'{name}: string not on today screen: {t!r}')
                        if state in ('restore_complete_screen', 'restore_invalid_checksum_screen'): check(not i['keys'], f'{name}: keyboard shown, the app puts it down')
                        # keys: gate pages are held to today's unlock dump, which is the only unclipped gate keyboard at large text
                        if i['keys']:
                            dumpf = BEF/(f'unlock_idle-{v}.txt' if sid in ('GATE-1', 'GATE-3', 'GATE-4') else f"{state.replace('_checking', '')}-{v}.txt")
                            today = todays_keys(dumpf, dpr)
                            check({k['k'] for k in i['keys']} == set(today), f'{name}: keys {sorted(set(today) ^ {k["k"] for k in i["keys"]})} differ')
                            for k in i['keys']:
                                if k['k'] not in today: continue
                                x, y, w, h = today[k['k']]
                                off = max(abs(k['x'] - x), abs(k['y'] - y), abs(k['w'] - w), abs(k['h'] - h))
                                check(off <= 1.2, f'{name}: key {k["k"]} {k["w"]:.1f}x{k["h"]:.1f} at {k["x"]:.1f},{k["y"]:.1f}, today {w:.1f}x{h:.1f} at {x:.1f},{y:.1f}')
                                check(abs(k['radius'] - kdp('KEY_CORNER')) < .1, f'{name}: key corner {k["radius"]}')
                        if v == 'd' and not end:
                            for r, els in i['roles'].items():
                                for size, lh, wt in els:
                                    row = types[r]
                                    check(abs(size - float(row[3])) < .01 and abs(lh - float(row[4])) < .01, f'{name}: .{r} {size}/{lh} != {row[3]}/{row[4]}')
                            m = await pg.evaluate(G['MEASURE'])
                            got = rows_of(m['els'])
                            want = spec_rows.get(state, [])
                            check(len(got) == len(want), f'{name}: {len(got)} elements, spec {len(want)}')
                            for g, s in zip(got, want):
                                same = g[0] == s[0] and g[1] == int(s[1]) and all(abs(g[j] - float(s[j])) <= .6 for j in (2, 3, 4, 5, 6))
                                check(same, f'{name}: spec row {s[:7]} measured {g[:7]}')
                        off = (await problems(pg, name))[0]   # last: element screenshots scroll the page
                        check(not off, '; '.join(off[:3]))   # icons centred, none cut from a screenshot
        await b.close()
    tmp.unlink()
    print(f'{count} frames, {n} checks, {len(bad)} mismatches')
    for m in sorted(set(bad))[:int(os.environ.get('SHOW', 40))]: print('  ', m)
    (HERE/'spec_check_result.txt').write_text(f'{count} frames, {n} checks, {len(bad)} mismatches (tools/spec_check.py).')
    sys.exit(1 if bad else 0)

def rows_of(els):
    seen = {}; order = []
    for el in els:
        m = el['m']
        if m == 'statusbar': continue
        if m in seen: seen[m][1] += 1; continue
        seen[m] = [el, 1]; order.append(m)
    res = []
    for m in order:
        el, c = seen[m]
        above = [a['y'] + a['h'] for a in els if a['m'] != 'statusbar' and a['y'] + a['h'] <= el['y'] + .1]
        res.append([m, c, el['x'], el['y'], el['w'], el['h'], el['y'] - max(above) if above else el['y'] - 40])
    return res

# the foundation's "is this text fully in view" probe
fsc = (FND/'tools/spec_check.py').read_text()
VISIBLE_JS = eval(re.search(r"JS_VISIBLE = ('''.*?''')", fsc, re.S)[1])
sys.path.insert(0, str(HERE)); from centring import problems
asyncio.run(main())
