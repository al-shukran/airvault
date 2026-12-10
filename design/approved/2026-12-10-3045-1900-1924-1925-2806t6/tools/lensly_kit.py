"""Lensly review screen as HTML for the round-3 cancel mockups.

Sources: palette shared/src/main/java/app/lensly/ui/theme/LumenColors.kt (DayPalette, NightPalette, Day*/Night* surfaces);
type LumenType.kt:62-78 (titleLarge 22/28, bodyMedium 14/20, bodyLarge 16/24, labelSmall 11/14); spacing Tokens.kt:9-15 (4, 8, 12, 16, 24);
review blocks app/src/main/java/app/lensly/ui/sign/ReviewBlocks.kt:95-200 (header, chip, summary), :355-400 (RiskBanner, 12% fill, 50% edge,
shapes.medium 16 dp), HoldToSign.kt:80 (56 dp), ReviewRead.kt:69 (read hint).
"""
import pathlib, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from kit2 import ROLES, role_css, FONT_FACES, glyph, LOGO, groups, esc
from kit_ui import F

ROLES.update({
    "L_title": (22, 28, -0.0136, "head", 700), "L_sentence": (22, 28, -0.0136, "head", 400), "L_sentMono": (22, 28, 0, "mono", 400),
    "L_body": (14, 20, 0, "body", 400), "L_bodyL": (16, 24, 0, "body", 400), "L_bodyLB": (16, 24, 0, "body", 700),
    "L_label": (11, 14, 0.018, "body", 600), "L_mono": (14, 20, 0, "mono", 400),
})

LPAL = {
    "light": dict(background="#FBF6EC", ink="#2B2530", ink2="#5D626E", hairline="#E2DDD2", raised="#ECE8DF", warning="#9C4C00",
                  positive="#107144", info="#2A56A8", edge="#8A8478", sheet="#FFFFFF"),
    "dark": dict(background="#0A0C10", ink="#F2F4F7", ink2="#9AA4B2", hairline="#262C36", raised="#202631", warning="#FF8A4C",
                 positive="#4CD69B", info="#8DBBFF", edge="#66727F", sheet="#181D24"),
}

class LF(F):
    """A Lensly frame: same sizes and font scale as F, Lumen palette."""
    def __init__(s, theme, width, scale):
        super().__init__(theme, width, scale)
        s.p = LPAL[theme]

def lfact(f, label, value, mono=False, sub=""):
    sb = f"<div style='{f.r('L_body', 'ink2')}text-align:right'>{sub}</div>" if sub else ""
    return (f"<div data-m='lfact' style='display:flex;justify-content:space-between;align-items:flex-start;gap:12px;padding:4px 0'>"
            f"<div style='flex:none;{f.r('L_body', 'ink2')}'>{label}</div><div style='min-width:0;text-align:right'>"
            f"<div style='{f.r('L_mono' if mono else 'L_body', 'ink')}'>{value}</div>{sb}</div></div>")

def laddr(f, a, logo):
    gs = " ".join(f"<span style='white-space:nowrap'>{g}</span>" for g in groups(a))
    return (f"<div style='display:flex;align-items:center;gap:8px;padding:2px 0'>"
            f"<div style='flex:none;width:16px'>{f.logo(logo, 16)}</div>"
            f"<div style='flex:1;min-width:0;{f.r('L_mono', 'ink')}word-spacing:0.15em'>{gs}</div>"
            f"<div style='flex:none;padding:0 6px'>{f.g('COPY', 'ink2', 22, 1.5)}</div></div>")

def lchip(f, text, tone):
    return (f"<span style='display:inline-block;border:1px solid {f.c(tone)};border-radius:99px;padding:5px 12px;{f.r('L_label', tone)}'>{text}</span>")

def lbanner(f, items, title=None, tone="warning"):
    n = len(items)
    t = title or (f"{n} Warning — Review before Signing" if n == 1 else f"{n} Warnings — Review before Signing")
    tri = (f"<svg width='20' height='20' viewBox='0 0 24 24' style='flex:none'><path d='M12 2 1 21h22L12 2z' fill='{f.c(tone)}'/>"
           f"<rect x='11' y='9' width='2' height='6' fill='{f.c('background')}'/><rect x='11' y='17' width='2' height='2' fill='{f.c('background')}'/></svg>")
    rows = "".join(f"<div style='{f.r('L_body', 'ink')}'>{i}</div>" for i in items)
    return (f"<div data-m='lbanner' style='margin-top:16px;border-radius:16px;padding:12px;display:flex;flex-direction:column;gap:12px;"
            f"background:color-mix(in srgb,{f.c(tone)} 12%,{f.c('background')});border:1px solid color-mix(in srgb,{f.c(tone)} 50%,transparent)'>"
            f"<div style='display:flex;align-items:center;gap:8px'>{tri}<div style='{f.r('L_bodyLB', 'ink')}'>{t}</div></div>{rows}</div>")

def lsection(f, title, inner):
    return (f"<div style='margin-top:24px'><div style='padding:8px 0;{f.r('L_bodyLB', 'ink')}border-bottom:1px solid {f.c('hairline')}'>{title}</div>"
            f"<div style='padding-top:6px'>{inner}</div></div>")

def lframe(f, kind, network, detail, account, wallet, own_addr, logo, sentence, facts, banner, details, hold="Hold to Sign"):
    zoom = 1080 / f.w
    h = 2400 / zoom
    head = (f"<div style='display:flex;align-items:center;justify-content:space-between;padding:12px 0 6px'>"
            f"<div style='{f.r('L_title', 'ink')}'>{kind}</div>{f.g('LOCK', 'ink', 22)}</div>")
    net = (f"<div style='display:flex;align-items:center;gap:8px;flex-wrap:wrap'><div style='{f.r('L_title', 'ink')}'>{network}</div></div>"
           + (f"<div style='{f.r('L_body', 'ink2')}'>{detail}</div>" if detail else ""))
    who = (f"<div style='height:12px'></div>{lfact(f, 'Account', account)}{lfact(f, 'Wallet', wallet)}"
           f"<div style='height:4px'></div><div style='{f.r('L_body', 'ink2')}'>Address</div>{laddr(f, own_addr, logo)}")
    sent = f"<div data-m='lsentence' style='margin-top:20px;{f.r('L_sentence', 'ink')}'>{sentence}</div><div style='height:16px'></div>"
    body = head + net + who + sent + "".join(facts) + banner + details
    foot = (f"<div style='flex:none;padding:8px 16px 10px;background:{f.c('background')}'>"
            f"<div style='text-align:center;{f.r('L_body', 'ink2')}padding-bottom:8px'>Scroll to the end to review everything</div>"
            f"<div data-m='hold' style='height:56px;border-radius:28px;background:{f.c('raised')};display:flex;align-items:center;justify-content:center;{f.r('L_bodyLB', 'ink2')}'>{hold}</div>"
            f"<div style='height:48px;display:flex;align-items:center;justify-content:center;{f.r('L_bodyLB', 'ink')}'>Reject</div></div>")
    return (f"<!doctype html><html><head><meta charset='utf-8'><style>{FONT_FACES} html,body{{margin:0;background:{f.c('background')}}} *{{box-sizing:border-box}}"
            f" #scroll::-webkit-scrollbar{{display:none}}</style></head><body>"
            f"<div id='phone' style='zoom:{zoom};width:{f.w}px;height:{h}px;position:relative;overflow:hidden;display:flex;flex-direction:column;background:{f.c('background')};color:{f.c('ink')}'>"
            f"{__import__('kit_ui').status_bar(f)}<div id='scroll' style='flex:1;overflow-y:auto;scrollbar-width:none;padding:0 16px'>{body}<div style='height:20px'></div></div>{foot}</div></body></html>")

def smono(f, t, color="ink"):
    """A mono run inside the Lensly sentence (sentenceText: addresses and amounts in the mono face)."""
    return f"<span style='{f.r('L_sentMono', color)}'>{t}</span>"
def sname(f, t):
    return f"<span style='color:{f.c('positive')}'>{t}</span>"
