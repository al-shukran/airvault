#!/usr/bin/env python3
"""Lensly foundation frames: python3 -I gen.py  ->  png/<state>-<variant>[-end].html + .png"""
import base64, io, json, re, sys, html, asyncio
from pathlib import Path
ROOT = Path(__file__).resolve().parents[5]  # repository root
FOUNDATION = Path(__file__).resolve().parents[2] / 'foundation'
import xml.etree.ElementTree as ET
from PIL import Image

W = Path(__file__).resolve().parent.parent
OUT = W / 'png'; BEF = W / 'before'; OUT.mkdir(exist_ok=True)
REPO = ROOT

# ---------------------------------------------------------------- tokens (ClearAirColors.kt, unchanged)
PAL = {
 'light': dict(bg='#FBF6EC', sheet='#FFFDF8', raised='#F2ECE0', line='#E6DDCC', ink='#2B2530', ink2='#665E6B', ink3='#706973',
               pri='#2B2530', onpri='#FBF6EC', spark='#F2A14A', sparkt='#94500C', blue='#2A56A8', rose='#B3261E', gain='#166B35'),
 'dark':  dict(bg='#151317', sheet='#1F1C22', raised='#2A262E', line='#36313B', ink='#F5EFE4', ink2='#ABA3AE', ink3='#938B96',
               pri='#FBF6EC', onpri='#2B2530', spark='#F2A14A', sparkt='#F2A14A', blue='#8DBBFF', rose='#FF8A80', gain='#4CC07A'),
}
WASH = 0.16   # warning and error note fill: the tone at 16% over the page

# role: family, weight, size sp, line sp, tracking em   (ClearAirScale; address is Lensly's 14/20)
TYPE = {
 'titleXL': ('H',700,26,30,-.025), 'titleL': ('H',700,20,25,-.02), 'topBar': ('H',700,18,21,-.015),
 'rowTitle': ('H',600,15,20,0), 'button': ('H',600,15.5,20,0), 'body': ('B',400,15,22,0), 'small': ('B',400,13,18,0),
 'caption': ('B',400,12.5,17,0), 'rowValue': ('M',500,14,20,-.02), 'address': ('M',400,13.5,20,0),
 'label': ('B',600,13,18,0), 'eyebrow': ('B',600,11,14,.09),
}
FAM = {'H': ('Archivo',114), 'B': ('Archivo',92), 'M': ('JBM',100)}

VARIANTS = {'d': (411.43, 914.29, 1, 'light', 1.75), 'n': (411.43, 914.29, 1, 'dark', 1.75),
            's': (360, 800, 2, 'light', 2.0), 'sn': (360, 800, 2, 'dark', 2.0)}
SB = 40   # device status bar, dp, drawn above the app content on before and after alike

e = html.escape
def data(img):
    b = io.BytesIO(); img.save(b, 'PNG'); return 'data:image/png;base64,' + base64.b64encode(b.getvalue()).decode()

# ---------------------------------------------------------------- dumps of today's screen
def dump(name):
    out = []
    for l in (BEF / (name + '.txt')).read_text().splitlines():
        m = re.match(r'\[(-?\d+),(-?\d+),(-?\d+),(-?\d+)\] (CLICK )?(.*)$', l)
        if not m: continue
        rest = m[6]
        t = re.search(r'T=(.*?) size=([\d.]+)\.sp.*?w=(\d+)', rest); d = re.search(r'(?:^| )D=(.*?)(?: size=|\s*$)', rest)
        out.append(dict(box=[int(m[i]) for i in (1,2,3,4)], click=bool(m[5]), t=t[1] if t else None,
                        size=float(t[2]) if t else None, w=int(t[3]) if t else None, d=d[1] if d else None))
    return out

# ---------------------------------------------------------------- icons
def svg(path, size=22, color='currentColor', sw=1.6, fill='none'):
    return f"<svg width='{size}' height='{size}' viewBox='0 0 24 24' fill='{fill}' stroke='{color}' stroke-width='{sw}' stroke-linecap='round' stroke-linejoin='round' style='flex:none;display:block'><path d='{path}'/></svg>"
LOCK = 'M7.6 10.5h8.8a2.6 2.6 0 0 1 2.6 2.6v4.8a2.6 2.6 0 0 1-2.6 2.6H7.6a2.6 2.6 0 0 1-2.6-2.6v-4.8a2.6 2.6 0 0 1 2.6-2.6zM8.2 10.5V8a3.8 3.8 0 0 1 7.6 0v2.5'
BACK = 'M19.5 12H5M11 6l-6 6 6 6'
ARROW = 'M5 12h14M13 6l6 6-6 6'
SCAN = 'M4 8V6a2 2 0 0 1 2-2h2M16 4h2a2 2 0 0 1 2 2v2M20 16v2a2 2 0 0 1-2 2h-2M8 20H6a2 2 0 0 1-2-2v-2M8 12h8'
COPY = 'M10 8h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-8a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2zM16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2'
CHECK = 'M5 12.5l4.5 4.5L19 7.5'
WARN = 'M12 4l9 16H3zM12 10v4M12 17.2v.1'
CROSS = 'M7 7l10 10M17 7L7 17'
SHIELD = 'M12 3l7 3v5c0 4.5-3 8.5-7 10-4-1.5-7-5.500-7-10V6z'
PAIR = 'M5 4h5v5H5zM14 4h5v5h-5zM5 15h5v5H5zM14 15h2v2h-2zM18 19h1v1h-1zM18 14h1v1'
HIST = 'M4 12a8 8 0 1 0 2.500-5.800M6 3v4h4M12 8v4.500l3 2'
WALLET = 'M5 6h13a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a1 1 0 0 1 1-1zM15 13h2'
GEAR = 'M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM12 3l1 2.500 2.600-.800 1 2.700 2.700 1-.800 2.600 2.500 1-2.500 1 .800 2.600-2.700 1-1 2.700-2.600-.800-1 2.500-1-2.500-2.600.800-1-2.700-2.700-1 .800-2.600L3 12l2.500-1-.800-2.600 2.700-1 1-2.700 2.600.800z'
DOWN = 'M6 9l6 6 6-6'
SHIFT = 'M12 4l8 8h-4v7H8v-7H4z'
BKSP = 'M9 6h10a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H9l-6-6zM11 9.500l5 5M16 9.500l-5 5'
ENTER = 'M19 6v5a3 3 0 0 1-3 3H5M9 10l-4 4 4 4'

def chain_monad(size=14):
    x = (REPO / 'shared/src/main/res/drawable/chain_monad.xml').read_text()
    d = re.search(r'pathData="([^"]+)"', x)[1]; c = '#' + re.search(r'fillColor="#FF([0-9A-F]{6})"', x)[1]
    return f"<svg width='{size}' height='{size}' viewBox='0 0 24 24' style='flex:none'><path fill='{c}' d='{d}'/></svg>"

def statusbar():
    return ("<div data-m='statusbar' style='flex:none;height:40px;display:flex;justify-content:space-between;align-items:center;padding:8px 30px 0;font:600 13px JBM;letter-spacing:-.02em;color:var(--ink)'><span>9:41</span>"
            "<svg viewBox='0 0 54 12' width='54' height='12'><g fill='currentColor'><rect x='0' y='8' width='3' height='4' rx='1'/><rect x='4.5' y='5.5' width='3' height='6.5' rx='1'/><rect x='9' y='3' width='3' height='9' rx='1'/><rect x='13.5' y='.5' width='3' height='11.5' rx='1'/>"
            "<path d='M27 11.5l-2.4-2.6a3.4 3.4 0 0 1 4.8 0zM22.6 6.8a6.3 6.3 0 0 1 8.8 0l-1.3 1.4a4.4 4.4 0 0 0-6.2 0zM20.4 4.5a9.4 9.4 0 0 1 13.2 0l-1.3 1.4a7.5 7.5 0 0 0-10.6 0z'/>"
            "<rect x='38' y='1' width='13' height='10' rx='2.5' fill='none' stroke='currentColor' stroke-width='1.2'/><rect x='39.8' y='2.8' width='8.4' height='6.4' rx='1.2'/><rect x='51.8' y='4' width='1.6' height='4' rx='.8'/></g></svg></div>")

def css():
    f = "".join(f"@font-face{{font-family:{n};src:url('../fonts/{p}');font-weight:100 900;font-stretch:62% 125%}}" for n,p in
                [('Archivo','archivo_variable.ttf'),('JBM','jetbrains_mono_variable.ttf')])
    f += "@font-face{font-family:SpaceMono;src:url('../fonts/space_mono_regular.ttf')}@font-face{font-family:SpaceMono;font-weight:700;src:url('../fonts/space_mono_bold.ttf')}"
    for r,(fam,wt,sz,lh,tr) in TYPE.items():
        n,wd = FAM[fam]
        f += (f".{r}{{font-family:{n};font-weight:{wt};font-variation-settings:'wght' {wt}" + (f",'wdth' {wd}" if n=='Archivo' else '') +
              f";font-size:calc(var(--fs)*{sz}px);line-height:calc(var(--fs)*{lh}px);letter-spacing:{tr}em}}")
    return f + (".eyebrow{text-transform:uppercase;color:var(--ink2)} *{box-sizing:border-box;margin:0;padding:0} #scroll::-webkit-scrollbar{display:none}"
                " .mono{font-family:JBM;letter-spacing:-.01em} .g{display:inline-block;white-space:nowrap} .address{word-spacing:.1em}"
                " svg{overflow:visible} html,body{background:transparent}")

# ---------------------------------------------------------------- components
def T(role, text, color='ink', m=None, extra='', tag='div'):
    return f"<{tag} class='{role}'{f' data-m={m!r}' if m else ''} style='color:var(--{color});{extra}'>{text}</{tag}>"

def iconbtn(path, m): return f"<div data-m='{m}' style='width:48px;height:48px;flex:none;display:flex;align-items:center;justify-content:center;color:var(--ink)'>{svg(path)}</div>"

def topbar(title, back=False):
    return (f"<div data-m='topbar' style='flex:none;display:flex;align-items:center;min-height:52px;padding:0 {6}px'>"
            + (iconbtn(BACK,'back') if back else "<div style='width:14px'></div>")
            + T('topBar', title, m='topbar-title', extra='flex:1;min-width:0') + iconbtn(LOCK,'lock') + "</div>")

def capsule(label, kind='pri', icon=None, m='capsule'):
    bg, fg = {'pri':('var(--pri)','var(--onpri)'), 'off':('var(--raised)','var(--ink2)'), 'tonal':('var(--raised)','var(--ink)')}[kind]
    return (f"<div data-m='{m}' style='min-height:52px;border-radius:999px;background:{bg};color:{fg};display:flex;align-items:center;justify-content:center;gap:8px;padding:4px 24px;text-align:center'>"
            + (svg(icon,18) if icon else '') + f"<span class='button'>{label}</span></div>")

def textaction(label, color='ink', m='textaction'):
    return f"<div data-m='{m}' style='min-height:48px;display:flex;align-items:center;justify-content:center;color:var(--{color})'><span class='rowTitle'>{label}</span></div>"

def footer(inner, m='footer'):
    return f"<div data-m='{m}' style='flex:none;padding:8px 20px 16px'>{inner}</div>"

def scroll(inner, extra=''):
    return f"<div id='scroll' style='flex:1;min-height:0;overflow-y:auto;scrollbar-width:none;{extra}'>{inner}</div>"

def kv(k, v, vclass='rowValue', color='ink', m='kv'):
    return (f"<div data-m='{m}' style='display:flex;flex-wrap:wrap;justify-content:space-between;align-items:baseline;column-gap:12px;padding:6px 0;border-bottom:1px solid var(--line)'>"
            + T('small', k, 'ink2') + T(vclass, v, color, extra='margin-left:auto;text-align:right') + "</div>")

def eyebrow(text, trailing='', m='section'):
    return (f"<div data-m='{m}' style='display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:8px;padding:20px 20px 4px;min-height:48px'>"
            + T('eyebrow', text, 'ink2', tag='span') + trailing + "</div>")

def groups(a):
    if a.startswith('0x'):
        h = a.replace(' ', '')[2:]; parts = [h[i:i+4] for i in range(0, len(h), 4)]; parts[0] = '0x' + parts[0]
    else: parts = a.split()
    return ' '.join(f"<span class='g'>{p}</span>" for p in parts)

LARGE = [False]   # set per frame: font scale 1.5 and over gives the address the full width, with the icon and copy under it

def address(a, icon=True, copy=True, m='address'):
    ic = chain_monad(16) if icon else ''
    text = f"<div class='address' data-m='{m}' style='flex:1;min-width:0;color:var(--ink)'>{groups(a)}</div>"
    cp = f"<div data-m='copy' style='width:48px;height:48px;flex:none;display:flex;align-items:center;justify-content:center;color:var(--ink2)'>{svg(COPY,20)}</div>" if copy else ''
    if LARGE[0]:
        return f"<div style='padding-top:4px'><div style='display:flex'>{text}</div><div style='display:flex;align-items:center;justify-content:space-between;height:48px'>{ic or '<span></span>'}{cp}</div></div>"
    return f"<div style='display:flex;align-items:center;gap:8px;min-height:48px'>{ic}{text}{cp}</div>"

def note(tone, body, icon, m):
    wash = f"color-mix(in srgb,var(--{tone}) {int(WASH*100)}%,var(--bg))"
    return (f"<div data-m='{m}' style='border-radius:16px;background:{wash};padding:12px 14px;display:flex;gap:10px'>"
            f"<div style='color:var(--{'sparkt' if tone=='spark' else tone});padding-top:calc(var(--fs)*1px)'>{svg(icon,18)}</div><div style='flex:1;min-width:0'>{body}</div></div>")

def disc(inner, size=36, bg='var(--raised)', fg='var(--ink)'):
    return f"<div style='width:{size}px;height:{size}px;border-radius:50%;background:{bg};color:{fg};display:flex;align-items:center;justify-content:center;flex:none'>{inner}</div>"

def row(lead, title, sub=None, trail='', first=False, tcls='rowTitle', m='row'):
    line = '' if first else "<div style='position:absolute;top:0;left:68px;right:20px;height:1px;background:var(--line)'></div>"
    return (f"<div data-m='{m}' style='position:relative;display:flex;align-items:center;gap:12px;min-height:62px;padding:8px 20px'>{line}{lead}"
            f"<div style='flex:1;min-width:0'>" + T(tcls, title, m=m+'-title') + (T('caption', sub, 'ink2', m=m+'-sub') if sub else '') + f"</div>{trail}</div>")

def chev(): return f"<div style='color:var(--ink3)'>{svg(ARROW,18)}</div>"

# ---------------------------------------------------------------- keyboard: today's geometry from the dump, Clear Air colours only
def keyboard(dumpname, fs, h, dpr, font, dim=False):
    nodes = dump(dumpname)
    labels = [n for n in nodes if n['t'] and not n['click']]
    names = {'Shift','Backspace','Hide keyboard','Symbols','Space','Done'}
    keys = [n for n in nodes if n['click'] and n['d'] and (len(n['d'])==1 or n['d'] in names)]
    top = min(k['box'][1] for k in keys)/dpr; out = ''
    for k in keys:
        bx0,by0,bx1,by1 = k['box']; kind = k['d']
        # The half-slot inset beside a and l is touch area (SecureKeyboard.InsetKeys): the key face is the other two thirds.
        if kind in ('a','l'):
            face = int((bx1-bx0)*2/3 + .5)
            bx0, bx1 = (bx1-face, bx1) if kind == 'a' else (bx0, bx0+face)
        x0,y0,x1,y1 = [v/dpr for v in (bx0,by0,bx1,by1)]
        bg = {'Backspace':'var(--spark)','Done':'var(--pri)'}.get(kind,'var(--raised)')
        fg = {'Backspace':'#2B2530','Done':'var(--onpri)'}.get(kind,'var(--ink)')
        glyph = {'Shift':SHIFT,'Backspace':BKSP,'Hide keyboard':DOWN,'Done':ENTER}.get(kind)
        if glyph: inner = svg(glyph, 18)       # GLYPH_SIZE
        else:
            lab = next((l for l in labels if k['box'][0] <= (l['box'][0]+l['box'][2])/2 <= k['box'][2] and k['box'][1] <= (l['box'][1]+l['box'][3])/2 <= k['box'][3]), None)
            if lab is None: continue
            fam = 'Archivo;font-stretch:92%' if font == 'JBM' and len(lab['t']) > 1 else font
            px = lab['size']*fs
            if kind == 'Symbols': px = min(px, (x1-x0-4-4)/(0.62*len(lab['t'])))   # "123" stays inside its key at large text
            inner = f"<span style='font-family:{fam};font-weight:{lab['w']};font-size:{px}px;line-height:1.1;white-space:nowrap'>{e(lab['t'])}</span>"
        alpha = 'opacity:.4;' if dim else ''     # DISABLED_ALPHA
        out += (f"<div data-m='key' data-k='{({'Shift':'shift','Backspace':'backspace','Hide keyboard':'dismiss','Done':'done','Symbols':'123','Space':'space'}).get(kind,kind)}' style='position:absolute;left:{x0+2}px;top:{y0-top+4}px;width:{x1-x0-4}px;height:{y1-y0-8}px;border-radius:10px;{alpha}background:{bg};color:{fg};"
                f"display:flex;align-items:center;justify-content:center;overflow:hidden'>{inner}</div>")
    return f"<div data-m='keyboard' style='flex:none;position:relative;height:{h-top}px'>{out}</div>"

# ---------------------------------------------------------------- screens. Each returns the content below the status bar.
def dots(n, fs):
    return ''.join(f"<div style='width:{10*fs}px;height:{10*fs}px;border-radius:50%;background:var(--ink)'></div>" for _ in range(n))

def field(n, fs):
    n = min(n, int(((360 if fs == 2 else 411) - 76 + 6 * fs) // (16 * fs)))   # no dot past the last slot, as PasswordField
    inner = f"<div style='display:flex;gap:{6*fs}px'>{dots(n,fs)}</div>" if n else f"<div style='width:14px;height:2px;background:var(--ink2)'></div>"
    return f"<div data-m='field' style='min-height:56px;border:2px solid var(--ink);border-radius:16px;padding:8px 16px;display:flex;align-items:center'>{inner}</div>"

def gate(v, fs, h, dpr, eye, steps, title, chip, warn, n, status, tone):
    warn_first = fs == 2    # large text: the data-loss warning stays in view (D3)
    kb = keyboard('g3-s' if fs == 2 else 'g1-d', fs, h, dpr, 'SpaceMono', status in ('Unlocking', 'Creating Vault'))
    bars = '' if steps is None else ''.join(f"<div style='width:24px;height:4px;border-radius:2px;background:var(--{'ink' if i < steps else 'line'})'></div>" for i in range(2))
    top = ("<div style='padding:24px 20px 0'><div style='display:flex;align-items:center;gap:4px;flex-wrap:wrap'>" + T('eyebrow', eye, 'ink2', m='eyebrow', extra='margin-right:8px') + bars + "</div>"
           + T('titleL' if fs == 2 else 'titleXL', title, m='title', extra='margin-top:12px'))
    if warn and warn_first: top += T('body', warn, 'ink2', m='warn', extra='margin-top:16px')
    if chip:
        top += (f"<div style='margin-top:16px'><div data-m='chip' class='label' style='display:inline-block;border:1px solid var(--line);border-radius:999px;padding:6px 12px;color:var(--ink)'>{chip}</div></div>")
    if warn and not warn_first: top += T('body', warn, 'ink2', m='warn', extra='margin-top:16px')
    top += "</div>"
    large = fs == 2
    stat = ''
    if status == 'Unlocking' or status == 'Creating Vault':
        stat = "<div style='display:flex;gap:4px;align-items:center'>" + ''.join(f"<div style='width:5px;height:5px;border-radius:50%;background:var(--spark);opacity:{.25+i*.12}'></div>" for i in range(7)) + T('label', status, 'ink2', extra='margin-left:8px') + "</div>"
    elif status: stat = T('label', status, tone, m='status')
    entry = f"<div style='padding:0 20px'>{field(n,fs)}<div data-m='statusline' style='min-height:calc(var(--fs)*18px);margin-top:12px'>{stat}</div></div>"
    if large:   # decision D3: the intro scrolls; the field and its status line stay above the keyboard
        return scroll(top + "<div style='height:16px'></div>") + f"<div style='flex:none;padding:8px 0'>{entry}</div>" + kb
    return scroll(f"<div style='min-height:100%;display:flex;flex-direction:column'>{top}<div style='flex:1;min-height:16px'></div>{entry}<div style='flex:1;min-height:12px'></div></div>") + kb

WARNTEXT = 'Removing the screen lock makes the vault unreadable. The vault must then be restored from its backup.'
def g1(v,fs,h,dpr): return gate(v,fs,h,dpr,'Step 1 of 2',1,'Set Password','12+ characters, hard to guess',WARNTEXT,6,'6 more to reach 12','ink2')
def g1err(v,fs,h,dpr): return gate(v,fs,h,dpr,'Step 1 of 2',1,'Set Password','12+ characters, hard to guess',WARNTEXT,0,'Needs 12+ characters','rose')
def g3(v,fs,h,dpr): return gate(v,fs,h,dpr,'Application Password',None,'Unlock',None,None,4,None,'ink2')
def g1mis(v,fs,h,dpr): return gate(v,fs,h,dpr,'Step 2 of 2',2,'Confirm','Re-enter to confirm',None,0,'Does not match. Try again.','rose')
def g3warn(v,fs,h,dpr): return gate(v,fs,h,dpr,'Application Password',None,'Unlock',None,None,0,'3 tries left before this vault is erased','ink2')
def g3busy(v,fs,h,dpr): return gate(v,fs,h,dpr,'Application Password',None,'Unlock',None,None,0,'Unlocking','ink2')

# ---- home: icons come from the app's own assets and composables, never from a crop of a screenshot
KIT_SWATCH = dict(zip(re.findall(r'^    ([A-Z]+)\(\d+\)[,;]', (REPO / 'app/src/main/java/app/lensly/app/Profiles.kt').read_text().split('enum class ProfileIcon')[0], re.M),
                      ['#FF5C5C', '#FF9F43', '#FFD166', '#4ADE80', '#2EC4B6', '#4DA3FF', '#A78BFA', '#F472B6']))
# the glyphs the sample wallets use: Icons.Outlined.Home (a filled path) and ProfileIcons.Star (ProfileIcons.kt:22, stroked 1.5)
KIT_GLYPH = {'HOME': ('fill', 'M12 5.69l5 4.5V18h-2v-6H9v6H7v-7.81l5-4.5M12 3L2 12h3v8h6v-6h2v6h6v-8h3L12 3z'),
             'STAR': ('stroke', 'M12 17.27 18.18 21 16.54 13.97 22 9.24 14.81 8.63 12 2 9.19 8.63 2 9.24 7.46 13.97 5.82 21z')}

def kit_avatar(colour, icon, size=36, m='avatar'):
    "ProfileAvatar (ProfileParts.kt:180): a swatch disc with the glyph centred at 0.55 of its size, in the page colour."
    kind, d = KIT_GLYPH[icon]; g = size * .55
    paint = "fill='var(--bg)' fill-rule='evenodd'" if kind == 'fill' else "fill='none' stroke='var(--bg)' stroke-width='1.5' stroke-linecap='round' stroke-linejoin='round'"
    return (f"<div data-m='{m}' style='width:{size}px;height:{size}px;border-radius:50%;background:{KIT_SWATCH[colour]};display:flex;align-items:center;justify-content:center;flex:none'>"
            f"<svg width='{g}' height='{g}' viewBox='0 0 24 24' style='display:block;flex:none' {paint}><path d='{d}'/></svg></div>")

def avatar(rowname, title):
    # the sample wallets' looks: w1 and w4 chosen (sampleHomeProfiles), the others generatedIdentity(position) (Profiles.kt:125)
    return kit_avatar(*{'Seed wallet': ('ORANGE', 'HOME'), 'Savings and everyday spending wallet': ('ORANGE', 'STAR'),
                        'Hardware key': ('YELLOW', 'STAR'), 'Cold storage': ('TEAL', 'STAR'), 'Trip': ('TEAL', 'STAR')}[title])

A = '{http://schemas.android.com/apk/res/android}'
_vec = [0]

def _paint(v):
    "#AARRGGBB or #RRGGBB (or #ARGB, #RGB) -> colour and opacity."
    h = v.lstrip('#')
    if len(h) in (3, 4): h = ''.join(c * 2 for c in h)
    return '#' + h[-6:], int(h[:2], 16) / 255 if len(h) == 8 else 1

def kit_vector(res, size, style=''):
    "A bundled Android vector drawable (official chain or token logo) as inline SVG: groups, clip paths, gradients, strokes."
    root = ET.parse(REPO / f'shared/src/main/res/drawable/{res}.xml').getroot()
    defs = []
    def num(el, k, d=0.0): return float(el.get(A + k, d))
    def uid():
        _vec[0] += 1; return f'v{_vec[0]}'
    def gradient(g):
        i = uid()
        stops = [(num(s, 'offset'), s.get(A + 'color')) for s in g.findall('item')]
        if not stops:
            stops = [(o, g.get(A + k)) for o, k in ((0, 'startColor'), (.5, 'centerColor'), (1, 'endColor')) if g.get(A + k)]
        body = ''.join(f"<stop offset='{o}' stop-color='{_paint(c)[0]}' stop-opacity='{_paint(c)[1]}'/>" for o, c in stops)
        if g.get(A + 'type', 'linear') == 'radial':
            defs.append(f"<radialGradient id='{i}' gradientUnits='userSpaceOnUse' cx='{num(g, 'centerX')}' cy='{num(g, 'centerY')}' r='{num(g, 'gradientRadius')}'>{body}</radialGradient>")
        else:
            defs.append(f"<linearGradient id='{i}' gradientUnits='userSpaceOnUse' x1='{num(g, 'startX')}' y1='{num(g, 'startY')}' x2='{num(g, 'endX')}' y2='{num(g, 'endY')}'>{body}</linearGradient>")
        return f'url(#{i})'
    def paint(el, name):
        attr = next((a for a in el.findall('{http://schemas.android.com/aapt}attr') if a.get('name') == 'android:' + name), None)
        if attr is not None: return gradient(attr.find('gradient')), 1
        v = el.get(A + name)
        return _paint(v) if v else ('none', 1)
    def walk(node):
        out = ''; opened = 0
        for el in node:
            if el.tag == 'group':
                px, py = num(el, 'pivotX'), num(el, 'pivotY')
                tf = (f"translate({num(el, 'translateX') + px} {num(el, 'translateY') + py}) rotate({num(el, 'rotation')}) "
                      f"scale({num(el, 'scaleX', 1)} {num(el, 'scaleY', 1)}) translate({-px} {-py})")
                out += f"<g transform='{tf}'>{walk(el)}</g>"
            elif el.tag == 'clip-path':
                i = uid(); defs.append(f"<clipPath id='{i}'><path d='{el.get(A + 'pathData')}'/></clipPath>")
                out += f"<g clip-path='url(#{i})'>"; opened += 1
            elif el.tag == 'path':
                fill, fa = paint(el, 'fillColor'); stroke, sa = paint(el, 'strokeColor')
                p = f"fill='{fill}' fill-opacity='{fa * num(el, 'fillAlpha', 1)}'"
                if el.get(A + 'fillType') == 'evenOdd': p += " fill-rule='evenodd'"
                if stroke != 'none':
                    p += (f" stroke='{stroke}' stroke-opacity='{sa * num(el, 'strokeAlpha', 1)}' stroke-width='{num(el, 'strokeWidth')}'"
                          f" stroke-linecap='{el.get(A + 'strokeLineCap', 'butt')}' stroke-linejoin='{el.get(A + 'strokeLineJoin', 'miter')}'")
                out += f"<path d='{el.get(A + 'pathData')}' {p}/>"
        return out + '</g>' * opened
    body = walk(root)
    return (f"<svg width='{size}' height='{size}' viewBox='0 0 {num(root, 'viewportWidth')} {num(root, 'viewportHeight')}' style='display:block;flex:none;{style}'>"
            f"<defs>{''.join(defs)}</defs>{body}</svg>")

def collage(v, theme):
    "LogoCollageSection (HomeCollage.kt:117) at rest: three rows of eight bundled logos, chain then token, 40 dp discs 30 dp apart."
    ui = REPO / 'shared/src/main/java/app/lensly/ui/components'
    reg, back = (ui / 'RegistryIcons.kt').read_text(), (ui / 'ChainIcon.kt').read_text() + (ui / 'TokenIcon.kt').read_text()
    names = [re.findall(r'R\.drawable\.(\w+)', reg.split(f'val {k}IconDrawables')[1])[:12] for k in ('chain', 'token')]
    logos = [x for pair in zip(*names) for x in pair]
    def toned(kind): return {n for s in re.findall(rf'\w+IconsNeeding{kind}Backdrop[^=]*=\s*setOf\((.*?)\n\s*\)', back, re.S) for n in re.findall(r'"(\w+)"', s)}
    odd = toned('Light') if theme == 'dark' else toned('Dark')
    tile = ('#E6E6E6' if theme == 'dark' else '#1C1C1C')
    out = ''
    for row in range(3):
        for i, name in enumerate(logos[row * 8: row * 8 + 8] * 3):
            x = i * 30 - 5 - (240 if row % 2 else 0)
            if x > 420 or x < -40: continue
            out += (f"<div data-m='logo' style='position:absolute;left:{x}px;top:{row * 32}px;width:40px;height:40px;border-radius:50%;box-sizing:border-box;"
                    f"background:{tile if name in odd else 'var(--sheet)'};border:1px solid var(--line)'>" + kit_vector(name, 26, 'position:absolute;left:6px;top:6px') + "</div>")
    fade = 'linear-gradient(90deg,transparent,#000 8%,#000 92%,transparent)'
    return f"<div data-m='collage' style='position:relative;height:104px;margin:16px 0 4px;overflow:hidden;-webkit-mask-image:{fade};mask-image:{fade}'>{out}</div>"

def seg(items, on, m):
    return (f"<div data-m='{m}' style='display:inline-flex;background:var(--raised);border-radius:999px;padding:2px'>" +
            ''.join(f"<span class='label' style='min-height:36px;display:flex;align-items:center;padding:0 12px;border-radius:999px;{'background:var(--sheet);color:var(--ink)' if i==on else 'color:var(--ink2)'}'>{t}</span>" for i,t in enumerate(items)) + "</div>")

def dock():
    items = [(PAIR,'Pair'),(HIST,'Activity'),(WALLET,'Wallets'),(GEAR,'Settings')]
    return ("<div data-m='dock' style='flex:none;display:flex;border-top:1px solid var(--line);background:var(--bg);min-height:64px;padding:8px 0 6px'>" +
            ''.join(f"<div data-m='dock-item' style='flex:1;min-width:0;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:4px;color:var(--ink2)'>{svg(p,23)}<span style='font-family:Archivo;font-variation-settings:\"wdth\" 92,\"wght\" 500;font-size:calc(var(--fs)*11px);line-height:calc(var(--fs)*13px)'>{t}</span></div>" for p,t in items) + "</div>")

def hometop():
    return ("<div data-m='topbar' style='flex:none;display:flex;align-items:center;min-height:52px;padding:0 6px 0 20px'>"
            + T('topBar','LENSLY',m='topbar-title',extra='flex:1') + iconbtn(LOCK,'lock') + "</div>")

def home(v, fs, theme, wallets, backup=False):
    pre = {1:'d',2:'s'}[fs] if theme=='light' else {1:'n',2:'sn'}[fs]
    body = f"<div style='padding:8px 20px 0'>{capsule('Scan to Sign','pri',SCAN,m='scan')}</div>"
    if backup:
        body += ("<div style='padding:16px 20px 0'><div data-m='backup' style='border-radius:16px;background:color-mix(in srgb,var(--spark) 16%,var(--bg));padding:12px 14px;display:flex;align-items:center;gap:10px'>"
                 f"<div style='color:var(--sparkt)'>{svg(SHIELD,22)}</div><div style='flex:1;min-width:0'>" + T('rowTitle','Back Up Your 24 Words') + T('caption','If this phone is lost, these words are the only way back.','ink2')
                 + f"</div>{chev()}</div></div>")
    body += eyebrow('Signing Activity', seg(['7 days','30 days'],1,'range'))
    bars = ("<div data-m='chart' style='height:116px;border-bottom:1px solid var(--line);display:flex;justify-content:flex-end;align-items:flex-end;gap:6px;padding-right:2px'>"
            "<div style='width:4px;height:52px;background:var(--gain)'></div><div style='width:4px'><div style='height:52px;background:var(--rose)'></div><div style='height:52px;background:var(--gain)'></div></div></div>")
    def leg(c, l, n): return f"<div style='display:flex;align-items:center;gap:8px;min-width:45%'><span style='width:7px;height:7px;border-radius:50%;background:var(--{c})'></span>" + T('small', f"{l} <b style='color:var(--ink)'>{n}</b>", 'ink2') + "</div>"
    body += (f"<div style='padding:8px 20px 0'>{bars}<div style='display:flex;justify-content:space-between;margin-top:8px'>" + T('caption','Dec 17','ink2') + T('caption','Today','ink2') + "</div>"
             f"<div style='display:flex;flex-wrap:wrap;gap:4px 0;margin-top:8px'>{leg('gain','Signed',2)}{leg('rose','Refused',1)}{leg('ink3','Cancelled',0)}</div><div style='margin-top:12px'>{seg(['Status','App'],0,'mode')}</div></div>")
    body += eyebrow('Recent Activity', "<span style='display:flex;gap:4px;align-items:center'>" + T('label','See All') + svg(ARROW,16) + "</span>")
    ok = disc(svg(CHECK,18), fg='var(--gain)'); bad = disc(svg(WARN,18), fg='var(--rose)')
    body += (row(ok,'Signed · Request','Seed wallet · 12 min ago',first=True,tcls='body',m='activity')
             + row(bad,'Refused','Savings and everyday spending wallet · 3 h ago',tcls='body',m='activity')
             + row(ok,'Signed · Message','Seed wallet · Yesterday',tcls='body',m='activity'))
    body += eyebrow('Wallets', m='wallets', trailing="<span style='display:flex;gap:4px;align-items:center'>" + T('label','All Wallets') + svg(ARROW,16) + "</span>")
    src = 'h1five-d-end' if len(wallets) > 2 else 'h1-d-end'
    for i,(n,s) in enumerate(wallets):
        body += row(avatar(src, n), n, s, chev(), first=i==0, m='wallet')
    body += eyebrow('Readiness')
    for i,(k,val) in enumerate([('Networks','12'),('Tokens','48'),('Catalog','Sequence 3'),('Lockout','Default')]):
        line = '' if i == 0 else "<div style='position:absolute;top:0;left:20px;right:20px;height:1px;background:var(--line)'></div>"
        body += (f"<div data-m='ready' style='position:relative;display:flex;flex-wrap:wrap;align-items:center;gap:0 12px;min-height:56px;padding:8px 20px'>{line}" + T('rowTitle',k,extra='flex:1')
                 + "<div style='display:flex;align-items:center;gap:12px;margin-left:auto'>" + T('body',val,'ink2')
                 + "<span style='width:7px;height:7px;border-radius:50%;background:var(--gain)'></span>" + chev() + "</div></div>")
    body += collage(pre, theme) + T('caption','12 networks · 48 tokens','ink2',m='collage-caption',extra='padding:4px 20px 16px')
    return hometop() + scroll(body) + dock()

W2 = [('Seed wallet','3 accounts'),('Savings and everyday spending wallet','12 accounts')]
W5 = W2 + [('Hardware key','Single key · 1 account'),('Cold storage','2 accounts'),('Trip','1 account')]

def h1empty(v,fs,h,theme):
    body = ("<div style='padding:24px 20px 0'>" + T('titleXL','Create or Restore Your First Wallet',m='title')
            + T('body','Start with a new wallet of 24 words, or restore one you already have.','ink2',m='lead',extra='margin-top:8px')
            + f"<div style='margin-top:20px'>{capsule('Create')}</div>{textaction('Restore')}" + T('caption','Nothing leaves this device.','ink2',extra='text-align:center;margin-top:12px') + "</div>")
    return hometop() + scroll(body) + dock()

# ---- review
A1 = '0x71C7656EC7ab88b098defB751B7401B5f6d8976F'; A2 = '0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2'; A3 = '0x9f8F3b21C44d09aE7F1c55D2a8b6E4917d0579A2'

def party(label, bold, color, addr, extra, m):
    out = f"<div data-m='{m}' style='padding:10px 0;border-bottom:1px solid var(--line)'>" + T('eyebrow', label, 'ink2')
    if bold: out += T('rowTitle', bold, color, m=m+'-name', extra='margin-top:2px')
    return out + address(addr, m=m+'-address') + extra + "</div>"

def nowarnings():
    "RiskBanner with no items (ReviewBlocks.kt:364): what production shows when the signer returns no warning."
    return f"<div data-m='nowarnings' style='display:flex;align-items:center;gap:8px;padding:4px 0;color:var(--gain)'>{svg(CHECK,20)}" + T('small','No warnings','gain') + "</div>"

def review(kind, end):
    def a(t): return f"<span class='mono' style='font-size:.92em'>{t}</span>"
    me = "<span style='color:var(--gain)'>Main account</span>"
    if kind == 'both':
        to = f"<span style='color:var(--gain)'>Savings (Exchange deposit)</span> ({a('0x9f8F 72aA … C3A5 79A2')})"
    else:
        to = a(groups(A2))
    q = f"Send {a('0.01 MON')} from {me} ({a('0x71C7 656E … f6d8 976F')}) to {to}?"
    b = ("<div style='padding:4px 20px 0'><div style='display:flex;flex-wrap:wrap;align-items:center;gap:8px'><div style='display:flex;align-items:center;gap:8px;max-width:100%'>" + chain_monad(18) + T('titleL','Monad Testnet','sparkt',m='network')
         + "</div><span class='caption' data-m='tag' style='border:1px solid var(--sparkt);color:var(--sparkt);border-radius:6px;padding:0 6px'>Testnet</span></div>"
         + T('caption','Chain ID 10143','ink2') + "<div style='margin-top:8px'>"
         + kv('Account','Main account','small') + kv('Wallet','Main wallet','small') + "</div>" + T('small','Address','ink2',extra='margin-top:6px') + address(A1)
         + f"<div data-m='question' class='titleL' style='margin-top:12px;color:var(--ink);font-weight:400;font-variation-settings:\"wght\" 400,\"wdth\" 114'>{q}</div>"
         + "<div style='margin-top:12px'>" + kv('Gas Limit','21000') + kv('Max Fee per Gas','52.5 gwei') + kv('Max Priority Fee','2 gwei') + kv('Max Fee','0.0011025 MON') + "</div>"
         + "<div style='margin-top:16px'>" + nowarnings() + "</div>"
         + T('titleL','Transaction',m='transaction',extra='margin-top:24px')
         + party('From','Your account · Main account','gain',A1, T('caption','Not in address book','ink2'), 'from'))
    if kind == 'both':
        b += party('To','Your account · Savings · Cold storage','gain',A2, kv('Address Name','Exchange deposit','small','gain') + kv('Address Label','Coinbase','small') + T('caption','Saved for all EVM networks','ink2',extra='padding-top:6px'), 'to')
    else:
        extra = T('caption','Not in address book','ink2') + T('caption','First time. Check every group.','ink2',m='firsttime')
        if kind == 'lookalike':
            extra += "<div style='margin-top:8px'>" + note('spark', T('rowTitle','Looks like Exchange deposit but differs','sparkt',m='look-title') + address(A3, icon=False, m='look-address'), WARN, 'lookalike') + "</div>"
        b += party('To',None,'ink',A2, extra, 'to')
    b += (kv('Amount','0.01 MON') + kv('Transaction Type','EIP-1559') + kv('Nonce','42') + "<div style='height:16px'></div></div>")
    foot = '' if end else T('caption','Scroll to the end to review everything','ink2',m='hint',extra='text-align:center;padding-bottom:6px')
    foot += capsule('Hold to Sign', 'pri' if end else 'off', m='hold') + textaction('Reject', m='reject')
    return topbar('Native Transfer') + scroll(b) + footer(foot)

# ---- refused
def refused(kind):
    reason = ('This request uses something this Lensly does not know. It may come from a newer Lumio. Nothing was signed.' if kind=='unknown'
              else 'This contract is an upgradeable proxy. Lensly cannot confirm offline that its code is still the approved version, so your Proxy Policy refuses it.')
    b = ("<div style='padding:20px 20px 0'>" + T('titleXL','Refused','rose',m='title') + "<div style='margin-top:16px'>" + note('rose', T('body',reason,m='reason'), CROSS, 'error') + "</div>")
    if kind == 'unknown':
        b += T('body',"Update Lumio's request to a format this Lensly knows, then start SIGN again.",'ink2',m='next',extra='margin-top:12px')
    else:
        def block(label, inner): return f"<div style='padding:10px 0;border-bottom:1px solid var(--line)'>" + T('eyebrow',label,'ink2') + inner + "</div>"
        b += T('body','Lensly cannot decode this call, so it will not sign it. The details below are the whole call.',m='next',extra='margin-top:12px')
        b += (block('Contract', address('0x' + '5'*40)) + block('Network', T('body','Monad Testnet') + T('caption','Chain 10143','ink2')) + block('Value', T('rowValue','0 MON'))
              + block('Selector', T('rowValue','0x7acb7757')) + block('Approved Implementation', address('0x' + '7'*40))
              + block('Calldata', "<div style='background:var(--raised);border-radius:16px;padding:12px 14px;margin-top:4px'>" + T('eyebrow','Word 1','ink2') + T('rowValue', ' '.join(f"<span class='g'>{x}</span>" for x in ['0x00000000']+['00000000']*6+['0000000a']),extra='font-weight:400') + "</div>")
              + T('body','Check the request on your online wallet, then start SIGN again.','ink2',extra='margin-top:12px'))
    b += "<div style='height:16px'></div></div>"
    return topbar('Sign Request') + scroll(b) + footer(capsule('Back to Wallet', m='back-to-wallet'))

# ---- wrong password lockout
def slider(n, idx, m):
    pos = idx/(n-1)*100
    dotsx = ''.join(f"<span style='position:absolute;left:calc({i/(n-1)*100}% - 2px);top:6px;width:4px;height:4px;border-radius:2px;background:var(--{'onpri' if i<idx else 'ink2'})'></span>" for i in range(n) if i!=idx)
    return (f"<div data-m='{m}' style='position:relative;height:48px;margin:0 6px'><div style='position:absolute;left:-6px;right:-6px;top:16px;height:16px'>"
            f"<div style='position:absolute;left:0;top:0;height:16px;width:calc({pos}% - 4px);border-radius:8px 2px 2px 8px;background:var(--pri)'></div>"
            f"<div style='position:absolute;left:calc({pos}% + 12px);right:0;top:0;height:16px;border-radius:2px 8px 8px 2px;background:var(--raised)'></div></div>"
            f"<div style='position:absolute;left:0;right:0;top:18px'>{dotsx}</div>"
            f"<div style='position:absolute;left:calc({pos}% - 2px);top:2px;width:4px;height:44px;border-radius:2px;background:var(--pri)'></div></div>")

def steps(n):
    return ("<div style='display:flex;gap:8px;margin-top:6px'>" + ''.join(f"<div style='flex:1;height:3px;border-radius:2px;background:var(--{'ink' if i < n else 'line'})'></div>" for i in range(2)) + "</div>")

def set5():
    b = ("<div style='padding:0 20px'>" + T('eyebrow','Step 1 of 2','ink2',m='eyebrow') + steps(1)
         + T('small','When someone enters a wrong Application Password, Lensly makes them wait before the next try. Each wrong try doubles the wait: 10 s, 20 s, 40 s… This setting sets the longest wait.','ink2',m='intro',extra='margin-top:16px')
         + T('small','During the first 7 days after setup, no wait is longer than 10 s.','ink2',extra='margin-top:8px')
         + T('eyebrow','Wait','ink2',extra='margin-top:24px') + T('rowTitle','Longest Wait',extra='margin-top:8px')
         + T('titleXL','1 min',m='wait-value',extra='font-family:JBM;font-weight:500') + T('caption','Default','ink2') + slider(6,2,'slider-wait')
         + T('eyebrow','Wait after Each Wrong Try','ink2',extra='margin-top:8px'))
    b += "<div data-m='waitbars' style='display:flex;gap:6px;align-items:flex-start;margin-top:8px'>" + ''.join(
        f"<div style='flex:1;min-width:0;text-align:center'>" + T('caption',l,'ink') + f"<div style='height:{h}px;border-radius:6px;margin-top:4px;background:var(--{c})'></div></div>"
        for l,h,c in [('10 s',14,'raised'),('20 s',23,'raised'),('40 s',40,'raised'),('1 min',56,'spark'),('1 min',56,'spark')]) + "</div>"
    b += ("<div style='height:1px;background:var(--line);margin-top:20px'></div>" + T('eyebrow','Erase','ink2',extra='margin-top:16px') + T('rowTitle','Erase After',extra='margin-top:8px')
          + T('titleXL','10 tries',m='erase-value',extra='font-family:JBM;font-weight:500') + T('caption','Default','ink2') + slider(18,7,'slider-erase')
          + T('small','After this many wrong tries in a row, Lensly erases this vault. It warns you 3 tries before that. This cannot be turned off.','ink2',extra='margin-top:4px;padding-bottom:16px') + "</div>")
    return topbar('Wrong Password Lockout', back=True) + scroll(b) + footer(capsule('Continue','off'))

def set5pw(fs,h,dpr):
    name = 'set5pw-s' if fs == 2 else 'set5pw-d'
    b = ("<div style='padding:0 20px;display:flex;flex-direction:column;min-height:100%'>" + T('eyebrow','Step 2 of 2','ink2') + steps(2) + T('titleXL','Password',extra='margin-top:20px')
         + T('small','Enter your Application Password to save this lockout.','ink2',extra='margin-top:8px') + "<div style='flex:1;min-height:16px'></div>" + field(0,fs) + "<div style='height:24px;flex:none'></div></div>")
    return topbar('Wrong Password Lockout', back=True) + scroll(b) + keyboard(name, fs, h, dpr, 'JBM')

# ---- recovery words
def onb8(fs):
    words = ['abandon']*23 + ['art']
    b = ("<div style='padding:0 20px'>" + T('eyebrow','24 words, in order','ink2',m='eyebrow') + T('titleXL','Write Down',m='title',extra='margin-top:4px')
         + "<div style='margin-top:16px'>" + note('spark', T('rowTitle','Never Photograph','sparkt',m='warn-title') + T('small','Anyone with these words can spend from this wallet. Write them down by hand.',m='warn-body',extra='margin-top:4px'), WARN, 'warning') + "</div>"
         + f"<div data-m='words' style='display:grid;grid-template-columns:{'1fr' if fs==2 else '1fr 1fr'};column-gap:16px;margin-top:12px'>")
    b += ''.join(f"<div data-m='word' style='display:flex;align-items:baseline;gap:10px;min-height:40px;padding:8px 0;border-bottom:1px solid var(--line)'><span class='caption mono' style='color:var(--ink2);width:calc(var(--fs)*18px);flex:none'>{i+1:02d}</span><span class='address' data-m='word-text' style='font-weight:500;font-size:calc(var(--fs)*15px);color:var(--ink)'>{w}</span></div>" for i,w in enumerate(words))
    b += "</div><div style='height:12px'></div></div>"
    return topbar('Recovery Phrase') + scroll(b) + footer(capsule('I Wrote It Down'))

# ---------------------------------------------------------------- shared kit (delta-2026-12-11.md). One version of each component the
# area folders needed. Names start with kit_ so no area's own helper is shadowed.
INFO = 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v5M12 8v.1'
SCRIM = 'rgba(0,0,0,.45)'

def kit_sheet(content, m='sheet'):
    "Bottom sheet: --sheet, 24 dp top corners, 32x4 handle, scrim. Place inside a position:relative screen. Content scrolls."
    return (f"<div data-m='scrim' style='position:absolute;inset:0;background:{SCRIM};display:flex;flex-direction:column;justify-content:flex-end;padding-top:56px'>"
            f"<div data-m='{m}' style='background:var(--sheet);border-radius:24px 24px 0 0;display:flex;flex-direction:column;min-height:0;max-height:100%'>"
            "<div style='flex:none;display:flex;justify-content:center;padding:12px 0 8px'><div data-m='handle' style='width:32px;height:4px;border-radius:2px;background:var(--ink3)'></div></div>"
            + scroll(content, 'flex:0 1 auto') + "</div></div>")

def kit_dialog(title, body, cancel, confirm, destructive=False, m='dialog'):
    "Dialog: --sheet, 24 dp corners, text actions that wrap. destructive=True draws the confirm as the red button."
    act = "min-height:48px;display:flex;align-items:center;padding:0 12px;color:var(--ink)"
    ok = (kit_destructive(confirm, m=m+'-confirm') if destructive else f"<div data-m='{m}-confirm' style='{act}'><span class='rowTitle'>{confirm}</span></div>")
    return (f"<div data-m='scrim' style='position:absolute;inset:0;background:{SCRIM};display:flex;align-items:center;justify-content:center;padding:48px 24px 24px'>"
            f"<div data-m='{m}' style='background:var(--sheet);border-radius:24px;width:100%;max-height:100%;display:flex;flex-direction:column;padding:20px 20px 12px'>"
            + scroll(T('titleL', title, m=m+'-title') + T('body', body, 'ink2', m=m+'-body', extra='margin-top:12px'), 'flex:0 1 auto')
            + "<div style='flex:none;display:flex;flex-wrap:wrap;justify-content:flex-end;align-items:center;gap:8px;margin-top:16px'>"
            + f"<div data-m='{m}-cancel' style='{act}'><span class='rowTitle'>{cancel}</span></div>" + ok + "</div></div></div>")

def kit_chips(items, on, m='chips'):
    "Filter chips: 36 dp pill in a 48 dp target, selected --pri, one row that scrolls sideways."
    return (f"<div data-m='{m}' style='display:flex;gap:8px;overflow-x:auto;scrollbar-width:none;padding:0 20px;flex:none'>" + ''.join(
        f"<div data-m='chip' data-on='{int(i==on)}' style='min-height:48px;display:flex;align-items:center;flex:none'><span class='label' style='display:flex;align-items:center;gap:6px;min-height:36px;padding:4px 14px;border-radius:999px;white-space:nowrap;"
        + ("background:var(--pri);color:var(--onpri);border:1px solid var(--pri)" if i == on else "border:1px solid var(--line);color:var(--ink)") + f"'>{t}</span></div>" for i, t in enumerate(items)) + "</div>")

def kit_textfield(label='', value='', placeholder='', focused=False, counter='', mono=False, error='', suffix='', disabled=False, helper='', dots_n=None, fs=1):
    "Outlined text field, 52 dp, 16 dp corners; focused 2 dp --ink, error --rose. dots_n draws the password variant (field(), capped)."
    head = ("<div style='display:flex;justify-content:space-between;align-items:baseline;gap:8px'>" + (T('eyebrow', label, 'ink2') if label else '<span></span>')
            + (T('caption', counter, 'ink2', tag='span') if counter else '') + "</div>") if label or counter else ''
    if dots_n is not None:
        box = field(dots_n, fs)
        if error: box = box.replace('solid var(--ink)', 'solid var(--rose)')
    else:
        cursor = '<span style="color:var(--sparkt)">_</span>' if focused else ''
        shown = value + cursor if value else cursor + placeholder
        border = 'var(--rose)' if error else ('var(--ink)' if focused else 'var(--line)')
        box = (f"<div data-m='textfield' style='min-height:52px;border:{2 if focused or error else 1}px solid {border};border-radius:16px;padding:6px 16px;display:flex;flex-wrap:wrap;align-items:center;gap:0 8px;{'opacity:.4;' if disabled else ''}'>"
               f"<div class='{'address' if mono else 'rowTitle'}' data-m='textfield-value' style='flex:1;min-width:0;overflow-wrap:anywhere;color:var(--{'ink' if value else 'ink2'})'>{shown}</div>"
               + (T('small', suffix, 'ink2') if suffix else '') + "</div>")
    out = f"<div data-m='fieldblock' style='margin-top:12px'>{head}<div style='margin-top:{6 if head else 0}px'>{box}</div>"
    if error: out += T('caption', error, 'rose', m='field-error', extra='margin-top:4px')
    if helper: out += T('caption', helper, 'ink2', m='field-helper', extra='margin-top:4px')
    return out + "</div>"

def kit_hold(label, state, frac=60):
    "Hold to Sign: 'off', 'ready', or 'holding' (amber fill from the left, label dark over the fill, no press scale, as HoldToSign.kt). 1200 ms, unchanged."
    if state == 'off': return capsule(label, 'off', m='hold')
    if state == 'ready': return capsule(label, 'pri', m='hold')
    return ("<div data-m='hold' style='position:relative;min-height:52px;border-radius:999px;overflow:hidden;background:var(--pri);color:var(--onpri);display:flex;align-items:center;justify-content:center;padding:4px 24px;text-align:center'>"
            f"<div data-m='holdfill' style='position:absolute;left:0;top:0;bottom:0;width:{frac}%;background:var(--spark)'></div><span class='button' style='position:relative'>{label}</span>"
            f"<div style='position:absolute;inset:0;display:flex;align-items:center;justify-content:center;padding:4px 24px;color:#2B2530;clip-path:inset(0 {100-frac}% 0 0)'><span class='button'>{label}</span></div></div>")

def kit_checkbox(label, on, m='check'):
    "20 dp box, 5 dp corners, in a 48 dp row."
    box = ("<div data-m='checkbox' style='width:20px;height:20px;flex:none;border-radius:5px;display:flex;align-items:center;justify-content:center;"
           + (f"background:var(--pri);color:var(--onpri)'>{svg(CHECK,16,sw=2.4)}</div>" if on else "border:2px solid var(--ink2)'></div>"))
    return f"<div data-m='{m}' style='display:flex;align-items:center;gap:12px;min-height:48px'>{box}" + T('small', label, extra='flex:1;min-width:0') + "</div>"

def kit_info_note(body, m='info'):
    "Information, not a warning: --raised, --ink2 icon, same geometry as note()."
    return (f"<div data-m='{m}' style='border-radius:16px;background:var(--raised);padding:12px 14px;display:flex;gap:10px'>"
            f"<div style='color:var(--ink2);padding-top:calc(var(--fs)*1px)'>{svg(INFO,18)}</div>" + T('small', body, m=m+'-body', extra='flex:1;min-width:0') + "</div>")

def kit_scanframe(failed='', m='viewport'):
    "Camera viewport: black, 24 dp corners, fills the free height; the decode failure sits on a --sheet pill. No text of its own."
    pill = (f"<div data-m='decodefail' style='align-self:flex-end;margin:16px;background:var(--sheet);border-radius:999px;padding:12px 16px'>" + T('small', failed) + "</div>") if failed else ''
    return f"<div data-m='{m}' style='flex:1;min-height:200px;border-radius:24px;background:#000000;display:flex;justify-content:center'>{pill}</div>"

def kit_qr(img_uri, side, m='qr'):
    "QR code on a white card in both themes; the code image is the app's own, unchanged."
    return f"<div data-m='{m}-card' style='background:#FFFFFF;border-radius:16px;padding:16px;width:max-content;margin:0 auto'><img data-m='{m}' src='{img_uri}' style='display:block;width:{side}px;height:{side}px'></div>"

def kit_destructive(label, m='destructive'):
    "Erase, delete wallet, remove duress (Decision 2026-12-11). Disabled: capsule(label, 'off')."
    return capsule(label, 'pri', m=m).replace('background:var(--pri);color:var(--onpri)', 'background:var(--rose);color:var(--sheet)')

# ---------------------------------------------------------------- build
STATES = {  # id: (variants-with-end, builder)
 'g1':(False,lambda v,fs,h,th,dpr,end: g1(v,fs,h,dpr)), 'g1err':(False,lambda v,fs,h,th,dpr,end: g1err(v,fs,h,dpr)),
 'g1mis':(False,lambda v,fs,h,th,dpr,end: g1mis(v,fs,h,dpr)), 'g3warn':(False,lambda v,fs,h,th,dpr,end: g3warn(v,fs,h,dpr)),
 'h1backup':(False,lambda v,fs,h,th,dpr,end: home(v,fs,th,W2,backup=True)),
 'g3':(False,lambda v,fs,h,th,dpr,end: g3(v,fs,h,dpr)), 'g3busy':(False,lambda v,fs,h,th,dpr,end: g3busy(v,fs,h,dpr)),
 'h1':(True,lambda v,fs,h,th,dpr,end: home(v,fs,th,W2)), 'h1five':(True,lambda v,fs,h,th,dpr,end: home(v,fs,th,W5)),
 'h1empty':(False,lambda v,fs,h,th,dpr,end: h1empty(v,fs,h,th)),
 's3':(True,lambda v,fs,h,th,dpr,end: review('first',end)), 's3both':(True,lambda v,fs,h,th,dpr,end: review('both',end)), 's5':(True,lambda v,fs,h,th,dpr,end: review('lookalike',end)),
 's14':(False,lambda v,fs,h,th,dpr,end: refused('unknown')), 's14proxy':(True,lambda v,fs,h,th,dpr,end: refused('proxy')),
 'set5':(True,lambda v,fs,h,th,dpr,end: set5()), 'set5pw':(False,lambda v,fs,h,th,dpr,end: set5pw(fs,h,dpr)),
 'onb8':(True,lambda v,fs,h,th,dpr,end: onb8(fs)),
}
GATE = {'g1','g1err','g1mis','g3','g3busy','g3warn'}   # decision D1: the gate is always dark
# Frames whose named state is below the fold open scrolled to it: state -> (variants, element brought to the top).
FOCUS = {'h1': (('s','sn'), 'wallets'), 'h1five': (('d','n','s','sn'), 'wallets'), 
         's3both': (('s','sn'), 'question'), 's5': (('d','n','s','sn'), 'lookalike')}

def frame(sid, v, end):
    w,h,fs,theme,dpr = VARIANTS[v]
    anchor = FOCUS[sid][1] if not end and sid in FOCUS and v in FOCUS[sid][0] else None
    read = end or (anchor and sid == 's5')     # today's lookalike warning is only fully in view once the end has been reached
    if sid in GATE: theme = 'dark'
    LARGE[0] = fs >= 1.5
    vars_ = ';'.join(f'--{k}:{c}' for k,c in PAL[theme].items())
    content = STATES[sid][1](v,fs,h,theme,dpr,bool(read))
    to = '1e6' if end else f"s.scrollTop+document.querySelector('[data-m={anchor}]').getBoundingClientRect().top-s.getBoundingClientRect().top-8"
    js = f"<script>document.fonts.ready.then(()=>{{var s=document.getElementById('scroll');if(s)s.scrollTop={to}}})</script>" if end or anchor else ''
    return (f"<!doctype html><html><head><meta charset='utf-8'><style>{css()}</style></head><body>"
            f"<div id='phone' style='--fs:{fs};{vars_};width:{w}px;height:{h+SB}px;display:flex;flex-direction:column;overflow:hidden;background:var(--bg);color:var(--ink)'>"
            f"{statusbar()}<div style='height:{h}px;display:flex;flex-direction:column;min-height:0'>{content}</div></div>{js}</body></html>")

def before_png(name, v):
    # today's golden pixels with the same status bar strip above them
    src = BEF / (name + '.png')
    return src if src.exists() else None

async def render(names):
    from playwright.async_api import async_playwright
    measures = {}
    async with async_playwright() as p:
        b = await p.chromium.launch()
        for dpr in (1.75, 2.0):
            ctx = await b.new_context(viewport={'width':420,'height':970}, device_scale_factor=dpr)
            pg = await ctx.new_page()
            for name, v in names:
                if VARIANTS[v][4] != dpr: continue
                await pg.goto((OUT / f'{name}.html').as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(60)
                await pg.locator('#phone').screenshot(path=str(OUT / f'{name}.png'))
                measures[name] = await pg.evaluate('''() => { const P=document.getElementById('phone').getBoundingClientRect(); const out=[];
                  document.querySelectorAll('[data-m]').forEach(el=>{const r=el.getBoundingClientRect(), c=getComputedStyle(el);
                    out.push({m:el.dataset.m,x:+(r.x-P.x).toFixed(2),y:+(r.y-P.y).toFixed(2),w:+r.width.toFixed(2),h:+r.height.toFixed(2),fs:parseFloat(c.fontSize),lh:parseFloat(c.lineHeight),
                      color:c.color,bg:c.backgroundColor,radius:parseFloat(c.borderTopLeftRadius),pl:parseFloat(c.paddingLeft),pt:parseFloat(c.paddingTop),clip:el.scrollWidth>el.clientWidth+1&&c.overflow!=='visible'})});
                  const s=document.getElementById('scroll'); return {els:out, scroll:s?[s.scrollHeight,s.clientHeight,s.scrollWidth,s.clientWidth]:null} }''')
            await ctx.close()
        await b.close()
    (W / 'tools/measures.json').write_text(json.dumps(measures))

def main():
    names = []
    for sid,(ends,_) in STATES.items():
        for v in VARIANTS:
            for end in ([False,True] if ends else [False]):
                name = f"{sid}-{v}{'-end' if end else ''}"
                (OUT / f'{name}.html').write_text(frame(sid, v, end)); names.append((name, v))
    asyncio.run(render(names))
    print(len(names), 'frames')

main()
