#!/usr/bin/env python3
"""python3 -I review.py  ->  ../review.html  (local page; befores are PNGs, afters are the live HTML frames in iframes)."""
import html, json, re, sys
from pathlib import Path
from PIL import Image

HERE = Path(__file__).resolve().parent; W = HERE.parent; PNG = W/'png'; BEF = W/'before'
sys.dont_write_bytecode = True
e = html.escape
g = {'__file__': str(HERE/'gen.py'), '__name__': 'lib'}
exec(compile((HERE/'gen.py').read_text(), str(HERE/'gen.py'), 'exec'), g)
LIST, VARIANTS, PAL = g['LIST'], g['VARIANTS'], g['PAL']

def before_name(sid, v, end):
    return f"{sid}-{v}{'-end' if end else ''}"

def make_before(name, v):
    """Today's real render under the same 40 dp status bar the after frames draw (taken from the after frame)."""
    src, aft = BEF/(name+'.png'), PNG/(name+'.png')
    if not src.exists(): return False
    if not aft.exists(): aft = PNG/(name.removesuffix('-end')+'.png')
    dpr = VARIANTS[v][4]; sb = round(40*dpr)
    body = Image.open(src).convert('RGB')
    strip = Image.open(aft).convert('RGB').crop((0, 0, body.width, sb))
    theme = VARIANTS[v][3]
    old = tuple(int(PAL[theme]['bg'][i:i+2], 16) for i in (1, 3, 5)); new = body.getpixel((2, 2))
    if sum(abs(a-b) for a, b in zip(new, old)) < 60:
        strip.putdata([new if max(abs(p[i]-old[i]) for i in range(3)) <= 3 else p for p in strip.getdata()])
    out = Image.new('RGB', (body.width, sb+body.height)); out.paste(strip, (0, 0)); out.paste(body, (0, sb))
    out.save(PNG/('before-'+name+'.png'), optimize=True)
    return True

def md(text):
    out = []; lines = text.splitlines(); i = 0
    inline = lambda s: re.sub(r'\*\*([^*]+)\*\*', r'<b>\1</b>', re.sub(r'`([^`]+)`', r'<code>\1</code>', e(s, quote=False)))
    while i < len(lines):
        l = lines[i]
        if l.startswith('|'):
            rows = []
            while i < len(lines) and lines[i].startswith('|'): rows.append([c.strip() for c in lines[i].strip('|').split('|')]); i += 1
            head, body = rows[0], [r for r in rows[1:] if not set(''.join(r)) <= set('-: ')]
            def cell(c):
                sw = f"<i class='sw' style='background:{c}'></i>" if re.fullmatch(r'#[0-9A-F]{6}', c) else ''
                return f"<td>{sw}{inline(c)}</td>"
            out.append("<div class='tw'><table><tr>"+''.join(f"<th>{inline(h)}</th>" for h in head)+'</tr>'+''.join('<tr>'+''.join(map(cell, r))+'</tr>' for r in body)+'</table></div>'); continue
        m = re.match(r'(#{1,4}) (.*)', l)
        if m: out.append(f"<h{min(len(m[1])+1,5)}>{inline(m[2])}</h{min(len(m[1])+1,5)}>")
        elif re.match(r'(\d+\.|-) ', l):
            items = []
            while i < len(lines) and re.match(r'(\d+\.|-) ', lines[i]): items.append(lines[i]); i += 1
            tag = 'ul' if items[0].startswith('-') else 'ol'
            out.append(f"<{tag}>"+''.join(f"<li>{inline(re.sub(r'^(\d+\.|-) ', '', x))}</li>" for x in items)+f'</{tag}>'); continue
        elif l.strip(): out.append(f"<p>{inline(l)}</p>")
        i += 1
    return '\n'.join(out)

def spec_section(title):
    p = W/'spec.md'
    if not p.exists(): return ''
    s = p.read_text(); a = s.index(title); b = s.find('\n## ', a+3)
    return s[a: b if b > 0 else len(s)].split('\n', 1)[1]

def build():
    frames = {}
    groups = []   # (row, screen, [(sid, label)])
    for sid, row, screen, label in LIST:
        if groups and groups[-1][1] == screen: groups[-1][2].append((sid, label)); groups[-1][0].add(row)
        else: groups.append([{row}, screen, [(sid, label)]])
        for v in VARIANTS:
            for end in (False, True):
                name = before_name(sid, v, end)
                a = (PNG/(name+'.html')).exists()
                b = make_before(name, v)
                if a or b: frames[name] = [int(a), int(b)]
    content = (W/'tools/review_text.html').read_text()
    secs = []; nav = []
    for rows, screen, states in groups:
        gid = states[0][0]
        ids = ', '.join(sorted(rows))
        nav.append(f"<a href='#s-{gid}'>{e(screen)}</a>")
        chips = ''.join(f"<button data-state='{s}' aria-pressed='{str(i == 0).lower()}'>{e(t)}</button>" for i, (s, t) in enumerate(states))
        phone = lambda side, cap: f"<figure><div class='shell'><div class='screen' data-side='{side}'></div><div class='home'><i></i></div></div><figcaption>{cap}</figcaption></figure>"
        secs.append(f"<section id='s-{gid}'><h3>{e(screen)}</h3><p class='where'>{ids} &middot; {e(g['WHERE'].get(screen, ''))}</p>"
                    f"<div class='ctl states'>{chips}<button data-end='1' aria-pressed='false' class='endbtn'>Scrolled to End</button></div>"
                    f"<div class='pair' data-state='{states[0][0]}'>{phone('before', 'Today (real render of the app code)')}{phone('after', 'Proposed (live HTML)')}</div></section>")
    system = ''
    if (W/'spec.md').exists():
        s = (W/'spec.md').read_text()
        system = ("<section id='system'><h2>Spec</h2><p>The same text is in <code>spec.md</code> beside this page.</p><details><summary>Tokens, type, components, screens, platform, motion, accessibility</summary>"
                  + md(s[s.index('## 1.'):s.index('## What Changes')]) + "</details></section>")
        changes = "<section id='changes'><h2>What Changes</h2>" + md(spec_section('## What Changes')) + "</section>"
        changes += "<section id='dropped'><h2>Ideas Not Adopted</h2>" + md(spec_section('## Ideas Not Adopted')) + "</section>"
        changes += "<section id='shared'><h2>Shared with Lumio, and Distinct</h2>" + md(spec_section('## Shared with Lumio')) + "</section>"
        changes += "<section id='check'><h2>Design Review</h2>" + md(spec_section('## Design Review')) + "</section>"
    else:
        changes = ''
    fonts = "@font-face{font-family:Archivo;font-weight:100 900;font-stretch:62% 125%;src:url(fonts/archivo_variable.ttf)}@font-face{font-family:JBM;font-weight:100 900;src:url(fonts/jetbrains_mono_variable.ttf)}"
    page = ("<!doctype html><html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>Lensly Home Area Review</title><style>" + fonts + CSS +
            "</style></head><body><main>" + content + "<nav>" + ''.join(nav) + "</nav>"
            "<div id='variant' class='ctl'><button data-v='d' aria-pressed='true'>Day</button><button data-v='n' aria-pressed='false'>Night</button>"
            "<button data-v='s' aria-pressed='false'>Small Phone, 200% Text</button><button data-v='sn' aria-pressed='false'>200% Text, Night</button></div>"
            + ''.join(secs) + changes + system + "</main><script>const F=" + json.dumps(frames) + ";" + JS + "</script></body></html>")
    (W/'review.html').write_text(page)
    print('review.html', len(page)//1000, 'KB', len(frames), 'frames', len(groups), 'screens')

CSS = '''
*{box-sizing:border-box} body{margin:0;background:#EDE7DB;color:#2B2530;font:16px/1.55 Archivo,system-ui,sans-serif}
main{max-width:1120px;margin:0 auto;padding:0 16px 80px} header{padding:40px 0 8px} h1{font-size:clamp(28px,5vw,44px);line-height:1.1;margin:8px 0 16px} h2{font-size:26px;margin:0 0 10px} h3{margin:0;font-size:21px} h4{margin:20px 0 6px}
section{padding:32px 0 8px;border-top:1px solid #CFC6B4;margin-top:24px;scroll-margin-top:64px} .eyebrow{font:600 12px/1.4 Archivo;letter-spacing:.09em;text-transform:uppercase;color:#665E6B} .lede{font-size:19px;max-width:70ch} p,li{max-width:80ch} .where{margin:2px 0 8px;font:13px JBM,monospace;color:#665E6B;overflow-wrap:anywhere}
nav{display:flex;flex-wrap:wrap;gap:6px 16px;margin-top:20px} a{color:#2A56A8} .rec{background:#FFFDF8;border-left:4px solid #F2A14A;padding:10px 14px;max-width:80ch}
.tw{overflow-x:auto} table{border-collapse:collapse;width:100%;font-size:14px;background:#FFFDF8} th,td{border:1px solid #E6DDCC;padding:7px 10px;text-align:left;vertical-align:top} code{font:13px JBM,monospace;overflow-wrap:anywhere} .sw{display:inline-block;width:14px;height:14px;border:1px solid #999;border-radius:3px;margin-right:6px;vertical-align:-2px}
.ctl{display:flex;flex-wrap:wrap;gap:8px;margin:10px 0} .ctl button{font:600 14px Archivo;border:1px solid #2B2530;background:transparent;color:#2B2530;border-radius:99px;padding:8px 14px;cursor:pointer} .ctl button[aria-pressed=true]{background:#2B2530;color:#FBF6EC} .ctl button[disabled]{opacity:.35;cursor:default} .endbtn{border-style:dashed!important}
#variant{position:sticky;top:0;z-index:9;background:#EDE7DB;padding:10px 0}
.pair{display:flex;flex-wrap:wrap;gap:28px;align-items:flex-start;margin-top:12px} figure{margin:0} figcaption{font-size:14px;color:#665E6B;margin-top:8px}
.shell{background:#0C0B0E;border-radius:44px;padding:8px 8px 0;display:inline-block;box-shadow:0 24px 40px -28px rgba(43,37,48,.6)} .screen{overflow:hidden;border-radius:36px 36px 4px 4px;position:relative} .screen img{display:block;width:100%;height:100%} .screen iframe{border:0;display:block;transform-origin:0 0} .home{height:22px;display:flex;align-items:center;justify-content:center} .home i{display:block;width:110px;height:4px;border-radius:2px;background:#8A828D}
.none{display:flex;align-items:center;justify-content:center;height:100%;color:#ABA3AE;padding:24px;text-align:center}
'''
JS = r'''
let V='d';
function fill(pair){
  const sec=pair.parentElement, ctl=sec.querySelector('.states'), endb=ctl.querySelector('.endbtn');
  const base=pair.dataset.state+'-'+V, has=!!F[base+'-end']; endb.disabled=!has;
  const key=base+(has&&endb.getAttribute('aria-pressed')==='true'?'-end':'');
  const small=V[0]==='s', W=small?360:411.43, H=(small?800:914.29)+40, k=Math.min(340/W,(Math.min(document.documentElement.clientWidth,1120)-48)/W);
  pair.querySelectorAll('.screen').forEach(el=>{
    el.style.width=(W*k)+'px'; el.style.height=(H*k)+'px';
    const side=el.dataset.side, f=F[key]||[0,0];
    if(el.dataset.key===key+k) return; el.dataset.key=key+k;
    if(side==='before') el.innerHTML=f[1]?'<img loading="lazy" alt="Today: '+key+'" src="png/before-'+key+'.png">':'<div class="none">Today the screen does not scroll further.</div>';
    else el.innerHTML=f[0]?'<iframe loading="lazy" scrolling="no" title="Proposed: '+key+'" src="png/'+key+'.html" style="width:'+Math.ceil(W)+'px;height:'+Math.ceil(H)+'px;transform:scale('+k+')"></iframe>':'<div class="none">The proposed screen does not scroll further.</div>';
  });
}
function render(){ document.querySelectorAll('.pair').forEach(fill) }
document.querySelectorAll('#variant button').forEach(b=>b.onclick=()=>{V=b.dataset.v;document.querySelectorAll('#variant button').forEach(x=>x.setAttribute('aria-pressed',x===b));render()});
document.querySelectorAll('.states').forEach(c=>c.querySelectorAll('button').forEach(b=>b.onclick=()=>{
  if(b.dataset.end){ b.setAttribute('aria-pressed', b.getAttribute('aria-pressed')!=='true') }
  else { c.querySelectorAll('[data-state]').forEach(x=>x.setAttribute('aria-pressed',x===b)); c.parentElement.querySelector('.pair').dataset.state=b.dataset.state }
  render() }));
render(); addEventListener('resize',render);
'''
build()
