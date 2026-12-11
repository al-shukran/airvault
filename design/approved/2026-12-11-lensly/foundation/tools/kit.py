#!/usr/bin/env python3
"""python3 -I kit.py -> kit/kit-<page>-<variant>.html + .png : one sheet of every shared kit component (gen.py, kit_*).
The strings are today's own (Address Book, Wallet detail, Settings); the QR image is a plain test pattern."""
import asyncio
from pathlib import Path
HERE = Path(__file__).resolve().parent
G = {'__file__': str(HERE / 'gen.py'), '__name__': 'foundation'}
exec(compile((HERE / 'gen.py').read_text().rsplit('\nmain()', 1)[0], 'foundation_gen', 'exec'), G)
globals().update({k: v for k, v in G.items() if not k.startswith('__')})
from PIL import Image, ImageDraw
OUTK = W / 'kit'; OUTK.mkdir(exist_ok=True)

def head(t): return T('eyebrow', t, 'ink2', extra='margin-top:20px;margin-bottom:6px')
def pad(x): return f"<div style='padding:0 20px'>{x}</div>"

def qr_img():
    im = Image.new('RGB', (29, 29), 'white'); d = ImageDraw.Draw(im)
    for x in range(29):
        for y in range(29):
            if (x * 7 + y * 11 + x * y) % 5 < 2: d.point((x, y), 'black')
    return data(im.resize((290, 290), Image.NEAREST))

def page_controls(fs):
    b = pad(head('Wallet avatar') + "<div style='display:flex;gap:12px'>" + kit_avatar('ORANGE', 'HOME') + kit_avatar('ORANGE', 'STAR') + kit_avatar('TEAL', 'STAR') + "</div>")
    b += pad(head('Chips')) + kit_chips(['All', 'Native Segwit', 'Taproot'], 0)
    b += pad(head('Text field') + kit_textfield('Address Name', 'Exchange deposit', focused=True) + kit_textfield('Address Label', placeholder='Coinbase', helper='')
             + head('Password variant') + kit_textfield(dots_n=14, fs=fs)
             + head('Checkbox') + kit_checkbox('Delete Address', False) + kit_checkbox('Delete Address', True)
             + head('Information note') + kit_info_note('It is removed from the Address Book on this device. Review Records are not changed.'))
    b += pad(head('Hold to sign: off, ready, holding') + "<div style='display:flex;flex-direction:column;gap:8px'>" + ''.join(kit_hold('Hold to Sign', s) for s in ('off', 'ready', 'holding')) + "</div>"
             + head('Destructive button') + "<div style='display:flex;flex-direction:column;gap:8px'>" + kit_destructive('Delete Wallet') + kit_destructive('Remove Duress Password') + capsule('Delete Wallet', 'off') + "</div>")
    return b + "<div style='height:20px'></div>"

def page_camera(fs):
    return (topbar('Scan', True) + "<div style='flex:1;min-height:0;display:flex;flex-direction:column;padding:4px 20px 0'>" + kit_scanframe("Couldn't read that code") + "</div>"
            + pad("<div style='height:20px'></div>" + kit_qr(qr_img(), 220)) + footer(capsule('Cancel')))

def under(): return topbar('Wallet', True) + "<div style='flex:1'></div>"
def page_sheet(fs):
    rows = ''.join(f"<div data-m='option' style='display:flex;align-items:center;min-height:56px;padding:8px 20px;border-top:1px solid var(--line)'>" + T('rowTitle', t, c) + "</div>" for t, c in (('Rename', 'ink'), ('Delete Wallet', 'rose')))
    return f"<div style='position:relative;display:flex;flex-direction:column;height:100%'>{under()}{kit_sheet(rows + '<div style=height:12px></div>')}</div>"
def page_dialog(fs):
    return (f"<div style='position:relative;display:flex;flex-direction:column;height:100%'>{under()}"
            + kit_dialog('Delete This Address?', 'It is removed from the Address Book on this device. Review Records are not changed.', 'Cancel', 'Delete', destructive=False).replace("color:var(--ink)'><span class='rowTitle'>Delete<", "color:var(--rose)'><span class='rowTitle'>Delete<") + "</div>")
def page_dialogred(fs):
    return (f"<div style='position:relative;display:flex;flex-direction:column;height:100%'>{under()}"
            + kit_dialog('Delete Wallet', 'This wallet and its accounts are erased from this device. It cannot be recovered without its backup: the recovery phrase and passphrase, or the single key. Check that the backup is safe before you delete.', 'Cancel', 'Delete Wallet', destructive=True) + "</div>")

PAGES = {'controls': page_controls, 'camera': page_camera, 'sheet': page_sheet, 'dialog': page_dialog, 'dialogred': page_dialogred}

async def run():
    from playwright.async_api import async_playwright
    async with async_playwright() as p:
        b = await p.chromium.launch(); bad = []
        for v in ('d', 'n', 's', 'sn'):
            w, h, fs, theme, dpr = VARIANTS[v]
            pg = await (await b.new_context(viewport={'width': 420, 'height': 2600}, device_scale_factor=dpr)).new_page()
            for name, fn in PAGES.items():
                LARGE[0] = fs >= 1.5
                vars_ = ';'.join(f'--{k}:{c}' for k, c in PAL[theme].items())
                fixed = '' if name == 'controls' else f'height:{h}px;'
                f = OUTK / f'kit-{name}-{v}.html'
                f.write_text(f"<!doctype html><html><head><meta charset='utf-8'><style>{css()}</style></head><body>"
                             f"<div id='phone' style='--fs:{fs};{vars_};width:{w}px;overflow:hidden;background:var(--bg);color:var(--ink)'>{statusbar()}<div style='{fixed}display:flex;flex-direction:column;min-height:0'>{fn(fs)}</div></div></body></html>")
                await pg.goto(f.as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(60)
                await pg.locator('#phone').screenshot(path=str(f.with_suffix('.png')))
                wide = await pg.evaluate('''() => { const q=document.getElementById('phone').getBoundingClientRect(); return [...document.querySelectorAll('#phone div, #phone span')]
                    .filter(e=>{ if(e.closest('[data-m=chips]')) return false; const r=e.getBoundingClientRect(); return r.width && (r.right>q.right+.5 || r.left<q.left-.5) }).map(e=>e.dataset.m||e.className) }''')
                if wide: bad.append((name, v, wide[:4]))
        await b.close()
    print(len(PAGES) * 4, 'kit pages;', 'sideways overflow:', bad or 'none')
asyncio.run(run())
