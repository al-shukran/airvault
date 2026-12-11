
import asyncio, sys
from playwright.async_api import async_playwright
async def main():
    async with async_playwright() as p:
        b = await p.chromium.launch()
        pg = await b.new_page(viewport={'width':1280,'height':900})
        await pg.goto('file://'+sys.argv[1]); await pg.wait_for_timeout(800)
        h = await pg.evaluate('document.documentElement.scrollHeight')
        print(h)
        for i,sel in enumerate(sys.argv[3:]):
            el = pg.locator('h2', has_text=sel).first
            await el.scroll_into_view_if_needed()
            y = await el.evaluate('e=>e.getBoundingClientRect().top+scrollY')
            await pg.screenshot(path=f'{sys.argv[2]}-{i}.png', full_page=True, clip={'x':0,'y':y-10,'width':1280,'height':min(1700, h-y+10)})
        await b.close()
asyncio.run(main())
