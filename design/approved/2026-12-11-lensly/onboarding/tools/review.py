#!/usr/bin/env python3
"""python3 -I review.py -> ../review.html (one self-contained page, copied from the foundation's review.py) and png/before-*.png."""
import base64, io, json, re, html, asyncio, sys
from pathlib import Path
from PIL import Image
W = Path(__file__).resolve().parent.parent; PNG = W/'png'; BEF = W/'before'
e = html.escape
b64 = lambda p: base64.b64encode(p.read_bytes()).decode()
_g = (W/'tools/gen.py').read_text().replace("\nif __name__ == '__main__': main()", '')
_ns = {'__file__': str(W/'tools/gen.py'), '__name__': 'review'}; exec(compile(_g, 'gen', 'exec'), _ns)
STATUS = _ns['F']['statusbar']()

SIZE = {'d':(411.43,914.29), 'n':(411.43,914.29), 's':(360,800), 'sn':(360,800)}
def webp(p):
    o = io.BytesIO(); Image.open(p).convert('RGB').save(o, 'WEBP', quality=92, method=4); return base64.b64encode(o.getvalue()).decode()
def before_html(name, v):
    p = BEF/(name+'.png')
    if not p.exists(): return None
    c = Image.open(p).convert('RGB').getpixel((2,2)); w,h = SIZE[v]
    fg = '#F2F4F7' if sum(c) < 200 else '#2B2530'
    return (f"<div id='phone' style='width:{w}px;height:{h+40}px;background:rgb{c};--ink:{fg};color:{fg}'>{STATUS}"
            f"<img alt='Today: {name}' src='data:image/webp;base64,{webp(p)}' style='display:block;width:{w}px;height:{h}px'></div>")

def after_parts(name):
    t = (PNG/(name+'.html')).read_text()
    css = re.search(r'<style>(.*?)</style>', t, re.S)[1]
    css = re.sub(r'@font-face\{[^}]*\}', '', css)
    body = re.search(r'<body>(.*?)(?:<script>|</body>)', t, re.S)[1]
    m = re.search(r"data-m=(\w+)\]'\)", t)
    return css, body, (m[1] if m else None)

src = (W/'tools/gen.py').read_text().replace("\nif __name__ == '__main__': main()", '')
G = {'__file__': str(W/'tools/gen.py'), '__name__': 'review'}; exec(compile(src, 'gen', 'exec'), G)
ms = {'__file__': str(W/'tools/mkspec.py'), '__name__': 'rv'}
SPEC = (W/'spec.md').read_text()
PRE = ['create_password_','confirm_password','unlock_','unavailable_','app_','wallet_detail_unreadable','wallets_unreadable','home_','wallet_start','ceremony_choice','dice_entry_','coin_entry_','skip_warning','ceremony_result','mnemonic_confirm_','restore_','passphrase_','wallet_name_','key_entry_','key_address','key_backup_','registry_import_']
NAMES = {'create_password_enter_empty':'Empty','create_password_enter_too_weak':'Too Weak','create_password_confirm':'Confirm','create_password_creating':'Creating','confirm_password':'Typing','confirm_password_checking':'Checking','confirm_password_warning':'3 Tries Left','unlock_idle':'Typing','unlock_biometric_off':'Biometric Off','unlock_refused':'After a Refused Try','unavailable_screen':'Cannot Open','unavailable_no_screen_lock':'No Screen Lock','unavailable_wallet':'Unreadable Wallet','app_unreadable':'App Page','wallet_detail_unreadable_app':'Wallet Page','wallets_unreadable_app':'Wallet List','home_first_run':'First Run','home_no_wallets':'No Wallets','wallet_start_screen':'Choices','ceremony_choice':'Folded','ceremony_choice_expanded':'Commitment Open','skip_warning_screen':'Warning','ceremony_result':'Compare','key_address':'Address','passphrase_ledger_warning_screen':'Ledger Warning','passphrase_backup_screen':'Backup'}
def label(st):
    if st in NAMES: return NAMES[st]
    for p in PRE:
        if st.startswith(p): st = st[len(p):]; break
    return st.replace('_screen','').replace('_',' ').title()
groups = {}
for st, (sid, _, _) in G['STATES'].items(): groups.setdefault(sid, []).append(st)
def info(sid):
    m = re.search(r'### ' + sid + r' ([^:]+): \S+\n\x60([^\x60]+)\x60', SPEC); return m[1], m[2].split('/')[-1]
TITLES = {'GATE-4':'Wrong Password or Delay','ONB-4':'Dice Entry','ONB-5':'Coin Entry','ONB-12':'Ledger Passphrase Warning','ONB-1':'Home, No Signatures or Wallets'}
SCREENS = [(sid, f'{sid} · {TITLES.get(sid, info(sid)[0])}', info(sid)[1], [(s, label(s)) for s in sts]) for sid, sts in groups.items()]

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
                if (PNG/('before-'+name+'.png')).exists() and (PNG/('before-'+name+'.png')).stat().st_mtime > f.stat().st_mtime: continue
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
                    frames[name] = {'after':[css, body], 'before':before_html(name, v) or before_html(f'{st}-{v}', v)}
    fonts = ''.join(f"@font-face{{font-family:{n};font-weight:{w};font-stretch:{s};src:url(data:font/ttf;base64,{b64(W/'fonts'/p)})}}" for n,p,w,s in [
        ('Archivo','archivo_variable.ttf','100 900','62% 125%'),('JBM','jetbrains_mono_variable.ttf','100 900','100%'),('SpaceMono','space_mono_regular.ttf','400','100%'),('SpaceMono','space_mono_bold.ttf','700','100%')])
    def ph(key, side, cap, v='d'):
        return (f"<figure><div class='shell'><div class='screen' data-key='{key}' data-side='{side}'></div><div class='home'><i></i></div></div><figcaption>{cap}</figcaption></figure>")
    def pair(sid, states):
        chips = ''.join(f"<button data-state='{s}' aria-pressed='{str(i==0).lower()}'>{t}</button>" for i,(s,t) in enumerate(states))
        return (f"<div class='ctl states' data-sec='{sid}'>{chips}<button data-end='1' aria-pressed='false' class='endbtn'>Scrolled to End</button></div>"
                f"<div class='pair' id='p-{sid}' data-state='{states[0][0]}'>{ph('', 'before', 'Today (real render of the app code)')}{ph('', 'after', 'Proposed (live HTML)')}</div>")
    parts = []
    result = (W/'tools/spec_check_result.txt').read_text().strip() if (W/'tools/spec_check_result.txt').exists() else 'Not run yet.'
    parts.append("<header><p class='eyebrow'>Lensly · Cover, Gate and Onboarding · 2026-12-11 · Awaiting Approval · No App Code Changed</p><h1>The Gate and Onboarding in the Approved Look</h1>"
      f"<p class='lede'>{len(G['STATES'])} states of the password gate and onboarding, in the approved Lensly foundation. Same content, steps, warnings, refusals and keyboards as the app today. Only the look changes.</p>"
      "<nav><a href='#decisions'>Decisions</a><a href='#found'>Found While Drawing</a><a href='#screens'>Screens</a><a href='#cover'>Not Restyled</a><a href='#changes'>What Changes</a><a href='#shared'>Shared with Lumio</a><a href='#dropped'>Ideas Not Adopted</a><a href='#review'>Design Review</a><a href='#system'>System</a></nav></header>")
    parts.append("<section id='decisions'>" + md(section('## Decisions')).replace('<h3>', '<h2>', 1).replace('</h3>', '</h2>', 1).replace('<p>Recommendation', "<p class='rec'>Recommendation").replace("<li>Recommendation", "<li class='rec'>Recommendation") + "</section>")
    parts.append("<section id='found'><h2>Found While Drawing</h2><ul>"
      "<li>Today's app, rendered at 360 by 800 dp and font scale 2.0, cuts restore words to \"ABAN\" and suggestions to \"aba...\", and clips the password headline. The new layout shows them whole. The render scales text linearly; not checked on a phone.</li>"
      "<li>Today's screenshot of a completed restore still shows the keyboard, but the app puts it down at the 24th word. Both sides here show it down.</li>"
      "<li>The catalog update result shows Linea as a letter \"L\" although its logo is bundled. Kept as today here; worth its own issue.</li>"
      "<li>A wrong password on the unlock page clears the field with no message, also during a delay. Kept: a message would change behaviour.</li></ul></section>")
    parts.append("<section id='screens'><h2>Screens, Before and After</h2><div class='ctl' id='variant'><button data-v='d' aria-pressed='true'>Day · 411 dp</button><button data-v='n' aria-pressed='false'>Night · 411 dp</button><button data-v='s' aria-pressed='false'>Day · 360 dp, 200%</button><button data-v='sn' aria-pressed='false'>Night · 360 dp, 200%</button></div><p>The password pages are dark in every theme, today and proposed.</p></section>")
    for sid, title, where, states in SCREENS:
        parts.append(f"<section><h3>{title}</h3><p class='where'>{where}</p>{pair(sid, states)}</section>")
    figs = ''.join(f"<figure><img src='data:image/webp;base64,{webp(BEF/(k+'-d.png'))}' alt='Today: {k}' style='width:200px;border-radius:16px;display:block'><figcaption>{sid} {label(k)}</figcaption></figure>" for k, sid in G['UNCHANGED'].items() if (BEF/(k+'-d.png')).exists())
    parts.append("<section id='cover'><h2>Not Restyled: Camera and Gallery Cover</h2><p>The cover must look like a stock camera, so it keeps today's look. The gallery's password gate is the Unlock page above. Today's frames:</p><div class='row'>" + figs + "</div></section>")
    parts.append("<section id='changes'><h2>What Changes</h2>" + md(section('## 9. What Changes').split('\n',1)[1]) + "</section>")
    parts.append("<section id='shared'><h2>Shared with Lumio, and Distinct</h2>" + md(section('## 11. Shared').split('\n',1)[1]) + "<p>No Lumio file changes.</p></section>")
    parts.append("<section id='dropped'><h2>Ideas Not Adopted</h2>" + md(section('## 12. Ideas').split('\n',1)[1]) + "</section>")
    parts.append("<section id='review'><h2>Design Review</h2><p><b>Check script:</b> " + e(result) + "</p><p><b>Known gaps:</b></p>" + md(section('## 15. Known Gaps').split('\n',1)[1]) + "</section>")
    parts.append("<section id='system'><h2>Tokens, Type and Components</h2><p>Full text with every screen's measures: <code>spec.md</code> beside this page.</p><details><summary>Show</summary>" + md(SPEC[SPEC.index('## 1. Colour'):SPEC.index('## 8. Screens')]) + "</details></section>")

    page = """<!doctype html><html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>Lensly Gate and Onboarding Review</title><style>""" + fonts + """
*{box-sizing:border-box} body{margin:0;background:#EDE7DB;color:#2B2530;font:16px/1.55 Archivo,system-ui,sans-serif}
main{max-width:1120px;margin:0 auto;padding:0 16px 80px} header{padding:40px 0 8px} h1{font-size:clamp(28px,5vw,44px);line-height:1.1;margin:8px 0 16px} h2{font-size:26px;margin:0 0 10px} h3{margin:0;font-size:21px} h4{margin:20px 0 6px}
section{padding:36px 0 8px;border-top:1px solid #CFC6B4;margin-top:24px} .eyebrow{font:600 12px/1.4 Archivo;letter-spacing:.09em;text-transform:uppercase;color:#665E6B} .lede{font-size:19px;max-width:70ch} p{max-width:80ch} .where{margin:2px 0 8px;font:13px JBM,monospace;color:#665E6B}
nav{display:flex;flex-wrap:wrap;gap:6px 16px;margin-top:14px} a{color:#2A56A8} .rec{background:#FFFDF8;border-left:4px solid #F2A14A;padding:10px 14px}
.tw{overflow-x:auto} table{border-collapse:collapse;width:100%;font-size:14px;background:#FFFDF8} th,td{border:1px solid #E6DDCC;padding:7px 10px;text-align:left;vertical-align:top} code{font:13px JBM,monospace;overflow-wrap:anywhere} .sw{display:inline-block;width:14px;height:14px;border:1px solid #999;border-radius:3px;margin-right:6px;vertical-align:-2px}
.ctl{display:flex;flex-wrap:wrap;gap:8px;margin:10px 0} .ctl button{font:600 14px Archivo;border:1px solid #2B2530;background:transparent;color:#2B2530;border-radius:99px;padding:8px 14px;cursor:pointer} .ctl button[aria-pressed=true]{background:#2B2530;color:#FBF6EC} .ctl button[disabled]{opacity:.35;cursor:default} .endbtn{border-style:dashed!important}
#variant{position:sticky;top:0;z-index:9;background:#EDE7DB;padding:10px 0}
.row{display:flex;flex-wrap:wrap;gap:20px} .pair{display:flex;flex-wrap:wrap;gap:28px;align-items:flex-start;margin-top:12px} figure{margin:0} figcaption{font-size:14px;color:#665E6B;margin-top:8px;max-width:340px}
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
    else { s.scrollTop=0; const x=s.querySelector('[data-state] [data-m=error]'), t=x?x.closest('[data-state]'):s.querySelector('[data-state]'); if(t){ const a=t.getBoundingClientRect(), b=s.getBoundingClientRect(); if(a.bottom>b.bottom) s.scrollTop=Math.min(a.bottom-b.bottom+8, a.top-b.top-8)/k } } })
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
