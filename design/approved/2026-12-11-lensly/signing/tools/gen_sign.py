#!/usr/bin/env python3
"""Signing frames: python3 -I gen_sign.py -> png/<state>-<variant>-<pos>.html + .png, before/<state>-<variant>-<pos>.png, tools/measures.json.
Imports the approved foundation's tools and tokens (gen.py, read only). before/raw holds renders of today's code on a scratch copy."""
import json, re, sys, html, asyncio, os, shutil
from pathlib import Path
from PIL import Image

HERE = Path(__file__).resolve().parent
FOUND = HERE.parent.parent / '2026-12-11-lensly-foundation' / 'tools' / 'gen.py'
G = {'__file__': str(HERE / 'gen_sign.py'), '__name__': 'foundation'}
exec(compile(FOUND.read_text().rsplit('\nmain()', 1)[0], str(FOUND), 'exec'), G)
W = HERE.parent; OUT = W / 'png'; BEF = W / 'before'; RAW = BEF / 'raw'
REPO = G['REPO']
T, svg, topbar, capsule, textaction, footer, scroll, statusbar, css, iconbtn = (G[k] for k in
    ('T','svg','topbar','capsule','textaction','footer','scroll','statusbar','css','iconbtn'))
VARIANTS, PAL, SB = G['VARIANTS'], G['PAL'], G['SB']
CHECK, WARN, CROSS, COPY = G['CHECK'], G['WARN'], G['CROSS'], G['COPY']
e = lambda s: html.escape(s, quote=True)
CAMERA = 'M4 8h3l2-2.5h6L17 8h3a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1zM12 10a3.5 3.5 0 1 0 0 7 3.5 3.5 0 0 0 0-7z'
INFO = 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v5M12 8v.1'

# ---------------------------------------------------------------- today's dumps
LINE = re.compile(r'\[(-?\d+),(-?\d+),(-?\d+),(-?\d+)\] (CLICK )?(.*)$')
def parse(path):
    out = []
    for l in path.read_text().splitlines():
        m = LINE.match(l)
        if not m: continue
        rest = m[6].strip()
        t = re.search(r'T=(.*?) size=([\d.]+)\.sp lh=\S+ w=(\d+)', rest)
        d = re.search(r'(?:^| )D=(.*?)(?= TAG=|$)', rest)
        out.append(dict(box=[int(m[i]) for i in (1,2,3,4)], click=bool(m[5]), t=t[1].replace('\\n','\n') if t else None,
                        size=float(t[2]) if t else None, w=int(t[3]) if t else None, d=d[1].strip() if d else None))
    return out

# ---------------------------------------------------------------- logos: the app's own bundled drawables
DARK = [False]
def drawable(name, size, m=None):
    # BackdropLogo (IconBackdrop.kt): a pale mark sits on a dark disc on a light page, a dark mark on a light disc on a dark page
    disc = '#1C1C1C' if name == 'ic_algorand' and not DARK[0] else '#E6E6E6' if name in ('chain_base', 'chain_polygon') and DARK[0] else None
    if disc and size:
        inner = drawable_plain(name, round(size * 0.7, 1))
        return f"<span data-m='logo-disc' style='width:{size}px;height:{size}px;border-radius:50%;background:{disc};display:inline-flex;align-items:center;justify-content:center;flex:none'>{inner}</span>"
    return drawable_plain(name, size)

def drawable_plain(name, size):
    x = (REPO / f'shared/src/main/res/drawable/{name}.xml').read_text()
    vw = re.search(r'viewportWidth="([\d.]+)"', x)[1]; vh = re.search(r'viewportHeight="([\d.]+)"', x)[1]
    paths = ''
    for p in re.findall(r'<path(.*?)/>', x, re.S):
        d = re.search(r'pathData="([^"]+)"', p); c = re.search(r'fillColor="#(?:FF)?([0-9A-Fa-f]{6})"', p)
        rule = " fill-rule='evenodd'" if 'evenOdd' in p else ''
        if d: paths += f"<path d='{d[1]}' fill='#{c[1] if c else '888888'}'{rule}/>"
    return f"<svg data-m='logo' width='{size}' height='{size}' viewBox='0 0 {vw} {vh}' style='flex:none'>{paths}</svg>"

LOGOS = {'monad':'chain_monad','ethereum':'chain_ethereum','sepolia':'chain_ethereum','bitcoin':'chain_bitcoin','solana':'ic_solana',
         'algorand':'ic_algorand','base':'chain_base','arbitrum':'chain_arbitrum_one','hyperevm':'chain_hyper_evm',
         'optimism':'chain_optimism','polygon':'chain_polygon','bnb':'chain_binance_smart_chain','avalanche':'chain_avalanche'}
LOGO = ['chain_ethereum']
LETTER = ['?']
def logo_for(network, chain):
    ns = chain.split(':')[0]
    if ns in ('bip122',): return 'chain_bitcoin'
    if ns == 'solana': return 'ic_solana'
    if ns == 'algorand': return 'ic_algorand'
    n = (network or '').lower()
    for k, v in LOGOS.items():
        if k in n: return v
    return None   # unknown network: today's letter monogram

def logo(size):
    if LOGO[0]: return drawable(LOGO[0], size)
    return (f"<span data-m='logo' style='width:{size}px;height:{size}px;border-radius:50%;background:var(--raised);color:var(--ink);display:inline-flex;align-items:center;"
            f"justify-content:center;font:600 {size*0.6}px Archivo;flex:none;box-shadow:inset 0 0 0 1px var(--ink2)'>{LETTER[0]}</span>")

LARGE = [False]
def groups(a):
    if a.startswith('0x'):
        h = a.replace(' ', '')[2:]; parts = [h[i:i+4] for i in range(0, len(h), 4)]; parts[0] = '0x' + parts[0]
    elif ' ' in a: parts = a.split()
    else: parts = [a[i:i+4] for i in range(0, len(a), 4)]
    return ' '.join(f"<span class='g'>{p}</span>" for p in parts)

def grouped(a):
    "The grouping today's AddressText shows (taken from the model's own render when the dump has it)."
    return GROUPS.get(a) or groups(a)

GROUPS = {}
def address(a, with_logo=True, m='address'):
    ic = logo(16) if with_logo else ''
    text = f"<div class='address' data-m='{m}' style='flex:1;min-width:0;color:var(--ink);overflow-wrap:anywhere'>{grouped(a)}</div>"
    cp = f"<div data-m='copy' style='width:48px;height:48px;flex:none;display:flex;align-items:center;justify-content:center;color:var(--ink2)'>{svg(COPY,20)}</div>"
    if LARGE[0]:
        return f"<div style='padding-top:4px'><div style='display:flex'>{text}</div><div style='display:flex;align-items:center;justify-content:space-between;height:48px'>{ic or '<span></span>'}{cp}</div></div>"
    return f"<div style='display:flex;align-items:center;gap:8px;min-height:48px'>{ic}{text}{cp}</div>"

# ---------------------------------------------------------------- review components
WASH = {'spark':'spark','rose':'rose'}
def wash(tone): return f"color-mix(in srgb,var(--{tone}) 16%,var(--bg))"

def sentence_html(text):
    "Port of keepAddressesWhole: a short address stays on one line; a full one wraps between its groups, in mono."
    def short(mm): return f"<span class='g'>{mm[0]}</span>" if '…' in mm[0] and not LARGE[0] else mm[0]
    out = re.sub(r'0x[0-9A-Fa-f]{4}(?: (?:[0-9A-Fa-f]{4}|…)){1,9}(?![0-9A-Fa-f])', short, e(text))
    return re.sub(r'(0x[0-9A-Fa-f]{4}(?: [0-9A-Fa-f]{4}){9}(?:(?: [0-9A-Fa-f]{4}){6})?)(?![0-9A-Fa-f])', r"<span class='mono'>\1</span>", out)

def question(sentence, spans):
    marks = [None]*len(sentence)
    for s in spans:
        for i in range(s['s'], min(s['e'], len(sentence))): marks[i] = (s.get('mono', False), s.get('color'))
    out = ''; i = 0
    while i < len(sentence):
        j = i
        while j < len(sentence) and marks[j] == marks[i]: j += 1
        seg = sentence[i:j]
        if marks[i] is None: out += e(seg)
        else:
            mono, color = marks[i]
            if mono and '…' in seg: seg = ' '.join(f"<span class='g'>{e(p)}</span>" for p in seg.split(' ')) if LARGE[0] else f"<span class='g'>{e(seg)}</span>"
            elif mono and seg.startswith('0x'): seg = ' '.join(f"<span class='g'>{e(p)}</span>" for p in seg.split(' '))
            else: seg = e(seg)
            style = (f"color:var(--{color});" if color else '')
            out += f"<span class='{'mono' if mono else ''}' style='{style}{'font-size:.92em' if mono else ''}'>{seg}</span>"
        i = j
    return out

def kv(k, v, mono, color='ink', m='kv'):
    cls = 'rowValue' if mono else 'small'
    return (f"<div data-m='{m}' style='display:flex;flex-wrap:wrap;justify-content:space-between;align-items:baseline;column-gap:12px;padding:6px 0;border-bottom:1px solid var(--line)'>"
            + T('small', e(k), 'ink2') + T(cls, e(v), color, extra='margin-left:auto;text-align:right;max-width:100%;overflow-wrap:anywhere') + "</div>")

PARTY = ('From','To','Contract','Network','Calldata')
def label(text):
    return T('eyebrow' if text in PARTY else 'small', e(text), 'ink2', m='field-label')

def cap(text, m='caption'): return T('caption', e(text), 'ink2', m=m, extra='padding-top:2px;overflow-wrap:anywhere')

def address_notes(n, logo_on=True):
    out = ''
    if n.get('addressLike'): out += cap(ADDRESS_LIKE)
    if n.get('wallet'): out += kv('Wallet', n['wallet'], False)
    if not n.get('entry'):
        out += cap('Not in address book')
        if not n.get('internal'):
            out += cap('First time. Check every group.', 'firsttime')
            if n.get('lookalike'):
                la = n['lookalike']
                out += ("<div style='margin-top:8px'><div data-m='lookalike' style='border-radius:16px;background:" + wash('spark') + ";padding:12px 14px'>"
                        f"<div style='display:flex;gap:10px'><div style='color:var(--sparkt);padding-top:calc(var(--fs)*1px)'>{svg(WARN,18)}</div>"
                        + T('rowTitle', e(la['text']), 'sparkt', m='look-title', extra='flex:1;min-width:0') + "</div>" + address(la['address'], with_logo=False, m='look-address') + "</div></div>")
    else:
        if n.get('addressName'): out += kv('Address Name', n['addressName'], False, 'gain')
        if n.get('label'): out += kv('Address Label', n['label'], False)
        if n.get('notes'): out += kv('Address Notes', n['notes'], False)
        if n.get('allEvm'): out += cap('Saved for all EVM networks')
    return out

ADDRESS_LIKE = ''
def review_row(r, step=None):
    ind = f"margin-left:{12*r.get('depth',0)}px;" if r.get('depth') else ''
    lines = ''.join(cap(x, 'rowline') for x in r.get('lines', []))
    if step is not None:
        return (f"<div data-m='step' style='{ind}display:flex;gap:12px;padding-bottom:12px'>" + T('body', f'{step}.', 'ink2') + T('body', sentence_html(r['label']), extra='flex:1;min-width:0') + "</div>")
    t = r['type']
    if t == 'none':
        return f"<div data-m='heading' style='{ind}padding:8px 0 2px'>" + T('small', e(r['label']), 'ink2') + "</div>"
    if t == 'message':
        return (f"<div data-m='message' style='{ind}padding:8px 0;border-bottom:1px solid var(--line)'>" + label(r['label'])
                + f"<div data-m='message-block' style='background:var(--raised);border-radius:16px;padding:12px 14px;margin-top:4px'>" + T('rowValue', e(r['text']), extra='font-weight:400;font-variation-settings:"wght" 400;white-space:pre-wrap;overflow-wrap:anywhere') + "</div>" + lines + "</div>")
    if t == 'address':
        n = r.get('notes', {})
        out = f"<div data-m='party' style='{ind}padding:10px 0;border-bottom:1px solid var(--line)'>" + label(r['label'])
        if n.get('headline'):
            color = {'ACCOUNT':'gain','BOOK':'blue'}.get(n.get('role'), 'ink')
            out += T('rowTitle', e(n['headline']), color, m='party-name', extra='margin-top:2px;overflow-wrap:anywhere')
        return out + address(r['text']) + address_notes(n) + lines + "</div>"
    v = r['text']
    if '\n' not in v and len(v) <= 22 and len(v) + len(r['label']) <= 40 and not r.get('lines'):
        return f"<div style='{ind}'>" + kv(r['label'], v, True) + "</div>"
    return (f"<div data-m='review-field' style='{ind}padding:8px 0;border-bottom:1px solid var(--line)'>" + label(r['label'])
            + T('rowValue', e(v), m='field-value', extra='font-weight:400;font-variation-settings:"wght" 400;margin-top:2px;white-space:pre-wrap;overflow-wrap:anywhere') + lines + "</div>")

def checkbox(label_, on):
    return G['kit_checkbox'](e(label_), on, m='ack')

def risk(warnings, ticked):
    if not warnings:
        return f"<div data-m='nowarnings' style='display:flex;align-items:center;gap:8px;padding:4px 0;color:var(--gain)'>{svg(CHECK,20)}" + T('small', 'No warnings', 'gain') + "</div>"
    levels = [w['level'] for w in warnings]
    tone = 'rose' if any(l in ('DANGER','BLOCK') for l in levels) else ('info' if all(l == 'INFO' for l in levels) else 'spark')
    bg = 'var(--raised)' if tone == 'info' else wash(tone)
    fg = {'rose':'rose','spark':'sparkt','info':'ink2'}[tone]
    n = len(warnings)
    title = '1 Warning — Review before Signing' if n == 1 else f'{n} Warnings — Review before Signing'
    items = ''; seen = set()
    for w in warnings:
        items += "<div style='margin-top:8px'>" + T('small', sentence_html(w['text']), m='warn-body', extra='overflow-wrap:anywhere')
        a = w.get('ack')
        if a and a not in seen: seen.add(a); items += checkbox(a, a in ticked)
        items += "</div>"
    return (f"<div data-m='warning' style='border-radius:16px;background:{bg};padding:12px 14px'><div style='display:flex;gap:10px'>"
            f"<div style='color:var(--{fg});padding-top:calc(var(--fs)*1px)'>{svg(INFO if tone=='info' else WARN,18)}</div>" + T('rowTitle', title, fg, m='warn-title', extra='flex:1;min-width:0')
            + "</div>" + items + "</div>")

# Fill width of today's renders (TAG=hold-to-sign-fill over TAG=hold-to-sign): 9 and 390 of 664 px.
HOLD_FRAC = {'pressed': 1.4, 'progress': 58.7}
def hold(label_, state):
    if state in ('off', 'ready'): return G['kit_hold'](label_, state)
    # HoldToSign.kt has no press scale, so the foundation component's .98 is taken out
    return G['kit_hold'](label_, 'holding', HOLD_FRAC[state]).replace('transform:scale(.98);', '')

def today_enabled(png, raw_lines):
    "Today's Hold to Sign fill says whether it was enabled: it is far from the page colour when on, close to it when off."
    m = next((LINE.match(l) for l in raw_lines if 'TAG=hold-to-sign' in l and 'fill' not in l), None)
    if not m: return None
    x0,y0,x1,y1 = (int(m[i]) for i in (1,2,3,4))
    im = Image.open(png).convert('RGB'); page = im.getpixel((2, (y0+y1)//2)); face = im.getpixel((x1-40, (y0+y1)//2))
    return sum(abs(a-b) for a, b in zip(page, face)) > 200

def review(M, nodes, holdstate, enabled=None):
    LOGO[0] = logo_for(M['network'], M['chain']); LETTER[0] = (M['network'] or '?')[:1].upper()
    texts = [n['t'] for n in nodes if n['t']]
    hint = next((t for t in texts if t in ('Scroll to the end to review everything','Tick the checkbox above to sign','Tick the checkboxes above to sign')), None)
    hold_label = 'Hold to Sign Both' if M['signsBoth'] else 'Hold to Sign'
    name_c = 'sparkt' if M['testnet'] else 'ink'
    b = ("<div style='padding:4px 20px 0'><div data-m='netrow' style='display:flex;flex-wrap:wrap;align-items:center;gap:8px'><div style='display:flex;align-items:center;gap:8px;max-width:100%'>"
         + logo(18) + T('titleL', e(M['network']), name_c, m='network', extra='min-width:0') + "</div>"
         + (f"<span class='caption' data-m='tag' style='border:1px solid var(--sparkt);color:var(--sparkt);border-radius:6px;padding:0 6px'>Testnet</span>" if M['testnet'] else '') + "</div>")
    if M.get('detail'): b += T('caption', e(M['detail']), 'ink2', m='chain', extra='overflow-wrap:anywhere')
    b += "<div style='margin-top:8px'>"
    if M.get('networkRow'): r = M['networkRow']; b += kv(r['label'], r['text'], r['mono'])
    b += kv(M['accountLabel'], M['account'], False) + (kv('Wallet', M['wallet'], False) if M.get('wallet') else '') + (cap(M['nameNote']) if M.get('nameNote') else '') + "</div>"
    b += T('small', 'Address', 'ink2', extra='margin-top:6px') + address(M['address'])
    b += T('titleL', question(M['sentence'], M['spans']), m='question', extra='margin-top:12px;font-weight:400;font-variation-settings:"wght" 400,"wdth" 114;overflow-wrap:anywhere')
    b += "<div style='margin-top:12px'>"
    for r in M['facts']:
        if r['type'] == 'address': b += review_row(r)
        elif len(r.get('text','')) <= 22: b += kv(r['label'], r['text'], r['mono'])
        else: b += (f"<div data-m='fact' style='padding:6px 0;border-bottom:1px solid var(--line)'>" + T('small', e(r['label']), 'ink2')
                    + T('rowValue' if r['mono'] else 'small', e(r['text']), extra='overflow-wrap:anywhere') + "</div>")
    b += "</div><div style='margin-top:16px'>" + risk(M['warnings'], M['ticked']) + "</div>"
    for i, s in enumerate(M['sections']):
        b += T('titleL', e(s['heading']), m='section-title', extra=f"margin-top:{24 if i == 0 else 20}px")
        b += ''.join(review_row(r, j+1 if s['steps'] else None) for j, r in enumerate(s['rows']))
    b += "<div style='height:16px'></div></div>"
    foot = T('caption', hint, 'ink2', m='hint', extra='text-align:center;padding-bottom:6px') if hint else ''
    blocked = any(w['level'] == 'BLOCK' for w in M['warnings'])
    state = holdstate or (('ready' if enabled else 'off') if enabled is not None else ('off' if hint or blocked else 'ready'))
    foot += hold(hold_label, state) + textaction('Reject', m='reject')
    return topbar(e(M['title'])) + scroll(b) + footer(foot)

def refused(M, nodes):
    LOGO[0] = 'chain_monad'
    texts = [n['t'] for n in nodes if n['t']]
    after_note = texts[texts.index(M['reason'])+1:] if M['reason'] in texts else []
    after_note = [t for t in after_note if t != 'Back to Wallet']
    b = ("<div style='padding:20px 20px 0'>" + T('titleXL','Refused','rose',m='title') + "<div style='margin-top:16px'><div data-m='error' style='border-radius:16px;background:" + wash('rose')
         + f";padding:12px 14px;display:flex;gap:10px'><div style='color:var(--rose);padding-top:calc(var(--fs)*1px)'>{svg(CROSS,18)}</div>" + T('body', e(M['reason']), m='reason', extra='flex:1;min-width:0;overflow-wrap:anywhere') + "</div></div>")
    rows = M['rows']
    if rows:
        b += T('body', after_note[0], m='next', extra='margin-top:12px')
        i = 0
        while i < len(rows):
            r = rows[i]; i += 1
            if r['type'] != 'none':
                if r['type'] == 'address': b += "<div data-m='party' style='padding:10px 0;border-bottom:1px solid var(--line)'>" + label(r['label']) + address(r['text']) + ''.join(map(cap, r['lines'])) + "</div>"
                else: b += ("<div data-m='review-field' style='padding:10px 0;border-bottom:1px solid var(--line)'>" + label(r['label']) + T('rowValue' if r['mono'] else 'body', e(r['text']), extra='margin-top:2px;overflow-wrap:anywhere') + ''.join(map(cap, r['lines'])) + "</div>")
                continue
            blk = ''
            while i < len(rows) and rows[i]['depth'] > 0:
                x = rows[i]; i += 1
                blk += T('eyebrow', e(x['label']), 'ink2', extra='margin-top:4px;text-transform:none;letter-spacing:0') + T('rowValue', groups_words(x['text']), extra='font-weight:400;font-variation-settings:"wght" 400;overflow-wrap:anywhere')
            b += ("<div style='padding:10px 0'>" + label(r['label']) + f"<div data-m='block' style='background:var(--raised);border-radius:16px;padding:12px 14px;margin-top:4px;max-height:320px;overflow-y:auto'>{blk}</div></div>")
    b += T('body', e(after_note[-1]), 'ink2', m='next' if not rows else 'next2', extra='margin-top:12px') + "<div style='height:16px'></div></div>"
    return topbar('Sign Request') + scroll(b) + footer(capsule('Back to Wallet', m='back-to-wallet'))

def groups_words(t): return ' '.join(f"<span class='g'>{e(p)}</span>" for p in t.split(' '))

# ---------------------------------------------------------------- scan, signature, confirm
def scan(nodes, dpr, h):
    texts = [n['t'] for n in nodes if n['t']]
    title = texts[0]
    status = texts[-2]
    b = "<div style='flex:1;min-height:0;display:flex;flex-direction:column;padding:4px 20px 0'>"
    perm = next((t for t in texts if t in ('Camera Is Off','Camera Access')), None)
    if perm:
        i = texts.index(perm); body = texts[i+1]
        buttons = [t for t in texts[i+2:] if t in ('Open Settings','Allow Camera')]
        inner = (f"<div style='color:var(--ink2);display:flex;justify-content:center'>{svg(CAMERA,48)}</div>" + T('titleL', perm, m='perm-title', extra='text-align:center;margin-top:16px')
                 + T('body', e(body), 'ink2', m='perm-body', extra='text-align:center;margin-top:12px') + "<div style='margin-top:20px;display:flex;flex-direction:column;gap:8px'>"
                 + ''.join(capsule(t, 'pri' if k == 0 else 'tonal', m='perm-button') for k, t in enumerate(buttons)) + "</div>")
        b += "<div id='scroll' style='flex:1;min-height:0;overflow-y:auto;scrollbar-width:none;display:flex'><div data-m='permission' style='margin:auto 0;width:100%;padding:{0 if LARGE[0] else 24}px'>" + inner + "</div></div>"
    else:
        failed = "Couldn't read that code" in texts
        b += G['kit_scanframe'](e("Couldn't read that code") if failed else '')
    b += "<div style='height:16px;flex:none'></div>"
    if 'Scanning' in texts:
        pct = next(t for t in texts if t.endswith('%'))
        b += ("<div style='flex:none;display:flex;justify-content:space-between'>" + T('label','Scanning','ink2') + T('label',pct,'ink2') + "</div>"
              f"<div data-m='progress' style='flex:none;height:6px;border-radius:3px;background:var(--raised);margin-top:8px;overflow:hidden'><div style='height:6px;width:{pct};background:var(--ink)'></div></div><div style='height:12px;flex:none'></div>")
    b += ("<div data-m='statusbanner' style='flex:none;border-radius:16px;background:var(--raised);padding:12px 14px;display:flex;gap:10px'>"
          f"<div style='color:var(--ink2);padding-top:calc(var(--fs)*1px)'>{svg(INFO,18)}</div>" + T('small', e(status), m='status', extra='flex:1;min-width:0') + "</div></div>")
    return topbar(title) + b + footer(capsule('Cancel', m='cancel'))

def qr(nodes, png, dpr):
    texts = [n['t'] for n in nodes if n['t']]
    node = next(n for n in nodes if n['d'] and n['d'].startswith('QR code'))
    x0,y0,x1,y1 = node['box']
    img = G['data'](Image.open(png).convert('RGB').crop((x0,y0,x1,y1)))
    side = (x1-x0)/dpr
    part = next((t for t in texts if t.startswith('Part ')), None)
    b = ("<div style='padding:4px 16px 0;display:flex;flex-direction:column;min-height:100%'>" + "<div style='padding:0 4px'>" + T('small', e(texts[1]), 'ink2', m='subtitle') + "</div>"
         + f"<div style='flex:1;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:16px;padding:16px 0'>{G['kit_qr'](img, side)}"
         + (("<div data-m='part' class='label' style='border:1px solid var(--line);border-radius:999px;padding:6px 12px;color:var(--ink)'>" + part + "</div>") if part else '') + "</div></div>")
    return topbar(texts[0]) + scroll(b) + footer(capsule('Done', m='done'))

def confirm(v, fs, h, dpr, nodes, dumpname):
    texts = [n['t'] for n in nodes if n['t']]
    pw = next(n['d'] for n in nodes if n['d'] and (n['d'] == 'Password empty' or n['d'].endswith('entered')))
    n = 0 if pw == 'Password empty' else int(pw.split()[0])
    busy = 'Checking' in texts
    warn = next((t for t in texts if 'before this vault is erased' in t), None)
    # a disabled key can lose its click action in the dump while the password is checked
    G['dump'] = lambda name: [dict(x, click=True) if x['d'] and (len(x['d']) == 1 or x['d'] in ('Shift','Backspace','Hide keyboard','Symbols','Space','Done')) else x for x in nodes]
    kb = G['keyboard'](dumpname, fs, h, dpr, 'JBM', busy)
    stat = ''
    if busy: stat = "<div style='display:flex;gap:4px;align-items:center'>" + ''.join(f"<div style='width:5px;height:5px;border-radius:50%;background:var(--spark);opacity:{.25+i*.12}'></div>" for i in range(7)) + T('label','Checking','ink2',extra='margin-left:8px') + "</div>"
    elif warn: stat = T('label', e(warn), 'ink2', m='erase-warning')
    b = ("<div style='padding:4px 20px 0;display:flex;flex-direction:column;min-height:100%'>" + T('small', e(texts[1]), 'ink2', m='lead')
         + "<div style='flex:1;min-height:12px'></div>" + G['field'](n, fs) + f"<div data-m='statusline' style='min-height:calc(var(--fs)*18px);margin-top:12px'>{stat}</div><div style='flex:1;min-height:12px'></div></div>")
    return topbar(texts[0]) + scroll(b) + kb

# ---------------------------------------------------------------- states
# (id, group, title, positions): a position is (pos, raw dump name, raw suffix, anchor). anchor: None = top, 'end', or a data-m / label to bring into view.
def R(id, group, title, raw, focus=None, end=True, top=True, endraw=None):
    p = []
    if focus: p.append(('focus', raw, '~focus', focus))
    if top: p.append(('top', raw, '~top', None))
    if end: p.append(('end', endraw or raw, '' if endraw else '~end', 'end'))
    return (id, group, title, p)
def S(id, group, title, raw, pos='top'):
    return (id, group, title, [(pos, raw, '', 'end' if pos == 'end' else None)])

STATES = [
 S('scan-waiting','scan','Scan, Waiting','scan_waiting'), S('scan-progress','scan','Scan, Animated Request 40%','scan_progress'),
 S('scan-not-part','scan','Scan, Not Part of the Request','scan_not_part_of_request'), S('scan-decode-failed','scan','Scan, Code Not Readable','design_decode_failed'),
 S('scan-permission','scan','Camera Access Needed','scan_permission_needed'), S('scan-refused','scan','Camera Is Off','scan_permission_refused'),
 S('hold-pressed','hold','Hold to Sign, Pressed','design_hold_pressed','end'), S('hold-progress','hold','Hold to Sign, Holding','design_hold_progress','end'),
 R('native','hold','Native Transfer (Read to End: Ready)','tx_review_native'),
 S('sign-both','hold','Hold to Sign Both, Ready','design_sign_both_enabled','end'),
 R('to-none','names','First-Time Recipient','tx_review_to_none'), R('to-book','names','Recipient in Address Book','tx_review_to_book', focus='party'),
 R('to-internal','names','Recipient Is Your Account','tx_review_to_internal', focus='party'),
 R('lookalike-own','names','Lookalike of Your Own Account','design_lookalike_own', focus='lookalike'),
 R('approve','calls','Unlimited Token Approval, Not Ticked','design_approve_unlimited', focus='warning', end=False),
 R('approve-ticked','calls','Unlimited Token Approval, Ticked','design_approve_unlimited_ticked', focus='warning', top=False),
 R('blocked','calls','Check Owed Before Signing','tx_review_blocked', focus='warning', top=False),
 R('blocked-ticked','calls','Check Ticked','design_blocked_ticked', focus='warning', top=False),
 R('outside','calls','Network Outside the Registry','tx_review_outside_registry'),
 R('leftover','calls','Router Call That Can Leave ETH','tx_review_router_leftover', focus='warning'),
 R('listed','calls','Approved Contract Call','tx_review_whitelisted'), R('listed-params','calls','Approved Contract, With Parameters','tx_review_whitelisted_params'),
 R('listed-proxy','calls','Approved Proxy Contract','tx_review_whitelisted_proxy', focus='warning'),
 R('nested','calls','Nested Calls','tx_review_nested'), R('to-core','calls','Move to HyperCore','tx_review_move_to_hypercore'), R('to-evm','calls','Move to HyperEVM','tx_review_move_to_hyperevm'),
 R('aave','calls','Aave Supply for Another Account','tx_review_aave_supply', focus='warning'),
 R('ur-steps','calls','Router Batch, Steps','tx_review_ur_steps'), R('ur-other','calls','Router Batch Paying Another Account','tx_review_ur_steps_other', focus='warning'),
 R('permit2','calls','Permit2 Batch','ur_permit2_top_day_normal', focus='warning', endraw='ur_permit2_end_day_normal'),
 R('v4-swap','calls','Uniswap v4 Swap','v4_swap_top_day_normal', focus='warning', endraw='v4_swap_end_day_normal'),
 R('eip712','typed','Typed Data With an Empty Array','eip712_empty_array_top', endraw='eip712_empty_array_end'),
 R('eip712-domain','typed','Typed Data, Domain','eip712_empty_array_domain', focus='Domain', top=False, end=False),
 R('deadline','typed','Row Strip O1, Permit Deadline','strip_o1_deadline', focus='Deadline', top=False, end=False),
 R('destination','typed','Row Strip O2, Address in a String (Hyperliquid)','strip_o2_destination', focus='destination (string)', top=False, end=False),
 R('text','typed','Row Strip O3, Printable and Not Printable Text','strip_o3_text', focus='tag (string)', top=False, end=False),
 R('message','typed','Personal Message','tx_review_message'),
 R('btc-multi','btc','Bitcoin, Several Addresses','bitcoin_review_multi_address'), R('btc-testnet','btc','Bitcoin Testnet','bitcoin_review_testnet'),
 R('btc-warnings','btc','Bitcoin With Warnings','bitcoin_review_warnings', focus='warning'), R('btc-fee','btc','Bitcoin Fee Warnings','bitcoin_review_fee_warnings', focus='warning'),
 R('btc-marked','btc','Bitcoin, Marked Input','bitcoin_review_risk_marked', focus='warning'), R('btc-blocked','btc','Bitcoin, Blocked','bitcoin_review_blocked', focus='warning'),
 R('sol-plain','sol','Solana Transfer','solana_plain_transfer', focus='warning'), R('sol-spl','sol','Solana Token Transfer','solana_spl_transfer_checked'),
 R('sol-unknown','sol','Solana Unknown Program','solana_spl_unknown_program', focus='warning'),
 R('algo-transfer','algo','Algorand USDC Transfer','algorand_review_usdc_transfer'), R('algo-optin','algo','Algorand Opt-In','algorand_review_opt_in'),
 R('algo-optout','algo','Algorand Opt-Out','algorand_review_opt_out'), R('algo-unknown','algo','Algorand Unknown Asset','algorand_review_unknown_asset'),
 R('cancel-eth','cancel','Cancel, EVM','lensly_cancel_eth'), R('cancel-btc','cancel','Cancel, Bitcoin','lensly_cancel_btc'),
 R('cancel-sol','cancel','Cancel, Solana','lensly_cancel_sol'), R('cancel-algo','cancel','Cancel, Algorand','lensly_cancel_algo'),
 R('presign-eth','cancel','Send With Presigned Cancel, EVM','presign_lensly', endraw='presign_lensly_end'),
 R('presign-btc','cancel','Send With Presigned Cancel, Bitcoin','presign_btc', endraw='presign_btc_end'),
 R('presign-sol','cancel','Send With Presigned Cancel, Solana','presign_sol', endraw='presign_sol_end'),
 R('presign-algo','cancel','Send With Presigned Cancel, Algorand','presign_algo', endraw='presign_algo_end'),
 S('confirm','confirm','Confirm With Application Password','confirm_password'), S('confirm-checking','confirm','Checking the Password','confirm_password_checking'),
 S('confirm-warning','confirm','3 Tries Left','design_confirm_warning'),
 S('qr-single','signature','Signature, One Code','design_signature_single'), S('qr-animated','signature','Signature, Animated Codes','show_qr_animated'),
 S('refused-rekey','refused','Refused, Algorand Rekey','design_refused_rekey'),
 S('refused-clawback','refused','Refused, Algorand Clawback','algorand_review_clawback'),
]

def kind(raw):
    if raw.startswith('scan_') or raw == 'design_decode_failed': return 'scan'
    if raw.startswith('show_qr') or raw.startswith('design_signature'): return 'qr'
    if raw.startswith('confirm_') or raw == 'design_confirm_warning': return 'confirm'
    if raw.startswith('sign_refused') or raw.startswith('design_refused') or raw == 'algorand_review_clawback': return 'refused'
    return 'review'

def model(v, raw):
    p = RAW / v / (raw + '.json')
    if not p.exists(): p = RAW / 'd' / (raw + '.json')
    return json.loads(p.read_text())

def learn_groups():
    "AddressText's own grouping, as today's screens draw each address."
    for f in (RAW / 'd').glob('*.txt'):
        for l in f.read_text().splitlines():
            if 'TAG=address-text' in l:
                m = re.search(r'T=(.*?) size=', l)
                if m:
                    key = m[1].replace(' ', '')
                    parts = m[1].split(' ')
                    GROUPS[key] = ' '.join(f"<span class='g'>{p}</span>" for p in parts)

# long unbroken values (hashes, input ids) wrap inside warnings, steps and checkboxes, as they do today
WRAP = "[data-m=warning] *,[data-m=step] *,[data-m=topbar-title]{overflow-wrap:anywhere;min-width:0}"

def frame(sid, pos, v, raw, suffix, anchor):
    w,h,fs,theme,dpr = VARIANTS[v]
    LARGE[0] = G['LARGE'][0] = fs >= 1.5
    DARK[0] = theme not in ('light', 'day')
    src = RAW / v / (raw + suffix)
    if not src.with_suffix('.txt').exists(): src = RAW / v / raw
    nodes = parse(Path(str(src) + '.txt'))
    vars_ = ';'.join(f'--{k}:{c}' for k,c in PAL[theme].items())
    k = kind(raw)
    if k == 'review':
        state = {'hold-pressed':'pressed','hold-progress':'progress'}.get(sid)
        content = review(model(v, raw), nodes, state, today_enabled(str(src) + '.png', Path(str(src) + '.txt').read_text().splitlines()))
    elif k == 'refused': content = refused(model(v, raw), nodes)
    elif k == 'scan': content = scan(nodes, dpr, h)
    elif k == 'qr': content = qr(nodes, Path(str(src) + '.png'), dpr)
    else: content = confirm(v, fs, h, dpr, nodes, raw)
    js = ''
    if anchor == 'end': js = "var s=document.getElementById('scroll');if(s)s.scrollTop=1e6"
    elif anchor:
        find = (f"document.querySelector('[data-m={anchor}]')" if re.fullmatch(r'[a-z\-]+', anchor) and anchor.islower() and anchor not in ('deadline',)
                else f"[...document.querySelectorAll('[data-m=field-label],[data-m=section-title],[data-m=heading] div')].find(x=>x.textContent.trim().toLowerCase()===({json.dumps(anchor)}).toLowerCase())")
        js = f"var s=document.getElementById('scroll'),t={find};if(s&&t)s.scrollTop+=t.getBoundingClientRect().top-s.getBoundingClientRect().top-8"
    js = f"<script>document.fonts.ready.then(()=>{{{js}}})</script>" if js else ''
    doc = (f"<!doctype html><html><head><meta charset='utf-8'><style>{css()}{WRAP}</style></head><body>"
           f"<div id='phone' style='--fs:{fs};{vars_};width:{w}px;height:{h+SB}px;display:flex;flex-direction:column;overflow:hidden;background:var(--bg);color:var(--ink)'>"
           f"{statusbar()}<div style='height:{h}px;display:flex;flex-direction:column;min-height:0'>{content}</div></div>{js}</body></html>")
    return doc, Path(str(src) + '.png')

STATUS = {}
def before_png(src, out, v):
    im = Image.open(src).convert('RGB')
    c = im.getpixel((2, 2))
    key = (v, c)
    strip = STATUS[key]
    w_ = strip.width; strip = strip.copy(); strip.paste(strip.crop((w_-3, 0, w_-2, strip.height)), (w_-1, 0))   # the clip rounds up: no white column
    can = Image.new('RGB', (im.width, strip.height + im.height), c); can.paste(strip, (0, 0)); can.paste(im, (0, strip.height)); can.save(out)

async def render(jobs):
    from playwright.async_api import async_playwright
    measures = {}
    async with async_playwright() as p:
        b = await p.chromium.launch()
        pages = {}
        for dpr in (1.75, 2.0):
            ctx = await b.new_context(viewport={'width':420,'height':970}, device_scale_factor=dpr)
            pages[dpr] = await ctx.new_page()
        for name, v, src in jobs:
            w,h,fs,theme,dpr = VARIANTS[v]
            pg = pages[dpr]
            c = Image.open(src).convert('RGB').getpixel((2, 2))
            if (v, c) not in STATUS:
                fg = '#F5EFE4' if sum(c) < 200 else '#2B2530'
                tmp = OUT / '_status.html'
                tmp.write_text(f"<!doctype html><meta charset=utf-8><style>{css()}</style><body><div id='s' style='width:{w}px;height:40px;display:flex;flex-direction:column;background:rgb{c};--ink:{fg};color:{fg}'>{statusbar()}</div>")
                await pg.goto(tmp.as_uri()); await pg.evaluate('document.fonts.ready')
                shot = OUT / '_status.png'; await pg.locator('#s').screenshot(path=str(shot))
                STATUS[(v, c)] = Image.open(shot).convert('RGB').resize((720, round(40*dpr))); tmp.unlink(); shot.unlink()
            before_png(src, BEF / (name + '.png'), v)
            await pg.goto((OUT / (name + '.html')).as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(25)
            await pg.locator('#phone').screenshot(path=str(OUT / (name + '.png')))
            measures[name] = await pg.evaluate(r'''() => { const P=document.getElementById('phone').getBoundingClientRect(); const out=[];
              document.querySelectorAll('[data-m]').forEach(el=>{const r=el.getBoundingClientRect(), c=getComputedStyle(el);
                out.push({m:el.dataset.m,x:+(r.x-P.x).toFixed(2),y:+(r.y-P.y).toFixed(2),w:+r.width.toFixed(2),h:+(el.offsetHeight||r.height),fs:parseFloat(c.fontSize),lh:parseFloat(c.lineHeight),
                  radius:parseFloat(c.borderTopLeftRadius),pl:parseFloat(c.paddingLeft),pt:parseFloat(c.paddingTop),ff:c.fontFamily.split(',')[0].replace(/["']/g,''),fw:+(/"wght" (\d+)/.exec(c.fontVariationSettings)||[0,c.fontWeight])[1]})});
              return out }''')
        await b.close()
    (HERE / 'measures.json').write_text(json.dumps(measures))

def build():
    for f in OUT.glob('*'): f.unlink()
    learn_groups()
    jobs = []; index = []; missing = []
    for sid, group, title, positions in STATES:
        entry = {'id':sid, 'group':group, 'title':title, 'pos':[], 'raw':positions[0][1], 'files':{}}
        for pos, raw, suffix, anchor in positions:
            ok = True
            for v in VARIANTS:
                if not (RAW / v / (raw + '.txt')).exists(): missing.append(f'{sid} {v} {raw}'); ok = False; continue
                name = f'{sid}-{v}-{pos}'
                doc, src = frame(sid, pos, v, raw, suffix, anchor)
                (OUT / (name + '.html')).write_text(doc); jobs.append((name, v, src))
            if ok:
                entry['pos'].append(pos)
                entry['files'][pos] = raw + suffix if all((RAW / v / (raw + suffix + '.txt')).exists() for v in VARIANTS) else raw
        index.append(entry)
    asyncio.run(render(jobs))
    (HERE / 'index.json').write_text(json.dumps(index))
    print(len(jobs), 'frames;', len(STATES), 'states; missing', len(missing))
    for m in missing[:40]: print('  ', m)

if __name__ == 'foundation' or __name__ == '__main__':
    pass
build()
