"""Writes png/<screen>-<w>-<scale>-<theme>.html + .png (+ -end.png when it scrolls), before/*.png and manifest.json.
Run: python3 tools/gen.py [BEFORE_RENDER_DIR]   (the render dir holds the Roborazzi PNGs of today's Algorand Activity tab)"""
import json, pathlib, shutil, subprocess, sys, io
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from PIL import Image
from playwright.sync_api import sync_playwright
from kit2 import OUT
from kit_ui import F, status_bar
import screens

REPO = "/Users/aiuser/Documents/projects/alshukran/airvault"
VARIANTS = [(411, 1.0, "light"), (411, 1.0, "dark"), (360, 1.3, "light"), (360, 1.3, "dark")]
RENDERS = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else None
# The nearest screen that exists today, per transaction state: (golden stem, caption). No Algorand transaction page exists.
GOLDEN = {"t-sent": "transaction_detail", "t-pending": "transaction_detail_pending_btc", "t-received": "transaction_detail",
          "t-failed": "transaction_detail", "t-optin": "transaction_detail"}
MEASURE = """() => { const o = {}; document.querySelectorAll('[data-m]').forEach(e => { (o[e.dataset.m] = o[e.dataset.m] || []).push(Math.round(e.offsetHeight)); });
 const s = document.getElementById('scroll'), p = document.getElementById('phone').getBoundingClientRect();
 const wide = [...s.querySelectorAll('div,span')].filter(e => { const r = e.getBoundingClientRect(); return r.width && (r.right > p.right + 1 || r.left < p.left - 1); }).length;
 const split = [...s.querySelectorAll('span')].filter(e => getComputedStyle(e).whiteSpace === 'nowrap' && new Set([...e.getClientRects()].map(r => Math.round(r.y))).size > 1).length;
 return {heights: o, scroll: s.scrollHeight - s.clientHeight, wide: wide, split: split}; }"""

def golden(stem, theme):
    for name in [stem + ("_light" if theme == "light" else ""), stem]:
        r = subprocess.run(["git", "-C", REPO, "show", f"origin/master:lumio/src/test/screenshots/{name}.png"], capture_output=True)
        if r.returncode == 0 and r.stdout:
            return Image.open(io.BytesIO(r.stdout)).convert("RGB"), name
    raise SystemExit("no golden " + stem)

def main():
    png, before = OUT / "png", OUT / "before"
    manifest = {}
    with sync_playwright() as p:
        b = p.chromium.launch(); pg = b.new_page(viewport={"width": 1080, "height": 2400})
        def shoot(path, out):
            pg.goto(path.as_uri()); pg.evaluate("document.fonts.ready"); pg.wait_for_timeout(80); pg.screenshot(path=str(out))
        def chrome(w, sc, th, bg, title=None):
            """The status bar (and, with a title, the shell top bar) the app draws above a bare screenshot."""
            f = F(th, w, sc)
            h = before / "_c.html"
            bar = status_bar(f) + (f.topbar(title, index="#5") if title else "")
            h.write_text(f"<html><head><meta charset='utf-8'><style>{__import__('kit2').FONT_FACES.replace('../fonts', '../fonts')} body{{margin:0;background:rgb{bg};color:{f.c('ink')}}} *{{box-sizing:border-box}}</style></head>"
                         f"<body><div id='c' style='zoom:{1080 / w};width:{w}px'>{bar}</div></body></html>")
            pg.goto(h.as_uri()); pg.evaluate("document.fonts.ready"); pg.wait_for_timeout(60)
            im = Image.open(io.BytesIO(pg.locator('#c').screenshot())).convert("RGB"); h.unlink()
            return im
        def under(img, bar, bg):
            c = Image.new("RGB", (1080, 2400), bg); c.paste(bar, (0, 0))
            c.paste(img.resize((1080, round(img.height * 1080 / img.width)), Image.LANCZOS), (0, bar.height))
            return c
        for key, fn in screens.SCREENS.items():
            for w, sc, th in VARIANTS:
                f = F(th, w, sc); stem = f"{key}-{w}-{sc}-{th}"
                h = png / f"{stem}.html"; h.write_text(fn(f)); shoot(h, png / f"{stem}.png")
                m = pg.evaluate(MEASURE)
                if m["scroll"] > 1:
                    pg.evaluate("document.getElementById('scroll').scrollTop = 99999"); pg.screenshot(path=str(png / f"{stem}-end.png"))
                else:
                    (png / f"{stem}-end.png").unlink(missing_ok=True)
                manifest[stem] = m
        for w, sc, th in VARIANTS:
            v = f"{w}-{sc}-{th}"
            if RENDERS:
                src = RENDERS / f"before_account_algo_{w}_{th}.png"
                shutil.copy(src, before / f"render-{v}.png")
            img = Image.open(before / f"render-{v}.png").convert("RGB")
            bg = img.getpixel((4, img.height - 4))
            under(img, chrome(w, sc, th, bg, "PulsarNova"), bg).save(before / f"account-{v}.png")
            for key, stem in GOLDEN.items():
                gi, name = golden(stem, th)
                bg = gi.getpixel((4, gi.height - 4))
                # goldens are 411 dp at 100% only; the narrow frames use the same one, and the caption says so
                under(gi, chrome(411, 1.0, "light" if name.endswith("_light") else "dark", bg), bg).save(before / f"{key}-{v}.png")
                manifest[f"{key}-{v}"]["before"] = name + ".png"
        b.close()
    (OUT / "manifest.json").write_text(json.dumps(manifest, indent=1))
    print(len(manifest), "frames;", sum(1 for m in manifest.values() if m["wide"]), "wide;", sum(1 for m in manifest.values() if m["split"]), "split;",
          sum(1 for m in manifest.values() if m["scroll"] > 1), "scroll")

main()
