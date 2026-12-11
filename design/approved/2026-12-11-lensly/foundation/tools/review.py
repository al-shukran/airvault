#!/usr/bin/env python3
"""python3 -I review.py -> ../review.html (one self-contained page) and png/before-*.png (today's golden with the status bar)."""
import base64, io, json, re, html, asyncio, sys
from pathlib import Path
from PIL import Image
W = Path(__file__).resolve().parent.parent; PNG = W/'png'; BEF = W/'before'
e = html.escape
b64 = lambda p: base64.b64encode(p.read_bytes()).decode()
gen = (W/'tools/gen.py').read_text()
SBAR = re.search(r'def statusbar\(\):\n    return \((.*?)\)\n\ndef css', gen, re.S)[1]
STATUS = eval('(' + SBAR + ')')

SIZE = {'d':(411.43,914.29), 'n':(411.43,914.29), 's':(360,800), 'sn':(360,800)}
def before_html(name, v):
    p = BEF/(name+'.png')
    if not p.exists(): return None
    c = Image.open(p).convert('RGB').getpixel((2,2)); w,h = SIZE[v]
    fg = '#F2F4F7' if sum(c) < 200 else '#2B2530'
    return (f"<div id='phone' style='width:{w}px;height:{h+40}px;background:rgb{c};--ink:{fg};color:{fg}'>{STATUS}"
            f"<img alt='Today: {name}' src='data:image/png;base64,{b64(p)}' style='display:block;width:{w}px;height:{h}px'></div>")

def after_parts(name):
    t = (PNG/(name+'.html')).read_text()
    css = re.search(r'<style>(.*?)</style>', t, re.S)[1]
    css = re.sub(r'@font-face\{[^}]*\}', '', css)
    body = re.search(r'<body>(.*?)(?:<script>|</body>)', t, re.S)[1]
    m = re.search(r"data-m=(\w+)\]'\)", t)
    return css, body, (m[1] if m else None)

SCREENS = [
 ('gate1','GATE-1 · Create App Password','CreatePasswordScreen.kt:74',[('g1','Typing'),('g1err','Too Short'),('g1mis','Mismatch')]),
 ('gate3','GATE-3 · Unlock','UnlockScreen.kt:47',[('g3','Typing'),('g3busy','Unlocking'),('g3warn','3 Tries Left')]),
 ('home1','HOME-1 · Home','WalletHomeScreen.kt:98',[('h1','Two Wallets'),('h1five','Five Wallets'),('h1backup','Backup Needed'),('h1empty','No Wallets')]),
 ('sign3','SIGN-3 · Transaction Review','ReviewScreen.kt:53',[('s3','First-Time Address'),('s3both','Your Account, Saved')]),
 ('sign5','SIGN-5 · Lookalike Address','ReviewBlocks.kt:580',[('s5','Lookalike')]),
 ('sign14','SIGN-14 · Refused Request','SignRefusedScreen.kt:48',[('s14','Unknown Request'),('s14proxy','Proxy, With Call Details')]),
 ('set5','SET-5 · Wrong Password Lockout','FailureCapScreen.kt:83',[('set5','Choose'),('set5pw','Password Step')]),
 ('onb8','ONB-8 · Recovery Words','MnemonicDisplayScreen.kt:36',[('onb8','Words')]),
]
FILE = {'g1':'app/src/test/screenshots/create_password_screen.png'}

def md(text):
    out=[]; lines=text.splitlines(); i=0
    inline=lambda s: re.sub(r'`([^`]+)`', r'<code>\1</code>', e(s, quote=False))
    while i < len(lines):
        l=lines[i]
        if l.startswith('|'):
            rows=[]
            while i < len(lines) and lines[i].startswith('|'): rows.append([c.strip() for c in lines[i].strip('|').split('|')]); i+=1
            head, body = rows[0], [r for r in rows[1:] if not set(''.join(r)) <= set('-: ')]
            def cell(c):
                sw = f"<i class='sw' style='background:{c}'></i>" if re.fullmatch(r'#[0-9A-F]{6}', c) else ''
                return f"<td>{sw}{inline(c)}</td>"
            out.append("<div class='tw'><table><tr>"+''.join(f"<th>{inline(h)}</th>" for h in head)+'</tr>'+''.join('<tr>'+''.join(map(cell,r))+'</tr>' for r in body)+'</table></div>'); continue
        m=re.match(r'(#{1,4}) (.*)', l)
        if m: out.append(f"<h{len(m[1])+1}>{inline(m[2])}</h{len(m[1])+1}>")
        elif re.match(r'(\d+[a-z]?\.|-) ', l):
            items=[]
            while i < len(lines) and re.match(r'(\d+[a-z]?\.|-) ', lines[i]): items.append(lines[i]); i+=1
            num = not items[0].startswith('-')
            out.append(f"<ul class='{'num' if num else ''}'>"+''.join(f"<li>{inline(x if num else x[2:])}</li>" for x in items)+'</ul>'); continue
        elif l.strip(): out.append(f"<p>{inline(l)}</p>")
        i+=1
    return '\n'.join(out)

def section(title):
    s = (W/'spec.md').read_text()
    a = s.index(title); b = s.find('\n## ', a+3); return s[a: b if b>0 else len(s)]

async def before_pngs():
    from playwright.async_api import async_playwright
    async with async_playwright() as p:
        b = await p.chromium.launch()
        for dpr, vs in ((1.75, ('d','n')), (2.0, ('s','sn'))):
            pg = await (await b.new_context(viewport={'width':420,'height':970}, device_scale_factor=dpr)).new_page()
            for f in sorted(BEF.glob('*.png')):
                name = f.stem; v = name.split('-')[1]
                if v not in vs: continue
                tmp = PNG/('before-'+name+'.html')
                font = f"@font-face{{font-family:JBM;src:url('../fonts/jetbrains_mono_variable.ttf')}}"
                tmp.write_text(f"<!doctype html><meta charset=utf-8><style>{font}*{{margin:0;padding:0;box-sizing:border-box}}</style>"+before_html(name, v))
                await pg.goto(tmp.as_uri()); await pg.evaluate('document.fonts.ready')
                await pg.locator('#phone').screenshot(path=str(PNG/('before-'+name+'.png'))); tmp.unlink()
        await b.close()

def build():
    frames = {}
    for sid, _, _, states in SCREENS:
        for st,_ in states:
            for v in SIZE:
                for end in ('', '-end'):
                    name = f'{st}-{v}{end}'
                    if not (PNG/(name+'.html')).exists(): continue
                    css, body, focus = after_parts(name)
                    frames[name] = {'after':[css, body], 'before':before_html(name, v), 'focus':focus}
    fonts = ''.join(f"@font-face{{font-family:{n};font-weight:{w};font-stretch:{s};src:url(data:font/ttf;base64,{b64(W/'fonts'/p)})}}" for n,p,w,s in [
        ('Archivo','archivo_variable.ttf','100 900','62% 125%'),('JBM','jetbrains_mono_variable.ttf','100 900','100%'),('SpaceMono','space_mono_regular.ttf','400','100%'),('SpaceMono','space_mono_bold.ttf','700','100%')])
    def ph(key, side, cap, v='d'):
        return (f"<figure><div class='shell'><div class='screen' data-key='{key}' data-side='{side}'></div><div class='home'><i></i></div></div><figcaption>{cap}</figcaption></figure>")
    def pair(sid, states):
        chips = ''.join(f"<button data-state='{s}' aria-pressed='{str(i==0).lower()}'>{t}</button>" for i,(s,t) in enumerate(states))
        return (f"<div class='ctl states' data-sec='{sid}'>{chips}<button data-end='1' aria-pressed='false' class='endbtn'>Scrolled to End</button></div>"
                f"<div class='pair' id='p-{sid}' data-state='{states[0][0]}'>{ph('', 'before', 'Today (real render of the app code)')}{ph('', 'after', 'Proposed (live HTML)')}</div>")
    parts = []
    parts.append("<header><p class='eyebrow'>Lensly · Foundation · 2026-12-11 · Foundation Awaiting Approval · No App Code Changed</p><h1>One Design System for Lensly, Shown on 8 Screens</h1>"
      "<p class='lede'>Lensly has no approved design system. The Clear Air proposal was never approved, and it changes behaviour in many places. This foundation takes its look only. Every screen keeps what the app does today: same content, steps, warnings, refusals, keyboard and navigation.</p>"
      "<p>After approval: the remaining screens flow by flow, then a coding round that changes presentation only.</p>"
      "<nav><a href='#approve'>What to Approve</a><a href='#decisions'>Decisions</a><a href='#found'>Found While Drawing</a><a href='#screens'>Screens</a><a href='#kit'>Shared Components</a><a href='#changes'>What Changes</a><a href='#shared'>Shared with Lumio</a><a href='#dropped'>Ideas Not Adopted</a><a href='#review'>Design Review</a><a href='#system'>Design System</a></nav></header>")
    parts.append("<section id='approve'><h2>What to Approve</h2><p>The foundation (palette, type, spacing, components) as drawn on these screens.</p></section>")
    parts.append("<section id='decisions'>" + md(section('## Decisions')).replace('h3>','h2>') + "</section>")
    parts.append("<section id='found'><h2>Found While Drawing</h2><p>Today's app, rendered from origin/master fe7e4f7dd at 360 by 800 dp and font scale 2.0, cuts recovery words to \"ABAN\" and clips the password screens (see the screens below with \"Day · 360 dp, 200%\"). The render scales text linearly; Android 14 and later scale large headings less. Not checked on a phone. This is worth its own issue whatever happens to this design.</p><p>The sample transfer raises no warning in production, so SIGN-5 shows a green \"No warnings\" row above the amber lookalike warning. The row is what <code>RiskBanner</code> draws today with no item; the lookalike warning sits in the To block and is not counted by it. Worth its own issue: a screen with a warning on it says it has none. Not changed here (logic unchanged).</p></section>")
    parts.append("<section id='screens'><h2>Screens, Before and After</h2><div class='ctl' id='variant'><button data-v='d' aria-pressed='true'>Day · 411 dp</button><button data-v='n' aria-pressed='false'>Night · 411 dp</button><button data-v='s' aria-pressed='false'>Day · 360 dp, 200%</button><button data-v='sn' aria-pressed='false'>Night · 360 dp, 200%</button></div><p>The gate is dark in every theme, today and proposed.</p></section>")
    for sid, title, where, states in SCREENS:
        extra = "<p>Both sides are scrolled to the warning. No screenshot of this state exists, so \"Today\" is a render of today's code made for this page, with a made-up lookalike address.</p>" if sid == 'sign5' else ''
        parts.append(f"<section><h3>{title}</h3><p class='where'>{where}</p>{extra}{pair(sid, states)}</section>")
    kit = ''.join(f"<h3>{t}</h3><img style='max-width:100%;height:auto' src='data:image/png;base64,{base64.b64encode((W / 'kit' / f'contact-{v}.png').read_bytes()).decode()}' alt='Shared components, {t}'>" for v, t in (('d', 'Day · 411 dp'), ('sn', 'Night · 360 dp, 200%')))
    parts.append("<section id='kit'><h2>Shared Components</h2><p>One version of each for the other areas. Sheet, dialog, chips, text and password field, hold fill, checkbox, information note, scan frame, QR card, red destructive button.</p>" + kit + "</section>")
    parts.append("<section id='changes'><h2>What Changes</h2>" + md(section('## 9. What Changes').split('\n',1)[1]) + "</section>")
    parts.append("<section id='shared'><h2>Shared with Lumio, and Distinct</h2>" + md(section('## 11. Shared').split('\n',1)[1]) + "<p>No Lumio file changes.</p></section>")
    parts.append("<section id='dropped'><h2>Ideas Not Adopted</h2>" + md(section('## 12. Ideas').split('\n',1)[1]) + "</section>")
    parts.append("<section id='review'><h2>Design Review</h2><p><b>Checked:</b> the check script compares every number in the design system with the rendered frames, every key with today's keyboard code, requires each named state to be in view, requires a status bar on every frame, no sideways overflow, and every string of today's screen in the proposed one. It also requires every icon in a disc to be centred and no icon to be cut from a screenshot.</p>"
      "<p><b>Fixed during review:</b> addresses fell to two groups per line at 200%; warning icons were too faint on the light page; the password field was hidden behind the keyboard at 200%; the keys were not dimmed while unlocking; a saved name in the send question had turned blue where the app shows it green; the a and l keys were wider than today's; the lookalike warning, and other named states below the fold, were not in view; the wallet glyphs sat right of centre in their discs (the mockup cut them from a screenshot at the wrong place; today's app is centred), so avatars and logos are now the app's own vectors.</p>"
      "<p><b>Known gaps:</b></p><ul><li>Not drawn: the hold-to-sign fill in progress, key press previews, pressed and focused states, the debug notice on Home. They keep today's behaviour.</li>"
      "<li>Not tested: TalkBack, right-to-left, a real phone.</li><li>At 200% some top bar titles take three lines, and on Create App Password part of the intro needs a scroll.</li><li>The logo collage is drawn at rest (the app drifts it slowly).</li><li>The old chart screen states (HOME-2) are not part of these 8 screens.</li></ul></section>")
    s = (W/'spec.md').read_text()
    parts.append("<section id='system'><h2>Design System</h2><p>Full text: <code>spec.md</code> beside this page.</p><details open><summary>Tokens, type, components, motion, platform, accessibility, screens</summary>" + md(s[s.index('## 1. Colour'):s.index('## 9. What Changes')]) + "</details></section>")

    page = """<!doctype html><html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>Lensly Foundation Review</title><style>""" + fonts + """
*{box-sizing:border-box} body{margin:0;background:#EDE7DB;color:#2B2530;font:16px/1.55 Archivo,system-ui,sans-serif}
main{max-width:1120px;margin:0 auto;padding:0 16px 80px} header{padding:40px 0 8px} h1{font-size:clamp(28px,5vw,44px);line-height:1.1;margin:8px 0 16px} h2{font-size:26px;margin:0 0 10px} h3{margin:0;font-size:21px} h4{margin:20px 0 6px}
section{padding:36px 0 8px;border-top:1px solid #CFC6B4;margin-top:24px} .eyebrow{font:600 12px/1.4 Archivo;letter-spacing:.09em;text-transform:uppercase;color:#665E6B} .lede{font-size:19px;max-width:70ch} p{max-width:80ch} .where{margin:2px 0 8px;font:13px JBM,monospace;color:#665E6B}
nav{display:flex;flex-wrap:wrap;gap:6px 16px;margin-top:14px} a{color:#2A56A8} .rec{background:#FFFDF8;border-left:4px solid #F2A14A;padding:10px 14px}
.tw{overflow-x:auto} table{border-collapse:collapse;width:100%;font-size:14px;background:#FFFDF8} th,td{border:1px solid #E6DDCC;padding:7px 10px;text-align:left;vertical-align:top} code{font:13px JBM,monospace;overflow-wrap:anywhere} .sw{display:inline-block;width:14px;height:14px;border:1px solid #999;border-radius:3px;margin-right:6px;vertical-align:-2px}
.ctl{display:flex;flex-wrap:wrap;gap:8px;margin:10px 0} .ctl button{font:600 14px Archivo;border:1px solid #2B2530;background:transparent;color:#2B2530;border-radius:99px;padding:8px 14px;cursor:pointer} .ctl button[aria-pressed=true]{background:#2B2530;color:#FBF6EC} .ctl button[disabled]{opacity:.35;cursor:default} .endbtn{border-style:dashed!important}
#variant{position:sticky;top:0;z-index:9;background:#EDE7DB;padding:10px 0}
.pair{display:flex;flex-wrap:wrap;gap:28px;align-items:flex-start;margin-top:12px} figure{margin:0} figcaption{font-size:14px;color:#665E6B;margin-top:8px;max-width:340px}
ul.num{list-style:none;padding-left:8px} .shell{background:#0C0B0E;border-radius:44px;padding:8px 8px 0;display:inline-block;box-shadow:0 24px 40px -28px rgba(43,37,48,.6)} .screen{overflow:hidden;border-radius:36px 36px 4px 4px} .home{height:22px;display:flex;align-items:center;justify-content:center} .home i{display:block;width:110px;height:4px;border-radius:2px;background:#8A828D}
</style></head><body><main>""" + '\n'.join(parts) + """</main><script>
const F = """ + json.dumps(frames).replace('</', '<\\/') + """;
let V='d';
function mount(el, key, side){
  const f=F[key]; if(!el.shadowRoot) el.attachShadow({mode:'open'});
  const v = key.split('-')[1];
  const W = v[0]==='s'?360:411.43, H=(v[0]==='s'?800:914.29)+40;
  if(!f){ el.shadowRoot.innerHTML=''; return }
  el.shadowRoot.innerHTML = side==='before' ? "<style>*{margin:0;padding:0;box-sizing:border-box}</style>"+f.before : "<style>"+f.after[0]+"</style>"+f.after[1];
  const k = Math.min(340/W, (Math.min(document.documentElement.clientWidth,1120)-48)/W);
  const p = el.shadowRoot.getElementById('phone'); p.style.zoom=k;
  el.style.width=(W*k)+'px'; el.style.height=(H*k)+'px';
  const s=el.shadowRoot.getElementById('scroll');
  if(s && side==='after') requestAnimationFrame(()=>{
    if(key.endsWith('-end')) s.scrollTop=1e6;
    else if(f.focus){ const a=s.querySelector('[data-m='+f.focus+']'); s.scrollTop=0; s.scrollTop=(a.getBoundingClientRect().top-s.getBoundingClientRect().top)/k-8 } })
}
function render(){
  document.querySelectorAll('.pair').forEach(pair=>{
    const sec=pair.id.slice(2), ctl=document.querySelector('.states[data-sec="'+sec+'"]'), endb=ctl.querySelector('.endbtn');
    const base=pair.dataset.state+'-'+V, has=!!F[base+'-end']; endb.disabled=!has;
    const key=base+(has && endb.getAttribute('aria-pressed')==='true'?'-end':'');
    pair.querySelectorAll('.screen').forEach(s=>mount(s,key,s.dataset.side));
  });
}
document.querySelectorAll('#variant button').forEach(b=>b.onclick=()=>{V=b.dataset.v;document.querySelectorAll('#variant button').forEach(x=>x.setAttribute('aria-pressed',x===b));render()});
document.querySelectorAll('.states').forEach(c=>c.querySelectorAll('button').forEach(b=>b.onclick=()=>{
  if(b.dataset.end){ b.setAttribute('aria-pressed', b.getAttribute('aria-pressed')!=='true') }
  else { c.querySelectorAll('[data-state]').forEach(x=>x.setAttribute('aria-pressed',x===b)); document.getElementById('p-'+c.dataset.sec).dataset.state=b.dataset.state }
  render() }));
document.fonts.ready.then(render); addEventListener('resize',render);
</script></body></html>"""
    (W/'review.html').write_text(page)
    print('review.html', round(len(page)/1e6,1), 'MB', len(frames), 'frames')

build()
asyncio.run(before_pngs())
