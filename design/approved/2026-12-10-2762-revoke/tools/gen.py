"""Writes png/<screen>-<width>-<scale>-<theme>.html + .png (and -end.png where it scrolls), renders the befores, and writes manifest.json.
Run: python3 tools/gen.py"""
import base64, io, json, pathlib, subprocess, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from PIL import Image
from playwright.sync_api import sync_playwright
from kit2 import OUT, PAL
from kit_ui import F, frame, status_bar
import screens

REPO = pathlib.Path(__file__).resolve().parents[4]  # repo root: design/approved/<pkg>/tools/
APPROVED = REPO / "design/approved/2764-2762-pending-send-and-approvals/png"
VARIANTS = [(411, 1.0, "light"), (411, 1.0, "dark"), (360, 1.3, "light"), (360, 1.3, "dark")]

# before: ("approved", frame) | ("golden", name stem, has variants) | ("code",)
BEFORE = {
    "rs-done": ("approved", "t-revoke-sent"), "rs-unread": ("approved", "t-revoke-sent"), "rs-notzero": ("approved", "t-revoke-sent"),
    "rs-reverted": ("golden", "ethereum_send_failed"), "rs-dropped": ("golden", "ethereum_send_failed"),
    "rs-nottaken": ("golden", "ethereum_send_failed"), "rs-unknown": ("golden", "ethereum_send_failed"),
    "rv-readfail": ("approved", "t-revoke"), "rv-estimate": ("approved", "t-revoke"), "rv-nofunds": ("approved", "t-revoke"), "rv-zero": ("approved", "t-revoke"),
    "list-failed": ("golden", "token_approvals_list"), "no-network": ("code",), "no-address": ("code",),
}

def golden(stem, scale, theme):
    """The Linux golden on origin/master for this variant, or the nearest one that exists; returns (bytes, name)."""
    light, big = theme == "light", scale != 1.0
    for name in [stem + ("_font_1_3" if big else "") + ("_light" if light else ""), stem + ("_light" if light else ""), stem]:
        r = subprocess.run(["git", "-C", str(REPO), "show", f"origin/master:lumio/src/test/screenshots/{name}.png"], capture_output=True)
        if r.returncode == 0 and r.stdout:
            return r.stdout, name
    raise SystemExit("no golden " + stem)

MEASURE = """() => { const z = parseFloat(document.getElementById('phone').style.zoom) || 1; const o = {};
 document.querySelectorAll('[data-m]').forEach(e => { const k = e.dataset.m; (o[k] = o[k] || []).push(Math.round(e.offsetHeight)); });
 const s = document.getElementById('scroll');
 const wide = [...s.querySelectorAll('div,span')].filter(e => { const r = e.getBoundingClientRect(), p = document.getElementById('phone').getBoundingClientRect();
   return r.width && (r.right > p.right + 1 || r.left < p.left - 1); }).length;
 const split = [...s.querySelectorAll('span')].filter(e => getComputedStyle(e).whiteSpace === 'nowrap' && new Set([...e.getClientRects()].map(r => Math.round(r.y))).size > 1).length;
 return {heights: o, scroll: s.scrollHeight - s.clientHeight, wide: wide, split: split}; }"""

def main():
    png = OUT / "png"; before = OUT / "before"
    manifest = {}
    with sync_playwright() as p:
        b = p.chromium.launch(); pg = b.new_page(viewport={"width": 1080, "height": 2400})
        def shoot(path, out):
            pg.goto(path.as_uri()); pg.evaluate("document.fonts.ready"); pg.wait_for_timeout(60)
            pg.screenshot(path=str(out))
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
                kind = BEFORE[key]; out = before / f"{stem}.png"
                if kind[0] == "approved":
                    shoot(APPROVED / f"{kind[1]}-{w}-{sc}-{th}.html", out); m["before"] = f"approved frame {kind[1]} (approved, not built)"
                elif kind[0] == "code":
                    bh = before / f"{stem}.html"; bh.write_text(screens.before_unchecked(f)); shoot(bh, out); bh.unlink()
                    m["before"] = "drawn from code (no screenshot of this state exists)"
                else:
                    data, name = golden(kind[1], sc, th)
                    # real screenshot under the status bar the approved frames draw
                    gp = Image.open(io.BytesIO(data)).convert("RGB")
                    bar_h = round(40 * 1080 / w)
                    bg = gp.getpixel((4, gp.height - 4))
                    sb = before / "_sb.html"
                    sb.write_text(f"<html><body style='margin:0;background:rgb{bg}'><div style='zoom:{1080 / w};width:{w}px'>{status_bar(F(name.endswith('_light') and 'light' or 'dark', w, sc))}</div></body></html>")
                    pg.goto(sb.as_uri()); bar = Image.open(io.BytesIO(pg.screenshot(clip={"x": 0, "y": 0, "width": 1080, "height": bar_h}))).convert("RGB"); sb.unlink()
                    gw = min(1080, round(gp.width * (2400 - bar_h) / gp.height)); gh = round(gp.height * gw / gp.width)
                    c = Image.new("RGB", (1080, 2400), bg); c.paste(bar, (0, 0)); c.paste(gp.resize((gw, gh)), ((1080 - gw) // 2, bar_h))
                    c.save(out); m["before"] = f"golden {name}.png" + (" (no day golden exists; night shown)" if th == "light" and not name.endswith("_light") else "")
        b.close()
    (OUT / "manifest.json").write_text(json.dumps(manifest, indent=1))
    print(len(manifest), "frames;", sum(1 for m in manifest.values() if m["wide"]), "with wide elements;",
          sum(1 for m in manifest.values() if m["split"]), "with split nowrap;", sum(1 for m in manifest.values() if m["scroll"] > 1), "scroll")

main()
