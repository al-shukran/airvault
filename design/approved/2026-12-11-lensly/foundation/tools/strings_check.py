#!/usr/bin/env python3
"""python3 -I strings_check.py : every line of text in the proposed frames against the string literals of production code.
A line that no production literal can make is listed. DATA names the values a user or a chain supplies."""
import re, sys, asyncio
from pathlib import Path
ROOT = Path(__file__).resolve().parents[5]  # repository root
FOUNDATION = Path(__file__).resolve().parents[2] / 'foundation'
W = Path(__file__).resolve().parent.parent
REPO = ROOT
lit = []
for pat in ('app/src/main/**/*.kt', 'shared/src/main/**/*.kt', 'vault/src/main/**/*.kt', 'chains/**/src/main/**/*.kt', 'abi/src/main/**/*.kt', 'islands/src/**/*.rs', 'app/src/main/res/**/*.xml', 'shared/src/main/res/**/*.xml'):
    for p in REPO.glob(pat):
        if '/build/' in str(p) or '/target/' in str(p): continue
        for l in p.read_text(errors='ignore').splitlines():
            if l.lstrip().startswith(('//', '*', '/*')): continue
            lit += re.findall(r'"((?:[^"\\]|\\.)*)"', l)
norm = lambda t: re.sub(r'\s+', ' ', t.replace(chr(0x2068), '').replace(chr(0x2069), '')).strip().lower()
words = norm(' | '.join(lit))
def templ(s):
    parts = re.split(r'\$\{[^}]*\}|\$\w+|%[sd]', s)
    if len(parts) < 2 or sum(len(p.strip()) for p in parts) < 4: return None
    return re.compile('^' + '.*'.join(re.escape(norm(p)) for p in parts) + '$')
temps = [t for t in (templ(s) for s in lit) if t]
# user data and chain values of the sample: wallet, account and Address Book names, addresses, numbers, dates
DATA = re.compile(r'^(0x[0-9a-f ]+|[0-9 .,:%×+/-]+( (mon|gwei|tries|accounts?|s|min|h))?|word \d+|\d\d|abandon|art|seed wallet.*|savings.*|hardware key|cold storage|trip|main (account|wallet)|exchange deposit|coinbase|dec 17|today|yesterday|monad testnet|\d+ min ago|\d+ h ago)$')
async def main():
    from playwright.async_api import async_playwright
    bad = {}
    async with async_playwright() as p:
        b = await p.chromium.launch(); pg = await b.new_page()
        for f in sorted((W/'png').glob('*.html')):
            if f.name.startswith('before-') or not f.stem.split('-')[1] == 'd': continue
            await pg.goto(f.as_uri())
            ts = await pg.evaluate('''() => { const out=[]; const P=document.getElementById('phone');
              P.querySelectorAll('div,span').forEach(e=>{ if(e.closest('[data-m=statusbar],[data-m=keyboard]')) return;
                const own=[...e.childNodes].some(n=>n.nodeType===3 && n.data.trim()); if(own) out.push(e.textContent) }); return out }''')
            for t in ts:
                n = norm(t)
                if len(n) < 2 or n in words or DATA.match(n) or any(x.match(n) for x in temps): continue
                bad.setdefault(t.strip(), set()).add(f.stem)
        await b.close()
    for t, fr in sorted(bad.items()): print(repr(t), sorted(fr)[:3])
    print(len(bad), 'lines with no production literal')
asyncio.run(main())
