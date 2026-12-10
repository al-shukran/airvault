#!/usr/bin/env python3
"""Design round 2026-12-10: #3045, #1900, #1924, #1925, #2806 T6. Python -> HTML -> Playwright PNG (Design rule H).

Imports the approved #2764 kit (round 4 tools: Clear Air tokens for Lumio, Lumen tokens for Lensly, official logos, glyphs) unchanged.
Run: python3 -I tools/gen.py [item]   writes <item>/html/<frame>-<w>-<scale>-<theme>.html, <item>/png/*.png (+ -end.png when the page scrolls),
<item>/manifest.json (measured sizes in dp of every data-m element).
"""
import sys, json, asyncio, pathlib, base64, io
ROOT = pathlib.Path(__file__).resolve().parent.parent
KIT = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(KIT))
from kit2 import PAL, ROLES, role_css, groups, short, LOGO, vector_svg, REPO, glyph
import kit_ui
from kit_ui import F, frame, SB_SVG

def status_bar(f):
    """Clear Air status bar, copied from the round-4 kit (kit_ui.status_bar = design/system/2026-11-21-lumio-clear-air-part-1.html:136-137 .sb and #sbi),
    unchanged except data-m='statusbar' so manifest.json measures it and spec_check can require it in every frame (owner, 2026-12-10)."""
    return (f"<div data-m='statusbar' style='flex:none;display:flex;justify-content:space-between;align-items:center;height:40px;padding:8px 30px 0;"
            f"font-family:JBMono,monospace;font-weight:600;font-size:13px;letter-spacing:-.02em;color:{f.c('ink')};position:relative;z-index:2'>"
            f"<span>9:41</span><svg viewBox='0 0 54 12' width='54' height='12'>{SB_SVG}</svg></div>")
kit_ui.status_bar = status_bar   # kit_ui.frame and lensly_kit.lframe look it up at call time, so every Lumio and Lensly frame gets the tagged copy
import lensly_kit as LK
import screens_cancel as SC
LK.LPAL["light"]["negative"] = "#BC2637"; LK.LPAL["dark"]["negative"] = "#FF6B7A"   # LumenColors.kt:92 DayNegative, :78 NightNegative
from PIL import Image, ImageDraw

VARIANTS = [(411, 1.0, "light"), (411, 1.0, "dark"), (360, 1.3, "light"), (360, 1.3, "dark")]
ROLES.update({"amountL": (38, 44, -0.05, "mono", 300), "L_rowTitle": (18, 24, -0.01, "head", 600), "L_small": (12, 16, 0, "body", 400),
              "L_section": (16, 22, 0, "body", 500)})

# ---------------------------------------------------------------- shared bits
def crop_circle(png, box):
    im = Image.open(png).convert("RGBA").crop(box)
    m = Image.new("L", im.size, 0); ImageDraw.Draw(m).ellipse((0, 0, im.size[0] - 1, im.size[1] - 1), fill=255)
    im.putalpha(m); b = io.BytesIO(); im.save(b, "PNG")
    return "data:image/png;base64," + base64.b64encode(b.getvalue()).decode()
GOLD_L = REPO / "app/src/test/screenshots"
AVATAR = crop_circle(GOLD_L / "wallet_detail_apps.png", (28, 180, 126, 278))   # Seed wallet avatar, as the golden draws it
BTC_LOGO = vector_svg(REPO / "shared/src/main/res/drawable/chain_bitcoin.xml")
ETH_LOGO = vector_svg(REPO / "shared/src/main/res/drawable/chain_ethereum.xml")

def img(url, size):
    return f"<img src='{url}' style='width:{size}px;height:{size}px;display:block'>"
def arrow(color, size=24):
    return (f"<svg width='{size}' height='{size}' viewBox='0 0 24 24' fill='none' stroke='{color}' stroke-width='1.8' stroke-linecap='round' "
            f"stroke-linejoin='round' style='flex:none;display:block'><path d='M4 12h15M13 6l6 6-6 6'/></svg>")
def warn_tri(f, tone="warning", size=18):
    return (f"<svg width='{size}' height='{size}' viewBox='0 0 24 24' style='flex:none;display:block'><path d='M12 2 1 21h22L12 2z' fill='{f.c(tone)}'/>"
            f"<rect x='11' y='9' width='2' height='6' fill='{f.c('background')}'/><rect x='11' y='17' width='2' height='2' fill='{f.c('background')}'/></svg>")
NEW = "data-new='1'"

# ---------------------------------------------------------------- Lensly pages (#3045)
def lpage(f, title, body, foot="", menu=False):
    zoom = 1080 / f.w; h = 2400 / zoom
    back = f"<svg width='24' height='24' viewBox='0 0 24 24' fill='none' stroke='{f.c('ink')}' stroke-width='2' stroke-linecap='round'><path d='M20 12H5M11 5l-7 7 7 7'/></svg>"
    lock = (f"<svg width='22' height='22' viewBox='0 0 24 24'><path d='M7 10V8a5 5 0 0 1 10 0v2h1a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1z' fill='{f.c('ink')}'/>"
            f"<circle cx='12' cy='15.5' r='1.6' fill='{f.c('background')}'/></svg>")
    dots = f"<svg width='22' height='22' viewBox='0 0 24 24' fill='{f.c('ink')}'><circle cx='12' cy='5' r='2'/><circle cx='12' cy='12' r='2'/><circle cx='12' cy='19' r='2'/></svg>" if menu else ""
    top = (f"<div data-m='ltopbar' style='flex:none;display:flex;align-items:center;gap:20px;min-height:56px;padding:4px 20px 4px 16px'>{back}"
           f"<div style='flex:1;min-width:0;{f.r('L_title')}font-size:{float(role_css('L_title', f.sc).split('font-size:')[1].split('px')[0]) * 30 / 22:.2f}px;line-height:1.25'>{title}</div>{lock}{dots}</div>")
    ft = f"<div style='flex:none;padding:8px 16px 12px;background:{f.c('background')}'>{foot}</div>" if foot else ""
    return (f"<!doctype html><html><head><meta charset='utf-8'><style>{LK.FONT_FACES} html,body{{margin:0;background:{f.c('background')}}} *{{box-sizing:border-box}}"
            f" #scroll::-webkit-scrollbar{{display:none}}</style></head><body>"
            f"<div id='phone' style='zoom:{zoom};width:{f.w}px;height:{h}px;position:relative;overflow:hidden;display:flex;flex-direction:column;background:{f.c('background')};color:{f.c('ink')}'>"
            f"{status_bar(f)}{top}<div id='scroll' style='flex:1;overflow-y:auto;scrollbar-width:none;padding:0 14px'>{body}<div style='height:20px'></div></div>{ft}</div></body></html>")

def lcard(f, rows):
    return f"<div data-m='lcard' style='border:1px solid {f.c('hairline')};border-radius:28px;background:{f.c('sheet')};padding:0 14px'>{rows}</div>"
def lrow(f, left, title, sub, sub_color="ink2", hair=True, sub_new=False, sub_glyph=""):
    hl = f"border-bottom:1px solid {f.c('hairline')};" if hair else ""
    sg = f"<span style='display:inline-block;vertical-align:-2px;margin-right:5px'>{sub_glyph}</span>" if sub_glyph else ""
    sb = f"<div {NEW if sub_new else ''} style='{f.r('L_body', sub_color)}'>{sg}{sub}</div>" if sub else ""
    lf = f"<div style='flex:none;width:36px;display:flex;justify-content:center'>{left}</div>" if left else ""
    return (f"<div data-m='lrow' style='display:flex;align-items:center;gap:18px;min-height:57px;padding:12px 0;{hl}'>{lf}"
            f"<div style='flex:1;min-width:0'><div style='{f.r('L_rowTitle')}'>{title}</div>{sb}</div>{arrow(f.c('ink2'))}</div>")

def f3045_list(f):
    f = LK.LF(f.t, f.w, f.sc)
    seed_sub = "3 accounts · master 1A2B3C4D"
    w = [("Seed wallet", seed_sub, "#FF9E3D", "home"), ("Savings and everyday spending", "12 accounts · master 9F8E7D6C", "#FF9E3D", "star"),
         ("Hardware key", "Single key · 1 account", "#FFCF66", "star"), ("Cold storage", "2 accounts · master 5E6F7A8B", "#2EC4B6", "star"),
         ("Trip", "1 account · master C0FFEE42", "#2EC4B6", "star")]
    rows = []
    for i, (name, sub, col, ic) in enumerate(w):
        glyph_svg = ("<path d='M4 11 12 4l8 7v9h-5v-6H9v6H4z'/>" if ic == "home" else
                     "<path d='M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9 6.8 19.6l1-5.8L3.5 9.7l5.9-.9z'/>")
        av = (f"<div style='width:36px;height:36px;border-radius:50%;background:{col};display:flex;align-items:center;justify-content:center'>"
              f"<svg width='20' height='20' viewBox='0 0 24 24' fill='none' stroke='#FFFFFF' stroke-width='1.6' stroke-linejoin='round'>{glyph_svg}</svg></div>")
        title = f"<span style='display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis'>{name}</span>"
        extra = ""
        if i == 0:
            extra = (f"<div {NEW} data-m='lflag' style='display:flex;align-items:center;gap:6px;margin-top:2px;{f.r('L_body', 'warning')}'>"
                     f"{warn_tri(f, 'warning', 14)}<span>Bitcoin App could not be read</span></div>")
        rows.append(lrow(f, av, title, sub + "</div>" + extra + "<div>" if extra else sub, hair=i < len(w) - 1))
    add = f"<div style='padding:22px 20px;{f.r('L_bodyLB', 'warning')}'>Add Wallet</div>"
    return lpage(f, "Wallets", "<div style='height:4px'></div>" + lcard(f, "".join(rows)) + add)

def f3045_detail(f):
    f = LK.LF(f.t, f.w, f.sc)
    head = (f"<div style='padding:12px 0 0;{f.r('L_body', 'ink2')}font-weight:500'>Device-Generated Wallet</div>"
            f"<div style='display:flex;align-items:center;gap:28px;margin-top:8px'>{img(AVATAR, 49)}<div style='{f.r('L_title')}font-size:{float(role_css('L_title', f.sc).split('font-size:')[1].split('px')[0]) * 26 / 22:.2f}px;line-height:1.2'>Seed wallet</div></div>"
            f"<div style='margin-top:12px;{f.r('L_body', 'ink2')}'>Master 1A2B3C4D</div><div style='{f.r('L_body', 'ink2')}'>Everyday · Work</div>"
            f"<div style='margin:24px 0 8px;{f.r('L_section', 'ink2')}'>Apps</div>")
    btc = lrow(f, img(BTC_LOGO, 26), "Bitcoin", "Could not be read", sub_color="warning", sub_new=True, sub_glyph=warn_tri(f, "warning", 14))
    eth = lrow(f, img(ETH_LOGO, 26), "Ethereum", "3 accounts")
    man = lrow(f, "", "Manage Apps", "", hair=False)
    tip = f"<div style='margin-top:18px;{f.r('L_small', 'ink2')}'>Tip: press and hold the wallet name for its options</div>"
    return lpage(f, "Wallet", head + lcard(f, btc + eth + man) + tip, menu=True)

def f3045_app(f):
    f = LK.LF(f.t, f.w, f.sc)
    tone = "warning"
    hero = (f"<div {NEW} data-m='lalert' style='margin-top:16px;border-radius:16px;padding:16px;display:flex;flex-direction:column;gap:10px;"
            f"background:color-mix(in srgb,{f.c(tone)} 12%,{f.c('background')});border:1px solid color-mix(in srgb,{f.c(tone)} 50%,transparent)'>"
            f"<div style='display:flex;align-items:center;gap:10px'>{warn_tri(f, tone, 22)}<div style='{f.r('L_bodyLB')}'>This App Could Not Be Read</div></div>"
            f"<div style='{f.r('L_body')}'>Lensly could not read what it stored for the Bitcoin App of Seed wallet, so it cannot show, change or sign with its accounts.</div>"
            f"<div style='{f.r('L_body')}'>The wallet's other Apps are not affected.</div></div>")
    opts = (f"<div {NEW} style='margin-top:24px;{f.r('L_bodyLB')}'>What You Can Do</div>"
            f"<div {NEW} data-m='lopt' style='margin-top:10px'><div style='{f.r('L_rowTitle')}font-size:inherit'><span style='{f.r('L_bodyLB')}'>Set Up Bitcoin Again</span></div>"
            f"<div style='{f.r('L_body', 'ink2')}margin-top:2px'>Lensly makes the Bitcoin App again from this wallet's secret, as when you first added it. "
            f"Bitcoin accounts you added later, and their names, labels and groups, are not brought back.</div></div>"
            f"<div {NEW} data-m='lopt' style='margin-top:16px'><div style='{f.r('L_bodyLB')}'>Delete Wallet</div>"
            f"<div style='{f.r('L_body', 'ink2')}margin-top:2px'>Removes Seed wallet and all its Apps from this phone. Lensly asks for your App Password first.</div></div>")
    foot = (f"<div {NEW} data-m='hold' style='min-height:56px;border-radius:28px;background:{f.c('ink')};display:flex;align-items:center;justify-content:center;padding:0 20px;"
            f"text-align:center;{f.r('L_bodyLB', 'background')}'>Set Up Bitcoin Again</div>"
            f"<div {NEW} data-m='ldestructive' style='min-height:48px;display:flex;align-items:center;justify-content:center;{f.r('L_bodyLB', 'negative')}'>Delete Wallet</div>")
    return lpage(f, "Bitcoin", hero + opts, foot)

# ---------------------------------------------------------------- Lumio pieces
BTC_TO = "bc1q5nvh3pwxgxu24erzjqlyf4x067r4yz3umy38l0"
def steps(f, at, label=None):
    pts = []
    for i in range(5):
        x = 20 + i * (f.w - 40) / 4
        if i < at: d = f"<div style='position:absolute;left:{x-7}px;top:4px;width:14px;height:14px;transform:rotate(45deg) scale(.75);background:{f.c('ink')}'></div>"
        elif i == at: d = (f"<div style='position:absolute;left:{x-10}px;top:1px;width:20px;height:20px;transform:rotate(45deg);background:color-mix(in srgb,{f.c('spark')} 30%,transparent)'></div>"
                           f"<div style='position:absolute;left:{x-6}px;top:5px;width:12px;height:12px;transform:rotate(45deg);background:{f.c('spark')}'></div>")
        else: d = f"<div style='position:absolute;left:{x-6}px;top:5px;width:12px;height:12px;transform:rotate(45deg);border:1.5px solid {f.c('ink2')};background:{f.c('background')}'></div>"
        pts.append(d)
    x_at = 20 + at * (f.w - 40) / 4
    line = (f"<div style='position:absolute;left:20px;right:20px;top:11px;height:1.5px;background:{f.c('hairline')}'></div>"
            f"<div style='position:absolute;left:20px;width:{x_at-20}px;top:11px;height:1.5px;background:{f.c('ink')}'></div>")
    lb = f"<div style='text-align:center;margin-top:6px;{f.r('eyebrow', 'sparkText')}'>{label}</div>" if label else ""
    return f"<div data-m='steps' style='padding:6px 0 0'><div style='position:relative;height:24px;margin:0 6px'>{line}{''.join(pts)}</div>{lb}</div>"

def to_card(f, a):
    gs = groups(a)
    lines = [gs[0:5], gs[5:10], gs[10:]]
    def cell(j, g):
        col = f.c("ink") if j in (0, len(gs) - 1) else f.c("ink2")
        return f"<span style='color:{col};white-space:nowrap'>{g}</span>"
    grid = " ".join(cell(j, g) for j, g in enumerate(gs))
    return (f"<div data-m='tocard' style='margin:14px 20px 0;border:1.5px solid {f.c('ink')};border-radius:20px;background:{f.c('sheet')};padding:12px 16px 14px'>"
            f"<div style='{f.r('eyebrow', 'ink2')}'>TO</div><div style='display:flex;gap:14px;align-items:center;margin-top:10px'>{f.mono_disc('B')}"
            f"<div style='{f.r('rowTitle')}font-size:{float(role_css('rowTitle', f.sc).split('font-size:')[1].split('px')[0])*16/15:.2f}px'>{' '.join(gs)}</div></div>"
            f"<div style='margin-top:16px;{f.r('address')}font-size:{float(role_css('address', f.sc).split('font-size:')[1].split('px')[0])*16/13.5:.2f}px;line-height:1.5;word-spacing:.35em'>{grid}</div>"
            f"<div style='display:flex;gap:10px;align-items:center;margin-top:10px'>{f.g('CHECK', 'blue', 16)}<span style='{f.r('small', 'ink2')}'>Address is valid on Bitcoin Mainnet</span></div></div>")

def rv(f, label, value, note="", new=False, value_color="ink", value_role="rowValue"):
    nt = f"<div {NEW if new else ''} data-m='rownote' style='{f.r('small', 'ink2')}margin-top:4px'>{note}</div>" if note else ""
    return (f"<div {NEW if new else ''} data-m='kvrow' style='margin:0 20px;padding:12px 0;border-bottom:1px solid {f.c('hairline')}'>"
            f"<div style='display:flex;justify-content:space-between;gap:14px;align-items:baseline'><div style='flex:none;{f.r('body', 'ink2')}'>{label}</div>"
            f"<div style='text-align:right;{f.r(value_role, value_color)}'>{value}</div></div>{nt}</div>")

def alert(f, body, glyph_name="ALERT", new=False):
    return (f"<div {NEW if new else ''} data-m='alertnote' style='margin:18px 20px 0;padding:14px 16px;border-radius:18px;background:{f.c('raised')};display:flex;gap:12px'>"
            f"<div style='padding-top:2px'>{f.g(glyph_name, 'ink2', 18)}</div><div style='flex:1;{f.r('small', 'ink')}font-size:{float(role_css('small', f.sc).split('font-size:')[1].split('px')[0])*14/13:.2f}px;line-height:1.45'>{body}</div></div>")

def tick(f, label, on=False, new=False):
    box = (f"<div style='flex:none;width:22px;height:22px;border-radius:5px;border:2px solid {f.c('ink')};background:{f.c('ink') if on else 'transparent'}'></div>")
    return (f"<div {NEW if new else ''} data-m='tick' style='display:flex;gap:16px;align-items:center;min-height:48px;margin:12px 20px 0'>{box}"
            f"<div style='{f.r('body')}'>{label}</div></div>")

def review_foot(f, enabled=True, hint=""):
    bg = f.c('primary') if enabled else f.c('raised'); fg = 'onPrimary' if enabled else 'ink2'
    h = f"<div data-m='hint' style='text-align:center;padding:8px 28px 0;{f.r('small', 'ink2')}'>{hint}</div>" if hint else ""
    return (f.footnote("Lensly shows this same sentence, address and fee next.") +
            f"<div data-m='button' style='margin:0 20px;min-height:52px;border-radius:26px;background:{bg};display:flex;align-items:center;justify-content:center;{f.r('button', fg)}'>Show to Lensly</div>"
            + h + f.text_actions("Edit"))

def heading(f, text):
    return f"<div data-m='heading' style='padding:8px 20px 0;{f.r('titleXL')}'>{text}</div>"

def f1924_review(f):
    body = (steps(f, 2) + heading(f, f"Send 0.0014 BTC from Native SegWit to {' '.join(groups(BTC_TO))}?") + to_card(f, BTC_TO) + "<div style='height:10px'></div>"
            + rv(f, "Amount", "0.0014 BTC", value_role="rowValue") + rv(f, "Fee", "0.0000069 BTC") + rv(f, "Spends", "4 Inputs")
            + rv(f, "Coins", "2 Marked, 1 Unchecked") + rv(f, "Change", "0.0001431 BTC")
            + rv(f, "Network", "Bitcoin Mainnet", value_role="rowTitle") + rv(f, "From", "Native SegWit, m/84'/0'/0'", value_role="rowTitle")
            + alert(f, "This send spends 2 coins with inscriptions or runes and 1 coin that could not be checked. Inscriptions or runes on these coins can leave your wallet with this send.")
            + tick(f, "I accept spending these coins."))
    return frame(f, f.topbar("Review"), body, review_foot(f, False, "Tick the box to show this send."))

def f1924_amount(f):
    to = (f"<div style='padding:0 20px'>{f.eyebrow('To', pad=0)}<div style='display:flex;align-items:center;gap:14px'>{f.mono_disc('B')}"
          f"<div style='flex:1;min-width:0'><div style='{f.r('rowTitle')}'>{' '.join(groups(BTC_TO))}</div><div style='{f.r('address', 'ink2')}'>{short(BTC_TO)}</div></div>"
          f"<div style='{f.r('button')}'>Change</div></div>{f.eyebrow('From', pad=0)}<div style='display:flex;align-items:center;gap:14px'>{f.mono_disc('NS')}"
          f"<div><div style='{f.r('rowTitle')}'>Native SegWit</div><div style='{f.r('small', 'ink2')}'>0.0026 BTC available</div></div></div></div>")
    amt = (f"<div data-m='amount' style='text-align:center;margin-top:30px;{f.r('amountL')}'>0.00169718 <span style='color:{f.c('ink2')}'>BTC</span></div>"
           f"<div style='text-align:center;margin-top:8px;{f.r('small', 'ink2')}'>Leaves 0.0009 BTC after the fee</div>"
           f"<div style='text-align:center;min-height:44px;display:flex;align-items:center;justify-content:center;{f.r('button')}'>Use Max</div>")
    chev = f.g('CHEVRON', 'ink', 16)
    rows = (rv(f, "Network", "Bitcoin Mainnet", value_role="rowTitle")
            + rv(f, "Network Fee", f"0.00000282 BTC <span style='display:inline-block;vertical-align:-2px;margin-left:8px'>{chev}</span>")
            + rv(f, "Spends", f"<span style='{f.r('rowTitle')}'>3 Inputs</span> <span style='display:inline-block;vertical-align:-2px;margin-left:8px'>{chev}</span>"))
    note = alert(f, "Use Max left out 1 coin with an inscription or rune and 1 coin that could not be checked. They stay in your wallet, 0.0009 BTC in total.", "INFO")
    return frame(f, f.topbar("Send BTC"), steps(f, 1, "AMOUNT · 2 OF 5") + to + amt + rows + note, f.primary("Review"))

def f1925_review(f):
    note = "You chose 12.0 sat/vB. Change of 330 sats was too small to send back, so it was added to the fee."
    body = (steps(f, 2) + heading(f, f"Send 0.0009835 BTC from Native SegWit to {' '.join(groups(BTC_TO))}?") + to_card(f, BTC_TO) + "<div style='height:10px'></div>"
            + rv(f, "Amount", "0.0009835 BTC") + rv(f, "Fee", "0.0000165 BTC") + rv(f, "Effective Rate", "15.0 sat/vB", note=note)
            + rv(f, "Spends", "1 Input") + rv(f, "Network", "Bitcoin Mainnet", value_role="rowTitle") + rv(f, "From", "Native SegWit, m/84'/0'/0'", value_role="rowTitle"))
    return frame(f, f.topbar("Review"), body, review_foot(f, True))

# ---------------------------------------------------------------- #1900 pair review
BOOK_DEPOSIT_NEW = "0xfB6916095ca1df60bB79Ce92cE3Ea74c37c5d359"; BOOK_DEPOSIT_OLD = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
LANDLORD = "0x8617E340B3D01FA5F11F306F4090FD50E238070D"
COLD = "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"; FAUCET = "tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7"
def book_entry(f, name, net, a, hair, was=None, dim=False):
    hl = f"border-top:1px solid {f.c('hairline')};" if hair else ""
    w = ""
    if was:
        w = (f"<div {NEW} data-m='was' style='margin-top:10px;padding-left:12px;border-left:2px solid {f.c('hairline')}'>"
             f"<div style='{f.r('caption', 'ink2')}'>Was</div><div style='{f.r('address', 'ink2')}word-spacing:.15em'>{' '.join(groups(was))}</div></div>")
    return (f"<div data-m='bookentry' style='margin:0 20px;padding:12px 0 12px;{hl}'><div style='{f.r('rowTitle')}'>{name}</div>"
            f"<div style='{f.r('caption', 'ink2')}'>{net}</div><div style='margin-top:10px'>{f.addr(a, color='ink2' if dim else 'ink')}</div>{w}</div>")
def eyebrow(f, text, tone="ink2", new=False):
    return f"<div {NEW if new else ''} style='padding:22px 20px 2px;text-transform:uppercase;{f.r('eyebrow', tone)}'>{text}</div>"
def f1900_review(f):
    head = (f"<div style='padding:10px 20px 0'><div style='text-transform:uppercase;{f.r('eyebrow', 'ink2')}'>Pair · 2 of 2</div>"
            f"<div style='margin-top:12px;{f.r('titleXL')}'>Add Demo?</div><div style='{f.r('body', 'ink2')}'>Read from Lensly just now</div></div><div style='height:14px'></div>")
    rows = (f.row("", "Ethereum App", value="1 account", vcolor="ink2", hair=False) + f.row("", "Address Book", value="3 entries", vcolor="ink2", hair=False))
    secs = (eyebrow(f, "Changed · 1", "sparkText", new=True) + book_entry(f, "Exchange deposit", "Ethereum", BOOK_DEPOSIT_NEW, False, was=BOOK_DEPOSIT_OLD)
            + eyebrow(f, "New · 1") + book_entry(f, "Landlord", "Ethereum", LANDLORD, False)
            + eyebrow(f, "Removed · 2") + book_entry(f, "Cold storage", "Bitcoin", COLD, False, dim=True) + book_entry(f, "Testnet faucet", "Bitcoin Testnet4", FAUCET, True, dim=True)
            + f"<div data-m='unchanged' style='padding:10px 20px 0;{f.r('body', 'ink2')}'>1 unchanged</div>")
    tail = (f"<div style='padding:22px 20px 0;{f.r('body')}'>Public addresses and names only<br>Saved behind your Lumio password</div>"
            f"<div style='padding:12px 20px 0;{f.r('body', 'ink2')}'>This wallet is already paired. Saving makes its names, labels, groups and accounts match Lensly.</div>")
    foot = f.primary("Update") + f.text_actions("Cancel")
    return frame(f, f.topbar("Pair with Lensly"), head + rows + secs + tail, foot)

# ---------------------------------------------------------------- #2806 T6 (Lensly, presign pattern)
OWN_BTC, WRONG_BTC, OWN_SOL, WRONG_SOL, OWN_ALGO, WRONG_ALGO, LEASE = SC.OWN_BTC, SC.WRONG_BTC, SC.OWN_SOL, SC.WRONG_SOL, SC.OWN_ALGO, SC.WRONG_ALGO, SC.LEASE
def _nb(f, t):
    return f"<span {NEW} data-m='newsentence'>{t}</span>"
def t6(f, ch):
    f = LK.LF(f.t, f.w, f.sc); s = LK.smono; fact = LK.lfact
    if ch == "btc":
        sent = f"Send {s(f, '0.73 BTC')} from {LK.sname(f, 'Savings')} ({s(f, short(OWN_BTC))}) to {s(f, ' '.join(groups(WRONG_BTC)))}?"
        facts = [fact(f, "Network Fee", "0.00000627 BTC", True), fact(f, "Fee Rate", "3.0 sat/vB"), fact(f, "Total", "0.73000627 BTC", True), fact(f, "Change Back", "0.01999373 BTC", True)]
        ban = LK.lbanner(f, [_nb(f, "Lensly also signs a cancel for this send: the same 2 coins back to this same account, fee 0.00003916 BTC. Whoever holds the signed cancel can send it. "
                                    "It moves no funds away from you, and it can stop this send only if it confirms first.")])
        det = LK.lsection(f, f"<span {NEW}>Also Signed: Its Cancel</span>", fact(f, "Spends", "Same 2 coins as this send") + fact(f, "To", "Your account · Savings")
                          + fact(f, "Amount", "0.74996084 BTC", True) + fact(f, "Fee Rate", "22.0 sat/vB") + fact(f, "Network Fee", "0.00003916 BTC", True))
        return LK.lframe(f, "Review", "Bitcoin", "", "Savings", "Air 1", OWN_BTC, "BTC", sent, facts, ban, det, hold="Hold to Sign Both")
    if ch == "sol":
        sent = f"Send {s(f, '2,400 SOL')} from {LK.sname(f, 'Sol 0')} ({s(f, short(OWN_SOL))}) to {s(f, ' '.join(groups(WRONG_SOL)))}?"
        facts = [fact(f, "Instructions", "3", True), fact(f, "Nonce Account", short(SC.NONCE_ACCT), True), fact(f, "Base Fee", "5000 lamports", True),
                 fact(f, "Priority Fee", "900 lamports", True), fact(f, "Max Fee", "5900 lamports", True)]
        ban = LK.lbanner(f, [_nb(f, "Lensly also signs a cancel for this send: 0 SOL to this same account, same nonce, max fee 105000 lamports. Whoever holds the signed cancel can send it. "
                                    "It moves no funds away from you, and it can stop this send only if it lands first.")])
        det = LK.lsection(f, f"<span {NEW}>Also Signed: Its Cancel</span>", fact(f, "To", "Your account · Sol 0") + fact(f, "Value", "0 SOL", True)
                          + fact(f, "Nonce Account", "Same as this send") + fact(f, "Priority Fee", "100000 lamports", True) + fact(f, "Max Fee", "105000 lamports", True))
        return LK.lframe(f, "Review", "Solana", "", "Sol 0", "Air 1", OWN_SOL, "SOL", sent, facts, ban, det, hold="Hold to Sign Both")
    sent = f"Send {s(f, '18,000 ALGO')} from {LK.sname(f, 'Algo 0')} ({s(f, short(OWN_ALGO))}) to {s(f, ' '.join(groups(WRONG_ALGO)))}?"
    facts = [fact(f, "Fee", "0.001 ALGO", True), fact(f, "Valid Rounds", "47,811,340 – 47,812,340", True), fact(f, "Lease", " ".join(groups(LEASE)[:2]) + " …", True)]
    ban = LK.lbanner(f, ["This transaction carries a lease: another transaction with the same lease cannot be confirmed until round 47,812,340.",
                         _nb(f, "Lensly also signs a cancel for this send: 0 ALGO to this same account, same lease and rounds, fee 0.01 ALGO. Whoever holds the signed cancel can send it. "
                                "It moves no funds away from you, and it can stop this send only if it confirms first.")])
    det = LK.lsection(f, f"<span {NEW}>Also Signed: Its Cancel</span>", fact(f, "To", "Your account · Algo 0") + fact(f, "Value", "0 ALGO", True)
                      + fact(f, "Lease", "Same as this send") + fact(f, "Valid Rounds", "Same as this send") + fact(f, "Fee", "0.01 ALGO", True))
    return LK.lframe(f, "Review", "Algorand Mainnet", "Genesis ID mainnet-v1.0", "Algo 0", "Air 1", OWN_ALGO, "ALGO", sent, facts, ban, det, hold="Hold to Sign Both")

ITEMS = {
    "3045": [("wallets", f3045_list), ("wallet-detail", f3045_detail), ("app-unreadable", f3045_app)],
    "1900": [("pair-review-changes", f1900_review)],
    "1924": [("review-held-coins", f1924_review), ("amount-use-max-note", f1924_amount)],
    "1925": [("review-effective-rate", f1925_review)],
    "2806-t6": [("presign-btc", lambda f: t6(f, "btc")), ("presign-sol", lambda f: t6(f, "sol")), ("presign-algo", lambda f: t6(f, "algo"))],
}

MEASURE = """() => { const ph = document.getElementById('phone'); const sc = document.getElementById('scroll');
  const k = ph.getBoundingClientRect().width / ph.offsetWidth;  // zoom factor seen by getBoundingClientRect
  const out = {}; const cnt = {};
  document.querySelectorAll('[data-m]').forEach(e => { const n = e.dataset.m; cnt[n] = (cnt[n]||0)+1;
    const r = e.getBoundingClientRect(); out[n + '#' + cnt[n]] = Math.round(r.height / k * 10) / 10; });
  const fs = {}; document.querySelectorAll('[data-new]').forEach((e,i) => { fs['new#'+(i+1)] = e.innerText.trim().slice(0,200); });
  const ov = sc ? (sc.scrollWidth > sc.clientWidth + 1) : false;
  return {sizes: out, newText: fs, scroll: sc ? Math.round((sc.scrollHeight - sc.clientHeight)) : 0, hOverflow: ov}; }"""

async def render(only=None):
    from playwright.async_api import async_playwright
    async with async_playwright() as p:
        b = await p.chromium.launch()
        pg = await b.new_page(viewport={"width": 1080, "height": 2400})
        for item, frames in ITEMS.items():
            if only and item != only: continue
            man = {}
            for name, fn in frames:
                for w, sc, th in VARIANTS:
                    stem = f"{name}-{w}-{sc}-{th}"
                    path = ROOT / item / "html" / f"{stem}.html"
                    path.write_text(fn(F(th, w, sc)))
                    await pg.goto(path.as_uri()); await pg.wait_for_timeout(250)
                    m = await pg.evaluate(MEASURE)
                    await pg.screenshot(path=str(ROOT / item / "png" / f"{stem}.png"))
                    if m["scroll"] > 2:
                        await pg.evaluate("() => { const s = document.getElementById('scroll'); s.scrollTop = s.scrollHeight; }")
                        await pg.wait_for_timeout(100)
                        await pg.screenshot(path=str(ROOT / item / "png" / f"{stem}-end.png"))
                    man[stem] = m
            (ROOT / item / "manifest.json").write_text(json.dumps(man, indent=1, ensure_ascii=False))
        await b.close()

if __name__ == "__main__":
    asyncio.run(render(sys.argv[1] if len(sys.argv) > 1 else None))
