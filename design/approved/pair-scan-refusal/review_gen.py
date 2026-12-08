
import base64,os
D=os.path.dirname(os.path.abspath(__file__))
TXT="""This code has the same wallet ID as Family Wallet, but different keys. Lumio did not update the wallet. If this is your Lensly, remove the wallet in Lumio and pair again."""
def img(p): return 'data:image/png;base64,'+base64.b64encode(open(os.path.join(D,p),'rb').read()).decode()
opts=[('A','Card Below the Viewfinder','The refusal moves out of the camera into a card under it. The camera keeps its bar and brackets and shows no caption.','Text is readable body type on a solid card; nothing overlaps the camera; camera height does not change. Costs one card (about 100 dp at 100%), and the caption leaves the camera for refusals.',1),
('B','Message Panel With Scan Again','The refusal replaces the viewfinder with a panel of the same size, with the text and a Scan Again button.','Clearest at a stressful moment and gives an action, but adds a new button and a camera-off state. That is behaviour, so the owner must rule on it.',0),
('C','Camera Grows, Brackets Stay Clear','The camera grows by the extra lines (+68 dp at 100%); the brackets stay put and the caption sits under them.','Keeps the one-caption design and the mono type, but the layout jumps when a refusal shows and the mono text sits on the live picture.',0)]
def row(o):
    k,t,d,tr,rec=o
    cells=''.join(f'<figure><img src="{img(f"png/{k}-{th}-{sz}.png")}"><figcaption>{k} {th} {sz}</figcaption></figure>' for th in ('dark','light') for sz in ('normal','large'))
    badge='<span class=rec>Recommended</span>' if rec else ''
    return f'<section><h2>Option {k}: {t} {badge}</h2><p>{d}</p><p><b>Trade-off:</b> {tr}</p><div class=g>{cells}</div></section>'
bef=''.join(f'<figure><img src="{img(p)}"><figcaption>{c}</figcaption></figure>' for p,c in [('before/before-dark.png','Today, dark (real, clipped)'),('before/before-light.png','Today, light (real, clipped)'),('before/wrapped-dark.png','Wrapped to 4 lines, dark (real, overlaps brackets)'),('before/wrapped-light.png','Wrapped to 4 lines, light (real, overlaps brackets)'),('png/before-dark-large.png','Today at 200%, dark (generated)'),('png/before-light-large.png','Today at 200%, light (generated)')])
html=f'''<!doctype html><meta charset=utf-8><title>Design 1901 Scan Refusal</title><style>
body{{font:15px/1.5 -apple-system,Helvetica,sans-serif;max-width:1500px;margin:24px auto;padding:0 20px;color:#222}}
.g{{display:flex;gap:14px;overflow-x:auto}}figure{{margin:0;flex:none;width:250px}}img{{width:250px;border:1px solid #ccc;border-radius:8px}}figcaption{{font-size:12px;color:#666}}
.rec{{background:#2b8a3e;color:#fff;font-size:12px;padding:2px 8px;border-radius:10px}}section{{margin:28px 0;border-top:1px solid #ddd;padding-top:10px}}</style>
<h1>Pair Scan Refusal: Where the Text Goes (#1901, PR #2906)</h1>
<p><b>Problem:</b> the status caption is one line (SegmentedViewfinder.kt:106, maxLines 1), so the 4-line refusal is cut; wrapped, it overlaps the bottom brackets. Other long pairing refusals clip the same way.</p>
<p>Text, word for word: "{TXT}" Frames: 360 dp, density 1.75, 100% and 200% font scale, dark and light. Large frames are full page (taller than the screen).</p>
<section><h2>Before</h2><div class=g>{bef}</div></section>
{''.join(row(o) for o in opts)}
<section><h2>Recommendation</h2><p>Option A. It fixes the clip and the overlap with no new behaviour, keeps the camera steady, and uses the same body type as the rest of the screen. It also fits every other long pairing refusal.</p>
<p><b>Open decisions:</b> (1) A, B or C. (2) If B: the "Scan Again" label and camera-off state are new behaviour. (3) Whether short statuses stay in the camera (they do in A).</p></section>'''
open(os.path.join(D,'review.html'),'w').write(html)
