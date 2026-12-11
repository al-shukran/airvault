#!/usr/bin/env python3
"""python3 -I review.py -> ../review.html, one self-contained local page."""
import base64, io, json, re, html
from pathlib import Path
from PIL import Image
W = Path(__file__).resolve().parent.parent; PNG = W/'png'; BEF = W/'before'
FOUND = W.parent/'2026-12-11-lensly-foundation'/'tools'/'review.py'
e = html.escape
b64 = lambda b: base64.b64encode(b).decode()
MD = re.search(r'(def md\(text\):.*?)\ndef section', FOUND.read_text(), re.S)[1]
exec(MD)
SPEC = (W/'spec.md').read_text()
def section(title):
    a = SPEC.index(title); b = SPEC.find('\n## ', a+3); return SPEC[a: b if b > 0 else len(SPEC)]
INDEX = json.loads((W/'tools/index.json').read_text())
V = ['d','n','s','sn']
SIZE = {'d':(411.43,954.29), 'n':(411.43,954.29), 's':(360,840), 'sn':(360,840)}

def webp(path, width):
    im = Image.open(path).convert('RGB'); h = round(im.height * width / im.width)
    buf = io.BytesIO(); im.resize((width, h), Image.LANCZOS).save(buf, 'WEBP', quality=72, method=5)
    return 'data:image/webp;base64,' + b64(buf.getvalue())

def after(name):
    t = (PNG/(name+'.html')).read_text()
    body = re.search(r'<body>(.*?)(?:<script>|</body>)', t, re.S)[1]
    js = re.search(r'<script>document\.fonts\.ready\.then\(\(\)=>\{(.*?)\}\)</script>', t, re.S)
    js = js[1].replace("document.getElementById('scroll')", "root.querySelector('#scroll')").replace('document.querySelector', 'root.querySelector') if js else ''
    return body, js

CSS_FRAME = re.sub(r'@font-face\{[^}]*\}', '', re.search(r'<style>(.*?)</style>', (PNG/(INDEX[0]['id']+'-d-'+INDEX[0]['pos'][0]+'.html')).read_text(), re.S)[1])
frames = {}
for s in INDEX:
    for pos in s['pos']:
        for v in V:
            name = f"{s['id']}-{v}-{pos}"
            body, js = after(name)
            frames[name] = {'a': body, 'j': js, 'b': webp(BEF/(name+'.png'), round(SIZE[v][0]))}

fonts = ''.join(f"@font-face{{font-family:{n};font-weight:{w};font-stretch:{s};src:url(data:font/ttf;base64,{b64((W/'fonts'/p).read_bytes())})}}" for n,p,w,s in [
    ('Archivo','archivo_variable.ttf','100 900','62% 125%'),('JBM','jetbrains_mono_variable.ttf','100 900','100%'),
    ('SpaceMono','space_mono_regular.ttf','400','100%'),('SpaceMono','space_mono_bold.ttf','700','100%')])

def shell(key, side, cap):
    return (f"<figure><div class='shell'><div class='screen' data-key='{key}' data-side='{side}'></div><div class='home'><i></i></div></div><figcaption>{cap}</figcaption></figure>")
NAMES = {'top':'Top','end':'Scrolled to End','focus':'At the State'}
def pair(s):
    chips = ''.join(f"<button data-pos='{p}' aria-pressed='{str(i==0).lower()}'>{NAMES[p]}</button>" for i,p in enumerate(s['pos'])) if len(s['pos']) > 1 else ''
    return (f"<article id='st-{s['id']}'><h3>{e(s['title'])}</h3><div class='ctl'>{chips}</div><div class='pair' data-id='{s['id']}' data-pos='{s['pos'][0]}'>"
            + shell('', 'b', 'Today (render of the app code)') + shell('', 'a', 'Proposed (live HTML)') + "</div></article>")

GROUPS = [('scan','Scan','SIGN-1, SIGN-2','ScanScreen.kt:41, QrScanner.kt:343'),('hold','Hold to Sign','SIGN-3, SIGN-16','HoldToSign.kt:98'),
 ('names','Recipient Names and Lookalikes','SIGN-4, SIGN-5','ReviewBlocks.kt:514'),('calls','Approvals, Router and Contract Calls','SIGN-6, SIGN-18, SIGN-20','ReviewScreen.kt:53'),
 ('typed','Typed Data, Row Strips and Message','SIGN-7, SIGN-8, SIGN-19','ReviewScreen.kt:140'),('btc','Bitcoin','SIGN-9, SIGN-10','ReviewScreen.kt:53'),
 ('sol','Solana','SIGN-11','ReviewScreen.kt:53'),('algo','Algorand','SIGN-12','ReviewScreen.kt:53'),('cancel','Cancel and Presigned Cancel','SIGN-16, SIGN-17','ReviewScreen.kt:53'),
 ('confirm','Confirm Password','not in the audit list','ConfirmPasswordScreen.kt:38'),('signature','Signature Code','SIGN-13','ShowQrScreen.kt:25'),('refused','Refused','SIGN-14','SignRefusedScreen.kt:48')]

P = []
P.append("<header><p class='eyebrow'>Lensly · Signing · 2026-12-11 · Mockups for Approval · No App Code Changed</p><h1>Every Signing Screen in the Approved Lensly Look</h1>"
 f"<p class='lede'>Signing is the one place where Lensly decides. These {len(INDEX)} states take the approved foundation's look and keep what the app does today: the same rows, sentences, warnings, checkboxes, refusals, read-to-end gate and hold.</p>"
 "<nav><a href='#found'>Found in Today's App</a>" + ''.join(f"<a href='#g-{g}'>{t}</a>" for g,t,_,_ in GROUPS)
 + "<a href='#changes'>What Changes</a><a href='#shared'>Shared with Lumio</a><a href='#dropped'>Ideas Not Adopted</a><a href='#spec'>Spec</a></nav></header>")
P.append("<div class='bar'><div class='ctl' id='variant'><button data-v='d' aria-pressed='true'>Day · 411 dp</button><button data-v='n' aria-pressed='false'>Night · 411 dp</button>"
 "<button data-v='s' aria-pressed='false'>Day · 360 dp, 200%</button><button data-v='sn' aria-pressed='false'>Night · 360 dp, 200%</button></div><div class='where'>At 200% the proposed side scales text in a straight line, a harsher test than the phone. Today's side uses Android's own scaling, so its text and key labels look smaller.</div></div>")
P.append("<section id='found'><h2>Found in Today's App</h2><p>Seen in renders of origin/master with the test fixtures; not checked on a phone. Each is worth its own issue whatever happens to this design.</p><ul>"
 "<li>360 dp, font scale 2.0, Confirm: \"3 tries left before this vault is erased\" is cut after \"vault is\". The word \"erased\" is not on screen.</li>"
 "<li>411 dp, normal font, transfer on an unknown network: the long Fee Note value squeezes its label to one letter per line (<a href='#st-outside'>see the frame</a>).</li>"
 "<li>Long review titles are cut with an ellipsis: \"Cancel Trans…\" at 200%, and at normal size \"HyperliquidTransaction:Wit…\", the signed type name.</li>"
 "<li>Two texts in the screenshot tests are not produced by any production code, so no frame here shows them: the caution \"This address has never received a transaction on this network.\" (still in the native transfer golden) and the refusal \"Chain ID mismatch…\" (golden sign_refused).</li>"
 "<li>A recipient that looks like a saved or own address shows the green \"No warnings\" row above its lookalike warning: the lookalike line belongs to the address row, not to the warning banner (<a href='#st-lookalike-own'>see the frame</a>). Drawn as today.</li></ul></section>")
for g, title, ids, where in GROUPS:
    states = [s for s in INDEX if s['group'] == g]
    P.append(f"<section id='g-{g}'><h2>{title}</h2><p class='where'>{ids} · {where} · {len(states)} states</p><div class='states'>" + ''.join(map(pair, states)) + "</div></section>")
P.append("<section id='changes'>" + md(section('## 12. What Changes')) + "</section>")
P.append("<section id='shared'>" + md(section('## 13. Shared with Lumio')) + "</section>")
P.append("<section id='dropped'>" + md(section('## 14. Ideas Not Adopted')) + "</section>")
P.append("<section id='spec'><h2>Spec for Implementers</h2><details><summary>Tokens, type, components, states, screens, platform mapping, gaps, rule conflicts</summary>"
 + ''.join(md(section(t)) for t in ('## 1. Screens','## 3. Colour','## 4. Type','## 5. Components','## 6. Hold','## 7. Screens','## 8. Platform','## 10. Foundation','## 11. Rule')) + "</details></section>")

PAGE_CSS = """
:root{--p:#F3EFE8;--s:#FFFDF8;--i:#2B2530;--i2:#665E6B;--l:#DDD5C6}
@media(prefers-color-scheme:dark){:root{--p:#0E0D11;--s:#1A181D;--i:#F5EFE4;--i2:#ABA3AE;--l:#36313B}}
*{box-sizing:border-box}body{margin:0;background:var(--p);color:var(--i);font:15px/1.55 Archivo,system-ui,sans-serif;overflow-wrap:break-word}
header,section,.bar{max-width:1200px;margin:0 auto;padding:20px 16px}.bar{position:sticky;top:0;z-index:5;background:var(--p);padding-top:8px;padding-bottom:8px;border-bottom:1px solid var(--l)}
h1{font-size:30px;line-height:1.2;font-stretch:114%;margin:6px 0}h2{font-size:22px;font-stretch:114%;margin:12px 0}h3{font-size:16px;margin:8px 0}h4{font-size:15px}
.eyebrow{text-transform:uppercase;letter-spacing:.08em;font-size:11px;color:var(--i2)}.lede{font-size:17px;max-width:70ch}.where,figcaption{color:var(--i2);font-size:13px}
nav{display:flex;flex-wrap:wrap;gap:6px 14px}a{color:inherit}.ctl{display:flex;flex-wrap:wrap;gap:6px;min-height:4px}
button{font:600 13px Archivo;padding:7px 12px;border-radius:999px;border:1px solid var(--l);background:var(--s);color:var(--i);cursor:pointer}button[aria-pressed=true]{background:var(--i);color:var(--p)}
.states{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(100%,560px),1fr));gap:24px}
.pair{display:flex;gap:16px;align-items:flex-start}.pair figure{margin:0;flex:1;min-width:0;max-width:300px}
.shell{background:#0b0b0d;border-radius:30px;padding:7px;width:100%}.screen{position:relative;overflow:hidden;border-radius:24px 24px 6px 6px;width:100%}
.screen>div,.screen>img{position:absolute;left:0;top:0;transform-origin:top left}.home{height:16px;display:flex;align-items:center;justify-content:center}.home i{width:90px;height:4px;border-radius:2px;background:#8a8690}
.tw{overflow-x:auto}table{border-collapse:collapse;font-size:13px;margin:8px 0}td,th{border:1px solid var(--l);padding:4px 8px;text-align:left;vertical-align:top}
.sw{display:inline-block;width:10px;height:10px;border-radius:2px;margin-right:6px}code{font-family:JBM,monospace;font-size:.92em;overflow-wrap:anywhere}ul{padding-left:20px}
@media(max-width:600px){.pair{gap:8px}.shell{padding:4px;border-radius:20px}.screen{border-radius:16px 16px 4px 4px}h1{font-size:23px}.bar .where{display:none}.bar button{padding:6px 10px;font-size:12px}}
"""
JS = """
const SIZE=__SIZE__, CSS=__CSS__, F=JSON.parse(document.getElementById('data').textContent);
let V='d';
function draw(el){
  let name, side=el.dataset.side;
  if(el.dataset.fix){const [id,pos]=el.dataset.fix.split(':'); name=id+'-'+V+'-'+pos}
  else{const p=el.closest('.pair'); name=p.dataset.id+'-'+V+'-'+p.dataset.pos}
  const [w,h]=SIZE[V], k=el.clientWidth/w, f=F[name];
  el.style.height=(h*k)+'px'; el.textContent='';
  if(side==='b'){const i=new Image(); i.src=f.b; i.alt='Today: '+name; i.style.width=w+'px'; i.style.transform='scale('+k+')'; el.appendChild(i); return}
  const host=document.createElement('div'); host.style.width=w+'px'; host.style.height=h+'px'; host.style.transform='scale('+k+')'; el.appendChild(host);
  const root=host.attachShadow({mode:'open'}); root.innerHTML='<style>:host{all:initial;display:block}'+CSS+'</style>'+f.a;
  if(f.j) document.fonts.ready.then(()=>new Function('root',f.j)(root));
}
const seen=new Set();
const io=new IntersectionObserver(es=>es.forEach(x=>{if(x.isIntersecting){seen.add(x.target); draw(x.target)} else if(seen.has(x.target)){seen.delete(x.target); x.target.textContent=''}}),{rootMargin:'600px'});
const screens=[...document.querySelectorAll('.screen')];
function size(){screens.forEach(el=>{const [w,h]=SIZE[V]; el.style.height=(h*el.clientWidth/w)+'px'}); seen.forEach(draw)}
size(); screens.forEach(el=>io.observe(el)); addEventListener('resize',size);
document.querySelector('#variant').addEventListener('click',ev=>{const b=ev.target.closest('button'); if(!b) return; V=b.dataset.v;
  document.querySelectorAll('#variant button').forEach(x=>x.setAttribute('aria-pressed',x===b)); size()});
document.querySelectorAll('article .ctl').forEach(c=>c.addEventListener('click',ev=>{const b=ev.target.closest('button'); if(!b) return;
  c.querySelectorAll('button').forEach(x=>x.setAttribute('aria-pressed',x===b)); const p=c.nextElementSibling; p.dataset.pos=b.dataset.pos; p.querySelectorAll('.screen').forEach(draw)}));
"""
js = JS.replace('__SIZE__', json.dumps(SIZE)).replace('__CSS__', json.dumps(CSS_FRAME))
data = json.dumps(frames).replace('</', '<\\/')
page = (f"<!doctype html><html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>Lensly Signing Design Review</title>"
        f"<style>{fonts}{PAGE_CSS}</style></head><body>{''.join(P)}<script type='application/json' id='data'>{data}</script><script>{js}</script></body></html>")
(W/'review.html').write_text(page)
print(len(frames), 'frames', round(len(page)/1e6, 1), 'MB')
