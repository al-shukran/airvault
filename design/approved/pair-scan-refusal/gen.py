#!/usr/bin/env python3
"""Writes each frame of design-1901 as HTML (real fonts, app tokens) and renders PNGs with Playwright. Usage: python3 gen.py"""
import os, asyncio
from playwright.async_api import async_playwright
D = os.path.dirname(os.path.abspath(__file__))
TXT = "This code has the same wallet ID as Family Wallet, but different keys. Lumio did not update the wallet. If this is your Lensly, remove the wallet in Lumio and pair again."
PAL = {
 'dark':  dict(bg='#151317', sheet='#1F1C22', raised='#2A262E', hair='#36313B', ink='#F5EFE4', ink2='#ABA3AE', ink3='#8A828D', primary='#FBF6EC', onprimary='#2B2530', rose='#FF8A80'),
 'light': dict(bg='#FBF6EC', sheet='#FFFDF8', raised='#F2ECE0', hair='#E6DDCC', ink='#2B2530', ink2='#665E6B', ink3='#8E8692', primary='#2B2530', onprimary='#FBF6EC', rose='#B3261E'),
}
PAPER = '#FBF6EC'; EDGE = '#0B0A0D'; CENTRE = '#2A262E'
def css(t, fs):
    p = PAL[t]
    # sp sizes scale with font scale fs; dp sizes do not. Archivo width 114 heading / 92 body (tokens ClearAirType), JetBrains Mono 12/17 Medium (time).
    return f"""
@font-face{{font-family:Archivo;src:url(../fonts/archivo_variable.ttf);font-weight:100 900;font-stretch:62% 125%}}
@font-face{{font-family:JB;src:url(../fonts/jetbrains_mono_variable.ttf);font-weight:100 800}}
*{{box-sizing:border-box;margin:0}}
body{{width:360px;min-height:740px;background:{p['bg']};color:{p['ink']};font-family:Archivo;font-stretch:92%;position:relative;display:flex;flex-direction:column}}
.bar{{display:flex;align-items:center;gap:16px;padding:8px 16px;min-height:56px}}
.h{{font-stretch:114%;font-weight:700;font-size:{20*fs}px;line-height:{26*fs}px;flex:1}}
.step{{display:flex;gap:12px;padding:0 16px;margin-top:12px;font-size:{15*fs}px;line-height:{20*fs}px}}
.n{{flex:none;width:24px;height:24px;border-radius:12px;border:2px solid {p['ink3']};color:{p['ink2']};font-weight:600;font-size:{12*fs}px;display:flex;align-items:center;justify-content:center}}
.main{{padding:0 16px;margin-top:5px}}
.cam{{position:relative;border-radius:26px;overflow:hidden;background:radial-gradient(ellipse 120% 90% at 50% 40%,{CENTRE} 0,{EDGE} 70%)}}
.cam .scrim{{position:absolute;left:0;right:0;bottom:0;height:96px;background:linear-gradient(to bottom,rgba(11,10,13,0),rgba(11,10,13,.8) 50%)}}
.br{{position:absolute;left:62px;right:62px;border:0}}
.br i{{position:absolute;width:34px;height:34px;border:3px solid rgba(251,246,236,.9)}}
.tl{{left:0;top:0;border-right:0!important;border-bottom:0!important;border-top-left-radius:12px}}
.tr{{right:0;top:0;border-left:0!important;border-bottom:0!important;border-top-right-radius:12px}}
.bl{{left:0;bottom:0;border-right:0!important;border-top:0!important;border-bottom-left-radius:12px}}
.brr{{right:0;bottom:0;border-left:0!important;border-top:0!important;border-bottom-right-radius:12px}}
.cap{{position:absolute;left:0;right:0;bottom:30px;text-align:center;color:{PAPER};font-family:JB;font-weight:500;font-size:{12*fs}px;line-height:{17*fs}px}}
.segs{{position:absolute;left:24px;right:24px;bottom:20px;height:4px;display:flex;gap:3px}}
.segs b{{flex:1;border-radius:2px;background:rgba(251,246,236,.2)}}
.small{{font-size:{13*fs}px;line-height:{18*fs}px;color:{p['ink2']}}}
.foot{{margin-top:auto;padding:12px 16px 14px;text-align:center;font-stretch:114%;font-weight:600;font-size:{15.5*fs}px;line-height:{20*fs}px}}
.card{{display:flex;gap:12px;align-items:flex-start;background:{p['sheet']};border:1px solid {p['hair']};border-radius:16px;padding:14px}}
.card .t{{font-size:{13*fs}px;line-height:{18*fs}px;color:{p['ink']}}}
.btn{{display:flex;align-items:center;justify-content:center;min-height:48px;padding:0 24px;border-radius:999px;background:{p['primary']};color:{p['onprimary']};font-stretch:114%;font-weight:600;font-size:{15.5*fs}px;line-height:{20*fs}px}}
.panel{{border-radius:26px;min-height:300px;background:{p['sheet']};border:1px solid {p['hair']};padding:24px 20px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:16px;text-align:center}}
.panel .t{{font-size:{15*fs}px;line-height:{20*fs}px;color:{p['ink']}}}
"""
def glyph(t):
    c = PAL[t]['rose']
    return f'<svg width="20" height="20" viewBox="0 0 20 20" style="flex:none;margin-top:{(18*1-20)/2 if False else 0}px"><circle cx="10" cy="10" r="9" fill="none" stroke="{c}" stroke-width="1.8"/><path d="M10 5.5v5.5M10 13.2v1.4" stroke="{c}" stroke-width="1.8" stroke-linecap="round"/></svg>'
SEGS = '<div class="segs">' + '<b></b>'*20 + '</div>'
def brackets(h):
    return f'<div class="br" style="top:46px;height:{h}px"><i class="tl"></i><i class="tr"></i><i class="bl"></i><i class="brr"></i></div>'
def cam(caption, h=300, bh=192):
    cap = f'<div class="cap">{caption}</div>' if caption else ''
    return f'<div class="cam" style="height:{h}px"><div class="scrim"></div>{brackets(bh)}{cap}{SEGS}</div>'
def page(t, fs, body):
    return f'<!doctype html><meta charset=utf-8><style>{css(t,fs)}</style><body><div class="bar"><svg width="24" height="24" viewBox="0 0 24 24"><path d="M20 12H5M11 5l-7 7 7 7" fill="none" stroke="{PAL[t]["ink"]}" stroke-width="2"/></svg><div class="h">Pair with Lensly</div><svg width="24" height="24" viewBox="0 0 24 24"><rect x="5" y="10" width="14" height="10" rx="3" fill="none" stroke="{PAL[t]["ink"]}" stroke-width="2"/><path d="M8 10V8a4 4 0 018 0v2" fill="none" stroke="{PAL[t]["ink"]}" stroke-width="2"/></svg></div><div class="step"><div class="n">1</div><div>On Lensly, open Pair and choose the wallet to share.</div></div><div class="step"><div class="n">2</div><div>Hold Lensly\'s code inside the frame.</div></div><div class="main" style="margin-top:12px">{body}</div><div class="foot">Where Is Pair on Lensly?</div></body>'
PUB = '<div class="small" style="margin-top:12px">Lumio reads public addresses only. Your keys stay on Lensly.</div>'
def lines(fs): return 4  # at 100%; at large the wrap is computed by the browser
def frame(opt, t, fs):
    g = glyph(t)
    if opt == 'before':
        return page(t, fs, cam('This code has the same wallet ID as Family…') + PUB)
    if opt == 'A':   # caption card below the viewfinder
        return page(t, fs, cam('') + f'<div class="card" style="margin-top:12px">{g}<div class="t">{TXT}</div></div>' + PUB.replace('margin-top:12px','margin-top:12px'))
    if opt == 'B':   # message panel replaces the viewfinder
        return page(t, fs, f'<div class="panel">{g.replace("20","28")}<div class="t">{TXT}</div><div class="btn">Scan Again</div></div>' + PUB)
    if opt == 'C':   # camera grows, brackets stay clear of the caption
        cap = f'<div style="position:relative;padding:0 16px;margin-top:15px;margin-bottom:30px;text-align:center;color:{PAPER};font-family:JB;font-weight:500;font-size:{12*fs}px;line-height:{17*fs}px">{TXT}</div>'
        return page(t, fs, f'<div class="cam" style="padding-top:46px"><div class="scrim" style="height:50%"></div><div style="position:relative;height:192px">{brackets(192).replace("top:46px;","top:0;")}</div>{cap}{SEGS}</div>' + PUB)
async def main():
    jobs = [(o, t, fs) for o in ['before','A','B','C'] for t in ['dark','light'] for fs in [1.0, 2.0]]
    async with async_playwright() as p:
        b = await p.chromium.launch()
        for o, t, fs in jobs:
            n = f"{o}-{t}-{'large' if fs>1 else 'normal'}"
            path = f"{D}/html/{n}.html"
            open(path, 'w').write(frame(o, t, fs))
            pg = await b.new_page(viewport={'width':360,'height':740}, device_scale_factor=1.75)
            await pg.goto('file://'+path); await pg.wait_for_timeout(300)
            await pg.screenshot(path=f"{D}/png/{n}.png", full_page=True)
            await pg.close()
        await b.close()
asyncio.run(main())
