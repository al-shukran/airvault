import pathlib, sys
from playwright.sync_api import sync_playwright
OUT = pathlib.Path(__file__).resolve().parents[1]
with sync_playwright() as p:
    b = p.chromium.launch()
    for w in (1440, 390):
        pg = b.new_page(viewport={"width": w, "height": 900})
        pg.goto((OUT / "review.html").as_uri()); pg.wait_for_timeout(2500)
        bad = pg.evaluate("[...document.images].filter(i=>!i.complete||!i.naturalWidth).map(i=>i.src)")
        sw = pg.evaluate("document.documentElement.scrollWidth")
        frames = len(pg.frames) - 1
        print(w, "broken images:", len(bad), "scrollWidth:", sw, "iframes:", frames, "iframes with status bar:",
              sum(1 for f in pg.frames[1:] if "9:41" in f.content()))
        if w == 1440:
            for sel in ("body", "#a-rows", "#t-failed"):
                pg.locator(sel).scroll_into_view_if_needed(); pg.wait_for_timeout(600)
                name = sel.strip("#")
                if sel == "body": pg.evaluate("window.scrollTo(0,0)"); pg.screenshot(path=sys.argv[1] + "/rv-top.png")
                else: pg.evaluate(f"document.querySelector('{sel}').scrollIntoView()"); pg.wait_for_timeout(600); pg.screenshot(path=sys.argv[1] + f"/rv-{name}.png")
    b.close()
