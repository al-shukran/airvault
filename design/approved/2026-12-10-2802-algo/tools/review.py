"""Writes review.html (live HTML afters in device shells, real screenshots as befores). Run: python3 tools/review.py"""
import json, pathlib
OUT = pathlib.Path(__file__).resolve().parents[1]
MAN = json.loads((OUT / "manifest.json").read_text())
S = 0.235
W, H = int(1080 * S), int(2400 * S)

def shell(inner, label, scroll=False):
    return f"<figure><div class='shell'><div class='scr'>{inner}</div></div><figcaption>{label}</figcaption></figure>"

def live(stem, label):
    return shell(f"<iframe src='png/{stem}.html' title='{stem}' scrolling='no'></iframe>", label)

def shot(path, label):
    return shell(f"<img src='{path}' alt='{label}'>", label)

def block(key, title, before_key, before_label, note, ends=False):
    def row(w, sc):
        items = []
        for t, n in (("light", "day"), ("dark", "night")):
            name = MAN.get(f"{key}-{w}-{sc}-{t}", {}).get("before", "")
            if before_key.startswith("t-") and t == "light" and not name.endswith("_light.png"):
                continue  # no day golden exists for this screen: the night one below stands for both
            items.append(shot(f"before/{before_key}-{w}-{sc}-{t}.png", f"Before, {n}"))
        items += [live(f"{key}-{w}-{sc}-{t}", f"After, {n}") for t, n in (("light", "day"), ("dark", "night"))]
        if any((OUT / f"png/{key}-{w}-{sc}-{t}-end.png").exists() for t in ("light", "dark")):
            items += [shot(f"png/{key}-{w}-{sc}-{t}-end.png", f"After, scrolled to the end, {n}") for t, n in (("light", "day"), ("dark", "night")) if (OUT / f"png/{key}-{w}-{sc}-{t}-end.png").exists()]
        return "<div class='row'>" + "".join(items) + "</div>"
    return (f"<section id='{key}'><h3>{title}</h3><p>{note}</p><p class='cap'>Before: {before_label}</p><h4>411 dp, 100% font</h4>{row(411, 1.0)}"
            f"<h4>360 dp, 130% font</h4>{row(360, 1.3)}</section>")

ACC = "real render of today's AccountScreen (origin/master, Roborazzi); status bar and top bar added above it. The grey box on the day Activity tab is the test's tap."
GOLD = "the nearest screen that exists today. Lumio has no Algorand transaction page, because there is no Algorand row to tap. This is the golden {} (411 dp, 100% only; one frame where no day golden exists)."

body = """<h1>#2802: Algorand Activity and Transaction Page</h1>
<p class='lead'><b>Problem.</b> An Algorand account's Activity tab says "Activity is not read for Algorand yet.". A sent, received or pending transaction cannot be seen, so a pending send's Cancel This Send is lost once the sent screen is closed.</p>
<p class='lead'><b>Change.</b> The EVM and Bitcoin rows and transaction page, filled with Algorand data. No new component. One layout rule (approved large-text D3 C) is applied to activity rows. Nothing here is built or published.</p>

<h2>Decisions Needed</h2>
<div class='dec'><h3>1. Long Amounts in an Activity Row</h3>
<p>Algorand amounts and unnamed asset IDs are long. Today the amount takes its full width first, so "Received" is cut to a few letters. Ruling of 2026-12-07 (#1796) says the activity row stays unchanged.</p>
<ul><li><b>A (recommended, drawn).</b> When a title would be cut, every row of the list moves its amount under the detail, as the approved large-text D3 C does for wallet rows. Nothing is cut; the list gets taller.</li>
<li><b>B.</b> Row unchanged. Titles and amounts are cut or wrap badly with large numbers, above all at 130% font.</li></ul></div>
<div class='dec'><h3>2. History That Moves Control or Empties the Account (Not Drawn)</h3>
<p>An Algorand transaction can rekey the account (another key takes control) or close it (the whole remaining balance leaves). The approved page has no place for either.</p>
<ul><li><b>A (recommended).</b> One extra address card on the page, titled "Control Moved To" or "Remaining Balance Sent To", and the amount includes what was closed out. Needs one more design frame.</li>
<li><b>B.</b> Show the transaction as a plain send and leave the rest to the explorer. The page would then understate what left.</li></ul></div>

<h2>Account Activity Tab</h2>
"""
body += block("a-rows", "Sent, Received, Asset Transfer, Opt-In, Pending, Not Sent", "account", ACC,
              "Rows are today's ActivityRowItem. New words: \"Opted In\" and \"Not Sent\". Algorand has no failed transaction on chain: \"Not Sent\" is only Lumio's own send that was never confirmed and no longer can be.")
body += block("a-long", "Large Amounts", "account", ACC, "The stress case of decision 1: millions of ALGO, billions of an unnamed asset, millions of USDC.")
body += block("a-loading", "Loading", "account", ACC, "Today's loading bar.")
body += block("a-empty", "Empty", "account", ACC, "Today's empty line. Shown only after a read that answered.")
body += block("a-failed", "Could Not Be Read", "account", ACC, "Today's chain failure note with Retry. Replaces the empty line when the read fails, so the tab never says there is no activity when Lumio does not know.")
body += block("a-stale", "Could Not Be Read, With Earlier Rows", "account", ACC, "The note sits above the rows read before. They stay.")
body += "<h2>Transaction Page</h2>"
body += block("t-sent", "Confirmed Send (USDC)", "t-sent", GOLD.format("transaction_detail"),
              "Today's page. \"Asset ID\" is a details row in place of \"Token Contract\": an Algorand asset is a number, not an address.")
body += block("t-pending", "Pending Send With Cancel This Send", "t-pending", GOLD.format("transaction_detail_pending_btc"),
              "The approved Pending Send card, unchanged. No gwei on Algorand. Cancel This Send opens the existing Algorand cancel review.")
body += block("t-received", "Received (Unnamed Asset)", "t-received", GOLD.format("transaction_detail"), "An asset with no unit name reads \"ASA\" and its ID, as elsewhere in Lumio. No price, so no dollar value.")
body += block("t-failed", "Not Sent", "t-failed", GOLD.format("transaction_detail"),
              "No block and no hash row, and no explorer link: the explorer has nothing to show. The line is shown only once the last valid round has passed.")
body += block("t-optin", "Opt-In", "t-optin", GOLD.format("transaction_detail"), "No other party. The fee is the only ALGO that left.")
body += """<h2>Where the History Comes From</h2>
<p>The Algonode indexer Lumio already calls to settle one transaction (<code>AlgorandAlgod.kt</code>, <code>INDEXERS</code>): <code>GET {mainnet|testnet}-idx.algonode.cloud/v2/accounts/{address}/transactions?limit=50&amp;next=…</code>. Keyless. The public address goes to the same host that already serves its balance. The pool is not in it: a pending row comes from Lumio's own record of the send. What a builder needs is in <code>spec.md</code>.</p>
<h2>What Changes</h2>
<table><tr><th>Kind</th><th>Change</th></tr>
<tr><td>Behaviour</td><td>Algorand history is read; Algorand rows open a transaction page; a pending send shows the card with Cancel This Send.</td></tr>
<tr><td>Copy, new</td><td>"Opted In", "Opted In to {asset}", "Not Sent", "Asset ID", "Algorand activity could not be read.", "This transaction was not confirmed and can no longer confirm. It moved nothing and paid no fee."</td></tr>
<tr><td>Copy, removed</td><td>"Activity is not read for Algorand yet."</td></tr>
<tr><td>Size</td><td>Activity rows with long amounts get one or two lines taller (decision 1).</td></tr></table>"""

css = """body{margin:0;padding:24px 28px 80px;background:#e9e6e0;color:#1d1a20;font:14px/1.5 -apple-system,system-ui,sans-serif;max-width:1500px}
h1{font-size:24px;margin:0 0 8px}h2{margin:36px 0 8px;font-size:19px;border-top:1px solid #cfc9bd;padding-top:20px}h3{margin:22px 0 4px;font-size:16px}h4{margin:12px 0 6px;font-size:12px;text-transform:uppercase;letter-spacing:.06em;color:#665e6b}
p{max-width:900px;margin:6px 0}.cap{color:#665e6b;font-size:12.5px}.dec{background:#fff8e6;border:1px solid #e5c77e;border-radius:10px;padding:2px 16px 8px;max-width:900px;margin:10px 0}
.row{display:flex;gap:18px;flex-wrap:wrap;align-items:flex-start}figure{margin:0}figcaption{font-size:11.5px;color:#665e6b;text-align:center;margin-top:4px;max-width:@Wpx}
.shell{background:#0b0a0c;border-radius:30px;padding:8px;box-shadow:0 6px 18px rgba(0,0,0,.25)}.scr{width:@Wpx;height:@Hpx;border-radius:23px;overflow:hidden}
.scr iframe{border:0;width:1080px;height:2400px;transform:scale(@S);transform-origin:0 0}.scr img{width:@Wpx;height:@Hpx;display:block}
table{border-collapse:collapse;max-width:900px}td,th{border:1px solid #cfc9bd;padding:4px 10px;text-align:left;vertical-align:top}code{font-size:12.5px;overflow-wrap:anywhere}
@media(max-width:600px){body{padding:16px 14px 60px}td,th{overflow-wrap:anywhere}.row{justify-content:center}}"""
css = css.replace("@W", str(W)).replace("@H", str(H)).replace("@S", str(S))
(OUT / "review.html").write_text(f"<!doctype html><html lang='en'><head><meta charset='utf-8'><title>#2802 Algorand Activity</title><style>{css}</style></head><body>{body}</body></html>")
print("review.html written")
