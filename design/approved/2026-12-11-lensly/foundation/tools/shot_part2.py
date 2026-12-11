
import asyncio, sys
from playwright.async_api import async_playwright
async def main():
    async with async_playwright() as p:
        b = await p.chromium.launch()
        pg = await b.new_page(viewport={'width':1280,'height':900})
        await pg.goto('file://'+sys.argv[1]); await pg.wait_for_timeout(800)
        want=['S3','S4 ·','S5','S13','G2','G1 ·','T4','O8','H1']
        figs = await pg.query_selector_all('figure')
        got=[]
        for f in figs:
            cap = await f.query_selector('figcaption h4')
            if not cap: continue
            t = (await cap.inner_text()).strip()
            for w in want:
                if t.startswith(w.strip()+' '):
                    dev = await f.query_selector('.dev')
                    n=f'{sys.argv[2]}/{w.strip().replace(" ","").replace("·","")}-{len(got)}.png'
                    await dev.screenshot(path=n); got.append((t.split(chr(10))[0],n))
        print(got)
        await b.close()
asyncio.run(main())
