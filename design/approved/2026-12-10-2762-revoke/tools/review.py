"""review.html: before and after for every state, live frames in device shells, decisions and copy. Run after gen.py."""
import html, json, pathlib
OUT = pathlib.Path(__file__).resolve().parents[1]
data = json.loads((OUT / "tools/data.json").read_text())
man = json.loads((OUT / "manifest.json").read_text())
COPY = {r[0]: r for r in data["COPY"]}

def shell(label, inner):
    return f"<figure><div class='shell'><div class='scr'>{inner}</div></div><figcaption>{label}</figcaption></figure>"
def live(stem, label):
    return shell(label, f"<iframe loading='lazy' src='png/{stem}.html' scrolling='yes' title='{stem}'></iframe>")
def still(stem, label):
    return shell(label, f"<img loading='lazy' src='before/{stem}.png' alt='before {stem}'>")

WHY = {
 "rs-done": "The approved package stops at \"on its way\". This is the one end that may say the approval is revoked.",
 "rs-unread": "Confirmed is not the same as revoked. Lumio says it has not seen the 0 yet and keeps reading.",
 "rs-notzero": "The transaction worked but the spender can still move the token (a newer approval, or a token that ignores the call).",
 "rs-reverted": "Same page as a send that did not go through, with the fact that matters here: the spender may still be able to move the token, and a fee was paid.",
 "rs-dropped": "Another transaction took the nonce. No fee for this one. Separate words from reverted.",
 "rs-nottaken": "Missing from D4. The send's words (\"Your 0 USDC is still in ...\") would be wrong for a revoke.",
 "rs-unknown": "Missing from D4. The revoke may or may not be out.",
 "rv-readfail": "One page for every failed read. The approval stays in view, with one retry.",
 "rv-estimate": "Refused (decision 2026-12-10). Try Again runs the same check; it cannot skip it.",
 "rv-nofunds": "Missing from D4 and common: no ETH on that network. Without it the user signs on Lensly and the send then fails. Question 1.",
 "rv-zero": "Good news, not an error. No signing, no fee.",
 "list-failed": "The row keeps the allowance (the risk) and adds what happened to the revoke. A running revoke still reads \"Revoking / Confirming\".",
 "no-network": "The built screen shows only a footnote, which reads like \"nothing found\". Question 2.",
 "no-address": "Same problem, other cause. Question 2.",
}
GROUPS = [("After the revoke is sent", ["rs-done", "rs-unread", "rs-notzero", "rs-reverted", "rs-dropped", "rs-nottaken", "rs-unknown"]),
          ("The review cannot be built", ["rv-readfail", "rv-estimate", "rv-nofunds", "rv-zero"]),
          ("The list", ["list-failed"]), ("Nothing to check", ["no-network", "no-address"])]
QS = [
 ("1. Not enough ETH for the network fee", "<b>A (recommended):</b> say so on the review and do not offer Show to Lensly. No wasted signing round; one new refusal.<br><b>B:</b> keep Show to Lensly; the network refuses after signing and the user sees \"Nothing Was Sent\".", "#rv-nofunds"),
 ("2. No network on, or no Ethereum address", "<b>A (recommended):</b> note \"Approvals Were Not Checked\" with Open Networks or Open Wallets. Cannot be read as clean.<br><b>B:</b> keep the built footnote-only screen. No work; reads like an empty result.", "#no-network"),
 ("3. Confirmed, but the allowance is not 0", "<b>A (recommended):</b> Revoke Again as the main button. One tap to a fresh review.<br><b>B:</b> only Done and View on Explorer. Simpler; the user finds the row in the list again.", "#rs-notzero"),
]

parts = []
for title, keys in GROUPS:
    parts.append(f"<h2>{title}</h2>")
    for k in keys:
        row = COPY[k]
        src = man[f"{k}-411-1.0-light"]["before"]
        blocks = "".join(f"<li>{html.escape(b.strip())}</li>" for b in row[3].split(" | "))
        a = [still(f"{k}-411-1.0-light", "Before, day"), still(f"{k}-411-1.0-dark", "Before, night"),
             live(f"{k}-411-1.0-light", "After, day"), live(f"{k}-411-1.0-dark", "After, night")]
        b = [still(f"{k}-360-1.3-light", "Before, day"), still(f"{k}-360-1.3-dark", "Before, night"),
             live(f"{k}-360-1.3-light", "After, day"), live(f"{k}-360-1.3-dark", "After, night")]
        parts.append(f"<section id='{k}'><h3>{html.escape(row[1])}</h3><p>{html.escape(WHY[k])}</p>"
                     f"<p class='src'>Before: {html.escape(src)}.</p><div class='row'>{''.join(a[:2])}<span class='arrow'>&rarr;</span>{''.join(a[2:])}</div>"
                     f"<details><summary>360 dp, 130% font</summary><div class='row'>{''.join(b[:2])}<span class='arrow'>&rarr;</span>{''.join(b[2:])}</div></details>"
                     f"<details><summary>Exact copy</summary><ul>{blocks}</ul></details></section>")

qs = "".join(f"<div class='q'><h3><a href='{a}'>{t}</a></h3><p>{o}</p></div>" for t, o, a in QS)
txt = "".join(f"<tr><td>{html.escape(a)}</td><td>{html.escape(b)}</td><td>{html.escape(c)}</td></tr>" for a, b, c in data["TEXTONLY"])
page = f"""<!doctype html><html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>
<title>Revoke States (#2762)</title><style>
:root{{--w:260px}} body{{margin:0;background:#e9e6df;color:#201c24;font:15px/1.5 -apple-system,system-ui,sans-serif}} main{{max-width:1220px;margin:0 auto;padding:24px 20px 80px}}
h1{{font-size:28px;margin:0 0 6px}} h2{{margin:40px 0 8px;border-bottom:2px solid #201c24}} h3{{margin:26px 0 4px;font-size:18px}} a{{color:inherit}}
.src{{color:#665e6b;font-size:13px;margin:2px 0 10px}} .row{{display:flex;gap:14px;align-items:flex-start;overflow-x:auto;padding-bottom:6px}} .arrow{{align-self:center;font-size:24px}}
figure{{margin:0;flex:none;text-align:center}} figcaption{{font-size:12px;color:#665e6b;margin-top:6px}}
.shell{{width:var(--w);padding:6px;background:#111;border-radius:34px}} .scr{{width:var(--w);height:calc(var(--w)*20/9);border-radius:28px;overflow:hidden}}
.scr img{{width:100%;display:block}} .scr iframe{{border:0;width:1080px;height:2400px;transform-origin:0 0;transform:scale(calc(260/1080))}}
details{{margin-top:8px}} summary{{cursor:pointer;font-weight:600}} .q{{background:#fff;border-radius:14px;padding:4px 18px 8px;margin:10px 0}}
table{{border-collapse:collapse;width:100%;background:#fff}} td,th{{border:1px solid #d8d2c6;padding:6px 10px;text-align:left;vertical-align:top;font-size:14px}}
@media (max-width:620px){{.arrow{{display:none}}}}
</style></head><body><main>
<h1>Revoke States the Approved Frames Lack</h1>
<p>#2762 T6, D4. The approved package shows a revoke up to "on its way". These are the ends and refusals after it. Nothing is built. The rule used everywhere: only a read of 0 says "revoked"; every other end says the spender may still be able to move the token.</p>
<p><b>What changes:</b> new states of existing pages, no new component. Two screens already built change (no network, no address). New refusal if Question 1 is A.</p>
<h2>Three Choices</h2>{qs}
{''.join(parts)}
<h2>Text-Only Changes</h2><table><tr><th>Where</th><th>Send today</th><th>Revoke</th></tr>{txt}</table>
</main></body></html>"""
(OUT / "review.html").write_text(page)
print("review.html", len(page))
