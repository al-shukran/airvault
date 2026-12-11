#!/usr/bin/env python3
"""Lensly onboarding, gate and cover frames: python3 -I gen.py [state-prefix]  ->  png/<state>-<variant>[-end].html + .png
Imports the approved foundation's tokens and components (its gen.py, read only, with its own build step removed)."""
import json, re, sys, asyncio
from pathlib import Path
ME = Path(__file__).resolve()
W = ME.parent.parent
FOUND = W.parent / '2026-12-11-lensly-foundation'
_src = (FOUND / 'tools/gen.py').read_text().replace('\nmain()\n', '\n')
F = {'__file__': str(ME), '__name__': 'foundation'}
exec(compile(_src, 'foundation-gen', 'exec'), F)
globals().update({k: v for k, v in F.items() if not k.startswith('__') and k not in ('W', 'main', 'render', 'frame', 'STATES', 'FOCUS', 'GATE', 'e')})
import html
e = html.escape
OUT, BEF = W / 'png', W / 'before'

# ---------------------------------------------------------------- icons this area adds
CAMERA_ICON = 'M4 8h3l1.5-2h7L17 8h3v11H4zM12 10.5a3 3 0 1 0 0 6 3 3 0 0 0 0-6z'
MORE = 'M12 5v.1M12 12v.1M12 19v.1'
SKIPNONE = ''

def vector(res, size):
    "A bundled Android vector drawable (official chain or token logo)."
    return kit_vector(res, size)

def eth_logo(size=16): return vector('chain_ethereum', size)

# ---------------------------------------------------------------- components added in this area (foundation gaps)
def dp_of(sp, fs):
    """Android 14 non-linear font scaling at 200%, as today's renders show it. Used where a size is fixed by today (keyboard, entry pad)."""
    if fs < 1.5: return sp
    table = [(0, 0), (8, 16), (10, 20), (12, 24), (14, 26), (18, 30), (20, 34), (24, 36), (30, 38), (100, 100)]
    for (a, x), (b, y) in zip(table, table[1:]):
        if a <= sp <= b: return x + (y - x) * (sp - a) / (b - a)
    return sp

def page_pad(inner, top=4, m=None):
    return f"<div{f' data-m={m!r}' if m else ''} style='padding:{top}px 20px 0'>{inner}</div>"

def flex_col(inner, top=4):
    return f"<div style='padding:{top}px 20px 0;display:flex;flex-direction:column;min-height:100%'>{inner}</div>"

SPACER = "<div style='flex:1;min-height:12px'></div>"
def gap(n): return f"<div style='height:{n}px;flex:none'></div>"

def eyb(t, m='eyebrow', extra=''): return T('eyebrow', t, 'ink2', m=m, extra=extra)
def headline(t, m='title', extra='margin-top:4px'): return T('titleXL', t, m=m, extra=extra)
def lead(t, m='lead', extra='margin-top:12px', color='ink'): return T('body', t, color, m=m, extra=extra)
def sub(t, m='sub', extra='margin-top:8px', color='ink2'): return T('small', t, color, m=m, extra=extra)

def spark_note(body, title=None, m='note', extra=''):
    inner = (T('rowTitle', title, 'sparkt', m=m + '-title') if title else '') + T('small', body, m=m + '-body', extra='margin-top:4px' if title else '')
    return f"<div data-state style='margin-top:16px;{extra}'>{note('spark', inner, WARN, m)}</div>"

def rose_note(body, title=None, m='error', extra=''):
    inner = (T('rowTitle', title, 'rose', m=m + '-title') if title else '') + T('small', body, m=m + '-body', extra='margin-top:4px' if title else '')
    return f"<div data-state style='margin-top:12px;{extra}'>{note('rose', inner, CROSS, m)}</div>"

def chip(t, m='chip'):
    return f"<span data-m='{m}' class='label' style='display:inline-flex;align-items:center;min-height:24px;border:1px solid var(--line);border-radius:999px;padding:2px 12px;color:var(--ink)'>{t}</span>"

def panel(inner, m='panel', extra=''):
    return f"<div data-m='{m}' style='border-radius:16px;background:var(--raised);padding:12px 14px;{extra}'>{inner}</div>"

def hexlines(label, lines, m='panel', extra='margin-top:12px'):
    return panel(eyb(label, m=m + '-label') + ''.join(T('rowValue', ' '.join(f"<span class='g'>{g}</span>" for g in l.split()), m=m + '-line', extra='font-weight:400;margin-top:4px') for l in lines), m=m, extra=extra)

def lit(box, tone='ink'):
    "kit_textfield's focused border on a box that shows no cursor, or the warning border of a full name."
    return box.replace('border:1px solid var(--line)', f'border:2px solid var(--{tone})').replace('border:2px solid var(--ink)', f'border:2px solid var(--{tone})')

def name_field(text, placeholder, full):
    box = kit_textfield(value=text.rstrip('_'), placeholder=placeholder, focused=text.endswith('_'))
    return lit(box, 'spark' if full else 'ink')

def stepbars(n, total, m='steps', h=3, g=8):
    return (f"<div data-m='{m}' style='display:flex;gap:{g}px;margin-top:8px'>" +
            ''.join(f"<span style='flex:1;height:{h}px;border-radius:2px;background:var(--{'ink' if i < n else 'line'})'></span>" for i in range(total)) + "</div>")

def dotrow(label, m='working'):
    return (f"<div data-m='{m}' data-state style='display:flex;gap:4px;align-items:center'>" + ''.join(f"<span style='width:5px;height:5px;border-radius:50%;background:var(--spark);opacity:{.25+i*.12}'></span>" for i in range(7))
            + T('label', label, 'ink2', extra='margin-left:8px') + "</div>")

def two(a, b):
    return f"<div style='display:grid;grid-template-columns:1fr 1fr;column-gap:12px'>{a}{b}</div>"

def screen(top, body, bottom='', kb=''):
    return top + scroll(body) + (footer(bottom) if bottom else '') + kb

def vkb(name, fs, h, dpr, dim=False):
    "Today's keyboard of this very screen (geometry and labels from its own dump), colours only."
    return keyboard_any(name, fs, h, dpr, 'JBM', dim)

def keyboard_any(dumpname, fs, h, dpr, font, dim=False):
    nodes = dump(dumpname)
    labels = [n for n in nodes if n['t'] and not n['click']]
    names = {'Shift', 'Backspace', 'Hide keyboard', 'Symbols', 'Space', 'Done'}
    keys = [n for n in nodes if n['click'] and n['d'] and (len(n['d']) == 1 or n['d'] in names)]
    qwerty = any(k['d'] == 'l' for k in keys)   # only the QWERTY middle row has the half-slot touch inset beside a and l
    top = min(k['box'][1] for k in keys) / dpr; out = ''
    ids = {'Shift': 'shift', 'Backspace': 'backspace', 'Hide keyboard': 'dismiss', 'Done': 'done', 'Symbols': '123', 'Space': 'space'}
    for k in keys:
        bx0, by0, bx1, by1 = k['box']; kind = k['d']
        if qwerty and kind in ('a', 'l'):
            face = int((bx1 - bx0) * 2 / 3 + .5)
            bx0, bx1 = (bx1 - face, bx1) if kind == 'a' else (bx0, bx0 + face)
        if not qwerty:   # SecureHexKeyboard: the space beside a row is touch area, not key face
            one = next(n['box'][2] - n['box'][0] for n in keys if n['d'] == 'b')
            if kind == 'a': bx0 = bx1 - one
            if kind == 'x': bx1 = bx0 + one
            if kind == 'Hide keyboard': bx1 = bx0 + int((bx1 - bx0) * 2 / 3 + .5)
            if kind == 'Done': bx1 = bx0 + int((bx1 - bx0) * 3 / 4 + .5)
        x0, y0, x1, y1 = [v / dpr for v in (bx0, by0, bx1, by1)]
        bg = {'Backspace': 'var(--spark)', 'Done': 'var(--pri)'}.get(kind, 'var(--raised)')
        fg = {'Backspace': '#2B2530', 'Done': 'var(--onpri)'}.get(kind, 'var(--ink)')
        glyph = {'Shift': SHIFT, 'Backspace': BKSP, 'Hide keyboard': DOWN, 'Done': ENTER}.get(kind)
        if glyph: inner = svg(glyph, 18)
        else:
            lab = next((l for l in labels if k['box'][0] <= (l['box'][0] + l['box'][2]) / 2 <= k['box'][2] and k['box'][1] <= (l['box'][1] + l['box'][3]) / 2 <= k['box'][3]), None)
            if lab is None: continue
            fam = 'Archivo;font-stretch:92%' if font == 'JBM' and len(lab['t']) > 1 else font
            inner = f"<span style='font-family:{fam};font-weight:{lab['w']};font-size:{min(dp_of(lab['size'], fs), (x1-x0-8)/(0.62*len(lab['t']))) if kind == 'Symbols' else dp_of(lab['size'], fs):.2f}px;line-height:1.1;white-space:nowrap'>{e(lab['t'])}</span>"
        out += (f"<div data-m='key' data-k='{ids.get(kind, kind)}' style='position:absolute;left:{x0+2}px;top:{y0-top+4}px;width:{x1-x0-4}px;height:{y1-y0-8}px;border-radius:10px;{'opacity:.4;' if dim else ''}background:{bg};color:{fg};"
                f"display:flex;align-items:center;justify-content:center;overflow:hidden'>{inner}</div>")
    return f"<div data-m='keyboard' style='flex:none;position:relative;height:{h-top}px'>{out}</div>"

# ---------------------------------------------------------------- GATE
def unavailable(message, detail=None):
    body = ("<div style='padding:24px 20px 0'>" + headline('Not Available', extra='') + lead(message, extra='margin-top:16px')
            + (sub(detail, m='detail', extra='margin-top:12px') if detail else '') + "</div>")
    return screen('', body, capsule('Close', m='close'))

def confirm_pw(name, v, fs, h, dpr, busy=False, warn=None):
    status = dotrow('Checking') if busy else (T('label', warn, 'ink2', m='status') if warn else '')
    body = flex_col(sub('Enter your Application Password to sign.', m='lead', extra='') + SPACER + kit_textfield(dots_n=6 if not warn else 0, fs=fs)
                    + f"<div data-m='statusline' style='min-height:calc(var(--fs)*18px);margin-top:12px'>{status}</div>" + SPACER)
    return screen(topbar('Confirm'), body, kb=vkb(name.replace('_checking', ''), fs, h, dpr, busy))

F['keyboard'] = keyboard_any   # the foundation's gate() draws today's glyph sizes and the renders' key boxes

# gate(): the foundation's own password page (always dark, decision D1), for the states it did not draw
def cg(**kw):
    a = dict(eye='Step 1 of 2', steps=1, title='Set Password', chip='12+ characters, hard to guess', warn=WARNTEXT, n=0, status=None, tone='ink2'); a.update(kw)
    def build(v, fs, h, dpr, name):
        out = F['gate'](v, fs, h, dpr, a['eye'], a['steps'], a['title'], a['chip'], a['warn'], a['n'], a['status'], a['tone'])
        if fs >= 1.5 and a['title'] == 'Set Password' and a['status'] and len(a['status']) > 24:   # a two-line error: keep the warning whole (D3)
            out = out.replace('padding:24px 20px 0', 'padding:4px 20px 0').replace('margin-top:16px', 'margin-top:8px')
        return out
    return build
CONF = dict(eye='Step 2 of 2', steps=2, title='Confirm', chip='Re-enter to confirm', warn=None)
UNL = dict(eye='Application Password', steps=None, title='Unlock', chip=None, warn=None)

# ---------------------------------------------------------------- UNREADABLE APP (GATE-7)
def app_unreadable():
    note_ = (T('rowTitle', 'This App Could Not Be Read', m='note-title')
             + T('small', 'Lensly could not read what it stored for the Bitcoin App of Seed wallet, so it cannot show, change or sign with its accounts.', m='note-body', extra='margin-top:8px')
             + T('small', "The wallet's other Apps are not affected.", extra='margin-top:8px'))
    def option(t, d): return "<div style='padding:12px 0;border-bottom:1px solid var(--line)'>" + T('rowTitle', t) + T('small', d, 'ink2', extra='margin-top:4px') + "</div>"
    body = page_pad(f"<div data-state>{note('spark', note_, WARN, 'note')}</div>" + T('rowTitle', 'What You Can Do', m='section', extra='margin-top:24px')
                    + option('Set Up Bitcoin Again', "Lensly makes the Bitcoin App again from this wallet's secret, as when you first added it. Bitcoin accounts you added later, and their names, labels and groups, are not brought back.")
                    + option('Delete Wallet', 'Removes Seed wallet and all its Apps from this phone. Lensly asks for your App Password first.') + gap(16), 8)
    return screen(topbar('Bitcoin', back=True), body, capsule('Set Up Bitcoin Again') + textaction('Delete Wallet', 'rose'))

def wtop(title, kebab=False):
    bar = topbar(title, back=True)
    if kebab: bar = bar[:-6] + iconbtn(MORE, 'more').replace("stroke-width='1.6'", "stroke-width='3'") + '</div>'
    return bar

def wallet_detail(name, dpr):
    av = kit_avatar('ORANGE', 'HOME', 56)   # WalletDetailScreen.kt:144
    def logo(label): return vector('chain_' + label.lower(), 28)
    unread = f"<span data-state style='display:flex;gap:6px;align-items:center;color:var(--sparkt)'>{svg(WARN, 14)}<span class='caption'>Could not be read</span></span>"
    def r(l, title, subline, first=False, m='app'):
        line = '' if first else "<div style='position:absolute;top:0;left:68px;right:20px;height:1px;background:var(--line)'></div>"
        return (f"<div data-m='{m}' style='position:relative;display:flex;align-items:center;gap:12px;min-height:62px;padding:8px 20px'>{line}{l}<div style='flex:1;min-width:0'>"
                + T('rowTitle', title) + subline + f"</div>{chev()}</div>")
    body = (page_pad(T('caption', 'Device-Generated Wallet', 'ink2') + f"<div style='display:flex;gap:12px;align-items:center;margin-top:8px'>{av}" + T('titleL', 'Seed wallet', m='name') + "</div>"
                     + T('caption', 'Master 1A2B3C4D', 'ink2', extra='margin-top:12px') + T('caption', 'Everyday · Work', 'ink2'), 8)
            + T('rowTitle', 'Apps', 'ink2', m='section', extra='padding:16px 20px 4px') + r(logo('Bitcoin'), 'Bitcoin', unread, True) + r(logo('Ethereum'), 'Ethereum', T('caption', '3 accounts', 'ink2'))
            + f"<div data-m='manage' style='position:relative;display:flex;align-items:center;gap:12px;min-height:56px;padding:8px 20px'><div style='position:absolute;top:0;left:20px;right:20px;height:1px;background:var(--line)'></div>" + T('rowTitle', 'Manage Apps', extra='flex:1') + chev() + "</div>"
            + T('caption', 'Tip: press and hold the wallet name for its options', 'ink2', extra='padding:8px 20px 16px'))
    return screen(wtop('Wallet', True), body)

W5U = [('Seed wallet', '3 accounts · master 1A2B3C4D'), ('Savings and everyday spending wallet', '12 accounts · master 9F8E7D6C'),
       ('Hardware key', 'Single key · 1 account'), ('Cold storage', '2 accounts · master 5E6F7A8B'), ('Trip', '1 account · master C0FFEE42')]

def wallets_list(name, dpr):
    rows = ''
    for i, (n, s) in enumerate(W5U):
        av = avatar('', n)
        warn = (f"<div data-state style='display:flex;gap:6px;align-items:center;color:var(--sparkt)'>{svg(WARN, 14)}<span class='caption'>Bitcoin App could not be read</span></div>" if i == 0 else '')
        line = '' if i == 0 else "<div style='position:absolute;top:0;left:68px;right:20px;height:1px;background:var(--line)'></div>"
        rows += (f"<div data-m='wallet' style='position:relative;display:flex;align-items:center;gap:12px;min-height:62px;padding:8px 20px'>{line}{av}<div style='flex:1;min-width:0'>"
                 + T('rowTitle', n) + T('caption', s, 'ink2') + warn + f"</div>{chev()}</div>")
    body = rows + f"<div style='padding:0 8px'>{textaction('Add Wallet')}</div>"
    return screen(wtop('Wallets'), body)

# ---------------------------------------------------------------- HOME first run (ONB-1)
def home_first(name, v, theme):
    nodes = dump(name)
    body = f"<div style='padding:8px 20px 0'>{capsule('Scan to Sign', 'pri', SCAN, m='scan')}</div>"
    body += ("<div style='padding:16px 20px 0'><div data-m='backup' data-state style='border-radius:16px;background:color-mix(in srgb,var(--spark) 16%,var(--bg));padding:12px 14px;display:flex;align-items:center;gap:10px'>"
             f"<div style='color:var(--sparkt)'>{svg(SHIELD, 22)}</div><div style='flex:1;min-width:0'>" + T('rowTitle', 'Back Up Your 24 Words') + T('caption', 'If this phone is lost, these words are the only way back.', 'ink2')
             + f"</div>{chev()}</div></div>")
    body += eyebrow('Signing Activity')
    body += ("<div style='padding:8px 20px 0'><div data-m='chart' style='min-height:116px;border-bottom:1px solid var(--line);display:flex;align-items:flex-end;justify-content:center;padding-bottom:12px;text-align:center'>"
             + T('caption', 'No signatures yet — your activity chart appears here', 'ink2') + "</div></div>")
    trail = lambda t: "<span style='display:flex;gap:4px;align-items:center'>" + T('label', t) + svg(ARROW, 16) + "</span>"
    body += eyebrow('Recent Activity', trail('See All')) + T('body', 'Nothing signed yet', 'ink2', m='nothing', extra='padding:8px 20px')
    body += eyebrow('Wallets', m='wallets', trailing=trail('All Wallets'))
    body += row(avatar('', 'Seed wallet'), 'Seed wallet', '3 accounts', chev(), first=True, m='wallet')
    body += eyebrow('Readiness')
    texts = [n['t'] for n in dump(name + '-end') if n['t']]
    def after(k): return texts[texts.index(k) + 1] if k in texts and texts.index(k) + 1 < len(texts) else None
    for i, k in enumerate([k for k in ('Networks', 'Tokens', 'Catalog', 'Lockout') if k in texts]):
        line = '' if i == 0 else "<div style='position:absolute;top:0;left:20px;right:20px;height:1px;background:var(--line)'></div>"
        body += (f"<div data-m='ready' style='position:relative;display:flex;flex-wrap:wrap;align-items:center;gap:0 12px;min-height:56px;padding:8px 20px'>{line}" + T('rowTitle', k, extra='flex:1')
                 + "<div style='display:flex;align-items:center;gap:12px;margin-left:auto'>" + T('body', after(k), 'ink2')
                 + "<span style='width:7px;height:7px;border-radius:50%;background:var(--gain)'></span>" + chev() + "</div></div>")
    end = dump(name + '-end')
    foot = next((n for n in end if n['t'] and n['t'].startswith('12 networks')), None)
    if foot:
        body += collage(name.split('-')[1], theme) + T('caption', foot['t'], 'ink2', m='collage-caption', extra='padding:4px 20px 16px')
    return hometop() + scroll(body) + dock()

def home_none():
    # the app keeps two even lines (WalletHomeScreen.kt:265); title case as the approved foundation
    return F['h1empty'](None, None, None, None).replace('Create or Restore Your First Wallet', 'Create or Restore<br>Your First Wallet')

# ---------------------------------------------------------------- ONBOARDING
def wallet_start():
    def choice(t, d, hero=False):
        if hero:
            return (f"<div data-m='choice-hero' style='border-radius:16px;background:var(--pri);color:var(--onpri);padding:14px 16px;display:flex;gap:12px;align-items:center;margin-top:16px'><div style='flex:1;min-width:0'>"
                    + T('rowTitle', t, 'onpri') + T('small', d, 'onpri', extra='margin-top:4px') + f"</div><span style='display:flex;color:var(--onpri)'>{svg(ARROW, 18)}</span></div>")
        return ("<div data-m='choice' style='display:flex;gap:12px;align-items:center;min-height:62px;padding:10px 16px;border-bottom:1px solid var(--line)'><div style='flex:1;min-width:0'>"
                + T('rowTitle', t) + T('small', d, 'ink2', extra='margin-top:4px') + f"</div>{chev()}</div>")
    body = page_pad(headline('New Wallet', extra='') + choice('Create', 'Make a new 24-word recovery phrase on this device. You can add your own dice or coin rolls.', True)
                    + choice('Restore', 'Type the 24 words you already have.') + choice('Import Private Key', 'Type one key of 64 hex digits, with or without 0x.') + gap(16), 12)
    return screen(topbar('Wallet'), body, T('caption', 'Nothing leaves this device.', 'ink2', m='foot', extra='text-align:center'))

COMMIT = '9C1E 4B7A 2D8F 03E5'; MIXED = 'E5D4 C3B2 A190 8F7E'
def ceremony_choice(open_):
    lines = [COMMIT] * 4 if open_ else [COMMIT + '…']
    body = page_pad(headline('Mix in Yours', extra='') + lead('The device has already committed to its randomness.') + sub('Your rolls or flips are mixed in on top of it.', extra='margin-top:4px')
                    + f"<div data-state>{hexlines('Commitment. Tap to collapse' if open_ else 'Commitment. Tap to expand', lines, m='commit', extra='margin-top:16px')}</div>" + gap(16), 12)
    side = lambda cap, kind, under: f"<div style='min-width:0'>{capsule(cap, kind, m='mix')}" + T('eyebrow', under, 'ink2', m='mix-caption', extra='margin-top:8px') + "</div>"
    return screen(topbar('Seed Ceremony'), body, two(side('Roll Dice', 'pri', 'About 50 rolls'), side('Flip Coins', 'tonal', '128 flips')) + gap(8) + capsule('Skip', 'tonal', m='skip'))

def ceremony_result():
    body = page_pad(headline('Compare', extra='') + lead('The first hash was fixed before your rolls. The second proves the mix used them.')
                    + hexlines('Pre-commitment', [COMMIT] * 4, m='pre', extra='margin-top:16px') + hexlines('Mixed Verification Hash', [MIXED] * 4, m='mixed')
                    + "<div data-m='checksum' style='display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:8px;min-height:56px;margin-top:12px;border-top:1px solid var(--line);border-bottom:1px solid var(--line)'>"
                    + eyb('Checksum Word') + T('rowValue', 'river', m='checksum-word', extra='font-size:calc(var(--fs)*20px);line-height:calc(var(--fs)*26px);margin-left:auto') + "</div>" + gap(16), 12)
    return screen(topbar('Ceremony Result'), body, capsule('I Compared Them'))

def skip_warning():
    body = page_pad(eyb('Skip the Ceremony') + headline('No Mixing') + lead("This wallet will trust only the device's random generator.")
                    + spark_note('The wallet is labelled DEVICE-GENERATED. Your own rolls and flips will not be used.', 'Device-Generated'), 12)
    return screen(topbar('Seed Ceremony', back=True), body, capsule('Skip Anyway'))

# ---- dice and coins: the pad is an input surface, so today's boxes are kept to the pixel and only colours change
def die(face, size, color='currentColor'):
    spots = {1: [(12, 12)], 2: [(8, 8), (16, 16)], 3: [(8, 8), (12, 12), (16, 16)], 4: [(8, 8), (16, 8), (8, 16), (16, 16)],
             5: [(8, 8), (16, 8), (12, 12), (8, 16), (16, 16)], 6: [(8, 7), (16, 7), (8, 12), (16, 12), (8, 17), (16, 17)]}[face]
    return (f"<svg width='{size}' height='{size}' viewBox='0 0 24 24' style='flex:none'><rect x='2' y='2' width='20' height='20' rx='5' fill='none' stroke='{color}' stroke-width='1.6'/>"
            + ''.join(f"<circle cx='{x}' cy='{y}' r='1.6' fill='{color}'/>" for x, y in spots) + "</svg>")

def coin(side, size):
    return f"<span style='width:{size}px;height:{size}px;border-radius:50%;border:2px solid currentColor;display:flex;align-items:center;justify-content:center;font:700 {size*.42}px Archivo;flex:none'>{side}</span>"

def pad(name, h, dpr, mode, last, fs):
    nodes = dump(name)
    lastnode = next(n for n in nodes if n['d'] and (n['d'].startswith('Last entries') or n['d'] == 'No entries yet'))
    top = lastnode['box'][1] / dpr; out = ''
    def box(b, inner, style, m, k=''):
        x0, y0, x1, y1 = [v / dpr for v in b]
        return f"<div data-m='{m}' data-k='{k}' style='position:absolute;left:{x0}px;top:{y0-top}px;width:{x1-x0}px;height:{y1-y0}px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:4px;overflow:hidden;{style}'>{inner}</div>"
    x0, y0, x1, y1 = lastnode['box']; g = 8 * dpr; sw = (x1 - x0 - 4 * g) / 5
    for i in range(5):
        c = last[i] if last else None
        inner = '' if c is None else (die(int(c), 44) if mode == 'dice' else coin(c, 44))
        style = 'border-radius:16px;' + ('background:var(--raised);' if c else 'border:1px solid var(--line);') + ('border:2px solid var(--sparkt);' if c and i == 4 else '')
        out += box((x0 + i * (sw + g), y0, x0 + i * (sw + g) + sw, y1), inner, style, 'last')
    for n in nodes:
        d = n['d'] or ''
        if n['click'] and (d.startswith('Roll ') or d in ('Heads', 'Tails', 'Shuffling')):
            if d == 'Shuffling':
                inner = T('rowTitle', 'Shuffling…', 'ink2', extra='white-space:nowrap' + (f";font-size:{17 if 'dice' in name else 24}px;line-height:30px" if fs >= 1.5 else ''))   # the word fits its tile
            elif d.startswith('Roll '):
                f = int(d.split()[1]); inner = die(f, 50) + f"<span class='titleXL' style='font-size:{dp_of(28, fs):.1f}px;line-height:{dp_of(28, fs)*1.15:.1f}px'>{f}</span>"
            else:
                inner = coin(d[0], 62) + T('rowTitle', d, extra=f'font-size:{dp_of(15, fs):.1f}px;line-height:{dp_of(15, fs)*1.3:.1f}px')
            out += box(n['box'], inner, 'border-radius:16px;background:var(--raised);', 'tile', d)
    for n in nodes:
        if n['t'] in ('Undo', 'Done'):
            b = next(x for x in nodes if x['click'] and x['box'][0] <= n['box'][0] and x['box'][2] >= n['box'][2] and x['box'][1] <= n['box'][1] and x['box'][3] >= n['box'][3])
            off = OFF.get(n['t'], False)
            if n['t'] == 'Undo': st, col = 'border-radius:999px;border:1px solid var(--line);', 'ink2' if off else 'ink'
            else: st, col = f"border-radius:999px;background:var(--{'raised' if off else 'pri'});", 'ink2' if off else 'onpri'
            out += box(b['box'], T('button', n['t'], col, extra=f"font-size:{dp_of(15, fs):.1f}px"), st, n['t'].lower())
    return f"<div data-m='pad' style='flex:none;position:relative;height:{h-top}px'>{out}</div>"
OFF = {}

def entry(mode, rolls, bits, recent, last, status, full=False, shuffling=False):
    def build(v, fs, h, dpr, name):
        OFF.clear(); OFF['Undo'] = rolls == 0 or shuffling; OFF['Done'] = shuffling or rolls < (50 if mode == 'dice' else 128)
        unit = 'Rolls' if mode == 'dice' else 'Flips'
        def stat(l, val): return "<div>" + eyb(l, m='stat-label') + T('titleXL', val, m='stat', extra='font-family:JBM;font-weight:500') + "</div>"
        body = (f"<div style='display:flex;flex-wrap:wrap;gap:8px 32px'>{stat(unit, rolls)}{stat('Bits of 256', bits)}</div>" + eyb('Recent', extra='margin-top:16px')
                + (T('rowValue', recent, m='recent', extra='margin-top:8px;font-size:calc(var(--fs)*16px);white-space:nowrap;overflow:hidden;text-overflow:ellipsis') if recent else T('small', 'Tap a face to start.', 'ink2', m='recent', extra='margin-top:8px'))
                + f"<div data-m='progress' style='height:3px;border-radius:2px;background:var(--line);margin-top:16px'><div style='height:3px;border-radius:2px;width:{min(100, bits/256*100):.1f}%;background:var(--ink)'></div></div>"
                + "<div data-state style='margin-top:12px'>" + (f"<div style='display:flex;flex-wrap:wrap;gap:8px;align-items:center'>{chip('Full 256-bit')}{eyb(status, m='status')}</div>" if full else eyb(status, m='status')) + "</div>" + gap(8))
        return topbar('Roll the Dice' if mode == 'dice' else 'Flip the Coins') + scroll(page_pad(body, 8)) + pad(name, h, dpr, mode, last, fs)
    return build

# ---- words check
def confirm_words(step, pos, wrong=False):
    body = (eyb(f'Check {step} of 4') + stepbars(step, 4) + headline(f'Word #{pos}', extra='margin-top:20px') + sub('Pick the word at this position.')
            + (rose_note('Wrong word. The quiz starts again.') if wrong else '') + gap(24)
            + ''.join(f"<div style='margin-bottom:12px'>{capsule(w, 'tonal', m='word-choice')}</div>" for w in ('harbor', 'lizard', 'orbit', 'velvet')))
    return screen(topbar('Check Words', back=True), page_pad(body, 8))

# ---- restore
LONG = ['abandon', 'broccoli', 'champion', 'congress', 'december', 'exercise', 'hedgehog', 'midnight', 'mushroom', 'question', 'remember', 'together']
def restore(words, current, prefix='', msg=None, suggestions=(), complete=False, invalid=False, nomatch=False):
    def build(v, fs, h, dpr, name):
        large = fs >= 1.5
        head = eyb(f'Word {24 if complete else current} of 24') + stepbars(len(words), 24, h=4, g=3)
        if complete: field = kit_textfield(placeholder='All 24 words entered')
        elif prefix:
            field = kit_textfield(value=prefix, focused=True)
            if nomatch: field = field.replace('solid var(--ink)', 'solid var(--rose)').replace("color:var(--ink)'>", "color:var(--rose)'>")
        else: field = lit(kit_textfield(placeholder=f'Type word {current}'))   # keyboard up, no cursor before the placeholder (today)
        head += gap(12) + field
        if nomatch: head += T('small', 'No word starts with these letters', 'rose', m='help', extra='margin-top:4px')
        elif msg: head += T('small', msg, 'ink2', m='help', extra='margin-top:4px')
        if invalid: head += rose_note('These 24 words do not form a valid phrase. Check each word, in order.', 'Invalid Checksum')
        slots = ''
        for i in range(24):
            w = words[i] if i < len(words) else None
            cur = i == current - 1 and not complete
            if w:
                inner = f"<span class='caption mono' style='color:var(--ink2);flex:none'>{i+1:02d}</span><span class='address' style='font-weight:500;font-size:calc(var(--fs)*15px);white-space:nowrap;overflow:hidden'>{w}</span>"
                st = 'background:var(--raised);border:1px solid var(--raised)'
            else:
                inner = f"<span class='caption mono' style='color:var(--{'ink' if cur else 'ink2'});margin:0 auto'>{i+1:02d}</span>"
                st = f"border:{2 if cur else 1}px solid var(--{'ink' if cur else 'line'})"
            slots += f"<div data-m='slot' style='min-height:40px;border-radius:999px;display:flex;align-items:center;gap:8px;padding:4px 12px;min-width:0;{st}'>{inner}</div>"
        grid = f"<div data-m='grid' style='display:grid;grid-template-columns:{'1fr' if large else '1fr 1fr'};gap:8px;padding:12px 20px'>{slots}</div>"
        pinned = ''
        if suggestions:
            pinned += (f"<div data-m='suggestions' data-state style='flex:none;display:grid;grid-template-columns:repeat({2 if large else 4},1fr);gap:8px;padding:8px 20px'>" +
                       ''.join(f"<div data-m='suggestion' class='label' style='min-height:40px;border-radius:999px;background:var(--raised);display:flex;align-items:center;justify-content:center;min-width:0;overflow:hidden'>{s}</div>" for s in suggestions) + "</div>")
        elif not complete: pinned += "<div data-m='suggestion-slot' style='flex:none;height:56px'></div>"   # today's row keeps its height when empty
        if complete: pinned += f"<div style='flex:none;padding:8px 20px 20px'>{capsule('Check Words')}</div>"
        kb = '' if complete else vkb(name, fs, h, dpr)   # the 24th word puts the keyboard down (RestoreEntryScreen.kt:98)
        top = topbar('Restore Wallet')
        if large:   # decision D3: field and words scroll, suggestions, button and keyboard stay on screen
            return top + scroll(page_pad(head, 4) + grid) + pinned + kb
        return top + f"<div style='flex:none'>{page_pad(head, 4)}</div>" + scroll(grid) + pinned + kb
    return build

# ---- passphrase
def pass_ask():
    body = page_pad(eyb('Optional Step') + headline('Passphrase') + lead('Without the passphrase, the 24 words restore a different, empty wallet.')
                    + spark_note('Write it down separately from the 24 words. A lost passphrase cannot be recovered.', 'Part of the Backup'), 12)
    return screen(topbar('Add Passphrase'), body, capsule('Yes, Add One') + gap(8) + capsule('Skip', 'tonal', m='skip'))

def pass_entry(step, n, kind=None):
    def build(v, fs, h, dpr, name):
        confirming = step == 2
        head = ("<div style='display:flex;flex-wrap:wrap;align-items:center;gap:8px;min-height:48px'>" + eyb(f'Step {step} of 2', extra='flex:1')
                + f"<span data-m='skip' class='label' style='min-height:40px;display:flex;align-items:center;border:1px solid var(--line);border-radius:999px;padding:0 20px'>Skip</span></div>"
                + stepbars(step, 2) + headline('Confirm' if confirming else 'Passphrase', extra='margin-top:16px')
                + sub('Type it again to check it.' if confirming else 'Part of the backup. Write it down separately.'))
        msg = ''
        if kind == 'ledger': msg = spark_note("This passphrase can't be typed on a Ledger, so these accounts can't be restored there.")
        elif kind == 'mismatch': msg = rose_note('Does not match. Try again.')
        elif kind == 'empty': msg = T('caption', 'Leave empty for no passphrase.', 'ink2', m='empty-hint', extra='text-align:center;margin-top:12px')
        body = flex_col(head + SPACER + kit_textfield(dots_n=n, fs=fs) + msg + SPACER, 4)
        return topbar('Add Passphrase') + scroll(body) + vkb(name, fs, h, dpr)
    return build

def backup_screen(title, eyebrow_, warn, text, label, on, hexl=None):
    body = page_pad(eyb(eyebrow_) + headline('Write Down') + spark_note(warn) + sub(text, extra='margin-top:12px')
                    + (hexlines('Private Key', hexl, m='key-hex', extra='margin-top:16px') if hexl else '') + gap(16), 12)
    return screen(topbar(title), body, kit_checkbox(label, on).replace("data-m='check' ", "data-m='check' data-state ") + gap(8) + capsule('Create Wallet', 'pri' if on else 'off', m='create'))
HEX = ['0123 4567 89AB CDEF'] * 4

# ---- name
def wallet_name(text, placeholder, helptext, count, full=False):
    def build(v, fs, h, dpr, name):
        body = (eyb('Name') + headline('Name It') + sub('You can change it later.') + gap(16)
                + name_field(text, placeholder, full)
                + "<div data-state style='display:flex;justify-content:space-between;gap:12px;margin-top:8px'>" + T('caption', helptext, 'sparkt' if full else 'ink2', m='help') + T('caption', count, 'sparkt' if full else 'ink2', m='count') + "</div>" + gap(12))
        return topbar('Wallet Name') + scroll(page_pad(body, 12)) + vkb(name, fs, h, dpr)
    return build

# ---- private key
def import_eyebrow():
    return "<div style='display:flex;gap:8px;align-items:center'>" + eyb('Import') + chip('EVM') + "</div>"

def key_entry(n, error=None):
    def build(v, fs, h, dpr, name):
        large = fs >= 1.5
        head = (import_eyebrow() + headline('Private Key', extra='margin-top:8px') + spark_note('A lost key is lost funds. Lensly cannot make this key again.')
                + lead('Type its 64 hex digits, with or without 0x.'))
        entry_ = eyb(f'{64 if error else n} characters', m='count') + gap(8) + kit_textfield(dots_n=64 if error else n, fs=fs) + (rose_note(error) if error else '')
        if large:
            return topbar('Import Key') + scroll(page_pad(head + gap(16) + entry_ + gap(12), 8)) + vkb(name, fs, h, dpr)
        return topbar('Import Key') + scroll(flex_col(head + SPACER + entry_ + SPACER, 8)) + vkb(name, fs, h, dpr)
    return build

ADDR = '0x0123456789abcdef0123456789abcdef01234567'
def key_address():
    LARGE_ = F['LARGE'][0]
    body = page_pad(import_eyebrow() + headline('Address', extra='margin-top:8px') + lead('This key controls the address below. Check it is the one you expect before you continue.')
                    + panel("<div style='display:flex;gap:6px;align-items:center'>" + eth_logo(14) + eyb('Account 1', m='account') + "</div>" + F['address'](ADDR, icon=False), extra='margin-top:16px') + gap(16), 12)
    return screen(topbar('Check Address', back=True), body, capsule('Confirm Address'))

# ---- catalog
def catalog(state, reason=None, v='d'):
    body = (eyb('Offline Catalog') + headline('Catalog') + lead('Insert removable storage with a signed package.')
            + sub('A package adds networks and tokens, and sets the approved contracts. It cannot change or remove the built-in networks and tokens.'))
    if state == 'checking': body += gap(16) + dotrow('Checking the Package')
    if state == 'refused': body += rose_note(reason, 'Refused', extra='margin-top:16px')
    if state == 'installed':
        # a token with no bundled icon shows ic_unknown_token (TokenIcon.kt:92); it is pale, so a light page gets a dark disc (IconBackdrop.kt)
        usdc = (kit_vector('ic_unknown_token', 20) if v in ('n', 'sn') else
                f"<div style='width:20px;height:20px;border-radius:50%;background:#1C1C1C;display:flex;align-items:center;justify-content:center;flex:none'>{kit_vector('ic_unknown_token', 14)}</div>")
        body += ("<div data-state style='margin-top:20px'>" + T('eyebrow', 'INSTALLED · SEQUENCE 7', 'gain', m='installed') + T('rowValue', '+1 NETWORKS  +1 TOKENS', m='counts', extra='margin-top:4px;white-space:pre-wrap') + "</div>"
                 + eyb('Networks', extra='margin-top:16px') + "<div data-m='net' style='display:flex;gap:8px;align-items:center;min-height:40px'><span style='width:20px;height:20px;border-radius:50%;border:1px solid var(--ink3);display:flex;align-items:center;justify-content:center;font:600 11px Archivo'>L</span>" + T('small', 'Linea · chain 59144') + "</div>"
                 + eyb('Tokens', extra='margin-top:12px') + f"<div data-m='token' style='display:flex;gap:8px;align-items:center;min-height:40px'>{usdc}" + T('small', 'USDC · chain 59144') + "</div>")
    return screen(wtop('Update Catalog'), page_pad(body + gap(16), 8), capsule('Choose File', 'off' if state == 'checking' else 'pri'))

# ---------------------------------------------------------------- registry of states: name -> (screen id, builder(v, fs, h, dpr, dumpname), theme or None)
def S(sid, fn, theme=None): return (sid, fn, theme)
const = lambda f, *a: (lambda v, fs, h, dpr, name: f(*a))
vtheme = lambda v: 'dark' if v in ('n', 'sn') else 'light'
GD = 'dark'   # gate pages, decision D1
UNAV = 'Lensly cannot open on this device.'
STATES = {
 'create_password_enter_empty': S('GATE-1', cg(), GD),
 'create_password_enter_too_weak': S('GATE-1', cg(status='Too easy to guess. Add variety.', tone='rose'), GD),
 'create_password_confirm': S('GATE-1', cg(**CONF, n=6), GD),
 'create_password_creating': S('GATE-1', cg(**CONF, n=10, status='Creating Vault'), GD),
 'confirm_password': S('GATE-2', lambda v, fs, h, dpr, name: confirm_pw(name, v, fs, h, dpr)),
 'confirm_password_checking': S('GATE-2', lambda v, fs, h, dpr, name: confirm_pw(name, v, fs, h, dpr, busy=True)),
 'confirm_password_warning': S('GATE-2', lambda v, fs, h, dpr, name: confirm_pw(name, v, fs, h, dpr, warn='3 tries left before this vault is erased')),
 'unlock_idle': S('GATE-3', cg(**UNL, n=6), GD),
 'unlock_biometric_off': S('GATE-3', cg(**UNL, status='Biometric unlock is off. Type your password.'), GD),
 'unlock_refused': S('GATE-4', cg(**UNL), GD),
 'unavailable_screen': S('GATE-6', const(unavailable, UNAV), GD),
 'unavailable_no_screen_lock': S('GATE-6', const(unavailable, UNAV, 'Set a screen lock first. The vault is tied to it, so the vault cannot be created without one.'), GD),
 'unavailable_wallet': S('GATE-6', const(unavailable, 'This wallet could not be read.'), GD),
 'unavailable_damaged': S('GATE-6', const(unavailable, UNAV, "The vault files are incomplete, so this device cannot open or create a vault. Clear the app's data to start again."), GD),
 'app_unreadable': S('GATE-7', const(app_unreadable)),
 'wallet_detail_unreadable_app': S('GATE-7', lambda v, fs, h, dpr, name: wallet_detail(name, dpr)),
 'wallets_unreadable_app': S('GATE-7', lambda v, fs, h, dpr, name: wallets_list(name, dpr)),
 'home_first_run': S('ONB-1', lambda v, fs, h, dpr, name: home_first(name, v, vtheme(v))),
 'home_no_wallets': S('ONB-1', const(home_none)),
 'wallet_start_screen': S('ONB-2', const(wallet_start)),
 'ceremony_choice': S('ONB-3', const(ceremony_choice, False)),
 'ceremony_choice_expanded': S('ONB-3', const(ceremony_choice, True)),
 'dice_entry_empty': S('ONB-4', entry('dice', 0, 0, '', None, 'At least 50 rolls')),
 'dice_entry_shuffling': S('ONB-4', entry('dice', 20, 52, '12345612345612345612', '45612', 'At least 50 rolls', shuffling=True)),
 'dice_entry_below_minimum': S('ONB-4', entry('dice', 20, 52, '12345612345612345612', '45612', 'At least 50 rolls')),
 'dice_entry_minimum_reached': S('ONB-4', entry('dice', 60, 155, '…56123456123456123456', '23456', 'Minimum reached · keep going for 256 bits')),
 'dice_entry_full_strength': S('ONB-4', entry('dice', 99, 256, '…23456123456123456123', '56123', 'You may continue or tap done', full=True)),
 'coin_entry_empty': S('ONB-5', entry('coin', 0, 0, '', None, 'At least 128 flips')),
 'coin_entry_shuffling': S('ONB-5', entry('coin', 40, 40, '…HTHTHTHTHTHTHTHTHTHT', 'THTHT', 'At least 128 flips', shuffling=True)),
 'coin_entry_minimum_reached': S('ONB-5', entry('coin', 140, 140, '…HTHTHTHTHTHTHTHTHTHT', 'THTHT', 'Minimum reached · keep going for 256 bits')),
 'skip_warning_screen': S('ONB-6', const(skip_warning)),
 'ceremony_result': S('ONB-7', const(ceremony_result)),
 'mnemonic_confirm_question': S('ONB-9', const(confirm_words, 2, 7)),
 'mnemonic_confirm_wrong_word': S('ONB-9', const(confirm_words, 1, 3, True)),
 'restore_empty_screen': S('ONB-10', restore([], 1)),
 'restore_suggestions_screen': S('ONB-10', restore(['abandon']*5, 6, 'ab', 'Tap a suggestion, or press space', ('abandon', 'ability', 'able', 'about'))),
 'restore_no_match_screen': S('ONB-10', restore(['abandon']*5, 6, 'zq', nomatch=True)),
 'restore_longest_words_screen': S('ONB-10', restore(LONG, 13)),
 'restore_complete_screen': S('ONB-10', restore(['abandon']*23 + ['art'], 24, complete=True)),
 'restore_invalid_checksum_screen': S('ONB-10', restore(['abandon']*24, 24, complete=True, invalid=True)),
 'passphrase_ask_screen': S('ONB-11', const(pass_ask)),
 'passphrase_enter_screen': S('ONB-11', pass_entry(1, 7)),
 'passphrase_empty_enter_screen': S('ONB-11', pass_entry(1, 0, 'empty')),
 'passphrase_mismatch_screen': S('ONB-11', pass_entry(2, 4, 'mismatch')),
 'passphrase_ledger_warning_screen': S('ONB-12', pass_entry(1, 4, 'ledger')),
 'passphrase_backup_screen': S('ONB-13', const(backup_screen, 'Passphrase Backup', 'Part of the Backup', 'Write it down separately from the 24 words.', 'The 24 words alone restore a different, empty wallet. The encrypted copy on this device is not a backup. Write the passphrase down now.', 'I wrote the passphrase down separately', False)),
 'wallet_name_empty_screen': S('ONB-14', wallet_name('', 'Wallet 1', 'Leave empty to use Wallet 1', '0/32')),
 'wallet_name_typed_screen': S('ONB-14', wallet_name('Savings_', '', 'Up to 32 characters', '7/32')),
 'wallet_name_full_screen': S('ONB-14', wallet_name('Cold storage, family vault 2026!', '', 'Name is full', '32/32', True)),
 'key_entry_empty': S('ONB-15', key_entry(0)),
 'key_entry_typing': S('ONB-15', key_entry(40)),
 'key_entry_refused': S('ONB-15', key_entry(64, 'Not a private key. Check the 64 hex digits.')),
 'key_address': S('ONB-16', const(key_address)),
 'key_backup_not_copied': S('ONB-17', const(backup_screen, 'Key Backup', 'Single Key, Shown Once', 'Never photograph this key.', 'This is the only time the key is shown. Lensly cannot make it again, and the encrypted copy on this device is not a backup. Copy the key onto your backup now.', 'I copied the key onto my backup', False, HEX)),
 'key_backup_copied': S('ONB-17', const(backup_screen, 'Key Backup', 'Single Key, Shown Once', 'Never photograph this key.', 'This is the only time the key is shown. Lensly cannot make it again, and the encrypted copy on this device is not a backup. Copy the key onto your backup now.', 'I copied the key onto my backup', True, HEX)),
 'registry_import_idle': S('ONB-18', const(catalog, 'idle')),
 'registry_import_checking': S('ONB-18', const(catalog, 'checking')),
 'registry_import_installed': S('ONB-18', lambda v, fs, h, dpr, name: catalog('installed', v=v)),
 'registry_import_refused': S('ONB-18', const(catalog, 'refused', 'Signature check failed. The file was altered, or it was not signed with the release key.')),
 'registry_import_refused_newer_lensly': S('ONB-18', const(catalog, 'refused', 'This phone cannot read this package. It was made for a newer Lensly.')),
}
# camera cover: keeps CoverTheme, so today's render is also the "after" (foundation section 6.3)
UNCHANGED = {'camera_viewfinder_controls': 'CAM-1', 'camera_video_idle': 'CAM-5', 'camera_video_recording': 'CAM-5', 'camera_permission_request': 'CAM-2',
             'camera_permission_refused': 'CAM-2', 'camera_unavailable': 'CAM-3', 'camera_capture_failed': 'CAM-4', 'gallery_empty': 'CAM-6'}

def frame(state, v, end):
    w, h, fs, theme, dpr = VARIANTS[v]
    sid, fn, force = STATES[state]
    theme = force or theme
    F['LARGE'][0] = fs >= 1.5
    vars_ = ';'.join(f'--{k}:{c}' for k, c in PAL[theme].items())
    content = fn(v, fs, h, dpr, f'{state}-{v}')
    # a frame opens with its named state (data-state) in view; an -end frame is scrolled to the end
    js = ("<script>document.fonts.ready.then(()=>{var s=document.getElementById('scroll');if(!s)return;"
          + ("s.scrollTop=1e6" if end else "var x=s.querySelector('[data-state] [data-m=error]'),t=x?x.closest('[data-state]'):s.querySelector('[data-state]');if(t){var a=t.getBoundingClientRect(),b=s.getBoundingClientRect();if(a.bottom>b.bottom)s.scrollTop+=Math.min(a.bottom-b.bottom+8,a.top-b.top-8)}")
          + "})</script>")
    return (f"<!doctype html><html><head><meta charset='utf-8'><style>{css()}</style></head><body>"
            f"<div id='phone' style='--fs:{fs};{vars_};width:{w}px;height:{h+SB}px;display:flex;flex-direction:column;overflow:hidden;background:var(--bg);color:var(--ink)'>"
            f"{statusbar()}<div style='height:{h}px;display:flex;flex-direction:column;min-height:0'>{content}</div></div>{js}</body></html>")

MEASURE = '''() => { const P=document.getElementById('phone').getBoundingClientRect(); const out=[];
  document.querySelectorAll('[data-m]').forEach(el=>{const r=el.getBoundingClientRect(), c=getComputedStyle(el);
    out.push({m:el.dataset.m,t:(el.innerText||'').replace(/\\s+/g,' ').trim().slice(0,60),cls:(el.firstElementChild&&el.className===''?el.firstElementChild.className:el.className)||'',x:+(r.x-P.x).toFixed(2),y:+(r.y-P.y).toFixed(2),w:+r.width.toFixed(2),h:+r.height.toFixed(2),fs:parseFloat(c.fontSize),lh:parseFloat(c.lineHeight),
      color:c.color,bg:c.backgroundColor,radius:parseFloat(c.borderTopLeftRadius),pl:parseFloat(c.paddingLeft),pt:parseFloat(c.paddingTop)})});
  const s=document.getElementById('scroll'); return {els:out, scroll:s?[s.scrollHeight,s.clientHeight,s.scrollWidth,s.clientWidth]:null} }'''

async def render(states):
    from playwright.async_api import async_playwright
    mfile = W / 'tools/measures.json'
    measures = json.loads(mfile.read_text()) if mfile.exists() else {}
    errors = []
    async with async_playwright() as p:
        b = await p.chromium.launch()
        for dpr in (1.75, 2.0):
            ctx = await b.new_context(viewport={'width': 420, 'height': 970}, device_scale_factor=dpr)
            pg = await ctx.new_page()
            for state in states:
                for v in VARIANTS:
                    if VARIANTS[v][4] != dpr: continue
                    for end in (False, True):
                        name = f"{state}-{v}{'-end' if end else ''}"
                        try: page_ = frame(state, v, end)
                        except Exception as x:
                            errors.append(f'{name}: {type(x).__name__}: {x}'); continue
                        (OUT / f'{name}.html').write_text(page_)
                        await pg.goto((OUT / f'{name}.html').as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(40)
                        await pg.locator('#phone').screenshot(path=str(OUT / f'{name}.png'))
                        measures[name] = await pg.evaluate(MEASURE)
                        s = measures[name]['scroll']
                        if not end and (not s or s[0] <= s[1] + 2):   # nothing to scroll: no -end frame
                            for ext in ('html', 'png'): (OUT / f'{name}-end.{ext}').unlink(missing_ok=True)
                            measures.pop(name + '-end', None); break
            await ctx.close()
        await b.close()
    mfile.write_text(json.dumps(measures))
    return errors

def main():
    pick = [s for s in STATES if len(sys.argv) < 2 or any(s.startswith(a) for a in sys.argv[1:])]
    errors = asyncio.run(render(pick))
    print(len(pick), 'states,', len(list(OUT.glob('*.png'))), 'pngs')
    print('\n'.join(errors[:40]))

if __name__ == '__main__': main()
