#!/usr/bin/env python3
"""Lensly Settings and Secrets frames: python3 -I gen_set.py [state ...] -> ../png/<state>-<variant>[-pos].html + .png
Components, tokens, keyboard and status bar come from the approved foundation's gen.py (imported, never edited)."""
import sys, re, json, asyncio, io, base64
from pathlib import Path
ROOT = Path(__file__).resolve().parents[5]  # repository root
FOUNDATION = Path(__file__).resolve().parents[2] / 'foundation'
from PIL import Image, ImageDraw, ImageChops

W = Path(__file__).resolve().parent.parent
F = FOUNDATION
G = {'__file__': str(F / 'tools/gen.py'), '__name__': 'foundation_gen'}
exec(compile((F / 'tools/gen.py').read_text().rsplit('\nmain()', 1)[0], 'foundation_gen', 'exec'), G)
OUT = W / 'png'; BEF = W / 'before'; BSB = W / 'before-framed'
OUT.mkdir(exist_ok=True); BSB.mkdir(exist_ok=True)
G['W'] = W; G['OUT'] = OUT; G['BEF'] = BEF
T, svg, capsule, textaction, footer, scroll, note, field, keyboard, eyebrow, seg, slider, topbar, statusbar, dump, address = [G[k] for k in
    ('T','svg','capsule','textaction','footer','scroll','note','field','keyboard','eyebrow','seg','slider','topbar','statusbar','dump','address')]
kit_dialog, kit_chips, kit_destructive = G['kit_dialog'], G['kit_chips'], G['kit_destructive']
PAL, VARIANTS, SB, REPO = G['PAL'], G['VARIANTS'], G['SB'], G['REPO']
ARROW, WARN, CROSS, CHECK, COPY = G['ARROW'], G['WARN'], G['CROSS'], G['CHECK'], G['COPY']
STATES_POS = json.loads((W / 'tools/states.json').read_text())

class C: pass   # per frame context: v, fs, w, h, th, dpr, name (before name without position), full (before name)

def esc(s): return s.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;')
def png_uri(img):
    b = io.BytesIO(); img.save(b, 'PNG'); return 'data:image/png;base64,' + base64.b64encode(b.getvalue()).decode()

# ------------------------------------------------------------ crops of today's real logos and demo drawings
_img = {}
def img(name):
    if name not in _img: _img[name] = Image.open(BEF / (name + '.png')).convert('RGBA')
    return _img[name]

def cut(name, box, key=True):
    box = tuple(int(round(v)) for v in box)
    im = img(name).crop(box)
    if key:
        for xy in ((0, 0), (im.width - 1, 0), (0, im.height - 1), (im.width - 1, im.height - 1)):
            if im.getpixel(xy)[3]: ImageDraw.floodfill(im, xy, (0, 0, 0, 0), thresh=10)
    return im

def pic(im, w, h=None, extra=''):
    return f"<img src='{im if isinstance(im, str) else png_uri(im)}' style='width:{w}px;height:{h or w}px;flex:none;display:block;{extra}'>" if im else f"<span style='width:{w}px;flex:none'></span>"

def texts(name): return [n for n in dump(name) if n['t']]
def find(name, t):
    return next((n for n in dump(name) if n['t'] == t), None)

# ------------------------------------------------------------ logos: the app's own vector drawables, never crops
KV = G['kit_vector']
APP = Path(str(ROOT) + '/shared/src/main')
NETS = {n['name']: n for n in json.loads((APP / 'assets/registry/networks.json').read_text())['networks']}
TOKS = {}
for t_ in json.loads((APP / 'assets/registry/tokens.json').read_text())['tokens']: TOKS.setdefault((t_['symbol'], t_['name']), t_)
def tone_set(file, kind):
    src = (APP / f'java/app/lensly/ui/components/{file}.kt').read_text()
    return set(re.findall(r'"(\w+)"', re.search(rf'IconsNeeding{kind}Backdrop[^=\n]*=\s*setOf\((.*?)\n\s*\)', src, re.S)[1]))
DARK_ART = tone_set('ChainIcon', 'Light') | tone_set('TokenIcon', 'Light')
PALE_ART = tone_set('ChainIcon', 'Dark') | tone_set('TokenIcon', 'Dark') | {'ic_unknown_token'}

def logo(res, size):
    # BackdropLogo (IconBackdrop.kt): a disc only where the artwork would vanish on the page, the logo at 0.7 of it
    dark = C.v in ('n', 'sn')
    disc = '#E6E6E6' if dark and res in DARK_ART else '#1C1C1C' if not dark and res in PALE_ART else None
    if not disc: return f"<span style='display:block;width:{size}px;height:{size}px;flex:none'>{KV(res, size)}</span>"
    return (f"<span data-m='logo' style='display:flex;align-items:center;justify-content:center;width:{size}px;height:{size}px;border-radius:50%;background:{disc};flex:none'>"
            f"{KV(res, round(size * .7, 2))}</span>")

def chain_logo(name, size):
    res = NETS[name].get('icon')
    if res and (APP / f'res/drawable/{res}.xml').exists(): return logo(res, size)
    return (f"<span data-m='monogram' style='box-sizing:border-box;display:flex;align-items:center;justify-content:center;width:{size}px;height:{size}px;border-radius:50%;border:1px solid var(--ink2);"
            f"flex:none;font-family:Archivo;font-weight:700;font-size:{size * .6}px;line-height:1;color:var(--ink)'>{name[0].upper()}</span>")

def token_logo(symbol, name, size):
    entry = TOKS.get((symbol, name)) or next(v for (s_, _), v in TOKS.items() if s_ == symbol and v['chainId'] == 1)
    res = entry.get('icon')
    if not (res and (APP / f'res/drawable/{res}.xml').exists()): res = 'ic_unknown_token'
    return logo(res, size)

def stack(items):
    # IconStack (SettingsScreen.kt:323): 28 dp circles 16.8 dp apart, each on the page colour
    cells = ''.join(f"<span style='position:absolute;left:{i * 16.8}px;top:0;width:28px;height:28px;border-radius:50%;background:var(--bg);display:flex;align-items:center;justify-content:center'>{x}</span>" for i, x in enumerate(items))
    return f"<span data-m='stack' style='display:block;position:relative;width:78.4px;height:28px;flex:none'>{cells}</span>"

# ------------------------------------------------------------ small components
def head(text, mt=20, m='title', color='ink'):
    return T('titleL' if C.fs == 2 else 'titleXL', text, color, m=m, extra=f'margin-top:{mt}px')

def steps(step, count):
    return (T('eyebrow', f'Step {step} of {count}', 'ink2', m='eyebrow')
            + "<div data-m='stepbars' style='display:flex;gap:4px;margin-top:8px'>" + ''.join(
              f"<div style='flex:1;height:3px;border-radius:2px;background:var(--{'ink' if i < step else 'line'})'></div>" for i in range(count)) + "</div>")

def dots7(m='dots'):
    return (f"<span data-m='{m}' style='display:inline-flex;gap:6px;flex:none;align-items:center'>" +
            ''.join(f"<span style='width:6px;height:6px;border-radius:3px;background:var(--spark);opacity:{[.15,.15,.15,.2,.6,1,.6][i]}'></span>" for i in range(7)) + "</span>")

def pad(inner, p='0 20px'): return f"<div style='padding:{p}'>{inner}</div>"
def hair(inset=20): return f"<div style='height:1px;background:var(--line);margin:0 {inset}px'></div>"
def tag(text, color='ink', border='line', m='tag'):
    return f"<span data-m='{m}' class='label' style='display:inline-block;border:1px solid var(--{border});border-radius:999px;padding:2px 10px;color:var(--{color})'>{text}</span>"

def chev(): return f"<div style='color:var(--ink3);flex:none'>{svg(ARROW, 18)}</div>"

def srow(title, desc=None, trail='arrow', first=False, preview='', off=False, m='row', focus=''):
    line = '' if first else "<div style='position:absolute;top:0;left:20px;right:20px;height:1px;background:var(--line)'></div>"
    tr = chev() if trail == 'arrow' else dots7() if trail == 'dots' else ''
    return (f"<div data-m='{m}' style='position:relative;display:flex;align-items:center;gap:12px;min-height:62px;padding:10px 20px'>{line}"
            f"<div style='flex:1;min-width:0;{'opacity:.4;' if off else ''}'>" + T('rowTitle', title, m=m + '-title') + (T('small', desc, 'ink2', m=m + '-desc', extra='margin-top:2px') if desc else '')
            + f"</div>{preview}{tr}</div>")

def radio(on):
    ring = 'ink' if on else 'ink3'
    return (f"<span data-m='radio' style='width:20px;height:20px;border-radius:50%;border:2px solid var(--{ring});flex:none;display:flex;align-items:center;justify-content:center'>"
            + ("<span style='width:10px;height:10px;border-radius:50%;background:var(--ink)'></span>" if on else '') + "</span>")

def radiorow(title, desc, on, first, off=False):
    line = '' if first else "<div style='position:absolute;top:0;left:20px;right:20px;height:1px;background:var(--line)'></div>"
    return (f"<div data-m='radiorow' style='position:relative;display:flex;align-items:center;gap:16px;min-height:62px;padding:12px 20px;{'opacity:.4;' if off else ''}'>{line}"
            f"<div style='flex:1;min-width:0'>" + T('rowTitle', title) + T('small', desc, 'ink2', extra='margin-top:2px') + f"</div>{radio(on)}</div>")

def two_caps(left, right, off=False):
    dim = 'opacity:.4;' if off else ''
    r = kit_destructive(right, m='action')
    cell = lambda x: f"<div style='flex:1;min-width:0;display:flex;flex-direction:column;justify-content:stretch;{dim}'>{x}</div>"
    return f"<div style='display:flex;gap:12px;align-items:stretch'>{cell(capsule(left, 'tonal', m='cancel'))}{cell(r)}</div>".replace("data-m='cancel' style='", "data-m='cancel' style='flex:1;").replace("data-m='action' style='", "data-m='action' style='flex:1;")

def numfield(title, value, suffix, error=None, off=False):
    border = 'rose' if error else ('line' if off else 'ink')
    out = ("<div style='padding:12px 20px'>" + T('rowTitle', title) +
           f"<div data-m='numfield' style='margin-top:8px;min-height:56px;border:2px solid var(--{border});border-radius:16px;padding:8px 16px;display:flex;align-items:center;gap:12px'>"
           f"<span class='rowValue' style='flex:1;color:var(--ink)'>{value}</span>" + T('body', suffix, 'ink2', tag='span') + "</div>")
    if error: out += T('caption', error, 'rose', m='numerror', extra='padding:4px 16px 0')
    return out + "</div>"

def bigvalue(v, cap=' '):
    return T('titleXL', v, m='value', extra='font-family:JBM;font-weight:500') + T('caption', cap or '&nbsp;', 'ink2')

def disabled_slider(n):
    return (f"<div data-m='slider-off' style='position:relative;height:48px;margin:0 6px;opacity:.4'><div style='position:absolute;left:-6px;right:-6px;top:16px;height:16px;border-radius:8px;background:var(--raised)'></div>"
            + ''.join(f"<span style='position:absolute;left:calc({i/(n-1)*100}% - 2px);top:22px;width:4px;height:4px;border-radius:2px;background:var(--ink2)'></span>" for i in range(1, n))
            + "<div style='position:absolute;left:-2px;top:2px;width:4px;height:44px;border-radius:2px;background:var(--ink2)'></div></div>")

# ------------------------------------------------------------ password steps
def entry_and_keys(top, entry, busy, title, back=True, source='set19pw'):
    # a busy keyboard drops the keys with alternates from the semantics tree, so geometry comes from the same screen at rest
    # the screen's own dump is unusable when today's large-text layout pushes keys off screen (duress change)
    kb = keyboard(f'{source}-{C.v}', C.fs, C.h, C.dpr, 'JBM', busy)
    if C.fs == 2:   # D3: the text scrolls; field, status and keyboard stay on screen
        return topbar(title, back) + scroll(top + "<div style='height:12px'></div>") + f"<div style='flex:none;padding:4px 20px 0'>{entry}</div>" + kb
    return (topbar(title, back) + scroll(f"<div style='min-height:100%;display:flex;flex-direction:column'>{top}<div style='flex:1;min-height:16px'></div>"
            f"<div style='padding:0 20px'>{entry}</div><div style='flex:1;min-height:12px'></div></div>") + kb)

def pwscreen(title, prompt, count, step=1, n=0, busy=False, warning=None):
    top = pad(steps(step, count) + head('Password') + T('small', prompt, 'ink2', m='prompt', extra='margin-top:8px'))
    status = ''
    if busy: status = "<div style='display:flex;justify-content:center;align-items:center;gap:8px'>" + dots7() + T('label', 'Checking', 'ink2', tag='span') + "</div>"
    elif warning: status = T('label', warning, 'ink2', m='status', extra='text-align:center')
    entry = field(n, C.fs) + f"<div data-m='statusline' style='min-height:24px;margin-top:8px;display:flex;flex-direction:column;justify-content:center'>{status}</div>"
    return entry_and_keys(top, entry, busy, title)

DURESS_WARN = "Unlocking with the Duress Password erases this vault. You’ll need your recovery phrase or private key, and your passphrase if you set one, to get these wallets back."
DURESS_WARN = DURESS_WARN.replace('’', "'")

def change(step, n=0, error=None, busy=False, duress=False):
    title = 'Duress Password' if duress else 'Application Password'
    heading = {1: 'Current', 2: 'New Password', 3: 'Confirm'}[step]
    hint = {1: 'Your password now', 2: '12+ characters, not your Application Password' if duress else '12+ characters, hard to guess', 3: 'Type the new password again'}[step]
    chip = f"<div style='margin-top:16px'><div data-m='chip' class='label' style='display:inline-block;border:1px solid var(--line);border-radius:999px;padding:6px 12px;color:var(--ink)'>{hint}</div></div>"
    warn = "<div style='margin-top:16px'>" + note('spark', T('small', DURESS_WARN, m='warn-body'), WARN, 'warning') + "</div>" if duress else ''
    top = pad(T('eyebrow', f'Step {step} of 3', 'ink2', m='eyebrow') + head(heading, 12) + (warn + chip if C.fs == 2 else chip + warn), '8px 20px 0')
    status = ''
    if busy:
        label = ('Setting the Duress Password' if duress else 'Changing the Application Password') if step == 3 else 'Checking the Password'
        status = "<div style='display:flex;flex-direction:column;align-items:center;gap:12px'>" + dots7() + T('label', label, 'ink2', extra='text-align:center') + "</div>"
    elif error:
        status = note('rose', T('small', error, m='error-body'), CROSS, 'error')
    entry = field(n, C.fs) + f"<div data-m='statusline' style='min-height:{0 if C.fs == 2 else 88}px;margin-top:8px;display:flex;flex-direction:column;justify-content:center'>{status}</div>"
    return entry_and_keys(top, entry, busy, title, source='set2cur')

def changed(duress=False):
    text = 'The Duress Password is set. The old one does not open anything.' if duress else 'The new password opens the vault now. The old one does not.'
    b = pad(T('eyebrow', 'Complete', 'ink2', m='eyebrow') + f"<div data-m='check' style='color:var(--gain);margin-top:20px'>{svg(CHECK, 48, sw=2)}</div>" + head('Changed', 12)
            + T('body', text, m='body', extra='margin-top:16px'), '8px 20px 16px')
    return topbar('Duress Password' if duress else 'Application Password', False) + scroll(b) + footer(capsule('Done', m='done'))

# ------------------------------------------------------------ erase: wipe, delete wallet, remove duress
SHRED = {
 'DW': ('Delete Wallet', 'Enter your Application Password to delete this wallet.', 'Cannot Be Recovered',
        'This wallet and its accounts are erased from this device. It cannot be recovered without its backup: the recovery phrase and passphrase, or the single key. Check that the backup is safe before you delete.', 'Delete Wallet'),
 'WP': ('Wipe', 'Enter your Application Password to wipe the vault.', 'Erases Everything',
        'Every wallet, every account and the Application Password are erased from this device. Only the backups of your wallets can bring them back. The application then asks for a new Application Password.', 'Wipe'),
 'RD': ('Duress Password', 'Enter your Application Password to remove the Duress Password.', 'Cannot Be Recovered',
        'The Duress Password stops opening anything, and the wallets it opened are erased from this device. Your wallets stay.', 'Remove'),
}
def confirm(key, busy=False):
    title, prompt, wt, warning, action = SHRED[key]
    b = pad(steps(2, 2) + head('Warning') + "<div style='margin-top:16px'>" + note('rose', T('rowTitle', wt, 'rose', m='warn-title') + T('body', warning, m='warn-body', extra='margin-top:4px'), CROSS, 'error') + "</div><div style='height:16px'></div>")
    return topbar(title, True) + scroll(b) + footer(two_caps('Cancel', action, busy))
def shredpw(key, busy=False):
    title, prompt = SHRED[key][:2]
    return pwscreen(title, prompt, 2, busy=busy)

# ------------------------------------------------------------ show recovery words
def secret_warning():
    b = pad(steps(2, 3) + head('Warning') + "<div style='margin-top:16px'>" + note('spark', T('rowTitle', 'Keep It Private', 'sparkt', m='warn-title')
            + T('body', 'Anyone who sees these can take your funds. Make sure no one is watching. Never photograph or share them.', m='warn-body', extra='margin-top:4px'), WARN, 'warning') + "</div><div style='height:16px'></div>")
    return topbar('Show Secret', True) + scroll(b) + footer(capsule('Show', m='show'))

def never():
    return "<div style='display:flex;justify-content:center'>" + tag('Never Photograph', 'sparkt', 'sparkt', 'never') + "</div>"

def hides(secs):
    return ("<div style='display:flex;align-items:center;justify-content:space-between;min-height:48px'>"
            + T('label', f'Hides in {secs} s', 'sparkt' if secs <= 10 else 'ink2', m='countdown', tag='span')
            + "<div style='min-height:48px;min-width:48px;display:flex;align-items:center'><div data-m='hide' class='label' style='min-height:40px;display:flex;align-items:center;padding:0 16px;border-radius:999px;border:1px solid var(--ink3);color:var(--ink)'>Hide</div></div></div>")

def words(index, secs=45, part=None, word=None, count=24):
    title = 'Passphrase' if part == 'pass' else 'Recovery Phrase'
    b = "<div style='padding:0 20px;min-height:100%;display:flex;flex-direction:column'>" + hides(secs)
    if part == 'pass': b += "<div style='margin-top:12px'>" + seg(['Words', 'Passphrase'], 1, 'parts') + "</div>"
    b += T('eyebrow', f'{title}. Word {index} of {count}', 'ink2', m='eyebrow', extra='margin-top:20px')
    b += f"<div style='display:flex;gap:{2 if count > 1 else 0}px;margin-top:8px'>" + ''.join(f"<div style='flex:1;height:3px;border-radius:2px;background:var(--{'ink' if i < index else 'line'})'></div>" for i in range(count)) + "</div>"
    if part == 'pass': size = 40 * C.fs
    else: size = min(64 * C.fs, int((C.w - 40) / (len(word) * 0.6)))   # never cut sideways: today ellipsizes a long word at large text
    b += (f"<div style='flex:1;min-height:{int(size * 1.4)}px;display:flex;align-items:center;justify-content:center;text-align:center'>"
          f"<span class='mono' data-m='word' style='font-weight:500;font-size:{size}px;line-height:1.25;color:var(--ink);overflow-wrap:anywhere'>{word}</span></div>")
    b += never() + "<div style='height:8px'></div></div>"
    if count == 1: nxt = 'Done'
    else: nxt = 'Done' if index == count else 'Next'
    prev = capsule('Previous', 'tonal' if index > 1 else 'off', m='previous')
    foot = f"<div style='display:flex;gap:12px'><div style='flex:1;min-width:0;display:flex;flex-direction:column'>{prev}</div><div style='flex:1;min-width:0;display:flex;flex-direction:column'>{capsule(nxt, m='next')}</div></div>"
    return topbar('Show Secret', False) + scroll(b) + footer(foot)

def singlekey():
    groups = 'AC09 74BE C39A 17E3 6BA4 A6B4 D238 FF94 4BAC B478 CBED 5EFC AE78 4D7B F4F2 FF80'.split()
    cols = 2 if C.fs == 2 else 4
    grid = ''.join(f"<span class='rowValue g' style='font-weight:400;color:var(--ink)'>{g}</span>" for g in groups)
    b = pad(hides(30) + T('eyebrow', 'Single Key, Check It against Your Backup', 'ink2', m='eyebrow', extra='margin-top:20px')
            + "<div style='margin-top:8px'>" + tag('Never Photograph', 'sparkt', 'sparkt', 'never') + "</div>"
            + f"<div data-m='keybox' style='margin-top:20px;background:var(--raised);border-radius:16px;padding:16px;display:grid;grid-template-columns:repeat({cols},max-content);gap:4px 12px'>{grid}</div><div style='height:16px'></div>")
    return topbar('Show Secret', False) + scroll(b) + footer(capsule('Done', m='done'))

# ------------------------------------------------------------ settings root
def icon_preview(kind):
    if kind == 'Networks': return stack([chain_logo(n, 28) for n in list(NETS)[:4]])
    return stack([token_logo(s, n, 28) for s, n in (('TUSD', 'TrueUSD'), ('GUSD', 'Gemini Dollar'), ('YFI', 'yearn.finance'), ('MANA', 'Decentraland'))])

def settings(loading=False, unverified=False):
    d = lambda a, b: b if loading else a
    tr = d('arrow', 'dots')
    b = eyebrow('Entry') + srow('Hidden Entry Gesture', 'Two-finger double tap, then hold', first=True)
    b += srow('Change Application Password', 'Enter the current password, then the new one twice. Your wallets stay as they are.')
    b += srow('Duress Password', 'A second password. Enter the Application Password, then the new one twice.')
    b += srow('Remove Duress Password', 'Enter the Application Password. The second password stops opening anything.')
    b += eyebrow('Bulk Generation') + srow(d('Bulk Cap · 50', 'Bulk Cap'), 'The most accounts one bulk run can create. A run above it is refused.', tr, True, off=loading)
    b += eyebrow('Dice and Coin Entry') + srow('Hide Delay', d('From 100 to 1000 ms after a tap.', 'Reading the saved delay…'), tr, True)
    b += eyebrow('Bitcoin') + srow('Bitcoin Policy', d('Inputs: Strict. Signing: Any Online Wallet.', 'Reading the saved policy…'), tr, True)
    b += srow('Fee Warnings', d('Warn above 200 sat/vB, or when the fee is over 10% of the amount sent.', 'Reading the saved limits…'), tr)
    b += eyebrow('Lockout') + srow('Wrong Password Lockout', d('Up to 1 min (default). Erased after 10 wrong tries in a row.', 'Reading the saved lockout…'), tr, True)
    pn = '' if loading or C.fs == 2 else icon_preview('Networks'); pt = '' if loading or C.fs == 2 else icon_preview('Tokens')
    if C.fs == 2 and not loading:   # large text: the logo preview moves under the count so the title keeps its width
        pn = pt = ''
    dn = d('56 networks', 'Reading the catalog…'); dt = d('249 tokens', 'Reading the catalog…')
    if C.fs == 2 and not loading:
        dn += "<span style='display:block;margin-top:6px'>" + icon_preview('Networks') + "</span>"; dt += "<span style='display:block;margin-top:6px'>" + icon_preview('Tokens') + "</span>"
    b += eyebrow('Catalog') + srow('Networks', dn, tr, True, preview=pn) + srow('Tokens', dt, tr, preview=pt)
    b += srow('Denylist', d('13 entries', 'Reading the catalog…'), d('', 'dots'))
    b += srow('Wallet Compatibility', d('2 wallets', 'Reading the catalog…'), d('', 'dots'))
    b += srow('Update Catalog', 'Install a signed package from removable storage. It adds networks and tokens, and sets the approved contracts.')
    if unverified: b += srow('Installed Update', 'Installed update could not be verified; using the built-in catalog', '')
    b += eyebrow('Address Book') + srow('Address Book', 'Saved addresses, each with a name and a label', first=True)
    b += eyebrow('Whitelist') + srow('Approved Contracts', d('0 approved calls', 'Reading the catalog…'), tr, True)
    b += srow('Proxy Policy', d('Bind to Implementation (default)', 'Reading the saved policy…'), tr)
    b += srow(d('Unknown Contract Calls · Warn (default)', 'Unknown Contract Calls'), 'A call or program Lensly cannot read. Warn signs it after an error-level warning. Refuse never signs it.', tr, off=loading)
    b += eyebrow('Wipe') + srow('Wipe the Vault', 'Erase every wallet and the Application Password from this device. A new Application Password is set up next.', first=True)
    b += eyebrow('About') + srow('Version', '1.3.0 (5023)', '', True) + srow('License', 'Apache License 2.0. The text is in the LICENSE file.', '')
    b += srow('Third-Party Licences', 'Every library and font the application ships, with the licence it is used under.')
    b += "<div style='height:24px'></div>"
    return topbar('Settings', True) + scroll(b)

def dialog(title, options, on):
    under = settings()
    opts = ''.join(f"<div data-m='option' style='display:flex;align-items:center;gap:16px;min-height:48px'>{radio(o == on)}" + T('body', o) + "</div>" for o in options)
    box = kit_dialog(title, opts, 'Cancel', '')
    box = re.sub(r"<div data-m='dialog-confirm'[^>]*><span class='rowTitle'></span></div>", '', box)   # a single-choice dialog has Cancel only
    return (f"<div style='position:relative;display:flex;flex-direction:column;height:100%'>{under}"
            f"<div style='position:absolute;left:0;right:0;top:-{SB}px;bottom:0;z-index:5'>{box}</div></div>")

# ------------------------------------------------------------ lockout, hide delay, policies
def lockout(value, erase, load=False):
    intro = ('When someone enters a wrong Application Password, Lensly makes them wait before the next try. Each wrong try doubles the wait: 10 s, 20 s, 40 s… This setting sets the longest wait.')
    caps = ['10 s', '30 s', '1 min', '5 min', '15 min', '1 h']; secs = [10, 30, 60, 300, 900, 3600]
    b = "<div style='padding:0 20px'>" + steps(1, 2) + T('small', intro, 'ink2', m='intro', extra='margin-top:16px') + T('small', 'During the first 7 days after setup, no wait is longer than 10 s.', 'ink2', extra='margin-top:8px')
    b += T('eyebrow', 'Wait', 'ink2', extra='margin-top:24px') + T('rowTitle', 'Longest Wait', extra='margin-top:8px')
    if load: b += bigvalue('—') + disabled_slider(6)
    else:
        cap = secs[caps.index(value)]
        b += bigvalue(value, 'Default' if value == '1 min' else '') + slider(6, caps.index(value), 'slider-wait')
        b += T('eyebrow', 'Wait after Each Wrong Try', 'ink2', extra='margin-top:8px')
        waits = [min(10 * 2 ** i, cap) for i in range(5)]
        fmt = lambda s: f'{s} s' if s < 60 or (s % 60 and s < 3600) else f'{s // 60} min' if s < 3600 else f'{s // 3600} h'
        top = max(waits)
        b += "<div data-m='waitbars' style='display:flex;gap:6px;align-items:flex-start;margin-top:8px'>" + ''.join(
            "<div style='flex:1;min-width:0;text-align:center'>" + T('caption', fmt(x), 'ink') + f"<div data-m='waitbar' style='height:{round(6 + 50 * x / top)}px;border-radius:6px;margin-top:4px;background:var(--{'spark' if x == cap else 'raised'})'></div></div>" for x in waits) + "</div>"
    b += "<div style='height:1px;background:var(--line);margin-top:20px'></div>" + T('eyebrow', 'Erase', 'ink2', extra='margin-top:16px') + T('rowTitle', 'Erase After', extra='margin-top:8px')
    if load: b += bigvalue('—') + disabled_slider(18)
    else: b += bigvalue(f'{erase} tries', 'Default' if erase == 10 else '') + slider(18, erase - 3, 'slider-erase')
    b += T('small', 'After this many wrong tries in a row, Lensly erases this vault. It warns you 3 tries before that. This cannot be turned off.', 'ink2', extra='margin-top:4px;padding-bottom:16px') + "</div>"
    on = not load and (value != '1 min' or erase != 10)
    return topbar('Wrong Password Lockout', True) + scroll(b) + footer(capsule('Continue', 'pri' if on else 'off', m='continue'))

def hidedelay(short='100', long='1000', error=None, load=False):
    b = pad(T('small', 'The dice and coin tiles stay hidden for a random time after a tap, drawn evenly from the shortest to the longest. Each is from 0 to 5000 ms.', 'ink2', m='intro'), '8px 20px 0')
    b += eyebrow('Range') + numfield('Shortest Delay', '' if load else short, 'ms', error, load) + hair() + numfield('Longest Delay', '' if load else long, 'ms', None, load)
    return topbar('Hide Delay', True) + scroll(b)

def feewarn(rate='200', error=None, load=False):
    b = pad(T('small', 'A Bitcoin review warns when its fee rate is above the first limit, or when its fee is above the share of the amount sent. A warning does not stop signing.', 'ink2', m='intro'), '8px 20px 0')
    b += eyebrow('Limits') + numfield('Fee Rate Above', '' if load else rate, 'sat/vB', error, load) + hair()
    b += "<div style='padding:12px 20px'>" + T('rowTitle', 'Fee Share Above') + (bigvalue('—') + disabled_slider(100) if load else bigvalue('10%') + re.sub(r"<span style='position:absolute;left:calc\([^>]*width:4px;height:4px[^>]*></span>", '', slider(100, 9, 'slider-share'))) + "</div>"
    return topbar('Fee Warnings', True) + scroll(b)

def btcpolicy(load=False):
    b = eyebrow('Input Amounts')
    for i, (t, d) in enumerate([('Strict', 'Each amount is verified from its input.'), ('Segwit Unverified', 'Segwit amounts are not verified. You confirm them.'), ('Legacy Strict', 'Legacy verified; segwit needs no confirmation.')]):
        b += radiorow(t, d, i == 0, i == 0, load)
    b += eyebrow('Signing Source')
    b += radiorow('Any Online Wallet', 'Any online wallet whose code the vault reads.', True, True, load)
    b += radiorow('Lumio Mark Only', "Signs only Bitcoin requests that carry Lumio's mark. Any app can add this mark, so this is a filter, not a security check.", False, False, load)
    return topbar('Bitcoin Policy', True) + scroll(b + "<div style='height:16px'></div>")

def proxy(sel):
    pol = [('Bind to Implementation', 'The default. Lensly refuses a whitelisted proxy, because a phone with no network cannot check that the proxy still runs the code you approved. The refusal names the approved implementation.'),
           ('Refuse All Proxies', 'Lensly refuses every whitelisted proxy. Choose this if you never want to sign through a proxy.'),
           ('Warn and Confirm', 'Lensly reviews a whitelisted proxy with its approved meaning under a red warning. The contract could have been upgraded since you approved it, and Lensly cannot check that offline. You confirm twice before you sign.')]
    b = pad(steps(1, 2) + head('Proxies') + T('small', 'A proxy is a contract whose code can be replaced. Its approved meaning can change when that happens, so Lensly needs a rule for it. A change here applies to the next request you sign.', 'ink2', m='intro', extra='margin-top:8px'))
    b += eyebrow('Policy') + ''.join(radiorow(t, d, i == sel, i == 0) for i, (t, d) in enumerate(pol))
    return topbar('Proxy Policy', True) + scroll(b + "<div style='height:16px'></div>") + footer(capsule('Continue', 'pri' if sel else 'off', m='continue'))

# ------------------------------------------------------------ hidden entry gesture
GESTURES = [('Two-finger double tap, then hold', 'Tap the viewfinder twice with two fingers, then hold both fingers down.', 'Tap twice with two fingers, then press and hold.', 'M12 21s7-6.2 7-11.5A7 7 0 0 0 5 9.500C5 14.800 12 21 12 21zM12 12a2.500 2.500 0 1 0 0-5 2.500 2.500 0 0 0 0 5z'),
            ('Hold the gallery thumbnail, then swipe right', 'Press and hold the gallery thumbnail, then swipe right without lifting your finger.', 'Press and hold the gallery thumbnail, then swipe right.', ARROW),
            ('Pinch to 2x, then triple tap', 'Pinch the viewfinder to 2x zoom, lift your fingers, then tap the viewfinder three times.', 'Pinch to 2x, lift, then tap the viewfinder three times.', 'M12 5v14M5 12h14'),
            ('Switch camera three times, then hold the shutter', 'Tap the camera switch three times, then press and hold the shutter.', 'Tap switch camera three times, then press and hold the shutter.', 'M19 12a7 7 0 1 1-2.100-5M19 4v4h-4')]

def demo_svg(i, w, h, ms=1000):
    # GestureDemo.kt DemoCanvas at one instant of its 3.2 s loop, in the theme's colours
    u = min(w, h); inset = u * .06; fs = C.fs
    def circle(c, r, **kw): return f"<circle cx='{c[0] * w:.2f}' cy='{c[1] * h:.2f}' r='{r:.2f}' " + ' '.join(f"{k.replace('_', '-')}='{v}'" for k, v in kw.items()) + '/>'
    side = u * .14; tx, ty = .25 * w - side / 2, .9 * h - side / 2
    out = (f"<rect x='{inset}' y='{inset}' width='{w - 2 * inset:.2f}' height='{h - 2 * inset:.2f}' rx='{u * .1}' fill='none' stroke='var(--ink3)'/>"
           f"<rect x='{inset * 2}' y='{inset * 2}' width='{33 * fs + 16}' height='{14 * fs + 6}' rx='{(14 * fs + 6) / 2}' fill='var(--raised)'/>"
           f"<text x='{inset * 2 + 8}' y='{inset * 2 + 3 + 11 * fs}' font-family='Archivo' font-weight='600' font-size='{11 * fs}' fill='var(--ink2)'>Photo</text>"
           f"<rect x='{tx:.2f}' y='{ty:.2f}' width='{side:.2f}' height='{side:.2f}' rx='{u * .03}' fill='var(--raised)' stroke='var(--ink2)'/>"
           + circle((.5, .9), u * .11, fill='none', stroke='var(--ink2)', stroke_width=2) + circle((.5, .9), u * .055, fill='var(--ink)')
           + circle((.75, .9), u * .075, fill='none', stroke='var(--ink2)', stroke_width=1.5))
    centre, shutter, thumb, switch = (.5, .4), (.5, .9), (.25, .9), (.75, .9)
    still = lambda p: (lambda t: p)
    def slide(a, b, s, e):
        def at(t):
            k = min(1, max(0, (t - s) / (e - s))); return (a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k)
        return at
    tap = lambda p, a, b: (a, b, still(p))
    two = lambda a, b: [tap((.41, .4), a, b), tap((.59, .4), a, b)]
    fingers = [two(250, 450) + two(600, 800) + two(950, 2400),
               [(250, 2000, slide(thumb, (.348, .9), 1150, 1650))],
               [(250, 1150, slide((.45, .4), (.40, .4), 250, 1050)), (250, 1150, slide((.55, .4), (.60, .4), 250, 1050)), tap(centre, 1350, 1530), tap(centre, 1650, 1830), tap(centre, 1950, 2130)],
               [tap(switch, 300, 450), tap(switch, 650, 800), tap(switch, 1000, 1150), tap(shutter, 1400, 2300)]][i]
    if i == 2:
        zoom = 1 + min(1, max(0, (ms - 250) / 800))
        out += f"<text x='{w / 2}' y='{h * .2 + 4.5 * fs}' text-anchor='middle' font-family='Archivo' font-weight='600' font-size='{13 * fs}' fill='var(--ink2)'>{zoom:.1f}x</text>"
    for down, up, at in fingers:
        age = ms - down
        if 0 <= age < 450:
            k = age / 450
            out += circle(at(down), u * (.045 + .115 * k), fill='none', stroke='var(--pri)', stroke_width=1.5, stroke_opacity=round(.6 * (1 - k), 3))
        if down <= ms < up:
            now, was = at(ms), at(max(down, ms - 300))
            if was != now: out += f"<line x1='{was[0] * w:.2f}' y1='{was[1] * h:.2f}' x2='{now[0] * w:.2f}' y2='{now[1] * h:.2f}' stroke='var(--pri)' stroke-opacity='.5' stroke-width='2' stroke-linecap='round'/>"
            out += circle(now, u * .045, fill='var(--pri)')
    return (f"<svg data-m='demo' width='{w:.2f}' height='{h:.2f}' viewBox='0 0 {w:.2f} {h:.2f}' style='display:block;flex:none;box-sizing:content-box;background:var(--bg);border:1px solid var(--line);border-radius:12px'>{out}</svg>")

def demo(i):
    name = f'h-gesture-{C.v}'; d = C.dpr   # size only, from the layout dump of today's screen
    cards = [n for n in dump(name) if n['click'] and n['box'][2] - n['box'][0] > 400 and n['box'][3] - n['box'][1] > 400 * d / 1.75]
    box = cards[i]['box']; inner = (box[2] - box[0]) - 32 * d; w = min(240 * d, inner) / d
    return demo_svg(i, w - 2, w * 19.5 / 9 - 2)

def gestures():
    b = pad(T('small', 'The gesture opens the hidden area from the camera. To change it, enter your Application Password, then perform the new gesture once. It is saved only after it works.', 'ink2', m='intro'), '12px 20px 0') + eyebrow('Choose One')
    for i, (t, d, cap, ic) in enumerate(GESTURES):
        art = demo(i); cur = i == 0
        style = 'margin:0 12px;border:2px solid var(--ink);border-radius:16px;padding:14px 6px' if cur else 'margin:0 20px;padding:16px 0;border-top:1px solid var(--line)'
        b += (f"<div data-m='gesture' style='{style}'><div style='display:flex;justify-content:center'>{art}</div>" + T('caption', cap, 'ink2', m='democaption', extra='margin-top:8px')
              + f"<div style='display:flex;align-items:center;gap:12px;margin-top:8px;flex-wrap:wrap'><div style='color:var(--ink);flex:none'>{svg(ic, 24)}</div><div style='flex:1;min-width:{60 if C.fs == 2 else 0}%'>"
              + T('rowTitle', t) + T('small', d, 'ink2') + "</div>" + (tag('Current', m='current') if cur else '') + "</div></div>")
    return topbar('Hidden Entry Gesture', True) + scroll(b + "<div style='height:24px'></div>")

# Material Icons.Filled.Refresh, the camera switch of CameraScreen.kt:651; the other pad glyphs are CameraIcons.kt
REFRESH = 'M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z'

def practice():
    name = C.full; d = C.dpr
    at = {n['d']: n['box'] for n in dump(name) if n['d']}; t = {n['t']: n['box'] for n in dump(name) if n['t']}
    head_ = pad(steps(2, 2) + head('Practice') + T('small', 'Do this once: Tap the camera switch three times, then press and hold the shutter. The gesture is saved only after it works.', 'ink2', m='prompt', extra='margin-top:8px'))
    def circ(box, glyph, kind):
        x0, y0, x1, y1 = [v / d for v in box]; s = x1 - x0
        st = {'o': 'border:1.5px solid var(--ink3);color:var(--ink)', 'f': 'background:var(--pri)', 'r': 'background:var(--raised);color:var(--ink)'}[kind]
        return f"<div data-m='padkey' style='position:absolute;left:{x0}px;bottom:{C.h - y1}px;width:{s}px;height:{s}px;border-radius:50%;display:flex;align-items:center;justify-content:center;{st}'>{(svg(glyph, 26, sw=0, fill='currentColor') if glyph == REFRESH else svg(glyph, 22, sw=1.5)) if glyph else ''}</div>"
    ctr = (circ(at['Open gallery'], 'M6 4h12a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM4 17l4.5-5 3.5 3.8 2.5-2.8L20 18M16.5 8a1 1 0 1 0 0 2a1 1 0 1 0 0-2z', 'o') + circ(at['Take photo'], None, 'f') + circ(at['Switch camera'], REFRESH, 'r'))
    flash = at.get('Flash off'); py = t['PHOTO']
    top = ("<div style='position:relative;flex:1;min-height:0'>"
           f"<div style='position:absolute;left:20px;top:12px'>{seg(['Photo', 'Video'], 0, 'mode')}</div>"
           f"<div data-m='flash' style='position:absolute;right:20px;top:12px;width:44px;height:44px;border-radius:50%;background:var(--raised);color:var(--ink);display:flex;align-items:center;justify-content:center'><svg width='20' height='20' viewBox='0 0 24 24' style='display:block;flex:none'><path d='M7 2v11h3v9l7-12h-4l4-8z' fill='currentColor'/><path d='M3 3L21 21' stroke='currentColor' stroke-width='2.2' stroke-linecap='round'/></svg></div>"
           + T('label', '1.0x', 'ink2', extra='position:absolute;left:0;right:0;top:55%;text-align:center') + "</div>")
    return (topbar('Hidden Entry Gesture', True) + f"<div style='flex:none'>{head_}</div>" + top + "<div style='height:150px;flex:none'></div>"
            + f"<div style='position:absolute;left:0;right:0;bottom:0;height:0'>{ctr}</div>")

# ------------------------------------------------------------ catalog: networks, tokens, approved contracts, licences
def networks_data(v):
    name = f'h-networks-{v}'; nodes = dump(name); d = VARIANTS[v][4]; out = []
    rows = [n for n in nodes if n['click'] and n['box'][2] - n['box'][0] > 500]
    for r in rows:
        inside = [n['t'] for n in nodes if n['t'] and r['box'][1] <= n['box'][1] < r['box'][3]]
        if len(inside) < 2 or not inside[1].startswith('Chain ID'): continue
        out.append((inside[0], inside[1], 'Testnet' in inside, chain_logo(inside[0], 40)))
    return out

def netrow(n, first, expanded=False):
    name, sub, testnet, im = n
    line = '' if first else "<div style='position:absolute;top:0;left:72px;right:20px;height:1px;background:var(--line)'></div>"
    out = (f"<div data-m='netrow' style='position:relative;display:flex;align-items:center;gap:12px;min-height:62px;padding:10px 20px'>{line}{im}"
           "<div style='flex:1;min-width:0'>" + T('rowTitle', name) + T('caption', sub, 'ink2') + (f"<div style='margin-top:4px'><span data-m='testnet' class='caption' style='border:1px solid var(--sparkt);color:var(--sparkt);border-radius:6px;padding:0 6px'>Testnet</span></div>" if testnet else '') + f"</div>{chev()}</div>")
    if expanded:
        out += pad(T('eyebrow', 'Fee Model', 'ink2') + T('small', 'Ethereum-style: a base fee and a priority fee, paid in the native coin', m='fee') + T('eyebrow', 'Supported Tokens', 'ink2', extra='margin-top:8px') + T('small', '59 tokens'), '0 20px 12px 72px')
    return out

def networks(mode='all'):
    data = networks_data(C.v)
    if mode == 'test': data = [n for n in data if n[2]]
    top = pad(T('small', 'Lensly can sign for these networks offline. Others are signed with a warning.', 'ink2', m='intro'), '12px 20px 0') + pad(seg(['All', 'Mainnets', 'Testnets'], 2 if mode == 'test' else 0, 'filter'), '16px 20px 0')
    b = eyebrow('Networks') + ''.join(netrow(n, i == 0, mode == 'exp' and i == 0) for i, n in enumerate(data))
    body = top + b if C.fs == 2 else None
    if C.fs == 2: return topbar('Networks', True) + scroll(body)
    return topbar('Networks', True) + f"<div style='flex:none'>{top}</div>" + scroll(b + "<div style='height:16px'></div>")

def token_lines(v, pos):
    name = f"set13-{v}" + ('-end' if pos == 'end' and (BEF / f'set13-{v}-end.png').exists() else '')
    nodes = [n for n in dump(name) if n['t']]; d = VARIANTS[v][4]; out = []; i = 0
    while i < len(nodes):
        t = nodes[i]['t']
        if i + 1 < len(nodes) and re.fullmatch(r'\d+ tokens?', nodes[i + 1]['t']):
            b = nodes[i]['box']; cy = (b[1] + b[3]) / 2
            out.append(('head', t, nodes[i + 1]['t'], chain_logo(t, 24))); i += 2; continue
        if i + 2 < len(nodes) and re.fullmatch(r'\d+ decimals?', nodes[i + 2]['t']):
            sym, nm, dec = nodes[i], nodes[i + 1], nodes[i + 2]
            cy = (sym['box'][1] + dec['box'][3]) / 2; x1 = sym['box'][0] - 12 * d
            im = token_logo(sym['t'], nm['t'], 40)
            addr = nodes[i + 3]['t'] if i + 3 < len(nodes) and nodes[i + 3]['t'].startswith('0x') else None
            out.append(('token', sym['t'], nm['t'], dec['t'], addr.replace('\\n', ' ') if addr else None, im)); i += 4 if addr else 3; continue
        if t.startswith('0x') and not out: out.append(('addr', t.replace('\\n', ' ')))
        i += 1
    return out, name

def chips(sel_name=None):
    name = f'set13-{C.v}'; d = C.dpr; items = ['All']; on = 0
    for n in [n for n in dump(name) if n['d'] in NETS and n['box'][2] - n['box'][0] > 15 * d]:
        art = chain_logo(n['d'], 20)
        if n['d'] == sel_name:   # a dark or red logo needs a light disc on the selected chip's --pri fill
            on = len(items)
            art = f"<span data-m='logo' style='display:flex;align-items:center;justify-content:center;width:24px;height:24px;border-radius:50%;background:#FFFDF8'>{art}</span>"
        items.append(art)
    return f"<div style='padding-top:10px'>{kit_chips(items, on)}</div>"

def tokens(chain=None, pos=''):
    lines, name = token_lines(C.v, pos)
    if chain:
        nm = f'set13chain-{C.v}'; sel = 'Optimism'
        old = BEF / (nm + '.png')
        lines, name = [], nm
        nodes = [n for n in dump(nm) if n['t']]; i = 0; d = C.dpr
        while i < len(nodes):
            if i + 1 < len(nodes) and re.fullmatch(r'\d+ tokens?', nodes[i + 1]['t']):
                b = nodes[i]['box']; cy = (b[1] + b[3]) / 2; lines.append(('head', nodes[i]['t'], nodes[i + 1]['t'], chain_logo(nodes[i]['t'], 24))); i += 2; continue
            if i + 2 < len(nodes) and re.fullmatch(r'\d+ decimals?', nodes[i + 2]['t']):
                sym, nn, dec = nodes[i], nodes[i + 1], nodes[i + 2]; cy = (sym['box'][1] + dec['box'][3]) / 2; x1 = sym['box'][0] - 12 * d
                im = token_logo(sym['t'], nn['t'], 40)
                addr = nodes[i + 3]['t'] if i + 3 < len(nodes) and nodes[i + 3]['t'].startswith('0x') else None
                lines.append(('token', sym['t'], nn['t'], dec['t'], addr.replace('\\n', ' ') if addr else None, im)); i += 4 if addr else 3; continue
            i += 1
    top = pad(T('small', 'Lensly can sign for these tokens offline. Others are signed with a warning.', 'ink2', m='intro'), '12px 20px 0') + chips('Optimism' if chain else None)
    b = eyebrow('Tokens') if pos != 'end' else ''
    if pos == 'end':
        while lines and lines[0][0] != 'token': lines.pop(0)
    for l in lines:
        if l[0] == 'addr': b += pad(address(l[1], icon=False))
        elif l[0] == 'head':
            b += (f"<div data-m='group' style='display:flex;align-items:center;gap:12px;padding:12px 20px;border-bottom:1px solid var(--line)'>{l[3]}" + T('rowTitle', l[1], extra='flex:1;min-width:0') + T('label', l[2], 'ink2') + "</div>")
        else:
            _, sym, nm_, dec, addr, im = l
            b += ("<div data-m='tokenrow' style='padding:12px 20px;border-bottom:1px solid var(--line)'><div style='display:flex;align-items:center;gap:12px'>" + im
                  + "<div style='flex:1;min-width:0'>" + T('rowTitle', esc(sym)) + T('small', esc(nm_), 'ink2', extra='white-space:nowrap;overflow:hidden;text-overflow:ellipsis') + T('caption', dec, 'ink2') + "</div></div>"
                  + (f"<div style='margin-top:4px'>{address(addr, icon=False)}</div>" if addr else '') + "</div>")
    if C.fs == 2: return topbar('Tokens', True) + scroll(top + b)
    return topbar('Tokens', True) + f"<div style='flex:none'>{top}</div>" + scroll(b)

def approved(mode='full'):
    intro = pad(T('small', 'Calls on these contracts are signed although Lensly cannot decode them. Each one shows its approved meaning before you sign.', 'ink2', m='intro'), '12px 20px 0')
    if mode == 'empty':
        b = intro + pad(head('No Approved Contracts', 24) + T('small', 'Contracts are added only through a signed offline update (Update Catalog). This prevents anyone from approving a contract on this phone.', 'ink2', m='empty', extra='margin-top:8px')
                        + f"<div style='margin-top:16px'>{capsule('Update Catalog', m='update')}</div>", '0 20px 16px')
        return topbar('Approved Contracts', True) + scroll(b)
    def searchbox(value, placeholder):
        inner = f"<span class='body' style='color:var(--ink)'>{value}</span>" if value else T('body', placeholder, 'ink2', tag='span')
        return pad(f"<div data-m='search' style='min-height:56px;border:2px solid var(--ink);border-radius:16px;padding:8px 16px;display:flex;align-items:center'>{inner}</div>", '16px 20px 0')
    d = C.dpr; src = f'set14-{C.v}'
    if mode == 'none':
        b = intro + searchbox('zzz_', '') + pad(T('small', 'No approved call matches "zzz".', 'ink2', m='nomatch'), '24px 20px 0') + eyebrow('Approved Calls') + pad(capsule('Update Catalog', 'tonal', m='update'), '24px 20px 16px')
        return topbar('Approved Contracts', True) + scroll(b) + keyboard(C.name, C.fs, C.h, C.dpr, 'JBM')
    b = intro + searchbox('', 'Search protocol, chain, function or address') + eyebrow('Approved Calls')
    G['chain_monad'] = lambda size=14: chain_logo('Ethereum', size)
    def addr_short(ch):
        return ("<div style='display:flex;align-items:center;gap:8px'>" + f"<div class='address' style='flex:1;color:var(--ink)'><span class='g'>0x{ch*4}</span> <span class='g'>{ch*4}</span> … <span class='g'>{ch*4}</span> <span class='g'>{ch*4}</span></div>"
                f"<div style='width:48px;height:48px;flex:none;display:flex;align-items:center;justify-content:center;color:var(--ink2)'>{svg(COPY, 20)}</div></div>")
    b += f"<div style='display:flex;align-items:center;gap:8px;flex-wrap:wrap;padding:8px 20px 12px'>{chain_logo('Ethereum', 20)}" + T('rowTitle', 'Ethereum') + tag('Chain 1') + "</div>"
    def fact(label, inner): return T('eyebrow', label, 'ink2', extra='margin-top:12px') + inner
    for ch, sel, sig, meaning, prox in [('5', '0x6e17e9f6', 'swapExactTokensForTokens(uint256,uint256,address)', 'Swap an exact amount of one token for another, along the route in the call.', False),
                                        ('6', '0x7acb7757', 'stake(uint256,address)', 'Stake an amount for a recipient in a proxy-fronted pool.', True)]:
        b += (hair() + "<div data-m='approval' style='padding:12px 20px'><div style='display:flex;align-items:center;gap:12px'><div style='flex:1;min-width:0'>" + T('rowTitle', 'Approved Call') + addr_short(ch) + "</div>" + (tag('Proxy', m='proxy') if prox else '') + "</div>"
              + T('rowValue', sig, extra='font-weight:400;overflow-wrap:anywhere;margin-top:8px') + fact('Contract', address('0x' + ch * 40)) + fact('Selector', T('rowValue', sel, extra='font-weight:400')) + fact('Approved Meaning', T('body', meaning)))
        if prox:
            b += fact('Approved Implementation', address('0x' + '7' * 40))
            for t in [n['t'] for n in texts(src + '-end') if (BEF / (src + '-end.png')).exists()]:
                pass
        b += "</div>"
    b += pad(capsule('Update Catalog', 'tonal', m='update'), '16px 20px 16px')
    return topbar('Approved Contracts', True) + scroll(b)

def notice_blocks():
    raw = (REPO / 'licenses/THIRD-PARTY-NOTICES.txt').read_text()
    out = []
    for blk in re.split(r'\n\s*\n', raw):
        s = ' '.join(x.strip() for x in blk.split('\n')).strip()
        if not s: continue
        if s.startswith('==== ') and s.endswith(' ===='): out.append((s[5:-5], True))
        elif s.endswith(':') and len(s) <= 120: out.append((s, True))
        else: out.append((s, False))
    return out

def licences(kind):
    if kind == 'load': return topbar('Third-Party Licences', True) + scroll(pad(dots7(), '8px 20px'))
    blocks = notice_blocks() if kind == 'real' else [('Third-Party Licences', True), ('Kotlin, Jetpack Compose and Roborazzi are licensed under the Apache License, Version 2.0.', False), ('The Bitcoin and Ethereum libraries are licensed under the MIT License.', False)]
    b = ''.join(T('rowTitle', esc(t), m='lic-head', extra='margin-top:24px;overflow-wrap:anywhere') if h else T('caption', esc(t), 'ink2', m='lic-body', extra='margin-top:12px;overflow-wrap:anywhere') for t, h in blocks)
    return topbar('Third-Party Licences', True) + scroll(pad(b, '0 20px 24px'))

# ------------------------------------------------------------ state table
LEFT3 = '3 tries left before this vault is erased'
LOCKP = 'Enter your Application Password to save this lockout.'
GESTP = 'Enter your Application Password to change the gesture.'
PROXP = 'Enter your Application Password to save this policy.'
SHOWP = 'Enter your Application Password to show the secret.'
STATES = {
 'set1': lambda p: settings(), 'set1load': lambda p: settings(loading=True), 'set1unv': lambda p: settings(unverified=True),
 'set1dbulk': lambda p: dialog('Bulk Cap', ['20', '50', '100'], '50'), 'set1dunk': lambda p: dialog('Unknown Contract Calls', ['Warn', 'Refuse'], 'Warn'),
 'set2cur': lambda p: change(1, 6), 'set2chk': lambda p: change(1, 0, busy=True), 'set2new': lambda p: change(2, 12),
 'set2short': lambda p: change(2, 4, 'Use 12 or more characters.'), 'set2weak': lambda p: change(2, 12, 'Too easy to guess. Add more variety.'),
 'set2mis': lambda p: change(3, 8, 'The two passwords do not match. Try again.'), 'set2chg': lambda p: change(3, 0, busy=True), 'set2done': lambda p: changed(),
 'set3cur': lambda p: change(1, 0, duress=True), 'set3new': lambda p: change(2, 6, duress=True), 'set3same': lambda p: change(2, 12, 'That is the Application Password. Choose another.', duress=True),
 'set3mis': lambda p: change(3, 8, 'The two passwords do not match. Try again.', duress=True), 'set3busy': lambda p: change(3, 0, busy=True, duress=True), 'set3done': lambda p: changed(True),
 'set4pw': lambda p: shredpw('RD'), 'set4chk': lambda p: shredpw('RD', True), 'set4conf': lambda p: confirm('RD'),
 'set5chg': lambda p: lockout('1 h', 20), 'set5load': lambda p: lockout(None, None, True),
 'set5busy': lambda p: pwscreen('Wrong Password Lockout', LOCKP, 2, 2, busy=True), 'set5warn': lambda p: pwscreen('Wrong Password Lockout', LOCKP, 2, 2, warning=LEFT3),
 'set6': lambda p: hidedelay(), 'set6err': lambda p: hidedelay('2000', error='Enter a number from 0 to 1000.'), 'set6load': lambda p: hidedelay(load=True),
 'set7': lambda p: gestures(),
 'set8pw': lambda p: pwscreen('Hidden Entry Gesture', GESTP, 2), 'set8chk': lambda p: pwscreen('Hidden Entry Gesture', GESTP, 2, busy=True), 'set8warn': lambda p: pwscreen('Hidden Entry Gesture', GESTP, 2, warning=LEFT3),
 'set8prac': lambda p: practice(),
 'set9': lambda p: proxy(2), 'set9def': lambda p: proxy(0), 'set9pw': lambda p: pwscreen('Proxy Policy', PROXP, 2, 2), 'set9busy': lambda p: pwscreen('Proxy Policy', PROXP, 2, 2, busy=True),
 'set10': lambda p: btcpolicy(), 'set10load': lambda p: btcpolicy(True),
 'set11': lambda p: feewarn(), 'set11err': lambda p: feewarn('0', 'Enter a number from 1 to 10000.'), 'set11load': lambda p: feewarn(load=True),
 'set12': lambda p: networks(), 'set12exp': lambda p: networks('exp'), 'set12test': lambda p: networks('test'),
 'set13': lambda p: tokens(pos=p), 'set13chain': lambda p: tokens(chain=True),
 'set14empty': lambda p: approved('empty'), 'set14': lambda p: approved(), 'set14none': lambda p: approved('none'),
 'set15': lambda p: licences('short'), 'set15real': lambda p: licences('real'), 'set15load': lambda p: licences('load'),
 'set16pw': lambda p: shredpw('WP'), 'set16chk': lambda p: shredpw('WP', True), 'set16conf': lambda p: confirm('WP'), 'set16busy': lambda p: confirm('WP', True),
 'set17conf': lambda p: confirm('DW'), 'set17busy': lambda p: confirm('DW', True),
 'set18': lambda p: shredpw('DW'), 'set18chk': lambda p: shredpw('DW', True),
 'set19pw': lambda p: pwscreen('Show Secret', SHOWP, 3, n=4), 'set19chk': lambda p: pwscreen('Show Secret', SHOWP, 3, n=8, busy=True),
 'set19pwwarn': lambda p: pwscreen('Show Secret', SHOWP, 3, warning='1 try left before this vault is erased'),
 'set19warn': lambda p: secret_warning(), 'set19words': lambda p: words(3, word='abandon'), 'set19last': lambda p: words(24, word='art'),
 'set19pass': lambda p: words(1, 8, 'pass', 'TREZOR', 1), 'set19key': lambda p: singlekey(),
}
# Large text: open these scrolled so the named state is in view.
ANCHOR = {'set3cur': 'warning', 'set3new': 'warning', 'set3same': 'warning', 'set3mis': 'warning', 'set3busy': 'warning'}

def frame(sid, v, pos, focus):
    w, h, fs, theme, dpr = VARIANTS[v]
    C.v, C.fs, C.w, C.h, C.th, C.dpr = v, fs, w, h, theme, dpr
    C.name = f'{sid}-{v}'; C.full = f"{sid}-{v}{'-' + pos if pos else ''}"
    G['LARGE'][0] = fs >= 1.5
    G['chain_monad'] = lambda size=14: ''
    content = STATES[sid](pos)
    vars_ = ';'.join(f'--{k}:{c}' for k, c in PAL[theme].items())
    js = ''
    if pos == 'end': js = "var s=document.getElementById('scroll');if(s)s.scrollTop=1e6"
    elif focus:
        js = ("var s=document.getElementById('scroll');if(s){var f=" + json.dumps(focus.lower()) + ";var el=[].find.call(s.querySelectorAll('[data-m=section] span, .rowTitle'),function(e){return e.textContent.toLowerCase().indexOf(f)>=0});"
              "if(el)s.scrollTop+=el.getBoundingClientRect().top-s.getBoundingClientRect().top-8}")
    elif fs == 2 and sid in ANCHOR:
        js = f"var s=document.getElementById('scroll'),el=document.querySelector('[data-m={ANCHOR[sid]}]');if(s&&el)s.scrollTop+=el.getBoundingClientRect().top-s.getBoundingClientRect().top-8"
    if js: js = f"<script>document.fonts.ready.then(()=>{{{js}}})</script>"
    return (f"<!doctype html><html><head><meta charset='utf-8'><style>{G['css']()} #phone .rowValue.g{{display:inline-block}}</style></head><body>"
            f"<div id='phone' style='--fs:{fs};{vars_};width:{w}px;height:{h + SB}px;position:relative;display:flex;flex-direction:column;overflow:hidden;background:var(--bg);color:var(--ink)'>"
            f"{statusbar()}<div style='height:{h}px;display:flex;flex-direction:column;min-height:0;position:relative'>{content}</div></div>{js}</body></html>")

def before_html(name, v):
    w, h, fs, theme, dpr = VARIANTS[v]
    im = Image.open(BEF / (name + '.png')).convert('RGB')
    bg = '#%02X%02X%02X' % im.getpixel((2, 2))
    vars_ = ';'.join(f'--{k}:{c}' for k, c in PAL[theme].items())
    return (f"<!doctype html><html><head><meta charset='utf-8'><style>{G['css']()}</style></head><body><div id='phone' style='--fs:1;{vars_};width:{w}px;height:{h + SB}px;overflow:hidden;background:{bg};color:var(--ink)'>"
            f"{statusbar()}<img src='../before/{name}.png' style='display:block;width:{w}px;height:{h}px'></div></body></html>")

def same(a, b):
    x, y = BEF / (a + '.png'), BEF / (b + '.png')
    if not (x.exists() and y.exists()): return False
    i, j = Image.open(x).convert('RGB'), Image.open(y).convert('RGB')
    return i.size == j.size and ImageChops.difference(i, j).getbbox() is None

MEASURE = '''() => { const P=document.getElementById('phone').getBoundingClientRect(); const out=[];
  document.querySelectorAll('[data-m]').forEach(el=>{const r=el.getBoundingClientRect(), c=getComputedStyle(el);
    out.push({m:el.dataset.m,k:el.dataset.k||null,x:+(r.x-P.x).toFixed(2),y:+(r.y-P.y).toFixed(2),w:+r.width.toFixed(2),h:+r.height.toFixed(2),fs:parseFloat(c.fontSize),lh:parseFloat(c.lineHeight),
      color:c.color,bg:c.backgroundColor,radius:parseFloat(c.borderTopLeftRadius),pl:parseFloat(c.paddingLeft),pt:parseFloat(c.paddingTop),clip:el.scrollWidth>el.clientWidth+1&&c.overflow!=='visible'&&c.textOverflow!=='ellipsis'&&el.dataset.m!=='chips'})});
  const s=document.getElementById('scroll'); return {els:out, text:document.getElementById('phone').innerText, scroll:s?[s.scrollHeight,s.clientHeight,s.scrollWidth,s.clientWidth]:null} }'''

async def run(only):
    from playwright.async_api import async_playwright
    mpath = W / 'tools/measures.json'; index_path = W / 'tools/index.json'
    measures = json.loads(mpath.read_text()) if only and mpath.exists() else {}
    index = json.loads(index_path.read_text()) if only and index_path.exists() else {}
    errors = []
    async with async_playwright() as p:
        b = await p.chromium.launch()
        pages = {}
        for dpr in (1.75, 2.0):
            ctx = await b.new_context(viewport={'width': 420, 'height': 970}, device_scale_factor=dpr)
            pages[dpr] = await ctx.new_page()
        async def shot(path_html, png, dpr):
            pg = pages[dpr]
            await pg.goto(path_html.as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(30)
            await pg.locator('#phone').screenshot(path=str(png))
            return pg
        for sid, positions in STATES_POS.items():
            if only and sid not in only: continue
            for v in VARIANTS:
                dpr = VARIANTS[v][4]; entries = []; first = None
                for ps in positions:
                    pos, focus = (ps[0], ps[1]) if isinstance(ps, list) else (ps, None)
                    name = f"{sid}-{v}{'-' + pos if pos else ''}"
                    if not (BEF / (name + '.png')).exists(): errors.append('no before ' + name); continue
                    try:
                        (OUT / f'{name}.html').write_text(frame(sid, v, pos, focus))
                    except Exception as ex:
                        errors.append(f'{name}: {type(ex).__name__} {ex}'); continue
                    pg = await shot(OUT / f'{name}.html', OUT / f'{name}.png', dpr)
                    m = await pg.evaluate(MEASURE)
                    if pos == 'end' and same(name, f'{sid}-{v}') and not (m['scroll'] and m['scroll'][0] > m['scroll'][1] + 2):
                        (OUT / f'{name}.html').unlink(); (OUT / f'{name}.png').unlink(); continue
                    measures[name] = m
                    (BSB / f'{name}.html').write_text(before_html(name, v))
                    await shot(BSB / f'{name}.html', BSB / f'{name}.png', dpr)
                    entries.append(name)
                index[f'{sid}-{v}'] = entries
        await b.close()
    mpath.write_text(json.dumps(measures)); index_path.write_text(json.dumps(index))
    print(sum(len(x) for x in index.values()), 'frames'); print('\n'.join(errors[:40]))

asyncio.run(run(set(sys.argv[1:])))
