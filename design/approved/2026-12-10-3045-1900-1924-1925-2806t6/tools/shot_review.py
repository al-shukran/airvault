import asyncio, sys, pathlib
from playwright.async_api import async_playwright
ROOT = pathlib.Path(__file__).resolve().parent.parent
async def main(out):
    async with async_playwright() as p:
        b = await p.chromium.launch()
        res = {}
        for w in (1440, 390):
            pg = await b.new_page(viewport={"width": w, "height": 1000})
            bad = []
            pg.on("requestfailed", lambda r: bad.append(r.url))
            await pg.goto((ROOT / "review.html").as_uri()); await pg.wait_for_timeout(2500)
            sw = await pg.evaluate("document.documentElement.scrollWidth")
            broken = await pg.evaluate("[...document.images].filter(i => !i.naturalWidth).map(i => i.src)")
            nfr = await pg.evaluate("document.querySelectorAll('iframe').length")
            secs = await pg.evaluate("[...document.querySelectorAll('section')].map(s => s.id)")
            for i, sid in enumerate(secs):
                el = pg.locator('section').nth(i); await el.scroll_into_view_if_needed(); await pg.wait_for_timeout(400)
                if w == 1440: await pg.screenshot(path=f"{out}/rev-{w}-{sid}.png", full_page=False)
            res[w] = dict(scrollWidth=sw, broken=broken, failed=bad[:5], iframes=nfr)
            await pg.close()
        await b.close(); print(res)
asyncio.run(main(sys.argv[1]))
