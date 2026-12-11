
import asyncio, sys
from pathlib import Path
from playwright.async_api import async_playwright
W = Path(__file__).resolve().parent.parent
async def main():
    async with async_playwright() as p:
        b = await p.chromium.launch()
        for width in (1440, 390):
            pg = await b.new_page(viewport={'width':width,'height':1000}); errs=[]
            pg.on('pageerror', lambda x: errs.append(str(x))); pg.on('console', lambda m: m.type=='error' and errs.append(m.text))
            await pg.goto((W/'review.html').as_uri()); await pg.evaluate('document.fonts.ready'); await pg.wait_for_timeout(1200)
            info = await pg.evaluate('''()=>({sw:document.documentElement.scrollWidth, h:document.documentElement.scrollHeight,
              empty:[...document.querySelectorAll('.screen')].filter(s=>!s.shadowRoot||!s.shadowRoot.getElementById('phone')).length,
              broken:[...document.querySelectorAll('.screen')].flatMap(s=>s.shadowRoot?[...s.shadowRoot.querySelectorAll('img')]:[]).filter(i=>!i.naturalWidth).length})''')
            print(width, info, errs[:3])
            await pg.screenshot(path=str(W/f'tools/page-{width}.png'), full_page=True)
            if width==1440:
                n=0
                for v in ('n','s','sn'):
                    await pg.click(f'#variant button[data-v="{v}"]'); await pg.wait_for_timeout(400)
                    for sec in await pg.query_selector_all('.states'):
                        for btn in await sec.query_selector_all('button[data-state]'):
                            await btn.click(); await pg.wait_for_timeout(30)
                            n += await pg.evaluate("()=>[...document.querySelectorAll('.pair .screen')].filter(s=>!s.shadowRoot.getElementById('phone')).length")
                print('empty phones across variants and states:', n, errs[:3])
                sec = await pg.query_selector('#p-sign5')
                for v in ('d','n','s','sn'):
                    await pg.click(f'#variant button[data-v="{v}"]'); await pg.wait_for_timeout(500)
                    seen = await pg.evaluate('''()=>[...document.querySelectorAll('#p-sign5 .screen')].map(el=>{ const R=el.shadowRoot, s=R.getElementById('scroll');
                        if(!s) return R.querySelector('img') ? 'image' : 'none';
                        const n=s.querySelector('[data-m=lookalike]').getBoundingClientRect(), b=s.getBoundingClientRect(); return n.top>=b.top-2 && n.bottom<=b.bottom+2 })''')
                    print('SIGN-5', v, seen)
                    await sec.screenshot(path=str(W/f'tools/sign5-{v}.png'))
                await pg.click('#variant button[data-v="s"]'); await pg.wait_for_timeout(300)
                for b2 in await pg.query_selector_all('.endbtn:not([disabled])'): await b2.click(); await pg.wait_for_timeout(60)
                await pg.wait_for_timeout(600)
                await pg.screenshot(path=str(W/'tools/page-1440-s-end.png'), full_page=True)
        await b.close()
asyncio.run(main())
