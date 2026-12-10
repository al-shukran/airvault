"""Round-2 mockups for #2762 (Token Approvals) and #2764 (Pending Send). Python -> HTML -> Playwright PNG (global Design rule H).

Run: python3 tools/gen.py   (writes png/<frame>-<width>-<scale>-<theme>[-end].png and the live .html beside each)
"""
import json, pathlib, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from kit2 import PAL, sp, role_css, FONT_FACES, glyph, LOGO, esc, groups, short, OUT, TONE, BACKDROP

PNG = OUT / "png"
PNG.mkdir(parents=True, exist_ok=True)

class F:
    """One frame's theme, width (dp) and font scale."""
    def __init__(s, theme, width, scale):
        s.t, s.w, s.sc = theme, width, scale
        s.p = PAL[theme]
    def c(s, k):
        return s.p.get(k, k)
    def r(s, role, color="ink", extra=""):
        return f"{role_css(role, s.sc)}color:{s.c(color)};{extra}"
    def g(s, name, color="ink", size=24, stroke=1.6, extra=""):
        return glyph(name, s.c(color), size, stroke, extra)

    # ---- chrome ----
    def topbar(s, title="", back="BACK", lock=True, index=None):
        left = f"<div style='width:44px;height:44px;display:flex;align-items:center;justify-content:center'>{s.g(back, size=22)}</div>" if back else "<div style='width:8px'></div>"
        idx = f"<span style='margin-left:10px;{s.r('index', 'ink2')}'>{index}</span>" if index else ""
        right = f"<div style='width:44px;height:44px;display:flex;align-items:center;justify-content:center'>{s.g('LOCK', size=22)}</div>" if lock else ""
        return (f"<div data-m='topbar' style='flex:none;display:flex;align-items:center;min-height:52px;padding:0 8px'>{left}"
                f"<div style='flex:1;min-width:0;padding-left:6px;display:flex;align-items:baseline;{s.r('topBar')}'><span>{title}</span>{idx}</div>{right}</div>")
    def eyebrow(s, text, right="", top=18, bottom=6, pad=20):
        rt = f"<span style='{s.r('label', 'ink2')}text-transform:none;letter-spacing:0'>{right}</span>" if right else ""
        return (f"<div style='display:flex;justify-content:space-between;align-items:baseline;gap:12px;padding:{top}px {pad}px {bottom}px;'>"
                f"<span style='text-transform:uppercase;{s.r('eyebrow', 'ink2')}'>{text}</span>{rt}</div>")
    def disc(s, inner, size=36, bg="raised", extra=""):
        return (f"<div style='flex:none;position:relative;width:{size}px;height:{size}px;border-radius:50%;background:{s.c(bg)};display:flex;"
                f"align-items:center;justify-content:center;{extra}'>{inner}</div>")
    def logo(s, key, slot=21):
        url, share, rnd = LOGO[key]
        tone = TONE.get(key)
        if (tone == "DARK" and s.t == "dark") or (tone == "PALE" and s.t == "light"):
            z = slot * 0.7
            return (f"<div style='width:{slot}px;height:{slot}px;border-radius:50%;background:{BACKDROP[tone]};display:flex;align-items:center;justify-content:center'>"
                    f"<img src='{url}' style='width:{z:.2f}px;height:{z:.2f}px;display:block'></div>")
        z = slot * share
        return f"<img src='{url}' style='width:{z:.2f}px;height:{z:.2f}px;{'border-radius:50%;' if rnd else ''}display:block'>"
    def token_disc(s, sym, network=None):
        badge = ""
        if network:
            badge = (f"<div style='position:absolute;right:-4px;bottom:-4px;width:19px;height:19px;border-radius:50%;background:{s.c('background')};"
                     f"display:flex;align-items:center;justify-content:center'><div style='width:16px;height:16px;border-radius:50%;background:{s.c('raised')};"
                     f"display:flex;align-items:center;justify-content:center'>{s.logo(network, 12.5)}</div></div>")
        return s.disc(s.logo(sym) + badge)
    def mono_disc(s, letters):
        return s.disc(f"<span style='{s.r('label')}font-variation-settings:\"wght\" 700,\"wdth\" 114;font-weight:700'>{letters}</span>")
    def hair(s, left=68):
        return f"<div style='height:1px;background:{s.c('hairline')};margin:0 20px 0 {left}px'></div>"

    # ---- text ----
    def text(s, t, role="body", color="ink2", pad="0 20px", align="left", extra=""):
        return f"<div style='padding:{pad};text-align:{align};{s.r(role, color)}{extra}'>{t}</div>"
    def mono(s, t, role="address", color="ink2"):
        return f"<span style='{s.r(role, color)}white-space:nowrap'>{t}</span>"
    def mono_wrap(s, a, role="addrSmall", color="ink2"):
        """An address in groups of four in the mono face, wrapping only between groups."""
        gs = " ".join(f"<span style='white-space:nowrap'>{g}</span>" for g in groups(a))
        return f"<span style='{s.r(role, color)}'>{gs}</span>"
    def addr(s, a, role="address", alt=True, color="ink"):
        gs = groups(a)
        out = []
        for i, gp in enumerate(gs):
            col = s.c(color) if (not alt or i % 2 == 0) else s.c("ink2")
            out.append(f"<span style='color:{col};white-space:nowrap'>{gp}</span>")
        return f"<span style='{role_css(role, s.sc)}word-spacing:0.15em'>{' '.join(out)}</span>"

    # ---- rows ----
    def row(s, left, title, desc="", value="", vsub="", chevron=False, hair=True, title_color="ink", tag="", min_h=62, vcolor="ink", index="", top_align=False):
        d = f"<div style='{s.r('caption', 'ink2')}margin-top:1px'>{desc}</div>" if desc else ""
        tg = (f"<span style='margin-left:6px;border:1px solid {s.c('sparkText')};border-radius:6px;padding:0 6px;{s.r('tag', 'sparkText')}'>{tag}</span>") if tag else ""
        ix = f"<span style='margin-left:6px;{s.r('index', 'ink2')}'>{index}</span>" if index else ""
        val = ""
        if value:
            val = (f"<div style='flex:none;text-align:right;padding-left:12px;max-width:52%'><div style='{s.r('rowValue', vcolor)}'>{value}</div>"
                   + (f"<div style='{s.r('caption', 'ink2')}margin-top:1px'>{vsub}</div>" if vsub else "") + "</div>")
        ch = f"<div style='flex:none;margin-left:10px'>{s.g('CHEVRON', 'ink3', 16)}</div>" if chevron else ""
        lft = f"<div style='flex:none;margin-right:12px;{'align-self:flex-start;margin-top:2px' if top_align else ''}'>{left}</div>" if left else ""
        line = f"<div style='position:absolute;left:{68 if left else 20}px;right:20px;bottom:0;height:1px;background:{s.c('hairline')}'></div>" if hair else ""
        return (f"<div data-m='row-{min_h}' style='position:relative;display:flex;align-items:center;min-height:{min_h}px;padding:10px 20px;box-sizing:border-box'>{lft}"
                f"<div style='flex:1;min-width:0'><div style='display:flex;align-items:center;flex-wrap:wrap;{s.r('rowTitle', title_color)}'><span>{title}</span>{ix}{tg}</div>{d}</div>"
                f"{val}{ch}{line}</div>")
    def kv(s, label, value, sub="", hair=True, vrole="rowValue", vcolor="ink"):
        sb = f"<div style='{s.r('caption', 'ink2')}text-align:right;margin-top:1px'>{sub}</div>" if sub else ""
        hb = f"border-bottom:1px solid {s.c('hairline')};" if hair else ""
        return (f"<div data-m='kv' style='display:flex;align-items:flex-start;justify-content:space-between;gap:14px;margin:0 20px;padding:12px 0;{hb}'>"
                f"<div style='flex:none;{s.r('body', 'ink2')}'>{label}</div><div style='min-width:0;text-align:right'><div style='{s.r(vrole, vcolor)}'>{value}</div>{sb}</div></div>")

    # ---- boxes ----
    def note(s, body, glyph_name="INFO", tone="ink2", title="", action=""):
        tt = f"<div style='{s.r('rowTitle', 'ink')}margin-bottom:3px'>{title}</div>" if title else ""
        ac = f"<div style='margin-top:8px;{s.r('button', 'ink')}'>{action}</div>" if action else ""
        return (f"<div data-m='note' style='margin:14px 20px 0;padding:13px 14px;border-radius:14px;background:{s.c('raised')};display:flex;gap:10px'>"
                f"<div style='padding-top:1px'>{s.g(glyph_name, tone, 18)}</div><div style='flex:1;min-width:0'>{tt}<div style='{s.r('body', 'ink')}'>{body}</div>{ac}</div></div>")
    def link_card(s, title, desc, top=14):
        return (f"<div data-m='link-card' style='margin:{top}px 20px 0;padding:14px 16px 14px 18px;border-radius:20px;background:{s.c('raised')};display:flex;align-items:center;gap:12px'>"
                f"<div style='flex:1;min-width:0'><div style='{s.r('rowTitle')}'>{title}</div><div style='{s.r('caption', 'ink2')}margin-top:2px'>{desc}</div></div>"
                f"{s.g('CHEVRON', 'ink2', 16)}</div>")
    def boxed(s, inner, border="hairline", top=14, bw=1):
        return f"<div data-m='card' style='margin:{top}px 20px 0;border:{bw}px solid {s.c(border)};border-radius:20px;background:{s.c('sheet')};padding:14px 16px 16px'>{inner}</div>"

    # ---- buttons ----
    def primary(s, t):
        return (f"<div data-m='button' style='margin:0 20px;min-height:52px;border-radius:26px;background:{s.c('primary')};display:flex;align-items:center;justify-content:center;"
                f"padding:8px 24px;box-sizing:border-box;text-align:center;{s.r('button', 'onPrimary')}'>{t}</div>")
    def text_actions(s, *labels):
        items = "".join(f"<div style='min-height:48px;display:flex;align-items:center;padding:0 14px;{s.r('button')}'>{l}</div>" for l in labels)
        return f"<div style='display:flex;justify-content:center;flex-wrap:wrap;column-gap:18px;margin-top:2px'>{items}</div>"
    def footnote(s, t):
        return f"<div style='padding:0 28px 10px;text-align:center;{s.r('small', 'ink2')}'>{t}</div>"

    # ---- timeline (ClearAirTimeline.kt) ----
    def mark(s, state, tone=None):
        """Outcome colour rule (round 4): tone gain = an outcome the user wanted, rose = the opposite, None = neutral."""
        if state == "done":
            return (f"<div style='width:22px;height:22px;border-radius:50%;background:{s.c(tone or 'ink')};display:flex;align-items:center;justify-content:center'>"
                    f"{s.g('CHECK', 'background', 13, 2.6)}</div>")
        if state == "now":
            return (f"<div style='width:22px;height:22px;position:relative'><div style='position:absolute;left:1px;top:1px;width:20px;height:20px;transform:rotate(45deg);"
                    f"background:color-mix(in srgb,{s.c('spark')} 22%,transparent)'></div><div style='position:absolute;left:6px;top:6px;width:10px;height:10px;"
                    f"transform:rotate(45deg);background:{s.c('spark')}'></div></div>")
        if state == "off":
            return (f"<div style='width:22px;height:22px;box-sizing:border-box;border-radius:50%;border:1.5px solid {s.c(tone or 'ink3')};display:flex;align-items:center;"
                    f"justify-content:center'>{s.g('CLOSE', tone or 'ink3', 11, 2.4)}</div>")
        return f"<div style='width:22px;height:22px;box-sizing:border-box;border-radius:50%;border:1.5px solid {s.c('ink3')}'></div>"
    def timeline(s, steps, top=14):
        """steps: (state, title, detail_html, right_text, right_color)."""
        out = []
        for i, (state, title, detail, right, rcol, *mt) in enumerate(steps):
            mtone = mt[0] if mt else None
            last = i == len(steps) - 1
            line = "" if last else (f"<div style='position:absolute;left:10.25px;top:38px;bottom:-10px;width:1.5px;"
                                    f"background:{s.c('ink') if state == 'done' else s.c('hairline')}'></div>")
            rt = f"<div style='flex:none;padding-left:14px;padding-top:3px;{s.r('time', rcol)}'>{right}</div>" if right else ""
            tcol = "ink2" if state == "todo" else "ink"
            out.append(f"<div data-m='step' style='position:relative;display:flex;min-height:61px;padding:12px 0;box-sizing:border-box'>{line}"
                       f"<div style='flex:none;padding-top:2px'>{s.mark(state, mtone)}</div><div style='width:14px;flex:none'></div>"
                       f"<div style='flex:1;min-width:0;padding-top:2.5px'><div style='{s.r('rowTitle', tcol)}'>{title}</div>"
                       f"<div style='{s.r('caption', 'ink2')}margin-top:3.5px'>{detail}</div></div>{rt}</div>")
        return (f"<div style='margin:{top}px 20px 0;border:1px solid {s.c('hairline')};border-radius:20px;background:{s.c('sheet')};padding:4px 16px 6px'>"
                + "".join(out) + "</div>")

    # ---- tab bar (Settings golden) ----
    def tabbar(s, active="Settings"):
        tabs = [("HOME", "Home"), ("ACCOUNTS", "Accounts"), ("PORTFOLIO", "Portfolio"), ("EXPLORE", "Explore"), ("SETTINGS", "Settings")]
        items = []
        for g, label in tabs:
            on = label == active
            dot = (f"<div style='position:absolute;top:-8px;left:50%;margin-left:-4px;width:8px;height:8px;transform:rotate(45deg);background:{s.c('spark')}'></div>") if on else ""
            items.append(f"<div style='flex:1;display:flex;flex-direction:column;align-items:center;gap:4px;position:relative'>{dot}{s.g(g, 'ink' if on else 'ink2', 24)}"
                         f"<div style='{s.r('label' if on else 'small', 'ink' if on else 'ink2')}'>{label}</div></div>")
        return f"<div style='flex:none;border-top:1px solid {s.c('hairline')};padding:18px 0 14px;display:flex;background:{s.c('background')}'>{''.join(items)}</div>"


SB_SVG = "<g fill='currentColor'><rect x='0' y='8' width='3' height='4' rx='1'/><rect x='4.5' y='5.5' width='3' height='6.5' rx='1'/><rect x='9' y='3' width='3' height='9' rx='1'/><rect x='13.5' y='0.5' width='3' height='11.5' rx='1'/><path d='M27 11.5l-2.4-2.6a3.4 3.4 0 0 1 4.8 0zM22.6 6.8a6.3 6.3 0 0 1 8.8 0l-1.3 1.4a4.4 4.4 0 0 0-6.2 0zM20.4 4.5a9.4 9.4 0 0 1 13.2 0l-1.3 1.4a7.5 7.5 0 0 0-10.6 0z'/><rect x='38' y='1' width='13' height='10' rx='2.5' fill='none' stroke='currentColor' stroke-width='1.2'/><rect x='39.8' y='2.8' width='8.4' height='6.4' rx='1.2'/><rect x='51.8' y='4' width='1.6' height='4' rx='.8'/></g>"

def status_bar(f):
    """Clear Air status bar (design/system/2026-11-21-lumio-clear-air-part-1.html, .sb and #sbi)."""
    return (f"<div style='flex:none;display:flex;justify-content:space-between;align-items:center;height:40px;padding:8px 30px 0;"
            f"font-family:JBMono,monospace;font-weight:600;font-size:13px;letter-spacing:-.02em;color:{f.c('ink')};position:relative;z-index:2'>"
            f"<span>9:41</span><svg viewBox='0 0 54 12' width='54' height='12'>{SB_SVG}</svg></div>")


def frame(f, top, body, foot="", tab=""):
    zoom = 1080 / f.w
    h = 2400 / zoom
    ft = f"<div style='flex:none;padding:10px 0 6px;background:{f.c('background')}'>{foot}</div>" if foot else ""
    return (f"<!doctype html><html><head><meta charset='utf-8'><style>{FONT_FACES} html,body{{margin:0;background:{f.c('background')}}} *{{box-sizing:border-box}}"
            f" #scroll::-webkit-scrollbar{{display:none}}</style></head><body>"
            f"<div id='phone' style='zoom:{zoom};width:{f.w}px;height:{h}px;position:relative;overflow:hidden;display:flex;flex-direction:column;background:{f.c('background')};color:{f.c('ink')}'>"
            f"{status_bar(f)}{top}<div id='scroll' style='flex:1;overflow-y:auto;scrollbar-width:none'>{body}<div style='height:20px'></div></div>{ft}{tab}</div></body></html>")
