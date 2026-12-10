"""Kit for the round-2 mockups of #2762 and #2764: Clear Air tokens, Lumio glyphs, official logos and Lumio components as HTML.

Sources: type scale shared/src/main/java/app/lensly/ui/theme/ClearAirType.kt:60-170; palette ClearAirColors.kt:56-92;
glyph paths lumio/src/main/java/app/lumio/ui/kit/ClearAirIcons.kt:25-90; top bar ClearAirTopBars.kt:44-64; row ClearAirRow.kt:55-61;
timeline ClearAirTimeline.kt:37-107; note ClearAirNote.kt:24-65; button ClearAirPrimaryButton.kt:26-29; tag ClearAirTag.kt:19-24.
Logos: shared/src/main/res/drawable/{token,chain}_*.xml (converted here) and lumio/src/main/res/drawable-nodpi/lumio_mark_*.png (as lumioMarkOf, AssetIcon.kt:165).
"""
import base64, html, pathlib, re
import xml.etree.ElementTree as ET
import numpy as np

REPO = pathlib.Path(__file__).resolve().parents[4]  # repo root, design/approved/<pkg>/tools/kit2.py
OUT = pathlib.Path(__file__).resolve().parents[1]  # package folder

PAL = {
    "light": dict(background="#FBF6EC", sheet="#FFFDF8", raised="#F2ECE0", hairline="#E6DDCC", ink="#2B2530", ink2="#665E6B", ink3="#8E8692",
                  primary="#2B2530", onPrimary="#FBF6EC", spark="#F2A14A", sparkText="#94500C", blue="#2A56A8", rose="#B3261E", gain="#166B35",
                  scrim="rgba(43,37,48,.34)"),
    "dark": dict(background="#151317", sheet="#1F1C22", raised="#2A262E", hairline="#36313B", ink="#F5EFE4", ink2="#ABA3AE", ink3="#8A828D",
                 primary="#FBF6EC", onPrimary="#2B2530", spark="#F2A14A", sparkText="#F2A14A", blue="#8DBBFF", rose="#FF8A80", gain="#4CC07A",
                 scrim="rgba(5,4,6,.58)"),
}

# AOSP FontScaleConverterFactory (Android 14+), as kit.py in design/large-text/tools.
_FROM = [8, 10, 12, 14, 18, 20, 24, 30, 100]
_TABLE = {1.3: [10.4, 13, 15.6, 18.8, 21.6, 23.6, 26.4, 30, 100]}
def sp(v, scale):
    return v if scale == 1.0 else float(np.interp(v, _FROM, _TABLE[scale]))

# size sp, line sp, tracking em, family, weight  (ClearAirType.kt:60-170; topBar from ClearAirTopBars.kt:64; tag from ClearAirTag.kt:23)
ROLES = {
    "titleXL": (26, 30, -0.025, "head", 700), "titleL": (20, 25, -0.02, "head", 700), "topBar": (18, 23, -0.015, "head", 700),
    "rowTitle": (15, 20, 0, "head", 600), "button": (15.5, 20, 0, "head", 600), "body": (15, 22, 0, "body", 400),
    "small": (13, 18, 0, "body", 400), "caption": (12.5, 17, 0, "body", 400), "label": (13, 18, 0, "body", 600),
    "eyebrow": (11, 14, 0.07, "body", 600), "rowValue": (14, 20, -0.02, "mono", 500), "address": (13.5, 20, -0.01, "mono", 400),
    "time": (12, 17, 0, "mono", 500), "total": (28, 34, -0.04, "mono", 300), "tag": (10.5, 16, 0.06, "mono", 600),
    "index": (11.5, 17, -0.01, "mono", 500), "addrSmall": (13, 18, -0.01, "mono", 400),
}
def role_css(role, scale):
    size, line, track, fam, w = ROLES[role]
    family = {"head": '"Archivo"', "body": '"Archivo"', "mono": '"JBMono"'}[fam]
    wdth = {"head": 114, "body": 92, "mono": None}[fam]
    var = f'font-variation-settings:"wght" {w}' + (f',"wdth" {wdth}' if wdth else "") + ";"
    s = sp(size, scale)
    return f"font-family:{family};font-weight:{w};{var}font-size:{s:.3f}px;line-height:{line * s / size:.3f}px;letter-spacing:{track}em;"

FONT_FACES = ("@font-face{font-family:'Archivo';src:url('../fonts/archivo_variable.ttf') format('truetype');font-weight:100 900;font-stretch:62% 125%;}"
              "@font-face{font-family:'JBMono';src:url('../fonts/jetbrains_mono_variable.ttf') format('truetype');font-weight:100 900;}")

# ---------------- glyphs (ClearAirIcons.kt) ----------------
def _glyphs():
    src = (REPO / "lumio/src/main/java/app/lumio/ui/kit/ClearAirIcons.kt").read_text()
    body = src.split("enum class ClearAirGlyph")[1].split(";\n")[0]
    out = {}
    for m in re.finditer(r"\n\s+([A-Z_]+)\(\s*listOf\((.*?)\),?\s*\)", body, re.S):
        name, args = m.group(1), m.group(2)
        parts = []
        for a in re.finditer(r'"([^"]+)"|circle\(([\d.]+)f,\s*([\d.]+)f,\s*([\d.]+)f\)', args):
            if a.group(1):
                parts.append(a.group(1))
            else:
                cx, cy, r = map(float, a.group(2, 3, 4))
                parts.append(f"M{cx - r} {cy}a{r} {r} 0 1 0 {2 * r} 0a{r} {r} 0 1 0 {-2 * r} 0")
        out[name] = parts
    return out
GLYPHS = _glyphs()

def glyph(name, color, size=24, stroke=1.6, extra=""):
    d = "".join(f"<path d='{p}'/>" for p in GLYPHS[name])
    return (f"<svg width='{size}' height='{size}' viewBox='0 0 24 24' style='flex:none;display:block;{extra}' fill='none' stroke='{color}' "
            f"stroke-width='{stroke}' stroke-linecap='round' stroke-linejoin='round'>{d}</svg>")

# ---------------- logos ----------------
A = "{http://schemas.android.com/apk/res/android}"
def _col(c):
    c = c.lstrip("#")
    if len(c) == 8:
        a, rgb = int(c[:2], 16) / 255, c[2:]
    else:
        a, rgb = 1.0, c[-6:]
    return f"#{rgb}", a

def vector_svg(path):
    root = ET.parse(path).getroot()
    vw, vh = root.get(A + "viewportWidth"), root.get(A + "viewportHeight")
    defs, n = [], [0]
    def grad(el):
        g = el.find("gradient")
        n[0] += 1
        gid = f"g{n[0]}"
        stops = "".join(f"<stop offset='{i.get(A + 'offset')}' stop-color='{_col(i.get(A + 'color'))[0]}' stop-opacity='{_col(i.get(A + 'color'))[1]:.3f}'/>" for i in g.findall("item"))
        if g.get(A + "type") == "radial":
            defs.append(f"<radialGradient id='{gid}' gradientUnits='userSpaceOnUse' cx='{g.get(A + 'centerX')}' cy='{g.get(A + 'centerY')}' r='{g.get(A + 'gradientRadius')}'>{stops}</radialGradient>")
        else:
            defs.append(f"<linearGradient id='{gid}' gradientUnits='userSpaceOnUse' x1='{g.get(A + 'startX')}' y1='{g.get(A + 'startY')}' x2='{g.get(A + 'endX')}' y2='{g.get(A + 'endY')}'>{stops}</linearGradient>")
        return f"url(#{gid})"
    def walk(el):
        out, clip = [], None
        for ch in el:
            tag = ch.tag
            if tag == "group":
                t = []
                tx, ty = ch.get(A + "translateX"), ch.get(A + "translateY")
                if tx or ty: t.append(f"translate({tx or 0} {ty or 0})")
                inner = walk(ch)
                out.append(f"<g transform='{' '.join(t)}'>{inner}</g>")
            elif tag == "clip-path":
                n[0] += 1
                clip = f"c{n[0]}"
                defs.append(f"<clipPath id='{clip}'><path d='{ch.get(A + 'pathData')}'/></clipPath>")
            elif tag == "path":
                fill, fa = "none", 1.0
                if ch.get(A + "fillColor"):
                    fill, fa = _col(ch.get(A + "fillColor"))
                for attr in ch.findall("{http://schemas.android.com/aapt}attr"):
                    if attr.get("name") == "android:fillColor":
                        fill = grad(attr)
                    if attr.get("name") == "android:strokeColor":
                        pass
                fa *= float(ch.get(A + "fillAlpha") or 1)
                st = ""
                if ch.get(A + "strokeColor"):
                    sc, sa = _col(ch.get(A + "strokeColor"))
                    st = f" stroke='{sc}' stroke-opacity='{sa:.3f}' stroke-width='{ch.get(A + 'strokeWidth') or 1}' stroke-miterlimit='{ch.get(A + 'strokeMiterLimit') or 4}'"
                rule = " fill-rule='evenodd'" if ch.get(A + "fillType") == "evenOdd" else ""
                out.append(f"<path d='{ch.get(A + 'pathData')}' fill='{fill}' fill-opacity='{fa:.3f}'{rule}{st}/>")
        body = "".join(out)
        return f"<g clip-path='url(#{clip})'>{body}</g>" if clip else body
    body = walk(root)
    svg = f"<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 {vw} {vh}'><defs>{''.join(defs)}</defs>{body}</svg>"
    return "data:image/svg+xml;base64," + base64.b64encode(svg.encode()).decode()

def png_url(p):
    return "data:image/png;base64," + base64.b64encode(pathlib.Path(p).read_bytes()).decode()

DRAW = REPO / "shared/src/main/res/drawable"
NODPI = REPO / "lumio/src/main/res/drawable-nodpi"
# (url, share of the 21 dp slot, round) - lumioMarkOf (AssetIcon.kt:165-185) for the Lumio marks; shared vector logos otherwise.
LOGO = {}
def _logo(key, url, share=1.0, rnd=False):
    LOGO[key] = (url, share, rnd)
_logo("USDC", png_url(NODPI / "lumio_mark_usdc.png"), 1.0, True)
_logo("USDT", png_url(NODPI / "lumio_mark_tether.png"))
_logo("USD₮0", png_url(NODPI / "lumio_mark_tether.png"))
_logo("WETH", png_url(NODPI / "lumio_mark_weth.png"), 1.0, True)
_logo("ETH", png_url(NODPI / "lumio_mark_ethereum.png"), 23 / 24)
_logo("BTC", png_url(NODPI / "lumio_mark_bitcoin.png"), 1.0, True)
_logo("SOL", png_url(NODPI / "lumio_mark_solana.png"), 22 / 24)
for sym, f in [("UNI", "token_uni"), ("AAVE", "token_aave"), ("CRV", "token_crv"), ("DAI", "token_dai"), ("COMP", "token_comp"),
               ("WBTC", "token_wbtc"), ("cbETH", "token_cbeth"), ("ARB", "token_arb"), ("LINK", "token_link"), ("PENDLE", "token_pendle"),
               ("Ethereum", "chain_ethereum"), ("Base", "chain_base"), ("Arbitrum One", "chain_arbitrum_one"), ("Optimism", "chain_optimism"),
               ("Polygon PoS", "chain_polygon")]:
    _logo(sym, vector_svg(DRAW / f"{f}.xml"))
_algo = DRAW / "ic_algorand.xml"
if _algo.exists():
    _logo("ALGO", vector_svg(_algo))

# BackdropLogo tones, IconBackdrop.kt:27-54 with the sets in TokenIcon.kt:23-52 and ChainIcon.kt:26-60 (only the logos these mockups use).
TONE = {"cbETH": "DARK", "LINK": "DARK", "Base": "DARK", "Polygon PoS": "DARK", "ARB": "PALE", "WBTC": "PALE", "ALGO": "PALE"}
BACKDROP = {"DARK": "#E6E6E6", "PALE": "#1C1C1C"}  # Color.kt:9,12

def esc(t):
    return html.escape(t, quote=False)

# ---------------- addresses ----------------
def groups(a, prefix=True):
    """An address in groups of four (project rule: 0x prefix, clean groups of 4)."""
    if a.startswith("0x"):
        h = a[2:]
        return ["0x" + h[:4]] + [h[i:i + 4] for i in range(4, len(h), 4)]
    return [a[i:i + 4] for i in range(0, len(a), 4)]

def short(a):
    """The short form Lumio shows on rows (AddressGroups.compact): first two groups, an ellipsis, last two."""
    g = groups(a)
    return " ".join(g[:2]) + " … " + " ".join(g[-2:])
