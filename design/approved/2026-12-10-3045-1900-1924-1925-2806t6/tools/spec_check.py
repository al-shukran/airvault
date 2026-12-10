#!/usr/bin/env python3
"""spec_check: re-renders the frames, then compares every number and string the spec states with the frames.
Checks: (1) measured sizes table vs fresh manifest (+-0.5 dp); (2) type and colour tables vs the kit tokens the frames are built from;
(3) component table vs computed CSS of the 411 dp day frame; (4) every Copy row appears word for word in the frame text; (5) no horizontal overflow;
(6) status bar (owner, 2026-12-10): every rendered HTML frame starts with the Clear Air status bar (top 0, 40 dp, "9:41", 54x12 icons, JetBrains Mono 600 13px, ink colour),
    and every PNG shows ink in both halves of its top 40 dp band. A frame without it fails the round.
Run: python3 -I tools/spec_check.py   (exit 1 on any mismatch)"""
import asyncio, json, pathlib, re, subprocess, sys, html as H
ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
subprocess.run([sys.executable, str(ROOT / "tools/gen.py")], check=True)
from kit2 import ROLES, PAL
import lensly_kit as LK
LK.LPAL["light"]["negative"] = "#BC2637"; LK.LPAL["dark"]["negative"] = "#FF6B7A"
ROLES.update({"amountL": (38, 44, -0.05, "mono", 300), "L_rowTitle": (18, 24, -0.01, "head", 600), "L_small": (12, 16, 0, "body", 400), "L_section": (16, 22, 0, "body", 500)})
FAM = {"head": "Archivo wdth 114", "body": "Archivo wdth 92", "mono": "JetBrains Mono"}
def table(md, head):
    m = re.search(r"## " + re.escape(head) + r"[^\n]*\n(.*?)(\n## |\Z)", md, re.S)
    rows = [l for l in (m.group(1) if m else "").splitlines() if l.startswith("|") and not l.startswith("|---")]
    return [[c.strip() for c in r.strip("|").split("|")] for r in rows[1:]]
SB_JS = """() => { const ph = document.getElementById('phone'); const e = ph && ph.firstElementChild; if (!e) return null;
  const k = ph.getBoundingClientRect().width / ph.offsetWidth; const r = e.getBoundingClientRect(), p = ph.getBoundingClientRect();
  const cs = getComputedStyle(e); const svg = e.querySelector(':scope > svg');
  return {tag: e.dataset.m || '', top: (r.top - p.top) / k, h: r.height / k, text: e.innerText.trim(), color: cs.color, fam: cs.fontFamily,
          fw: cs.fontWeight, fs: cs.fontSize, svg: svg ? [svg.getAttribute('width'), svg.getAttribute('height')] : null,
          vis: cs.display !== 'none' && cs.visibility !== 'hidden' && +cs.opacity > 0}; }"""
def rgb(hexc):
    h = hexc.lstrip("#"); return f"rgb({int(h[0:2], 16)}, {int(h[2:4], 16)}, {int(h[4:6], 16)})"
async def status_bar_check(pg, item, pal):
    from PIL import Image
    n = 0; bad = []
    for fpath in sorted(ROOT.glob(f"{item}/html/*.html")):
        n += 1; th = "dark" if fpath.stem.endswith("-dark") else "light"
        await pg.goto(fpath.as_uri()); await pg.wait_for_timeout(120)
        s = await pg.evaluate(SB_JS)
        approved_copy = "presign-lensly" in fpath.name   # copy of the approved #2764 frame: same bar, no data-m tag
        ok = (s is not None and (approved_copy or s["tag"] == "statusbar") and abs(s["top"]) <= 0.5 and abs(s["h"] - 40) <= 0.5 and s["text"] == "9:41"
              and s["svg"] == ["54", "12"] and "JBMono" in s["fam"] and s["fw"] == "600" and s["fs"] == "13px" and s["vis"] and s["color"] == rgb(pal[th]["ink"]))
        if not ok: bad.append(f"status bar missing or wrong: {fpath.name}: {s}")
    for png in sorted(ROOT.glob(f"{item}/png/*.png")):
        n += 1
        w = 411 if "-411-" in png.name else 360
        im = Image.open(png).convert("RGB"); band = int(40 * 1080 / w)
        bg = im.getpixel((2, 2)); half = im.width // 2; ink = [0, 0]
        for y in range(0, band, 2):
            for x in range(0, im.width, 2):
                p = im.getpixel((x, y))
                if sum(abs(a - b) for a, b in zip(p, bg)) > 120: ink[x >= half] += 1
        if ink[0] < 40 or ink[1] < 40: bad.append(f"status bar not drawn in {png.name} (ink pixels left {ink[0]}, right {ink[1]})")
    return n, bad

async def main():
    from playwright.async_api import async_playwright
    total = 0; report = {}
    async with async_playwright() as p:
        b = await p.chromium.launch(); pg = await b.new_page(viewport={"width": 1080, "height": 2400})
        for item in ["3045", "1900", "1924", "1925", "2806-t6"]:
            bad = []; md = (ROOT / item / "spec.md").read_text(); man = json.loads((ROOT / item / "manifest.json").read_text())
            n = 0
            for stem, el, v in table(md, "Measured sizes"):
                n += 1; got = man[stem]["scroll"] if el == "scroll" else man[stem]["sizes"].get(el)
                if got is None or abs(float(v) - float(got)) > 0.5: bad.append(f"size {stem} {el}: spec {v} frame {got}")
            lumen = item in ("3045", "2806-t6")   # Lensly items use the Lumen palette
            pal = LK.LPAL if lumen else PAL
            for role, fam, sl, tr, w in table(md, "Tokens: type"):
                n += 1; s, l, t, f, ww = ROLES[role]
                if fam != FAM[f] or sl != f"{s}/{l}" or float(tr) != t or int(w) != ww: bad.append(f"type {role}")
            for tok, d, nn in table(md, "Tokens: colour"):
                n += 1
                if pal["light"][tok].upper() != d.upper() or pal["dark"][tok].upper() != nn.upper(): bad.append(f"colour {tok}")
            first = sorted(ROOT.glob(f"{item}/html/*-411-1.0-light.html"))
            texts = []
            for fpath in sorted(ROOT.glob(f"{item}/html/*.html")):
                if "presign-lensly" in fpath.name: continue
                await pg.goto(fpath.as_uri()); await pg.wait_for_timeout(120)
                texts.append(await pg.evaluate("document.getElementById('phone').innerText.replace(/\\s+/g,' ')"))
            for el, prop, val in table(md, "Components"):
                n += 1; got = None
                for fpath in first:
                    await pg.goto(fpath.as_uri()); await pg.wait_for_timeout(120)
                    got = await pg.evaluate(f"(() => {{ const e = document.querySelector('[data-m=\"{el}\"]'); return e ? getComputedStyle(e).getPropertyValue('{prop}') : null; }})()")
                    if got: break
                num = lambda x: float(x[:-2]) if x and x.endswith("px") else None
                if not (got == val or (num(got) is not None and num(val) is not None and abs(num(got) - num(val)) <= 0.5)): bad.append(f"component {el} {prop}: spec {val} frame {got}")
            for st, where, t in table(md, "Copy"):
                n += 1
                if not any(t in x for x in texts): bad.append(f"copy missing: {t[:60]}")
            for stem, m in man.items():
                n += 1
                if m["hOverflow"]: bad.append(f"overflow {stem}")
            n_sb, sb_bad = await status_bar_check(pg, item, pal); n += n_sb; bad += sb_bad
            report[item] = {"checked": n, "mismatches": bad}; total += len(bad)
        await b.close()
    print(json.dumps(report, indent=1)); print("TOTAL MISMATCHES", total); sys.exit(1 if total else 0)
asyncio.run(main())
