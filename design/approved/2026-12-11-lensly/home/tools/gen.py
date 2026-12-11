#!/usr/bin/env python3
"""Lensly Home area frames: python3 -I gen.py [state ...]  ->  png/<state>-<variant>[-end].html + .png
Tokens, type roles and base components are imported from the approved foundation (never edited)."""
import re, sys, json, asyncio, base64, io
from pathlib import Path
from PIL import Image, ImageChops

HERE = Path(__file__).resolve().parent
FOUND = HERE.parent.parent / '2026-12-11-lensly-foundation' / 'tools' / 'gen.py'
_src = FOUND.read_text().rstrip()
assert _src.endswith('main()')
_ns = {'__file__': str(HERE / 'gen.py'), '__name__': 'foundation'}
exec(compile(_src[:-len('main()')], str(FOUND), 'exec'), _ns)
globals().update({k: v for k, v in _ns.items() if not k.startswith('__') and k not in ('main', 'render', 'frame', 'STATES', 'FOCUS', 'GATE')})
FNS = _ns

SRC = REPO / 'app/src/main/java/app/lensly/ui'
RES = REPO / 'shared/src/main/res/drawable'

# ---------------------------------------------------------------- real logos, from the shipped drawables
def drawable(name, size=24, disc_bg=None):
    x = (RES / (name + '.xml')).read_text()
    vw = re.search(r'viewportWidth="([\d.]+)"', x)[1]; vh = re.search(r'viewportHeight="([\d.]+)"', x)[1]
    paths = ''
    for p in re.findall(r'<path(.*?)/>', x, re.S):
        d = re.search(r'pathData="([^"]+)"', p)[1]; c = re.search(r'fillColor="#(?:FF)?([0-9A-Fa-f]{6})"', p)[1]
        rule = " fill-rule='evenodd'" if 'evenOdd' in p else ''
        paths += f"<path fill='#{c}'{rule} d='{d}'/>"
    inner = size if disc_bg is None else round(size * .62)
    s = f"<svg data-logo='{name}' width='{inner}' height='{inner}' viewBox='0 0 {vw} {vh}' style='flex:none;display:block'>{paths}</svg>"
    if disc_bg is None: return s
    return f"<div style='width:{size}px;height:{size}px;border-radius:50%;background:{disc_bg};display:flex;align-items:center;justify-content:center;flex:none'>{s}</div>"

def logo(chain, size=24):
    if chain == 'eth': return drawable('chain_ethereum', size)
    if chain == 'btc': return drawable('chain_bitcoin', size)
    if chain == 'sol': return drawable('ic_solana', size)
    if chain == 'algo': return drawable('ic_algorand', size, disc_bg='#1A1A1A')
    if chain == 'monad': return drawable('chain_monad', size)
    raise ValueError(chain)

# ---------------------------------------------------------------- profile glyphs and colours (ProfileParts.kt, ProfileIcons.kt)
SWATCH = dict(red='#FF5C5C', orange='#FF9F43', yellow='#FFD166', green='#4ADE80', teal='#2EC4B6', blue='#4DA3FF', violet='#A78BFA', pink='#F472B6',
              lime='#B4E052', mint='#5FE8B0', cyan='#3FC9F5', indigo='#7A7BFF', magenta='#E879F9', apricot='#FFB067', rose='#FF9AC4', plum='#B06BFF')
MATERIAL = {  # Material outlined glyphs the app takes from Icons.Outlined, filled paths
 'Home': 'M12 5.69l5 4.5V18h-2v-6H9v6H7v-7.81l5-4.5M12 3L2 12h3v8h6v-6h2v6h6v-8h3L12 3z',
 'Person': 'M12 5.9c1.16 0 2.1.94 2.1 2.1s-.94 2.1-2.1 2.1S9.9 9.16 9.9 8s.94-2.1 2.1-2.1m0 9c2.97 0 6.1 1.46 6.1 2.1v1.1H5.9V17c0-.64 3.13-2.1 6.1-2.1M12 4C9.79 4 8 5.79 8 8s1.79 4 4 4 4-1.79 4-4-1.79-4-4-4zm0 9c-2.67 0-8 1.34-8 4v3h16v-3c0-2.66-5.33-4-8-4z',
 'Pin': 'M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zM7 9c0-2.76 2.24-5 5-5s5 2.24 5 5c0 2.88-2.88 7.19-5 9.88C9.92 16.21 7 11.85 7 9zM12 6.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5z',
 'Wrench': 'M22.61 19l-9.08-9.09c.9-2.3.4-5-1.5-6.9-2-2-5-2.4-7.4-1.3L9 6 6 9 1.6 4.7C.4 7.1.9 10.1 2.9 12.1c1.9 1.9 4.6 2.4 6.9 1.5l9.09 9.09c.4.4 1.01.4 1.41 0l2.3-2.3c.4-.4.4-1 .01-1.39z',
 'Send': 'M4.01 6.03l7.51 3.22-7.52-1 .01-2.22m7.5 8.72L4 17.97v-2.22l7.51-1M2.01 3L2 10l15 2-15 2 .01 7L23 12 2.01 3z',
 'ThumbUp': 'M9 21h9c.83 0 1.54-.5 1.84-1.22l3.02-7.05c.09-.23.14-.47.14-.73v-2c0-1.1-.9-2-2-2h-6.31l.95-4.57.03-.32c0-.41-.17-.79-.44-1.06L14.17 1 7.59 7.59C7.22 7.95 7 8.45 7 9v10c0 1.1.9 2 2 2zM9 9l4.34-4.34L12 10h9v2l-3 7H9V9zM1 9h4v12H1z',
 'Bell': 'M12 22c1.1 0 2-.9 2-2h-4c0 1.1.9 2 2 2zm6-6v-5c0-3.07-1.63-5.64-4.5-6.32V4c0-.83-.67-1.5-1.5-1.5s-1.5.67-1.5 1.5v.68C7.64 5.36 6 7.92 6 11v5l-2 2v1h16v-1l-2-2zm-2 1H8v-6c0-2.48 1.51-4.5 4-4.5s4 2.02 4 4.5v6z',
 'Cart': 'M15.55 13c.75 0 1.41-.41 1.75-1.03l3.58-6.49A1 1 0 0 0 20.01 4H5.21l-.94-2H1v2h2l3.6 7.59-1.35 2.44C4.52 15.37 5.48 17 7 17h12v-2H7l1.1-2h7.45zM6.16 6h12.15l-2.76 5H8.53L6.16 6zM7 18c-1.1 0-1.99.9-1.99 2S5.9 22 7 22s2-.9 2-2-.9-2-2-2zm10 0c-1.1 0-1.99.9-1.99 2s.89 2 1.99 2 2-.9 2-2-.9-2-2-2z',
 'Calendar': 'M9 11H7v2h2v-2zm4 0h-2v2h2v-2zm4 0h-2v2h2v-2zm2-7h-1V2h-2v2H8V2H6v2H5c-1.11 0-1.99.9-1.99 2L3 20c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 16H5V9h14v11z',
 'Phone': 'M6.54 5c.06.89.21 1.76.45 2.59l-1.2 1.2c-.41-1.2-.67-2.47-.76-3.79h1.51m9.86 12.02c.85.24 1.72.39 2.6.45v1.49c-1.32-.09-2.59-.35-3.8-.75l1.2-1.19M7.5 3H4c-.55 0-1 .45-1 1 0 9.39 7.61 17 17 17 .55 0 1-.45 1-1v-3.49c0-.55-.45-1-1-1-1.24 0-2.45-.2-3.57-.57a.84.84 0 0 0-.31-.05c-.26 0-.51.1-.71.29l-2.2 2.2a15.15 15.15 0 0 1-6.59-6.59l2.2-2.2c.28-.28.36-.67.25-1.02A11.36 11.36 0 0 1 8.5 4c0-.55-.45-1-1-1z',
}
_ico = (SRC / 'components/ProfileIcons.kt').read_text()
CUSTOM = {m[1]: re.findall(r'"(M[^"]*)"', m[2]) for m in re.finditer(r'outline\(\s*"(\w+)",(.*?)\n\s*\)\s*\n\s*\}', _ico, re.S)}
SECTIONS = [('Everyday', ['Star','Heart','Home','Person','Pin','Wrench','Send','ThumbUp','Bell','Cart','Calendar','Phone']),
 ('Money', ['Coin','Coins','Vault','Bank','Card','Banknote','ChartUp','PieChart','Receipt','Purse','Scale','Tag']),
 ('Crypto', ['Gem','Rocket','Shield','Lantern','Link','Node','Cube','Spark','Swap','Chip','Globe','Waves']),
 ('Life', ['Leaf','Tree','Flower','Sun','Moon','Flame','Drop','Book','Coffee','Briefcase','Lamp','Bed']),
 ('Leisure', ['Dice','Music','Plane','Car','Gift','Camera','Trophy','Bicycle','Tent','Ball','Headphones','Ticket'])]

def glyph(name, size, color='currentColor'):
    if name in MATERIAL:
        return f"<svg data-glyph='{name}' width='{size}' height='{size}' viewBox='0 0 24 24' fill='{color}' fill-rule='evenodd' style='flex:none;display:block'><path d='{MATERIAL[name]}'/></svg>"
    ps = ''.join(f"<path d='{d}'/>" for d in CUSTOM[name])
    return f"<svg data-glyph='{name}' width='{size}' height='{size}' viewBox='0 0 24 24' fill='none' stroke='{color}' stroke-width='1.5' stroke-linecap='round' stroke-linejoin='round' style='flex:none;display:block'>{ps}</svg>"

def av(colour, icon='Star', size=36):
    return (f"<div data-m='avatar' style='width:{size}px;height:{size}px;border-radius:50%;background:{SWATCH[colour]};display:flex;align-items:center;justify-content:center;flex:none'>"
            f"{glyph(icon, round(size*.55), 'var(--bg)')}</div>")

# ---------------------------------------------------------------- extra icons
MORE = 'M12 5.5v.01M12 12v.01M12 18.5v.01'
EDIT = 'M4 20h4l10.5-10.5a2.8 2.8 0 0 0-4-4L4 16zM13.500 6.500l4 4'
TRASH = 'M5 7h14M10 4h4M7 7l1 13h8l1-13M10 11v5M14 11v5'
PLUS = 'M12 5v14M5 12h14'
SHARE = 'M12 15V4M8 8l4-4 4 4M5 13v6h14v-6'
PERSON = 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.500 20c.8-3.8 3.8-5.5 7.5-5.5s6.7 1.7 7.5 5.5'
INFO = 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v5.5M12 7.8v.1'

def asset(v):   # the before variant whose pixels carry colour for a theme
    return 'd' if v in ('d', 's') else 'n'

def node(name, pred):
    return next(n for n in dump(name) if pred(n))

def cut(name, box, theme=None, key=None):
    im = Image.open(BEF / (name + '.png')).convert('RGB').crop(box)
    if theme:   # only the surface colour behind today's marks changes to the new page colour
        old = im.getpixel(key or (2, 2)); new = tuple(int(PAL[theme]['bg'][i:i+2], 16) for i in (1, 3, 5))
        im.putdata([new if max(abs(p[i]-old[i]) for i in range(3)) <= 4 else p for p in im.getdata()])
    return data(im)

class C:     # one frame's context
    pass

# ---------------------------------------------------------------- shared pieces
def bar(title, back=True, more=False):
    right = (iconbtn(LOCK, 'lock') + (f"<div data-m='more' style='width:48px;height:48px;flex:none;display:flex;align-items:center;justify-content:center;color:var(--ink)'>{svg(MORE, 22, sw=2.6)}</div>" if more else ''))
    return ("<div data-m='topbar' style='flex:none;display:flex;align-items:center;min-height:52px;padding:2px 6px'>"
            + (iconbtn(BACK, 'back') if back else "<div style='width:14px;flex:none'></div>")
            + T('topBar', title, m='topbar-title', extra='flex:1;min-width:0') + right + "</div>")

def pad(inner, top=0, bottom=0, extra='', m=None):
    return f"<div{f' data-m={m!r}' if m else ''} style='padding:{top}px 20px {bottom}px;{extra}'>{inner}</div>"

def section(text, trailing='', m='section'):
    return eyebrow(text, trailing, m=m)

def link(label, m='link'):
    return f"<span data-m='{m}' style='display:flex;gap:4px;align-items:center;min-height:40px;color:var(--ink)'>" + T('label', label, tag='span') + svg(ARROW, 16) + "</span>"

def lines(inset=68):
    return f"<div style='position:absolute;top:0;left:{inset}px;right:20px;height:1px;background:var(--line)'></div>"

def item(lead, title, sub='', trail='', first=False, m='row', tcls='rowTitle', extra_sub='', inset=None):
    ln = '' if first else lines(inset if inset is not None else (68 if lead else 20))
    return (f"<div data-m='{m}' style='position:relative;display:flex;align-items:center;gap:12px;min-height:62px;padding:8px 20px'>{ln}{lead}"
            f"<div style='flex:1;min-width:0'>" + T(tcls, title, m=m+'-title') + (T('caption', sub, 'ink2', m=m+'-sub') if sub else '') + extra_sub + f"</div>{trail}</div>")

def tag(text, tone='ink2', m='tag'):
    return (f"<span class='caption' data-m='{m}' style='display:inline-block;border:1px solid var(--{'line' if tone=='ink2' else tone});color:var(--{tone});border-radius:6px;padding:0 6px'>{text}</span>")

def banner(tone, title, body, icon, m='banner'):
    inner = (T('rowTitle', title, 'sparkt' if tone == 'spark' else ('rose' if tone == 'rose' else 'ink'), m=m+'-title') if title else '') + (T('small', body, m=m+'-body') if body else '')
    if tone == 'plain':
        return (f"<div data-m='{m}' style='border-radius:16px;background:var(--raised);padding:12px 14px;display:flex;gap:10px'>"
                f"<div style='color:var(--ink2);padding-top:calc(var(--fs)*1px)'>{svg(icon, 18)}</div><div style='flex:1;min-width:0'>{inner}</div></div>")
    return note(tone, inner, icon, m)

def action(label, m='textaction', icon=None):
    return (f"<div data-m='{m}' style='min-height:48px;display:flex;align-items:center;gap:6px;color:var(--ink);padding:0 20px'>"
            + (svg(icon, 18) if icon else '') + f"<span class='rowTitle'>{label}</span></div>")

def outline_capsule(label, m='capsule-outline'):
    return (f"<div data-m='{m}' style='min-height:52px;border-radius:999px;border:1px solid var(--ink3);color:var(--ink);display:flex;align-items:center;justify-content:center;padding:4px 24px;text-align:center'>"
            f"<span class='button'>{label}</span></div>")

def foot(inner, m='footer'):
    return footer(inner, m)

def empty(icon, title, body, m='empty'):
    return (f"<div data-m='{m}' style='padding:48px 32px 24px;text-align:center'><div style='display:flex;justify-content:center;color:var(--ink2)'>{svg(icon, 32)}</div>"
            + T('titleL', title, m=m+'-title', extra='margin-top:16px') + T('body', body, 'ink2', m=m+'-body', extra='margin-top:8px') + "</div>")

def dots_loader(label, m='loader'):
    return ("<div data-m='%s' style='display:flex;gap:4px;align-items:center;justify-content:center'>" % m
            + ''.join(f"<div style='width:5px;height:5px;border-radius:50%;background:var(--spark);opacity:{.25+i*.12}'></div>" for i in range(7))
            + (T('label', label, 'ink2', extra='margin-left:8px') if label else '') + "</div>")

def addr(a, chain=None, copy=True, m='address', center=False):
    """The shared address block: 13.5/20 mono in groups of 4. At large text it takes the whole width, logo and copy under it."""
    ic = logo(chain, 14) if chain else ''
    text = f"<div class='address' data-m='{m}' style='flex:1;min-width:0;color:var(--ink);{'text-align:center' if center else ''}'>{groups(a)}</div>"
    cp = f"<div data-m='copy' style='width:48px;height:48px;flex:none;display:flex;align-items:center;justify-content:center;color:var(--ink2)'>{svg(COPY, 20)}</div>" if copy else ''
    if LARGE[0] and (copy or ic):
        return f"<div><div style='display:flex'>{text}</div><div style='display:flex;align-items:center;justify-content:space-between;min-height:48px'>{ic or '<span></span>'}{cp}</div></div>"
    return f"<div style='display:flex;align-items:center;gap:8px;min-height:{48 if copy else 20}px'>{ic}{text}{cp}</div>"

def kit_dialog_danger(title, body, cancel, confirm):
    "kit_dialog with today's red confirm text: uninstall and address delete are not among the red-button actions."
    head, sep, tail = kit_dialog(title, body, cancel, confirm).partition("data-m='dialog-confirm'")
    return head + sep + tail.replace('color:var(--ink)', 'color:var(--rose)', 1)

def menu(label, icon, tone='ink', first=False):
    ln = '' if first else lines(56)
    return (f"<div data-m='menu' style='position:relative;display:flex;align-items:center;gap:14px;min-height:56px;padding:8px 20px;color:var(--{tone})'>{ln}{svg(icon, 22)}"
            + T('rowTitle', label, tone, extra='flex:1;min-width:0') + "</div>")

def sheet_head(lead, title, extra=''):
    return (f"<div data-m='sheet-head' style='display:flex;align-items:center;gap:12px;padding:4px 20px 12px;border-bottom:1px solid var(--line)'>{lead}"
            "<div style='flex:1;min-width:0'>" + T('rowTitle', title, m='sheet-title') + extra + "</div></div>")

def segmented(items, on, m='segmented'):
    return (f"<div data-m='{m}' style='display:flex;flex-wrap:wrap;background:var(--raised);border-radius:999px;padding:2px'>" + ''.join(
        f"<span class='label' data-on='{int(i==on)}' style='flex:1;min-height:44px;display:flex;align-items:center;justify-content:center;padding:4px 12px;border-radius:999px;{'background:var(--sheet);color:var(--ink)' if i==on else 'color:var(--ink2)'}'>{t}</span>" for i, t in enumerate(items)) + "</div>")

# ================================================================ HOME-1 / HOME-2
APPLEG = [('gain','Arbitrum One',12), ('blue','Base',12), ('sparkt','Ethereum',12), ('ink3','Other',23)]
def chart(c, state, rng, mode, legend):
    out = section('Signing Activity', seg(['7 days','30 days'], rng, 'range') if legend else '')
    if not legend:
        return out + pad("<div data-m='chart-empty' style='min-height:96px;border-top:1px dashed var(--line);border-bottom:1px solid var(--line);display:flex;align-items:center;justify-content:center;text-align:center;padding:12px'>"
                         + T('small', 'No signatures yet — your activity chart appears here', 'ink2') + "</div>", 8)
    name = f"{state}-{asset(c.v)}"
    box = node(name, lambda n: n['d'] and n['d'].startswith('Signing activity'))['box']
    first = node(name, lambda n: n['t'] and re.match(r'^[A-Z][a-z]{2} \d+$', n['t']))
    im = cut(name, (box[0], box[1], box[2], first['box'][1] - 4), c.theme)
    out += pad(f"<img data-m='chart' src='{im}' alt='' style='width:100%;display:block;border-bottom:1px solid var(--line)'>"
               "<div style='display:flex;justify-content:space-between;margin-top:8px'>" + T('caption', first['t'], 'ink2') + T('caption', 'Today', 'ink2') + "</div>"
               "<div data-m='legend' style='display:flex;flex-wrap:wrap;gap:4px 0;margin-top:8px'>" + ''.join(
                   f"<div style='display:flex;align-items:center;gap:8px;min-width:50%'><span style='width:7px;height:7px;border-radius:50%;flex:none;background:var(--{col})'></span>"
                   + T('small', f"{l} <b style='color:var(--ink)'> {n}</b>", 'ink2') + "</div>" for col, l, n in legend)
               + "</div><div style='margin-top:12px;display:flex'>" + seg(['Status','App'], mode, 'mode') + "</div>", 8)
    return out

def status_leg(s, r, ca): return [('gain','Signed',s), ('rose','Refused',r), ('ink3','Cancelled',ca)]

R3 = [('ok','Signed · Request','Seed wallet · 12 min ago'), ('bad','Refused','Savings and everyday spending wallet · 3 h ago'), ('ok','Signed · Message','Seed wallet · Yesterday')]
R4 = [('bad','Refused','Seed wallet · Just now'), ('ok','Signed · Request','Seed wallet · 10 h ago'), ('ok','Signed · Request','Savings and everyday spending wallet · Yesterday')]
W1 = [('orange','Home','Seed wallet','3 accounts')]
W2h = W1 + [('orange','Star','Savings and everyday spending wallet','12 accounts')]

def collage_block(c):
    # the shipped logo drawables, laid out as LogoCollageSection draws them (foundation kit), never a screenshot crop
    art = collage(c.v, c.theme).replace("data-m='collage'", "data-m='collage' role='button' aria-label='Supported networks and tokens, 12 networks · 48 tokens. Opens the networks list.'")
    return art + T('caption', '12 networks · 48 tokens', 'ink2', m='collage-caption', extra='padding:0 20px 16px')

def home_screen(c, state, backup=None, legend=None, rng=1, mode=0, activity=R3, wallets=W2h, debug=False, lockout='Default', toast=None):
    top = ("<div data-m='topbar' style='flex:none;display:flex;align-items:center;min-height:52px;padding:0 6px 0 20px'>"
           "<div style='flex:1;min-width:0;display:flex;flex-wrap:wrap;align-items:center;gap:4px 10px'>" + T('topBar', 'LENSLY', m='topbar-title', tag='span')
           + (tag('Software keystore', 'sparkt', 'debugtag') if debug else '') + "</div>" + iconbtn(LOCK, 'lock') + "</div>")
    body = pad(capsule('Scan to Sign', 'pri', SCAN, m='scan'), 8)
    if backup:
        body += pad("<div data-m='backup' style='border-radius:16px;background:color-mix(in srgb,var(--spark) 16%,var(--bg));padding:12px 14px;display:flex;align-items:center;gap:10px'>"
                    f"<div style='color:var(--sparkt)'>{svg(SHIELD, 22)}</div><div style='flex:1;min-width:0'>" + T('rowTitle', backup, m='backup-title')
                    + T('caption', 'If this phone is lost, these words are the only way back.', 'ink2') + f"</div>{chev()}</div>", 16)
    body += chart(c, state, rng, mode, legend)
    body += section('Recent Activity', link('See All'))
    if not activity:
        body += pad(T('small', 'Nothing signed yet', 'ink2', m='activity-empty', extra='padding:12px 0;border-bottom:1px solid var(--line)'), 0)
    ok = disc(svg(CHECK, 18), fg='var(--gain)'); bad = disc(svg(WARN, 18), fg='var(--rose)')
    for i, (k, t, s) in enumerate(activity):
        body += item(ok if k == 'ok' else bad, t, s, first=i == 0, m='activity', tcls='body')
    body += section('Wallets', link('All Wallets'), m='wallets')
    for i, (col, ic, n, s) in enumerate(wallets):
        body += item(av(col, ic), n, s, chev(), first=i == 0, m='wallet')
    body += section('Readiness')
    for i, (k, val) in enumerate([('Networks','12'), ('Tokens','48'), ('Catalog','Sequence 3'), ('Lockout', lockout)]):
        dot = 'spark' if val == '10 s' else 'gain'
        lock = " data-lock='1'" if k == 'Lockout' else ''
        body += (f"<div data-m='ready'{lock} style='position:relative;display:flex;flex-wrap:wrap;align-items:center;gap:0 12px;min-height:56px;padding:8px 20px'>{'' if i == 0 else lines(20)}" + T('rowTitle', k, extra='flex:1')
                 + "<div style='display:flex;align-items:center;gap:12px;margin-left:auto'>" + T('body', val, 'ink2') + f"<span style='width:7px;height:7px;border-radius:50%;background:var(--{dot})'></span>{chev()}</div></div>")
    body += collage_block(c)
    over = ''
    if toast:
        over = (f"<div data-m='toast' style='position:absolute;left:20px;right:20px;bottom:{96 if c.fs == 1 else 124}px;display:flex;justify-content:center'><span class='label' style='background:var(--pri);color:var(--onpri);border-radius:999px;padding:10px 18px'>{toast}</span></div>")
    return top + scroll(body) + dock() + over

W5h = W2h + [('yellow','Star','Hardware key','Single key · 1 account'), ('teal','Star','Cold storage','2 accounts'), ('teal','Star','Trip','1 account')]
def hmany(c):  return home_screen(c, 'hmany', backup='Back Up 5 Wallets', legend=status_leg(2,1,0), wallets=W5h)
def hdebug(c): return home_screen(c, 'hdebug', legend=status_leg(2,1,0), debug=True)
def hfirst(c): return home_screen(c, 'hfirst', backup='Back Up Your 24 Words', legend=None, activity=[], wallets=W1)
def hready(c): return home_screen(c, 'hready', legend=status_leg(2,1,0), lockout='10 s')
def hpaired(c):return home_screen(c, 'hpaired', legend=status_leg(2,1,0), toast='Wallet Paired')
def cempty(c): return home_screen(c, 'cempty', legend=None, activity=[])
def cstatus(c):return home_screen(c, 'cstatus', legend=status_leg(48,7,4), activity=R4)
def capp(c):   return home_screen(c, 'capp', legend=APPLEG, mode=1, activity=R4)
def cweek(c):  return home_screen(c, 'cweek', legend=status_leg(7,2,4), rng=0, activity=R4)
def ctx(c):
    under = home_screen(c, 'ctx', legend=status_leg(2,1,0)).replace("id='scroll'", "data-under='1'")
    return under + kit_sheet(pad(T('rowTitle', 'Seed wallet', m='sheet-title'), 4, 12) + menu('Open', ARROW) + menu('Edit Wallet Profile', EDIT) + menu('Pair This Wallet', PAIR) + "<div style='height:12px'></div>")

# ================================================================ HOME-3 wallets
WALL = [('orange','Home','Seed wallet','3 accounts · master 1A2B3C4D'), ('orange','Star','Savings and everyday spending wallet','12 accounts · master 9F8E7D6C'),
        ('yellow','Star','Hardware key','Single key · 1 account'), ('teal','Star','Cold storage','2 accounts · master 5E6F7A8B'), ('teal','Star','Trip','1 account · master C0FFEE42')]
def wallets_screen(c, bad=False):
    body = ''
    for i, (col, ic, n, s) in enumerate(WALL):
        warn = (f"<div data-m='unreadable' style='display:flex;gap:6px;align-items:flex-start;color:var(--sparkt)'>{svg(WARN, 14)}" + T('caption', 'Bitcoin App could not be read', 'sparkt', tag='span') + "</div>") if bad and i == 0 else ''
        body += item(av(col, ic), n, s, chev(), first=i == 0, m='wallet', extra_sub=warn)
    body += "<div style='height:8px'></div>" + action('Add Wallet', 'add-wallet')
    return bar('Wallets') + scroll(body)
def wallets(c): return wallets_screen(c)
def walletsbad(c): return wallets_screen(c, True)

# ================================================================ HOME-4..7
def app_row(chain, name, sub, first=False, warn=False, trail=None):
    s = f"<div style='display:flex;gap:6px;color:var(--sparkt)'>{svg(WARN, 14)}" + T('caption', sub, 'sparkt', tag='span') + "</div>" if warn else ''
    lead = f"<div style='width:36px;display:flex;justify-content:center;flex:none'>{logo(chain, 28)}</div>"
    return item(lead, name, '' if warn else sub, chev() if trail is None else trail, first=first, m='app', extra_sub=s)

def detail_screen(c, eyebrow_text='Device-Generated Wallet', col='orange', ic='Home', name='Seed wallet', meta=('Master 1A2B3C4D','Everyday · Work'), apps=None, manage=True, bad=False):
    head = pad(T('eyebrow', eyebrow_text, 'ink2', m='eyebrow') + "<div style='display:flex;align-items:center;gap:16px;margin-top:12px'>" + av(col, ic, 56)
               + T('titleXL' if c.fs == 1 else 'titleL', name, m='wallet-name', extra='flex:1;min-width:0') + "</div>"
               + ''.join(T('caption', x, 'ink2', m='wallet-meta', extra='margin-top:%dpx' % (12 if i == 0 else 2)) for i, x in enumerate(meta)), 16)
    body = head + section('Apps')
    if apps is None: apps = [('btc','Bitcoin','5 accounts'), ('eth','Ethereum','3 accounts')]
    if not apps:
        body += pad(banner('plain', 'No Apps Installed', 'Install an app to add accounts.', INFO), 8)
    for i, (ch, n, s) in enumerate(apps):
        body += app_row(ch, n, s, first=i == 0, warn=(bad and i == 0))
    if manage:
        body += item('', 'Manage Apps', trail=chev(), first=not apps, m='manage', inset=20)
    body += pad(T('caption', 'Tip: press and hold the wallet name for its options', 'ink2', m='tip'), 12, 16)
    return bar('Wallet', more=True) + scroll(body)
def detail(c): return detail_screen(c)
def detailkey(c): return detail_screen(c, 'Wallet', 'red', 'Star', 'Hardware key', ('Single Key',), [('eth','Ethereum','1 account')], manage=False)
def detailbad(c): return detail_screen(c, apps=[('btc','Bitcoin','Could not be read'), ('eth','Ethereum','3 accounts')], bad=True)
def detailnone(c): return detail_screen(c, col='red', ic='Star', meta=('Master 1A2B3C4D',), apps=[])

def under(html): return html.replace("id='scroll'", "data-under='1'")
def wopts(c):
    return under(detail_screen(c)) + kit_sheet(sheet_head(av('orange','Home'), 'Seed wallet') + menu('Edit Wallet Profile', EDIT, first=True) + menu('History', HIST)
                                          + menu('Show Secret Phrase', WARN, 'rose') + menu('Delete Wallet', TRASH, 'rose') + "<div style='height:12px'></div>")
SECRET = 'This reveals your secret recovery phrase / private key. Anyone who sees it can take all funds. Make sure no one and no camera can see your screen.'
def wsecret(c):
    btns = ("<div style='display:flex;flex-direction:%s;gap:8px;margin-top:16px'><div style='flex:1'>" % ('column-reverse' if c.fs == 2 else 'row')
            + outline_capsule('Cancel') + "</div><div style='flex:1'>" + capsule('Reveal') + "</div></div>")
    return under(detail_screen(c)) + kit_sheet(sheet_head(av('orange','Home'), 'Seed wallet') + pad(T('titleL', 'Show Secret Phrase', m='sheet-heading')
              + "<div style='margin-top:12px'>" + banner('spark', 'Keep It Private', SECRET, WARN, 'warning') + "</div>" + btns, 12, 16))

APPS = [('btc','Bitcoin','Installed · 5 accounts','Uninstall'), ('eth','Ethereum','Installed · 3 accounts','Uninstall'), ('sol','Solana','Not installed','Install'), ('algo','Algorand','Not installed','Install')]
def apps_screen(c, refusal=None):
    body = pad(banner('rose', '', refusal, CROSS, 'error'), 8) if refusal else ''
    for i, (ch, n, s, act) in enumerate(APPS):
        btn = f"<div data-m='app-action' style='min-height:48px;display:flex;align-items:center;flex:none;color:var(--ink)'><span class='rowTitle'>{act}</span></div>"
        if c.fs == 2:
            body += item(f"<div style='width:36px;display:flex;justify-content:center;flex:none'>{logo(ch, 28)}</div>", n, s, first=i == 0, m='app', extra_sub=btn)
        else:
            body += app_row(ch, n, s, first=i == 0, trail=btn)
    return bar('Apps') + scroll(body)
def apps(c): return apps_screen(c)
def appsref(c): return apps_screen(c, "This wallet's Apps cannot be changed.")
def uninstall(c):
    return under(apps_screen(c)) + kit_dialog_danger('Uninstall Bitcoin?', 'This removes 5 accounts from this wallet. Their names, labels and groups are kept. Installing the app again creates the same addresses, and your recovery phrase is not touched. Lumio keeps its copy of these accounts until you pair again.', 'Cancel', 'Uninstall')

# ================================================================ HOME-8..13 account lists
A_MAIN = '0xF278A1B2C3D4E5F60718293A4B5C6D7E8F901CDB'
A_SAV = '0x9A3B7C1D2E4F506172 83940A1B2C3D4E5F60B7E2'.replace(' ', '')
A_RENT = '0x4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F'

def app_header(chain, name, count):
    return ("<div data-m='apphead' style='display:flex;align-items:center;gap:14px;padding:12px 20px 4px'>"
            f"<div style='width:40px;display:flex;justify-content:center;flex:none'>{logo(chain, 40)}</div><div style='flex:1;min-width:0'>"
            + T('titleL', name, m='wallet-name') + T('caption', count, 'ink2') + "</div></div>")

def account(c, name, a, chain, col, label=None, first=False, check=None, net=None, kind=None, trailing=True):
    box = ''
    if check is not None:
        box = (f"<div data-m='checkbox' data-on='{int(check)}' style='width:20px;height:20px;border-radius:6px;flex:none;display:flex;align-items:center;justify-content:center;"
               + (f"background:var(--pri);color:var(--onpri)'>{svg(CHECK, 16, sw=2.4)}</div>" if check else "border:2px solid var(--ink3)'></div>"))
    title = "<div style='flex:1;min-width:0;display:flex;flex-wrap:wrap;align-items:center;gap:4px 8px'>" + T('rowTitle', name, m='account-name', tag='span')
    if label: title += tag(label)
    if net: title += f"<span style='{'margin-left:auto' if c.fs == 1 else 'flex-basis:100%'}'>{tag(net, m='net')}</span>"
    if kind: title += f"<span style='flex-basis:100%'>{tag(kind, m='kind')}</span>"
    title += "</div>"
    head = "<div style='display:flex;align-items:center;gap:12px'>" + box + av(col) + title + "</div>"
    ad = addr(a, chain, trailing)
    indent = 0 if c.fs == 2 else (48 + (32 if check is not None else 0))
    return (f"<div data-m='account' style='position:relative;padding:10px 20px 4px'>{'' if first else lines(20)}{head}"
            f"<div style='padding-left:{indent}px'>{ad}</div></div>")

def group(name, n, first=False):
    return (f"<div data-m='group' style='display:flex;justify-content:space-between;align-items:baseline;gap:8px;padding:12px 20px 4px;border-top:{0 if first else 1}px solid var(--line)'>"
            + T('eyebrow', name, 'ink2', tag='span') + T('caption', str(n), 'ink2', tag='span') + "</div>")

def deriving(label):
    return "<div style='padding:14px 20px;display:flex;justify-content:flex-start'>" + dots_loader(label, 'deriving') + "</div>"

def list_screen(title, chain, wallet, count, rows, footer_label=None, tip=None, info=None, filters=None, trailing='', more=True, bottom=None, refusal=None):
    head = app_header(chain, wallet, count) + section('Accounts', trailing)
    if filters is not None: head += kit_chips(['All','Legacy BIP44','Nested SegWit BIP49','Native SegWit BIP84','Taproot BIP86'], filters, 'filters')
    f = ''
    if bottom: f = bottom
    else:
        if refusal: f += pad(banner('rose', '', refusal, CROSS, 'error'), 4)
        if info: f += pad(banner('plain', '', info, INFO), 4)
        if footer_label: f += action(footer_label, 'add')
        if tip: f += pad(T('caption', tip, 'ink2', m='tip'), 0, 10)
    return bar(title, more=more) + scroll(head + rows) + (f"<div data-m='listfoot' style='flex:none;border-top:1px solid var(--line);padding-top:4px'>{f}</div>" if f else '')

TIP = 'Tip: press and hold an account for options'
def evm_rows(c, check=None):
    ck = (lambda x: None) if check is None else (lambda x: x)
    return (group('Home', 2, True) + account(c, 'Main', A_MAIN, 'eth', 'blue', 'Everyday', True, ck(True) if check else None)
            + account(c, 'Savings', A_SAV, 'eth', 'green', None, False, ck(True) if check else None)
            + group('Ungrouped', 1) + account(c, 'Seed wallet 2', A_RENT, 'eth', 'pink', 'Rent', True, False if check else None))
def evm(c): return list_screen('Ethereum Accounts', 'eth', 'Seed wallet', '3 accounts', evm_rows(c), 'Add Account', TIP)
def evmref(c): return list_screen('Ethereum Accounts', 'eth', 'Seed wallet', '3 accounts', evm_rows(c), 'Add Account', TIP, refusal='A wallet keeps at most 100 Ethereum accounts.')
def three(c): return (account(c, 'Seed wallet 0', A_MAIN, 'eth', 'red', first=True) + account(c, 'Seed wallet 1', A_SAV, 'eth', 'orange') + account(c, 'Seed wallet 2', A_RENT, 'eth', 'yellow'))
def evmadd(c): return list_screen('Ethereum Accounts', 'eth', 'Seed wallet', '4 accounts', three(c) + deriving('DERIVING ADDRESS'), 'Add Account', TIP)
def evmder(c): return list_screen('Ethereum Accounts', 'eth', 'Seed wallet', '3 accounts', deriving('DERIVING ADDRESSES'), 'Add Account', TIP)
def evmsel(c):
    tr = ("<div style='display:flex;align-items:center;gap:14px'>" + T('eyebrow', '2 SELECTED', 'ink2', tag='span') + "<div data-m='done' style='min-height:40px;display:flex;align-items:center'>" + T('label', 'Done') + "</div></div>")
    acts = ("<div data-m='bulkbar' style='display:flex;overflow-x:auto;scrollbar-width:none;padding:0 8px'>" + ''.join(
        f"<div data-m='bulkaction' style='min-height:48px;display:flex;align-items:center;padding:0 12px;flex:none;white-space:nowrap;color:var(--ink)'><span class='rowTitle'>{t}</span></div>" for t in ['Select All','Export','Rename','Style','Reset Names']) + "</div>")
    return list_screen('Ethereum Accounts', 'eth', 'Seed wallet', '3 accounts', evm_rows(c, True), trailing=tr, bottom=acts)
def evmkey(c): return list_screen('Ethereum Accounts', 'eth', 'Hardware key', '1 account', account(c, 'Hardware key 0', A_MAIN, 'eth', 'red', first=True),
                                  tip=TIP, info='A Wallet built on a Single Key has exactly one Account and cannot generate more.')

BTC = [('Legacy · BIP44', '1Lgc y000 0000 0000 0000 0000 0000 0000 0000', 'red', 'Mainnet'),
       ('Nested SegWit · BIP49', '3Nst 0000 0000 0000 0000 0000 0000 0000 0000', 'orange', 'Mainnet'),
       ('Native SegWit · BIP84', 'bc1q nat0 0000 0000 0000 0000 0000 0000 0000 000', 'yellow', 'Mainnet'),
       ('Taproot · BIP86', 'bc1p tap0 0000 0000 0000 0000 0000 0000 0000 0000 0000 0000 000', 'green', 'Mainnet'),
       ('Native SegWit · BIP84', 'tb1q', 'teal', 'Testnet')]
BTIP = 'Tip: press and hold an account for options. Pair This Wallet to export its Bitcoin accounts'
def btc_addr(name_state, i, fallback):
    # exact strings from today's dump, in list order
    got = [n['t'] for n in dump(name_state) if n['t'] and re.match(r'^(1|3|bc1|tb1|m|n|2)[A-Za-z0-9]{2,4}( [A-Za-z0-9]{1,4})+$', n['t'])]
    return got[i] if i < len(got) else None
def btc(c):
    rows = ''
    shown = [n['t'] for n in dump('btc-d-end') if n['t'] and re.match(r'^(1|3|bc1|tb1)\S{1,4}( \S{1,4})+$', n['t'])]
    for i, (kind, a, col, net) in enumerate(BTC):
        a2 = a if net == 'Mainnet' else (shown[-1] if shown else a)
        rows += account(c, 'Seed wallet 0', a2, None, col, first=i == 0, net=net, kind=kind)
    return list_screen('Bitcoin Accounts', 'btc', 'Seed wallet', '5 accounts', rows, 'Generate Accounts', BTIP, filters=0)
def btcnone(c):
    names = [n['t'] for n in dump('btcnone-d') if n['t']]
    if 'No accounts of this script type.' in names:
        rows = pad(T('small', 'No accounts of this script type.', 'ink2', m='listempty'), 16)
        return list_screen('Bitcoin Accounts', 'btc', 'Seed wallet', '1 account', rows, 'Generate Accounts', BTIP, filters=4)
    raise SystemExit('btcnone before shot does not show the filtered empty state')
def btckey(c): return list_screen('Bitcoin Accounts', 'btc', 'Hardware key', '0 accounts', pad(T('small', 'No Bitcoin accounts yet.', 'ink2', m='listempty'), 16), filters=0,
                                  info='A Single Key wallet has no seed, so it cannot hold Bitcoin accounts.')

def texts(state): return [n['t'] for n in dump(state + '-d') if n['t']]
def alt_rows(c, state, chain, names, cols):
    t = texts(state); addrs = [x for x in t if len(x) > 30 and re.match(r'^[A-Za-z0-9]{4}( [A-Za-z0-9]{1,4})+$', x)]
    return ''.join(account(c, n, addrs[i], None, cols[i], first=i == 0) for i, n in enumerate(names))
def sol(c): return list_screen('Solana Accounts', 'sol', 'Seed wallet', '3 accounts', alt_rows(c, 'sol', 'sol', ['Seed wallet 0','Seed wallet 1','Seed wallet 2'], ['red','orange','yellow']), 'Add Account')
def algo(c): return list_screen('Algorand Accounts', 'algo', 'Seed wallet', '2 accounts', alt_rows(c, 'algo', 'algo', ['Seed wallet 0','Seed wallet 1'], ['red','orange']), 'Add Account')
def solkey(c): return list_screen('Solana Accounts', 'sol', 'Hardware key', '0 accounts', '', info='A Single Key wallet has no seed, so it cannot hold Solana accounts.')

def appopts(c):
    return under(evm(c)) + kit_sheet(sheet_head(logo('eth', 28), 'Ethereum') + menu('Generate Accounts', PLUS, first=True) + menu('Select Accounts', CHECK) + menu('Pair This Wallet', PAIR) + menu('Scan to Sign', SCAN) + "<div style='height:12px'></div>")
def acctopts(c):
    head = ("<div data-m='sheet-head' style='padding:4px 20px 8px;border-bottom:1px solid var(--line)'><div style='display:flex;gap:12px;align-items:center'>" + av('blue') + T('rowTitle', 'Main', m='sheet-title') + "</div>"
            + f"<div style='padding-left:{0 if c.fs == 2 else 48}px'>" + addr(A_MAIN) + "</div></div>")
    return under(evm(c)) + kit_sheet(head + menu('Export Address', SHARE, first=True) + menu('Edit Profile', EDIT) + "<div style='height:12px'></div>")

# ================================================================ HOME-14 bulk generate
def bulk_screen(c, count='20', adds='Adds Seed wallet 3 to Seed wallet 22', button='Generate 20 Accounts', on=True, error='', progress=None, failed=False, btc_net=None, script=None, keywarn=False, disabled=False):
    body = pad(T('caption', 'Bitcoin' if script else 'Ethereum · All Networks', 'ink2', m='subtitle'), 8)
    if script:
        body += pad(segmented(['Mainnet','Testnet'], btc_net), 8)
        if keywarn:
            body += pad(banner('spark', '', 'A Single Key wallet has no seed, so it cannot hold Bitcoin accounts.', WARN, 'warning'), 12)
        body += ("<div data-m='scriptrow' style='display:flex;align-items:center;gap:12px;margin:8px 20px 0;padding:8px 0;border-bottom:1px solid var(--line);min-height:62px'><div style='flex:1;min-width:0'>"
                 + T('rowTitle', 'Script Type · ' + script) + T('caption', 'The address type every new account gets.', 'ink2') + f"</div>{chev()}</div>")
    inner = kit_textfield('Count', count, '', error=error, suffix='accounts', disabled=disabled)
    inner += T('caption', 'Up to 100 per run. Change the Bulk Cap in Settings.', 'ink2', m='cap', extra='margin-top:16px')
    if adds: inner += T('body', adds, m='adds', extra='margin-top:12px')
    if progress:
        done, total = progress
        inner += (f"<div data-m='progress' style='height:4px;border-radius:2px;background:var(--line);margin-top:16px'><div style='height:4px;border-radius:2px;width:{done/total*100:.0f}%;background:var(--ink)'></div></div>"
                  + T('caption', f'Deriving {done} of {total}', 'ink2', m='progress-label', extra='margin-top:8px'))
    if failed: inner += "<div style='margin-top:16px'>" + banner('rose', '', 'Run failed. Nothing was saved', CROSS, 'error') + "</div>"
    body += pad(inner, 8, 16)
    return bar('Bulk Generate') + scroll(body) + foot(capsule(button, 'pri' if on else 'off', m='generate'))
def bulk(c): return bulk_screen(c)
def bulkempty(c): return bulk_screen(c, count='', adds='', button='Generate', on=False)
def bulkrefused(c): return bulk_screen(c, count='5000', adds='', button='Generate', on=False, error='Above the Bulk Cap of 100')
def bulkrun(c): return bulk_screen(c, count='50', adds='Adds Seed wallet 3 to Seed wallet 52', button='Generate 50 Accounts', on=False, progress=(18, 50), disabled=True)
def bulkfail(c): return bulk_screen(c, failed=True)
def bulkbtc(c): return bulk_screen(c, count='3', adds='Adds 3 Taproot accounts', button='Generate 3 Accounts', btc_net=1, script='Taproot')
def bulkbtckey(c): return bulk_screen(c, count='1', adds='Adds 1 Native Segwit account', button='Generate 1 Account', on=False, btc_net=0, script='Native Segwit', keywarn=True)

# ================================================================ HOME-15/16 profile and rename
def swatches(sel):
    cols = list(SWATCH)
    per = 6 if False else 8
    return ("<div data-m='colours' style='display:grid;grid-template-columns:repeat(8,1fr);row-gap:8px;justify-items:center;margin-top:8px'>" + ''.join(
        f"<div data-m='swatch' style='width:36px;height:36px;border-radius:50%;background:{SWATCH[k]};{'box-shadow:inset 0 0 0 3px var(--ink), inset 0 0 0 5px var(--bg);' if k == sel else ''}'></div>" for k in cols) + "</div>")

def icon_grid(sel):
    out = ''
    for label, names in SECTIONS:
        out += T('eyebrow', label, 'ink2', extra='margin-top:12px') + "<div style='display:grid;grid-template-columns:repeat(6,1fr);row-gap:8px;justify-items:center;margin-top:8px'>"
        out += ''.join(f"<div data-m='icontile' style='width:44px;height:44px;border-radius:12px;display:flex;align-items:center;justify-content:center;color:var(--ink);"
                       f"{'background:var(--raised);border:2px solid var(--ink)' if n == sel else 'background:var(--raised)'}'>{glyph(n, 22)}</div>" for n in names) + "</div>"
    return out

def group_chips(names):
    return ("<div data-m='groupchips' style='display:flex;flex-wrap:wrap;gap:8px;margin-top:8px'>" + ''.join(
        f"<span class='label' data-m='groupchip' style='min-height:40px;display:flex;align-items:center;padding:4px 14px;border-radius:999px;border:1px solid var(--line)'>{n}</span>" for n in names) + "</div>")

def profile_screen(c, title, head, body, focused=None, kb=None, save=False, state=None):
    top = bar(title, back=False)
    h = pad("<div style='display:flex;align-items:center;gap:12px'>" + head + "</div>", 8, 4)
    out = top + scroll(h + pad(body, 0, 16))
    if kb: out += keyboard(kb, c.fs, c.h, c.dpr, 'JBM')
    elif save: out += foot(capsule('Save', m='save'))
    return out

def acct_profile(c, focus):
    head = av('green', 'Star', 40) + T('rowTitle', 'Savings', m='profile-name')
    body = (kit_textfield('Name', 'Savings', focused=focus, counter='7/32' if focus else '') + kit_textfield('Label', 'Rent') + kit_textfield('Group', 'Home') + group_chips(['Home','Work'])
            + T('eyebrow', 'Colour', 'ink2', extra='margin-top:16px') + swatches('green') + T('eyebrow', 'Icon', 'ink2', extra='margin-top:16px') + icon_grid('Star')
            + "<div style='margin:12px -20px 0'>" + action('Reset Name', 'reset-name') + action('Reset Style', 'reset-style') + "</div>")
    return profile_screen(c, 'Account Profile', head, body, kb=f'pacct-{c.v}' if focus else None, save=not focus)
def pacct(c): return acct_profile(c, True)
def pidle(c): return acct_profile(c, False)
def pwallet(c):
    head = av('orange', 'Home', 40) + T('rowTitle', 'Everyday', m='profile-name')
    body = (kit_textfield('Name', 'Everyday') + kit_textfield('Label', 'Family') + kit_textfield('Group', 'Car', focused=True, counter='3/16') + group_chips(['Work','Home'])
            + T('eyebrow', 'TAP A GROUP TO TAKE THE WALLET OUT OF IT', 'ink2', extra='margin-top:8px')
            + T('eyebrow', 'Colour', 'ink2', extra='margin-top:16px') + swatches('orange') + T('eyebrow', 'Icon', 'ink2', extra='margin-top:16px') + icon_grid('Home')
            + "<div style='margin:12px -20px 0'>" + action('Reset Style', 'reset-style') + "</div>")
    return profile_screen(c, 'Wallet Profile', head, body, kb=f'pwallet-{c.v}')
def pstyle(c):
    head = "<div>" + T('rowTitle', 'Set for 4 accounts', m='profile-name') + T('caption', 'Pick what to set. Each account keeps what is not set here.', 'ink2') + "</div>"
    body = (T('eyebrow', 'Colour', 'ink2', extra='margin-top:12px') + swatches(None) + T('eyebrow', 'Icon', 'ink2', extra='margin-top:16px') + icon_grid(None)
            + kit_textfield('Label', 'Rent', focused=True, counter='4/16') + "<div style='margin:4px -20px 0'>" + action('Clear Label') + "</div>"
            + T('eyebrow', 'Group', 'ink2', extra='margin-top:8px') + T('body', 'Cleared from every account', 'ink2')
            + "<div style='margin:4px -20px 0'>" + action('Clear Group') + action('Reset Style') + "</div>")
    return profile_screen(c, 'Account Style', head, body, kb=f'pstyle-{c.v}')
def rename(c):
    body = pad(T('eyebrow', 'Name', 'ink2', m='eyebrow') + T('titleXL', 'Name It', m='title', extra='margin-top:4px') + T('body', 'You can change it later.', 'ink2', extra='margin-top:8px')
               + "<div style='margin-top:8px'>" + kit_textfield('', '', 'Base name', helper='') + "</div>"
               + "<div style='display:flex;justify-content:space-between;gap:8px;margin-top:6px'>" + T('caption', 'Leave empty to keep their names', 'ink2', m='helper') + T('caption', '0/30', 'ink2') + "</div>", 8, 12)
    return bar('Account Names', back=False) + scroll(body) + keyboard(f'rename-{c.v}', c.fs, c.h, c.dpr, 'JBM')

# ================================================================ HOME-17/18/19 activity and history
REVIEWS = [('NOV 11, 2026', [('ok','Request','Seed wallet','red','12:00 PM','','monad'), ('bad','This request is for a different wallet','Trading','teal','11:00 AM','','eth'),
                             ('ok','Bitcoin Transaction','Seed wallet','red','10:00 AM','0.0015 BTC','btc')]),
           ('NOV 10, 2026', [('no','Request','Seed wallet','red','12:00 PM','','monad')])]
def mark(k):
    p, col = {'ok': (CHECK, 'gain'), 'bad': (WARN, 'rose'), 'no': (CROSS, 'ink2')}[k]
    return f"<div style='width:22px;flex:none;display:flex;justify-content:center;color:var(--{col})'>{svg(p, 20)}</div>"

def review_rows(c, with_wallet):
    out = ''
    for day, rows in REVIEWS:
        out += section(day, m='day')
        for i, (k, t, w, col, at, amt, chain) in enumerate(rows):
            if with_wallet:
                sub = ("<div style='display:flex;flex-wrap:wrap;align-items:center;gap:0 6px'>" + f"<span style='width:10px;height:10px;border-radius:50%;background:{SWATCH[col]};flex:none'></span>"
                       + T('caption', w, 'ink2', tag='span') + T('caption', '· ' + at, 'ink2', tag='span', extra='white-space:nowrap') + "</div>")
            else:
                sub = T('caption', at, 'ink2')
            amount = T('rowValue', amt, extra='white-space:nowrap', m='amount') if amt else ''
            lead = mark(k) + f"<div style='flex:none'>{logo(chain, 18)}</div>"
            out += item(lead, t, '', '' if c.fs == 2 else amount, first=i == 0, m='review', extra_sub=sub + (amount if c.fs == 2 else ''), inset=20)
    return out

def activity_screen(c, on=0, body=None):
    head = section('Reviews') + kit_chips(['All','Signed','Refused','Cancelled'], on, 'filters')
    return bar('Activity') + scroll(head + (body if body is not None else review_rows(c, True)))
def activity(c): return activity_screen(c)
def actfilter(c): return activity_screen(c, 2, empty(HIST, 'Nothing Here Yet', 'No review matches this filter. Choose another one.'))
def actempty(c): return activity_screen(c, 0, empty(HIST, 'No Activity Yet', 'Each request you review on any wallet is listed here, with what you decided. The list stays on this device.'))
def history_screen(c, body=None):
    head = pad(T('titleXL' if c.fs == 1 else 'titleL', 'SEED WALLET', m='title'), 8)
    return bar('History') + scroll(head + (body if body is not None else review_rows(c, False)))
def history(c): return history_screen(c)
def histempty(c): return history_screen(c, empty(HIST, 'No Reviews Yet', 'Each request you review on this wallet is listed here, with what you decided. The list stays on this device.'))

def field_pair(label, value_html):
    return f"<div data-m='recfield' style='padding:10px 0;border-bottom:1px solid var(--line)'>" + T('eyebrow', label, 'ink2') + value_html + "</div>"
def val(t, role='body'): return T(role, t, extra='margin-top:2px;overflow-wrap:anywhere')
def rec_addr(a): return addr(a, 'monad') + T('caption', 'Not in address book', 'ink2')
def sheet_hash(state):
    return [n['t'] for n in dump(state + '-d') if n['t'] and re.match(r'^([0-9a-f]{8} ){7}[0-9a-f]{8}$', n['t'])][0]

def outcome(k, title, when):
    p, col = {'ok': (CHECK, 'gain'), 'bad': (WARN, 'rose')}[k]
    return ("<div data-m='outcome' style='display:flex;flex-direction:column;align-items:center;padding:4px 20px 12px;text-align:center'>" + disc(svg(p, 24), 48, fg=f'var(--{col})')
            + T('titleL', title, col, m='outcome-title', extra='margin-top:8px') + T('caption', when, 'ink2') + "</div>")

def history_scroll_under(c): return under(history_screen(c))
def record(c):
    h = outcome('ok', 'Signed', 'Nov 11, 2026, 12:00 PM')
    me, to = '0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb', '0x9858EfFD232B4033E47d90003D41EC34EcaEda94'
    row = lambda k, v: T('small', k, 'ink2', extra='margin-top:4px') + v
    num = lambda v: val(v, 'rowValue')
    details = (row('Gas Limit', num('21000')) + row('Max Fee per Gas', num('52.5 gwei')) + row('Max Priority Fee', num('2 gwei')) + row('Max Fee', num('0.0011025 MON'))
               + row('From', rec_addr(me)) + row('Claimed by Request (Not Verified)', num('https://app.example')) + row('To', rec_addr(to)) + row('Amount', num('0.01 MON'))
               + row('Transaction Type', num('EIP-1559')) + row('Nonce', num('42')))
    b = (field_pair('Network', val('Monad Testnet')) + field_pair('Account 0', rec_addr(me)) + field_pair('Kind', val('Transaction')) + field_pair('Details', details)
         + field_pair('Claimed by Request (Not Verified)', val('https://app.example'))
         + field_pair('Sign Data Hash (SHA-256)', val(' '.join(f"<span class='g'>{x}</span>" for x in sheet_hash('record').split()), 'address')))
    return history_scroll_under(c) + kit_sheet(h + pad(b, 0, 16))
def recref(c):
    b = (field_pair('Network', val('Ethereum')) + field_pair('Kind', val('Transaction')) + field_pair('Refusal Reason', val('This request is for a different wallet'))
         + field_pair('Sign Data Hash (SHA-256)', val(' '.join(f"<span class='g'>{x}</span>" for x in sheet_hash('recref').split()), 'address')))
    return history_scroll_under(c) + kit_sheet(outcome('bad', 'Refused', 'Nov 11, 2026, 11:00 AM') + pad(b, 0, 16))

# ================================================================ AB
def ab_list(c, state, more=()):
    t = texts(state)
    rows = ''
    addrs = [x for x in t if len(x) > 30 and ' ' in x and re.match(r'^(0x|bc1)', x)]
    entries = [('Alice','Ethereum · Exchange deposit'), ('Bob','Bitcoin'), ('Carol','Ethereum · Cold storage')] + list(more)
    addrs = addrs[:3] + [addrs[0]] * len(more)
    for i, (n, s) in enumerate(entries):
        head = "<div style='display:flex;align-items:center;gap:12px'><div style='flex:1;min-width:0'>" + T('rowTitle', n, m='entry-name') + T('caption', s, 'ink2') + f"</div>{chev()}</div>"
        rows += f"<div data-m='entry' style='position:relative;padding:10px 20px 4px'>{'' if i == 0 else lines(20)}{head}{addr(addrs[i])}</div>"
    return section('Saved Addresses') + rows
def ab_screen(c, body):
    f = "<div style='display:flex;flex-direction:column;gap:8px'>" + outline_capsule('Add by Scanning') + capsule('Add Address') + "</div>"
    return bar('Address Book') + scroll(body) + foot(f)
def ab(c): return ab_screen(c, ab_list(c, 'ab'))
def abempty(c): return ab_screen(c, empty(PERSON, 'No Saved Addresses', 'Add an address here, or from a Review Record in the history.'))
def aberr(c): return ab_screen(c, pad(banner('rose', '', 'The Address Book could not be read.', CROSS, 'error'), 8))
def abcap(c):
    over = pad(T('small', 'Lumio pairs the first 500 entries, in the order they were added. The other 2 are not sent.', 'ink2', m='overcap'), 8)
    return ab_screen(c, over + ab_list(c, 'ab', [(f'Zed {i:03d}', 'Ethereum') for i in range(1, 6)]))

def ab_form(c, title, address_value, addr_ph, network, name, gname, label, notes, kb=None, delete=False, focus_label=False, name_ph='Name this address'):
    # a saved entry's address is read-only today: it is shown as text, in the shared groups of 4
    first = ("<div data-m='readonly-address' style='margin-top:12px'>" + T('eyebrow', 'Address', 'ink2') + "<div style='margin-top:4px'>" + addr(address_value, copy=False) + "</div></div>") if delete else kit_textfield('Address', address_value, addr_ph, mono=bool(address_value))
    body = section('Entry') + pad(
        first
        + "<div data-m='network' style='margin-top:12px'>" + T('eyebrow', 'Network', 'ink2') + T('body', network, extra='margin-top:4px') + "</div>"
        + kit_textfield('Address Name', name, name_ph) + kit_textfield('Address Group', gname, 'No group') + kit_textfield('Address Label', label, '' if focus_label else 'No label', focused=focus_label, counter='0/16' if focus_label else '')
        + kit_textfield('Address Notes', notes, 'No notes'), 0, 12)
    if delete:
        body += section('Delete') + item('', f"<span style='color:var(--rose)'>Delete Address</span>", trail=chev(), first=True, m='delete')
    out = bar(title) + scroll(body)
    return out + (keyboard(kb, c.fs, c.h, c.dpr, 'JBM') if kb else foot(capsule('Save', m='save')))
def abadd(c):
    t = texts('abadd'); a = next(x for x in t if x.startswith('0x'))
    return ab_form(c, 'Add Address', a, '', 'Ethereum and EVM Networks', 'Carol', '', '', '', kb=f'abadd-{c.v}', focus_label=True)
def abnew(c): return ab_form(c, 'Add Address', '', 'Ethereum, Bitcoin, Solana or Algorand address', 'Set by the address', '', '', '', '')
def abedit(c):
    t = texts('abedit'); a = next(x for x in t if x.startswith('0x'))
    return ab_form(c, 'Edit Address', a, '', 'Ethereum and EVM Networks', 'Carol', 'Cold', 'Cold storage', 'Hardware wallet, seed kept offline', delete=True)
def abdel(c): return under(abedit(c)) + kit_dialog_danger('Delete This Address?', 'It is removed from the Address Book on this device. Review Records are not changed.', 'Cancel', 'Delete')
def abscan(c):
    return (bar('Add by Scanning', back=False) + f"<div style='flex:1;min-height:0;display:flex;flex-direction:column;padding:4px 20px 0'>{kit_scanframe()}</div>"
            + pad(banner('plain', '', 'Hold the camera over the code that Lumio shows.', INFO), 12) + foot(capsule('Cancel', 'tonal', m='cancel')))

# ================================================================ PAIR
def steps4(n, total=4):
    return (f"<div data-m='steps' style='flex:none;padding:0 20px'><div style='display:flex;gap:6px'>" + ''.join(
        f"<div style='flex:1;height:3px;border-radius:2px;background:var(--{'ink' if i < n else 'line'})'></div>" for i in range(total)) + "</div>"
        + T('eyebrow', f'STEP {n} OF {total}', 'ink2', m='step', extra='margin-top:8px') + "</div>")
def pair_screen(c, n, body, footer_html='', title='Pair Wallet'):
    return bar(title) + steps4(n) + scroll(body) + footer_html
def pair1(c):
    body = pad(T('body', 'Choose the wallet you are pairing. Only its public account key is shared.', 'ink2', m='lead'), 12, 8)
    for i, (chip, col, name, sub) in enumerate([('Mnemonic','red','Seed wallet','3 accounts · master 1A2B3C4D'), ('Mnemonic','orange','Savings','12 accounts · master 9F8E7D6C'), ('Single Key','yellow','Hardware key','1 account')]):
        body += item(av(col), name, sub, chev(), first=i == 0, m='pickwallet', extra_sub=f"<div style='margin-top:4px'>{tag(chip)}</div>")
    return pair_screen(c, 1, body)
def pair2(c):
    body = pad(T('body', 'Choose the online wallet you are pairing with. Each one has its own steps.', 'ink2', m='lead'), 12, 8)
    for i, (rec, t, s) in enumerate([(True, 'LUMIO (AIRVAULT COMPANION)', 'Open Lumio → Pair wallet → scan. One code covers every App of this wallet.'),
                                    (False, 'RABBY (AIRGAP VAULT)', 'In Rabby: Add address → Hardware wallet → AirGap Vault → Scan QR. Ethereum App only.'),
                                    (False, 'METAMASK (QR-BASED)', 'Add account or hardware wallet → Hardware wallet → QR-based → Continue. Ethereum App only.')]):
        extra = f"<div style='margin-bottom:4px'>{tag('Recommended', 'sparkt')}</div>" if rec else ''
        body += (f"<div data-m='pairoption' style='position:relative;display:flex;align-items:center;gap:12px;padding:12px 20px;min-height:62px'>{'' if i == 0 else lines(20)}<div style='flex:1;min-width:0'>"
                 + extra + T('rowTitle', t) + T('caption', s, 'ink2') + f"</div>{chev()}</div>")
    return pair_screen(c, 2, body)
def pair2key(c):
    body = pad(banner('spark', 'Cannot Be Paired', "Pairing shares an account's extended public key and derivation path, and a single key has neither. An online wallet that pairs by extended public key cannot watch it.", WARN, 'warning'), 16)
    body += pad(T('body', 'To sign with this key, open SIGN on this wallet and scan a request that names its address.', 'ink2'), 16, 16)
    return pair_screen(c, 2, body)
def illustration():
    qr = "<g fill='var(--ink)'><path d='M45 42h11v11H45zM48 45v5h5v-5zM60 42h8v5h-8zM45 57h5v11h-5zM53 57h8v5h-8zM64 52h4v10h-4zM56 64h12v4H56z' fill-rule='evenodd'/></g>"
    return ("<svg data-m='illustration' viewBox='0 0 232 108' width='232' height='108' style='display:block;margin:0 auto'>"
            "<rect x='34' y='6' width='46' height='96' rx='9' fill='none' stroke='var(--ink3)' stroke-width='1.5'/>" + qr +
            "<path d='M86 54h60' stroke='var(--ink3)' stroke-width='1.5' stroke-dasharray='4 4' fill='none'/>"
            "<rect x='152' y='6' width='46' height='96' rx='9' fill='none' stroke='var(--ink3)' stroke-width='1.5'/>"
            "<path d='M162 48v-6h6M182 42h6v6M188 60v6h-6M168 66h-6v-6' stroke='var(--spark)' stroke-width='2' fill='none'/><path d='M162 54h26' stroke='var(--spark)' stroke-width='1' opacity='.6'/></svg>")
STEPTEXT = 'In Rabby: Add address → Hardware wallet → AirGap Vault → Scan QR. Ethereum App only.'
ENTRY = ['Pairs through the AirGap Vault option of Rabby. Lensly reads Rabby\'s signing requests and answers them in the same code format.',
         'Formats: ur:crypto-hdkey, ur:eth-sign-request, ur:eth-signature. Apps: EVM.',
         "Known limitations: A change in Rabby's code format stops signing until a Lensly update reads the new format. Rabby's requests name the signing address, and Lensly checks it against the shown account."]
def pair3_screen(c, entry):
    body = pad(illustration(), 12) + pad(T('rowTitle', STEPTEXT, m='instruction') + T('body', 'Then tap Show Code, and hold the camera of your online wallet over the code on this screen.', 'ink2', extra='margin-top:8px'), 16, 16)
    if entry:
        body += pad("<div data-m='entrypanel' style='border-radius:16px;background:var(--raised);padding:14px 16px'>" + T('eyebrow', 'Wallet Entry', 'ink2') + T('rowTitle', 'Rabby', extra='margin-top:4px')
                    + T('small', ENTRY[0], extra='margin-top:8px') + T('small', ENTRY[1], 'ink2', extra='margin-top:8px') + T('small', ENTRY[2], 'ink2', extra='margin-top:8px') + "</div>", 0, 16)
    return pair_screen(c, 3, body, foot(capsule('Show Code', m='primary')))
def pair3(c): return pair3_screen(c, False)
def pair3entry(c): return pair3_screen(c, True)

def qr_panel(state, c):
    nd = node(f'{state}-d', lambda n: n['d'] and n['d'].startswith('QR code'))
    x0, y0, x1, y1 = nd['box']
    im = cut(f'{state}-d', (x0, y0, x1, y1))
    card = kit_qr(im, min(round((x1 - x0) / VARIANTS[c.v][4]), c.w - 72))
    if state.startswith('export'):
        # the export QR's centre mark (AnimatedQr.kt: 52 dp white disc, 33 dp logo), drawn from the shipped drawable
        mark = ("<div data-m='qr-logo' style='position:absolute;left:calc(50% - 26px);top:calc(50% - 26px);width:52px;height:52px;border-radius:50%;"
                "background:#FFFFFF;display:flex;align-items:center;justify-content:center'>" + logo('eth', 33) + "</div>")
        card = card.replace('padding:16px;', 'padding:16px;position:relative;', 1).removesuffix('</div>') + mark + '</div>'
    return card
def pair4(c):
    body = pad("<div style='display:flex;gap:10px;align-items:flex-start'>" + f"<div style='padding-top:2px'>{logo('eth', 18)}</div>" + T('body', STEPTEXT, 'ink2', m='instruction', extra='flex:1;min-width:0') + "</div>", 12)
    body += pad(qr_panel('pair4', c), 16, 16)
    return pair_screen(c, 4, body, foot(capsule('Done', m='primary')))
def pair4noapp(c):
    body = pad(banner('plain', 'Ethereum Is Not Installed', 'Rabby and MetaMask pair through the Ethereum app. Install it on this wallet to show the code.', INFO), 16) + "<div style='height:8px'></div>" + action('Open Apps', 'open-apps')
    return pair_screen(c, 4, body)
def pair4none(c):
    body = pad(banner('plain', 'No App Is Installed', 'Lumio pairs the Apps of this wallet. Install one on this wallet to show the code.', INFO), 16) + "<div style='height:8px'></div>" + action('Open Apps', 'open-apps')
    return pair_screen(c, 4, body)
def pair1empty(c):
    body = pad(T('body', 'Choose the wallet you are pairing. Only its public account key is shared.', 'ink2', m='lead'), 12, 8)
    body += pad(T('body', 'There are no wallets to pair yet. Create or restore one first.', m='empty-line'), 8, 16)
    return pair_screen(c, 1, body)
def pairload(c):
    return bar('Pair Wallet') + "<div style='flex:1;display:flex;align-items:center;justify-content:center'>" + dots_loader('Loading Wallets') + "</div>"

def password(c, title, n, total, prompt, state):
    body = ("<div style='padding:0 20px;display:flex;flex-direction:column;min-height:100%'>" + T('titleXL' if c.fs == 1 else 'titleL', 'Password', m='title', extra='margin-top:20px')
            + T('small', prompt, 'ink2', m='prompt', extra='margin-top:8px') + "<div style='flex:1;min-height:16px'></div></div>")
    entry = pad(field(6, c.fs), 8, 12, 'flex:none')
    return bar(title) + steps4(n, total) + scroll(body) + entry + keyboard(f'{state}-{c.v}', c.fs, c.h, c.dpr, 'JBM')
def pairpw(c): return password(c, 'Pair Wallet', 4, 4, 'Enter your Application Password to show the pairing code.', 'pairpw')
def exportpw(c): return password(c, 'Export 2 Accounts', 1, 2, 'Enter your Application Password to show the export.', 'exportpw')

def pills(on):
    return ("<div data-m='tabs' style='display:flex;gap:8px;padding:0 20px'>" + ''.join(
        f"<div data-m='chip' data-on='{int(i==on)}' style='min-height:48px;display:flex;align-items:center'><span class='label' style='display:flex;align-items:center;min-height:36px;padding:4px 18px;border-radius:999px;"
        + ("background:var(--pri);color:var(--onpri)" if i == on else "border:1px solid var(--line)") + f"'>{t}</span></div>" for i, t in enumerate(['Code','Text'])) + "</div>")
EXPA = '0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb'
def export_screen(c, state, title, which=0, counter='', button='Done', a=EXPA, path=True):
    head = pad("<div style='display:flex;flex-wrap:wrap;align-items:center;gap:4px 10px'>" + logo('eth', 18) + T('body', 'Public — safe to share', 'ink2', m='public', tag='span')
               + (T('eyebrow', counter, 'ink2', m='counter', tag='span', extra='margin-left:auto') if counter else '') + "</div>", 4, 4)
    body = head + pills(which)
    if which == 0:
        body += pad(qr_panel(state, c), 12) + pad(addr(a, center=True), 8)
        if path: body += pad(T('eyebrow', 'DERIVATION PATH', 'ink2') + T('rowValue', "m/44'/60'/1'/0/0", extra='margin-top:4px'), 4, 12, 'text-align:center')
    else:
        t = texts(state)
        def after(label): return t[t.index(label) + 1]
        b = field_pair('ADDRESS', addr(a))
        for lab in ['DERIVATION PATH','DEPTH','PUBLIC KEY','CHAIN CODE','PARENT FINGERPRINT','MASTER FINGERPRINT']:
            b += field_pair(lab, T('rowValue', after(lab), extra='margin-top:2px;overflow-wrap:anywhere;font-weight:400'))
        body += pad(b, 4, 12)
    return bar(title) + scroll(body) + foot(capsule(button, 'tonal', m='primary'))
def export(c): return export_screen(c, 'export', 'Export Account')
def exporttext(c): return export_screen(c, 'exporttext', 'Export Account', which=1)
def export2(c): return export_screen(c, 'export2', 'Export 2 Accounts', counter='ACCOUNT 1 OF 2', button='Next')
def exportkey(c):
    a = next(x for x in texts('exportkey') if x.startswith('0x'))
    return export_screen(c, 'exportkey', 'Export Account', a=a, path=False)

# ================================================================ build
WHERE = {
 'Home': 'ui/home/WalletHomeScreen.kt:98, HomeSections.kt, HomeBackup.kt:48', 'Home Chart': 'ui/home/HomeChart.kt:206 (reached from Home on origin/master)',
 'Wallet Menu': 'ui/home/WalletCards.kt:212 WalletContextSheet', 'Wallets': 'ui/home/WalletsScreen.kt:28, WalletCards.kt:163', 'Wallet': 'ui/home/WalletDetailScreen.kt:89',
 'Wallet Options': 'ui/home/WalletDetailScreen.kt:287', 'Apps': 'ui/home/WalletAppsScreen.kt:32', 'Uninstall App': 'ui/home/WalletAppsScreen.kt:83', 'App Options': 'ui/home/WalletAppParts.kt:182',
 'Ethereum Accounts': 'ui/home/EthereumAccountsScreen.kt:68', 'Bitcoin Accounts': 'ui/home/BitcoinAccountsScreen.kt:80', 'Solana Accounts': 'ui/home/SolanaAccountsScreen.kt:42',
 'Algorand Accounts': 'ui/home/AlgorandAccountsScreen.kt:42', 'Account Options': 'ui/home/AccountOptionsSheet.kt:14', 'Bulk Generate': 'ui/home/BulkGenerateScreen.kt:60',
 'Account Profile': 'ui/profile/ProfileScreens.kt:53', 'Wallet Profile': 'ui/profile/ProfileScreens.kt:150', 'Account Style': 'ui/profile/ProfileScreens.kt:244',
 'Account Names': 'ui/navigation/RenameRoutes.kt:47, ui/wallet/WalletNameScreen.kt:67', 'Activity': 'ui/home/ActivityScreen.kt:75', 'History': 'ui/home/WalletHistoryScreen.kt:102',
 'Review Record': 'ui/home/WalletHistoryScreen.kt:237 HistoryDetailSheet', 'Address Book': 'ui/settings/AddressBookScreen.kt:37', 'Address Form': 'ui/settings/AddressBookFormScreen.kt:55, navigation/AddressBookRoutes.kt:248',
 'Add by Scanning': 'ui/navigation/AddressBookRoutes.kt:134, shared ui/qr/ScanScreen.kt:41', 'Pair Wallet': 'ui/flow/PairWalletScreen.kt:403, shared ui/wallet/PasswordStep.kt:41', 'Export Account': 'ui/flow/AccountExportScreen.kt:61',
}
# id: (audit row, screen name, state label)
LIST = [
 ('hmany','HOME-1/2','Home','Backup banner for 5 wallets, activity chart'), ('hdebug','HOME-1/2','Home','Debug build, software keystore tag'),
 ('hfirst','HOME-1/2','Home','First run: one wallet, nothing signed'), ('hready','HOME-1/2','Home','Short lockout warning dot'),
 ('cempty','HOME-2','Home Chart','No signatures'), ('cstatus','HOME-2','Home Chart','30 days by status'), ('capp','HOME-2','Home Chart','30 days by network'), ('cweek','HOME-2','Home Chart','7 days'),
 ('ctx','HOME-3','Wallet Menu','Long-press on a Home wallet row'), ('wallets','HOME-3','Wallets','Five wallets'), ('walletsbad','HOME-3','Wallets','An app could not be read'),
 ('detail','HOME-4','Wallet','Seed wallet'), ('detailkey','HOME-4','Wallet','Single key'), ('detailbad','HOME-4','Wallet','App could not be read'), ('detailnone','HOME-4','Wallet','No apps installed'),
 ('wopts','HOME-5','Wallet Options','Options sheet'), ('wsecret','HOME-5','Wallet Options','Keep It Private'), ('apps','HOME-6','Apps','Two installed'), ('appsref','HOME-6','Apps','Change refused'), ('uninstall','HOME-7','Uninstall App','Dialog'),
 ('appopts','HOME-8','App Options','Sheet'), ('evm','HOME-9','Ethereum Accounts','Grouped'), ('evmref','HOME-9','Ethereum Accounts','At the account cap'), ('evmadd','HOME-9','Ethereum Accounts','Adding one account'), ('evmder','HOME-9','Ethereum Accounts','Deriving'),
 ('evmsel','HOME-9','Ethereum Accounts','Select mode'), ('evmkey','HOME-9','Ethereum Accounts','Single key'), ('btc','HOME-10','Bitcoin Accounts','All script types'),
 ('btcnone','HOME-10','Bitcoin Accounts','No account of the filtered type'), ('btckey','HOME-10','Bitcoin Accounts','Single key'), ('sol','HOME-11','Solana Accounts','Three accounts'),
 ('solkey','HOME-11','Solana Accounts','Single key'), ('algo','HOME-12','Algorand Accounts','Two accounts'), ('acctopts','HOME-13','Account Options','Sheet'),
 ('bulk','HOME-14','Bulk Generate','Ready'), ('bulkempty','HOME-14','Bulk Generate','Empty count'), ('bulkrefused','HOME-14','Bulk Generate','Above the cap'), ('bulkrun','HOME-14','Bulk Generate','Running'),
 ('bulkfail','HOME-14','Bulk Generate','Run failed'), ('bulkbtc','HOME-14','Bulk Generate','Bitcoin testnet'), ('bulkbtckey','HOME-14','Bulk Generate','Bitcoin, single key'),
 ('pacct','HOME-15','Account Profile','Name focused'), ('pidle','HOME-15','Account Profile','No field focused'), ('pwallet','HOME-15','Wallet Profile','Group focused'), ('pstyle','HOME-15','Account Style','Label focused'),
 ('rename','HOME-16','Account Names','Batch rename'), ('activity','HOME-17','Activity','All'), ('actfilter','HOME-17','Activity','Filtered, nothing'), ('actempty','HOME-17','Activity','Empty'),
 ('history','HOME-18','History','Wallet history'), ('histempty','HOME-18','History','Empty'), ('record','HOME-19','Review Record','Signed'), ('recref','HOME-19','Review Record','Refused'),
 ('ab','AB-1','Address Book','Three entries'), ('abempty','AB-1','Address Book','Empty'), ('aberr','AB-1','Address Book','Could not be read'), ('abcap','AB-1','Address Book','Over the pairing cap'),
 ('abadd','AB-2','Address Form','Add, Label focused'), ('abnew','AB-2','Address Form','Blank'), ('abedit','AB-2','Address Form','Edit'), ('abdel','AB-2','Address Form','Delete dialog'),
 ('abscan','AB-3','Add by Scanning','Camera'),
 ('hpaired','PAIR-6','Pair Wallet','Paired confirmation: Home with the Wallet Paired toast'), ('pair1','PAIR-1','Pair Wallet','Step 1, choose wallet'), ('pair1empty','PAIR-1','Pair Wallet','Step 1, no wallets'), ('pair2','PAIR-2','Pair Wallet','Step 2, online wallet'), ('pair2key','PAIR-2','Pair Wallet','Single key cannot be paired'),
 ('pair3','PAIR-3','Pair Wallet','Step 3, instructions'), ('pair3entry','PAIR-3','Pair Wallet','Step 3 with Wallet Entry'), ('pair4','PAIR-4','Pair Wallet','Step 4, code'), ('pair4noapp','PAIR-4','Pair Wallet','Ethereum not installed'), ('pair4none','PAIR-4','Pair Wallet','No app installed'),
 ('pairload','PAIR-5','Pair Wallet','Loading'), ('pairpw','PAIR-7','Pair Wallet','Password'),
 ('export','PAIR-8','Export Account','Code'), ('exporttext','PAIR-8','Export Account','Text'), ('export2','PAIR-8','Export Account','Two accounts'), ('exportkey','PAIR-8','Export Account','Single key'), ('exportpw','PAIR-8','Export Account','Password'),
]
BUILD = {sid: globals()[{'export': 'export', 'apps': 'apps'}.get(sid, sid)] for sid, *_ in LIST}
# where the named state sits below the fold: bring this element into view (state -> (variants, selector, 'start'|'end'))
FOCUS = {
 'hmany': (('s','sn'), '[data-m=backup]', 'start'), 'hready': (('d','n','s','sn'), '[data-lock]', 'end'), 'evmadd': (('s','sn'), '[data-m=deriving]', 'end'),
 'cempty': (('s','sn'), '[data-m=section]', 'start'), 'cstatus': (('s','sn'), '[data-m=section]', 'start'), 'capp': (('s','sn'), '[data-m=section]', 'start'), 'cweek': (('s','sn'), '[data-m=section]', 'start'),
 'pwallet': (('d','n','s','sn'), '[data-m=groupchips]', 'end'), 'pstyle': (('d','n','s','sn'), '[data-m=textfield]', 'end'), 'pacct': (('s','sn'), '[data-m=textfield]', 'end'),
 'abadd': (('d','n','s','sn'), '[data-m=fieldblock]:nth-of-type(5) [data-m=textfield]', 'end'),
 'btcnone': (('s','sn'), '[data-m=listempty]', 'end'), 'btckey': (('s','sn'), '[data-m=listempty]', 'end'),
}

def frame(sid, v, end):
    w, h, fs, theme, dpr = VARIANTS[v]
    c = C(); c.v, c.w, c.h, c.fs, c.theme, c.dpr = v, w, h, fs, theme, dpr
    LARGE[0] = fs >= 1.5
    content = BUILD[sid](c)
    vars_ = ';'.join(f'--{k}:{col}' for k, col in PAL[theme].items())
    js = ''
    if end:
        js = "var s=document.getElementById('scroll');if(s)s.scrollTop=1e6;"
    elif sid in FOCUS and v in FOCUS[sid][0]:
        _, sel, where = FOCUS[sid]
        js = (f"var s=document.getElementById('scroll'),t=s&&s.querySelector({json.dumps(sel)});if(t){{var a=s.getBoundingClientRect(),b=t.getBoundingClientRect();"
              + ("s.scrollTop+=b.top-a.top-8" if where == 'start' else "s.scrollTop+=b.bottom-a.bottom+8") + "}")
    js += "var r=document.querySelector('[data-m=filters]'),o=r&&r.querySelector('[data-on=\"1\"]');if(o){var d=o.getBoundingClientRect().right-r.getBoundingClientRect().right;if(d>0)r.scrollLeft+=d+20;}"
    js = f"<script>document.fonts.ready.then(()=>{{{js}}})</script>"
    return (f"<!doctype html><html><head><meta charset='utf-8'><style>{css()}</style></head><body>"
            f"<div id='phone' style='--fs:{fs};{vars_};position:relative;width:{w}px;height:{h+SB}px;display:flex;flex-direction:column;overflow:hidden;background:var(--bg);color:var(--ink)'>"
            f"{statusbar()}<div data-m='screen' style='position:relative;height:{h}px;display:flex;flex-direction:column;min-height:0'>{content}</div></div>{js}</body></html>")

MEASURE = '''() => { const P=document.getElementById('phone').getBoundingClientRect(); const out=[];
  document.querySelectorAll('[data-m]').forEach(el=>{const r=el.getBoundingClientRect(), c=getComputedStyle(el);
    out.push({m:el.dataset.m,x:+(r.x-P.x).toFixed(2),y:+(r.y-P.y).toFixed(2),w:+r.width.toFixed(2),h:+r.height.toFixed(2),fs:parseFloat(c.fontSize),lh:parseFloat(c.lineHeight),
      color:c.color,bg:c.backgroundColor,radius:parseFloat(c.borderTopLeftRadius),pl:parseFloat(c.paddingLeft),pt:parseFloat(c.paddingTop),clip:el.scrollWidth>el.clientWidth+1&&c.overflow!=='visible'})});
  const s=document.getElementById('scroll'); return {els:out, scroll:s?[s.scrollHeight,s.clientHeight,s.scrollWidth,s.clientWidth]:null} }'''

async def render(sids):
    from playwright.async_api import async_playwright
    mfile = HERE / 'measures.json'
    measures = json.loads(mfile.read_text()) if mfile.exists() else {}
    n = 0; failed = []
    async with async_playwright() as p:
        b = await p.chromium.launch()
        for dpr in (1.75, 2.0):
            ctx_ = await b.new_context(viewport={'width': 420, 'height': 970}, device_scale_factor=dpr)
            pg = await ctx_.new_page()
            errors = []
            pg.on('pageerror', lambda e: errors.append(str(e)))
            for sid in sids:
                for v in VARIANTS:
                    if VARIANTS[v][4] != dpr: continue
                    for end in (False, True):
                        name = f"{sid}-{v}{'-end' if end else ''}"
                        if end:
                            if sid == 'abcap': continue
                            sc = measures.get(f'{sid}-{v}', {}).get('scroll')
                            if not sc or sc[0] <= sc[1] + 1:
                                for ext in ('html', 'png'): (OUT / f'{name}.{ext}').unlink(missing_ok=True)
                                measures.pop(name, None); continue
                        try:
                            (OUT / f'{name}.html').write_text(frame(sid, v, end))
                        except Exception as ex:
                            failed.append((name, f'{type(ex).__name__}: {ex}')); continue
                        await pg.goto((OUT / f'{name}.html').as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(40)
                        await pg.locator('#phone').screenshot(path=str(OUT / f'{name}.png'))
                        measures[name] = await pg.evaluate(MEASURE); n += 1
            for e_ in errors[:5]: print('JS', e_)
            await ctx_.close()
        await b.close()
    mfile.write_text(json.dumps(measures))
    print(n, 'frames')
    seen = set()
    for name, why in failed:
        k = name.split('-')[0]
        if k not in seen: print('FAIL', name, why); seen.add(k)

def main(sids):
    OUT.mkdir(exist_ok=True)
    asyncio.run(render(sids or [s for s, *_ in LIST]))

if __name__ == '__main__':
    main(sys.argv[1:])
