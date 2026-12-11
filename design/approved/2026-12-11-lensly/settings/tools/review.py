#!/usr/bin/env python3
"""python3 -I review.py -> ../review.html (local page; frames are read from ../png and ../before-framed)."""
import json, html
from pathlib import Path
W = Path(__file__).resolve().parent.parent
e = html.escape
INDEX = json.loads((W/'tools/index.json').read_text())
STATES = list(json.loads((W/'tools/states.json').read_text()))
L = lambda s: [tuple(x.split('=', 1)) for x in s.split('|')]
R = 'app/src/main/java/app/lensly/ui/'
S = 'shared/src/main/java/app/lensly/ui/'
SCREENS = [
 (1, 'Settings', R+'settings/SettingsScreen.kt:73', L('set1=Loaded|set1load=Loading|set1unv=Update Not Verified|set1dbulk=Bulk Cap Dialog|set1dunk=Unknown Calls Dialog')),
 (2, 'Change Application Password', S+'settings/ChangePasswordScreen.kt:99', L('set2cur=Current|set2chk=Checking|set2new=New|set2short=Too Short|set2weak=Too Weak|set2mis=Mismatch|set2chg=Changing|set2done=Changed')),
 (3, 'Set Duress Password', S+'settings/ChangePasswordScreen.kt:99', L('set3cur=Current|set3new=New|set3same=Same As App Password|set3mis=Mismatch|set3busy=Setting|set3done=Set')),
 (4, 'Remove Duress Password', R+'navigation/ShredRoutes.kt:79', L('set4pw=Password|set4chk=Checking|set4conf=Warning')),
 (5, 'Wrong Password Lockout (Undrawn States)', R+'settings/FailureCapScreen.kt:83', L('set5chg=Changed Values|set5load=Loading|set5busy=Checking|set5warn=3 Tries Left')),
 (6, 'Hide Delay', R+'settings/HideDelayScreen.kt:20', L('set6=Loaded|set6err=Out Of Range|set6load=Loading')),
 (7, 'Hidden Entry Gesture', S+'settings/EntryGestureScreen.kt:53', L('set7=Choose')),
 (8, 'Gesture Change Flow', R+'navigation/EntryGestureRoutes.kt:50', L('set8pw=Password|set8chk=Checking|set8warn=3 Tries Left|set8prac=Practice')),
 (9, 'Proxy Policy', R+'settings/ProxyPolicyScreen.kt:58', L('set9=Warn And Confirm|set9def=Unchanged|set9pw=Password|set9busy=Checking')),
 (10, 'Bitcoin Policy', R+'settings/BitcoinPolicyScreen.kt:18', L('set10=Loaded|set10load=Loading')),
 (11, 'Fee Warnings', R+'settings/FeeWarningScreen.kt:23', L('set11=Loaded|set11err=Out Of Range|set11load=Loading')),
 (12, 'Networks', R+'settings/NetworksScreen.kt:74', L('set12=All|set12exp=Expanded Row|set12test=Testnets')),
 (13, 'Tokens', R+'settings/TokensScreen.kt:57', L('set13=All|set13chain=One Chain')),
 (14, 'Approved Contracts', R+'settings/ApprovedContractsScreen.kt:56', L('set14=Two Calls|set14none=No Match|set14empty=Empty')),
 (15, 'Third-Party Licences', S+'settings/ThirdPartyLicencesScreen.kt:68', L('set15=Short Notice|set15real=Real Notice|set15load=Loading')),
 (16, 'Erase Lensly', R+'navigation/ShredRoutes.kt:56', L('set16pw=Password|set16chk=Checking|set16conf=Warning|set16busy=Erasing')),
 (17, 'Delete Wallet: Warning', R+'navigation/ShredRoutes.kt:32', L('set17conf=Warning|set17busy=Deleting')),
 (18, 'Delete Wallet: Password (Shred Screen)', R+'wallet/ShredScreen.kt:34', L('set18=Password|set18chk=Checking')),
 (19, 'Show Recovery Words', R+'wallet/ShowSecretScreen.kt:52', L('set19pw=Password|set19chk=Checking|set19pwwarn=1 Try Left|set19warn=Warning|set19words=Word 3 Of 24|set19last=Word 24 Of 24|set19pass=Passphrase|set19key=Single Key')),
]
POS = {'': 'Top', 'end': 'End', 'u': 'Update Row', 'm': 'Middle', 'c': 'Catalog', 'w': 'Whitelist', '2': 'Second Gesture', '3': 'Third Gesture'}
missing = set(STATES) - {s for *_, st in SCREENS for s, _ in st}
assert not missing, missing

def table(head, rows):
    return "<div class='tw'><table><tr>" + ''.join(f'<th>{e(h)}</th>' for h in head) + '</tr>' + ''.join('<tr>' + ''.join(f'<td>{e(c)}</td>' for c in r) + '</tr>' for r in rows) + '</table></div>'
def ul(items): return '<ul>' + ''.join(f'<li>{e(i)}</li>' for i in items) + '</ul>'
def phone(src, kind, cap, key=''):
    el = f"<img loading='lazy' alt='{cap}'>" if kind == 'img' else f"<iframe scrolling='no' title='{cap}'></iframe>"
    return f"<figure><div class='shell' {key}>{el.replace('>', f' src={chr(34)}{src}{chr(34)}>', 1) if src else el}</div><figcaption>{cap}</figcaption></figure>"

CHANGES = [
 'Colours, type and radii come from the approved foundation. Amber buttons, sliders and radio marks become ink; amber stays only where the foundation uses it (backspace, progress dots).',
 'Settings rows and groups lose their white cards and become full-width rows split by hairlines. Group order, row order, labels and subtitles are unchanged.',
 'Headlines on flow screens change from capitals (CURRENT, WARNING) to Title Case. The words are the same.',
 'Header titles wrap to two or three lines instead of ending in dots ("Wrong Pass...", "Duress Pas...").',
 'At 200% text the content scrolls and the field, status line and keyboard stay on screen (foundation decision D3). Warnings come first.',
 'Status messages under a password field are shown whole instead of being cut at a fixed height.',
 'The Words / Passphrase and Mainnets / Testnets filters use the foundation segmented control.',
 'Recovery words are lowercase (foundation decision D4) and the word size is fitted to the width.',
 'The Show Secret "Hide" button and the "Never Photograph" chip take the foundation shapes.',
 'Delete Wallet confirm button wraps to two lines instead of "Delete ...".',
 'Keyboard: colour only. Keys, positions, sizes and labels are those of the app.',
]
NOT_ADOPTED = [
 'Any new row, step, warning, default, limit or timeout from the Clear Air proposal pages. Where the proposal and the app differ in behaviour, the app is drawn.',
 'A shred progress screen with an overwrite counter ("Overwriting 3 of 5"). The app has no such screen; while it erases, the two buttons are disabled.',
 'A theme setting. Lensly follows the phone.',
 'A "Try It" practice link on the gesture list. The app asks for practice only inside the change flow.',
]
SHARED = [
 ('Palette (warm paper / ink, amber spark, rose error)', 'Shared family', 'Same hues. Lensly values are its own tokens in ClearAirColors.kt.'),
 ('Type (Archivo wide titles, JetBrains Mono for addresses)', 'Shared', 'Same fonts.'),
 ('Settings rows', 'Shared look', 'Hairline rows with chevron.'),
 ('Keyboard', 'Lensly only', "Lensly's own secure keyboard. Lumio uses the system keyboard."),
 ('Password steps and step bars', 'Lensly only', 'Offline vault flows.'),
 ('Navigation bar, action dock, network activity', 'Lumio only', 'Not on any Lensly settings screen.'),
]
FOUND = [
 "Set Duress Password at 200% text (360 dp): the app's layout does not scroll, so the keyboard is pushed off the screen and only the number row shows (Current, New, Confirm).",
 'Lockout warning at 200% text: "3 tries left before this vault is erased" is cut after "is", so the word "erased" is lost. The "1 try left" line is cut the same way.',
 'Delete Wallet at 200% text: the confirm button reads "Delete ...".',
 "These come from renders of the app code (origin/master fe7e4f7dd, Robolectric, linear font scaling). Not checked on a phone. They are worth issues whatever happens to this design.",
]

def build():
    nav = [('approve','What To Approve'),('decisions','Decisions'),('found','Found While Drawing'),('screens','Screens'),('changes','What Changes'),('shared','Shared With Lumio'),('dropped','Ideas Not Adopted'),('review','Design Review')]
    p = []
    p.append("<header><p class='eyebrow'>Lensly · Settings And Secrets · 2026-12-11 · Awaiting Approval · No App Code Changed</p><h1>Settings And Secrets In The Approved Foundation Look</h1>"
             "<p>Lensly's settings, erase, delete and recovery-word screens still use the old look. These frames apply the approved foundation to them. Every frame shows what the app does today: same content, steps, warnings, keyboard and navigation.</p>"
             "<nav>" + ''.join(f"<a href='#{a}'>{t}</a>" for a, t in nav) + "</nav></header>")
    p.append("<section id='approve'><h2>What To Approve</h2><p>The look of the 19 screens below (SET-1 to SET-19). Detail for the build is in <a href='spec.md'>spec.md</a>.</p></section>")
    p.append("<section id='decisions'><h2>Decisions</h2><p>Decision (2026-12-11): Wipe, Delete Wallet and Remove (duress) use a red button.</p></section>")
    p.append("<section id='found'><h2>Found While Drawing</h2>" + ul(FOUND) + "</section>")
    p.append("<section id='screens'><h2>Screens, Before And After</h2><p>Left: today, a render of the app code with a status bar added. Right: proposed, live HTML.</p><div class='ctl' id='variant'>"
             + ''.join(f"<button data-v='{v}' aria-pressed='{str(v=='d').lower()}'>{t}</button>" for v, t in [('d','Day · 411 dp'),('n','Night · 411 dp'),('s','Day · 360 dp, 200%'),('sn','Night · 360 dp, 200%')]) + "</div></section>")
    for n, title, where, states in SCREENS:
        chips = ''.join(f"<button data-s='{s}' aria-pressed='{str(i==0).lower()}'>{e(t)}</button>" for i, (s, t) in enumerate(states))
        p.append(f"<section class='scr' id='set{n}'><h3>SET-{n} · {e(title)}</h3><p class='where'>{e(where)}</p><div class='ctl states'>{chips}</div><div class='ctl pos'></div>"
                 "<div class='pair'>" + phone('', 'img', 'Today') + phone('', 'frame', 'Proposed') + "</div></section>")
    p.append("<section id='changes'><h2>What Changes</h2>" + ul(CHANGES) + "</section>")
    p.append("<section id='shared'><h2>Shared With Lumio, And Distinct</h2>" + table(['Part','Shared Or Distinct','Note'], SHARED) + "</section>")
    p.append("<section id='dropped'><h2>Ideas Not Adopted</h2>" + ul(NOT_ADOPTED) + "</section>")
    rev = W/'tools/review_notes.json'
    notes = json.loads(rev.read_text()) if rev.exists() else ['Checks not run yet.']
    p.append("<section id='review'><h2>Design Review</h2>" + ul(notes) + "</section>")
    data = {k: v for k, v in INDEX.items()}
    css = """*{box-sizing:border-box;margin:0;padding:0}:root{color-scheme:light dark}body{font:15px/1.5 system-ui,sans-serif;background:#f4f2ee;color:#211d25;padding:0 16px 64px;max-width:1040px;margin:0 auto}
@media(prefers-color-scheme:dark){body{background:#17151a;color:#eee8f0}.tw table,th,td{border-color:#3a353f!important}a{color:#8dbbff}}
header,section{padding:24px 0 0}h1{font-size:26px;line-height:1.2;margin:8px 0}h2{font-size:20px;margin:16px 0 8px}h3{font-size:17px;margin:8px 0}p,ul{margin:8px 0}ul{padding-left:20px}
.eyebrow,.where{font-size:12px;opacity:.7;overflow-wrap:anywhere}nav a{display:inline-block;margin:4px 12px 4px 0}.ctl{display:flex;flex-wrap:wrap;gap:6px;margin:8px 0}
button{font:inherit;font-size:13px;padding:6px 12px;border-radius:999px;border:1px solid #8884;background:none;color:inherit;cursor:pointer}button[aria-pressed=true]{background:#2b2530;color:#fbf6ec}
#variant{position:sticky;top:0;background:#f4f2ee;padding:8px 0;z-index:2}.dec figure{width:min(290px,100%)}@media(prefers-color-scheme:dark){#variant{background:#17151a}button[aria-pressed=true]{background:#fbf6ec!important;color:#2b2530!important}}.pair{display:flex;flex-wrap:wrap;gap:24px;align-items:flex-start}
figure{width:min(380px,100%)}.shell{position:relative;width:100%;overflow:hidden;border:1px solid #8886;border-radius:20px}.shell img,.shell iframe{position:absolute;top:0;left:0;border:0;transform-origin:0 0}
figcaption{font-size:12px;opacity:.7;margin-top:4px;text-align:center}.tw{overflow-x:auto}table{border-collapse:collapse}th,td{border:1px solid #ccc;padding:6px 10px;text-align:left;vertical-align:top}"""
    js = """
const IDX=__IDX__, SIZE={d:[411.43,954.29],n:[411.43,954.29],s:[360,840],sn:[360,840]}, POS=__POS__;
let variant='d';
function fit(shell){const v=shell.dataset.v||variant,[w,h]=SIZE[v],k=shell.clientWidth/w,el=shell.firstElementChild;
 el.style.width=w+'px';el.style.height=h+'px';el.style.transform='scale('+k+')';shell.style.height=(h*k+2)+'px';}
function draw(sec){const st=sec.querySelector('.states [aria-pressed=true]').dataset.s, names=IDX[st+'-'+variant]||[];
 const bar=sec.querySelector('.pos'), pre=st+'-'+variant; let cur=sec.dataset.pos||''; const have=names.map(n=>n.slice(pre.length+1));
 if(!have.includes(cur))cur=have[0]; bar.innerHTML=have.length>1?have.map(x=>'<button data-p="'+x+'" aria-pressed="'+(x===cur)+'">'+(POS[x]||x)+'</button>').join(''):'';
 const name=pre+(cur?'-'+cur:''), shells=sec.querySelectorAll('.shell'), img=shells[0].firstElementChild, fr=shells[1].firstElementChild;
 img.src='before-framed/'+name+'.png'; if(fr.getAttribute('src')!=='png/'+name+'.html')fr.src='png/'+name+'.html'; shells.forEach(fit);}
const secs=[...document.querySelectorAll('.scr')];
const io=new IntersectionObserver(es=>es.forEach(en=>{if(en.isIntersecting){en.target.dataset.live=1;draw(en.target)}}),{rootMargin:'900px'});
secs.forEach(s=>{io.observe(s);s.querySelectorAll('.shell').forEach(fit);
 s.addEventListener('click',ev=>{const b=ev.target.closest('button');if(!b)return;
  if(b.dataset.s){s.querySelectorAll('.states button').forEach(x=>x.setAttribute('aria-pressed',x===b));s.dataset.pos='';}
  else s.dataset.pos=b.dataset.p; draw(s);});});
document.getElementById('variant').addEventListener('click',ev=>{const b=ev.target.closest('button');if(!b)return;variant=b.dataset.v;
 document.querySelectorAll('#variant button').forEach(x=>x.setAttribute('aria-pressed',x===b));secs.forEach(s=>{if(s.dataset.live)draw(s);else s.querySelectorAll('.shell').forEach(fit)});});
addEventListener('resize',()=>document.querySelectorAll('.shell').forEach(fit));
""".replace('__IDX__', json.dumps(data)).replace('__POS__', json.dumps(POS))
    # the variant bar must stay on screen across all screen sections, so it is moved out of its section
    body = ''.join(p)
    bar_from = body.index("<div class='ctl' id='variant'>"); bar_to = body.index('</div>', bar_from) + 6
    bar = body[bar_from:bar_to]; body = body[:bar_from] + body[bar_to:]
    cut_at = body.index("<section class='scr'")
    body = body[:cut_at] + "<div class='screens'>" + bar + body[cut_at:].replace("<section id='changes'>", "</div><section id='changes'>")
    (W/'review.html').write_text(f"<!doctype html><html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>Lensly Settings And Secrets</title><style>{css}</style></head><body>{body}<script>{js}</script></body></html>")

build()
