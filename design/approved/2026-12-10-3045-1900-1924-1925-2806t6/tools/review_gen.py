#!/usr/bin/env python3
"""Writes review.html (Design rule I): one section per item, real goldens as before, live HTML frames as after. Run: python3 -I tools/review_gen.py"""
import pathlib, html, json
ROOT = pathlib.Path(__file__).resolve().parent.parent
V = [("411-1.0-light", "411 dp · 100% · day"), ("411-1.0-dark", "411 dp · 100% · night"), ("360-1.3-light", "360 dp · 130% · day"), ("360-1.3-dark", "360 dp · 130% · night")]
E = html.escape

def live(item, name):
    cells = []
    for v, cap in V:
        p = f"{item}/html/{name}-{v}.html"
        cells.append(f"<figure><div class=ph><iframe loading=eager src='{p}'></iframe></div><figcaption>{cap} · live, scrolls</figcaption></figure>")
    return "<div class=g>" + "".join(cells) + "</div>"
def before(item, files):
    return "<div class=g>" + "".join(f"<figure><div class=ph><img src='{item}/before/{f}'></div><figcaption>Before · {E(c)}</figcaption></figure>" for f, c in files) + "</div>"
def texts(rows):
    tr = "".join(f"<tr><td>{'<b class=new>NEW</b>' if n else 'existing'}</td><td>{E(w)}</td><td>{E(t)}</td></tr>" for n, w, t in rows)
    return f"<table><tr><th></th><th>Where</th><th>Text, word for word</th></tr>{tr}</table>"
def dec(rows):
    li = "".join(f"<li><b>{E(k)}.</b> {E(v)}</li>" for k, v in rows)
    return f"<div class=q><h4>Decisions (Owner-Approved, 2026-12-10)</h4><ul>{li}</ul></div>"
def q(n, title, opts, rec, trade):
    li = "".join(f"<li><b>{E(k)}.</b> {E(v)}</li>" for k, v in opts)
    return f"<div class=q><h4>Question {n}: {E(title)}</h4><ol type=A>{li}</ol><p><b>Trade-off:</b> {E(trade)}</p><p class=rec><b>Recommendation:</b> {E(rec)}</p></div>"

S = []
# ---------------- 3045
S.append(("3045", "#3045 Lensly: One Unreadable App Record Refuses Only That App", f"""
<p><b>Problem.</b> Today one App record that does not decode (Bitcoin, Solana or Algorand) hides the whole wallet: it leaves every list, every sign path refuses it, and Delete Wallet (only on the wallet page) cannot be reached.</p>
<p><b>Decision (2026-12-09).</b> One unreadable App record refuses only that App; the wallet stays listed with Delete Wallet or re-derive. Drawn with Bitcoin; Solana and Algorand use the same frames with their name and logo.</p>
<h3>Before</h3>{before('3045', [('wallets_five_wallets.png', 'Wallets (golden, day)'), ('wallet_detail_apps.png', 'Wallet page (golden, day)')])}
<p class=cap>Today the damaged wallet is simply absent from Wallets and Home, so no before frame of it exists; the goldens show the same wallets healthy.</p>
<h3>After 1 · Wallets: the wallet stays, with one caution line</h3>{live('3045', 'wallets')}
<h3>After 2 · Wallet page: the App row says it could not be read</h3>{live('3045', 'wallet-detail')}
<p class=cap>Delete Wallet stays where it is today (the ⋮ menu and the wallet-name sheet); Ethereum opens and signs as before.</p>
<h3>After 3 · Tapping the unreadable App</h3>{live('3045', 'app-unreadable')}
<p class=cap>Set Up Bitcoin Again re-derives the App; Delete Wallet opens today's Delete Wallet flow (App Password, warning, confirmation). A sign request for that App is refused as today.</p>
<h3>Texts</h3>{texts([(1, 'Wallets row, under the count', 'Bitcoin App could not be read'), (1, 'Wallet page, App row caption', 'Could not be read'),
 (1, 'App page, banner title', 'This App Could Not Be Read'), (1, 'App page, banner', 'Lensly could not read what it stored for the Bitcoin App of Seed wallet, so it cannot show, change or sign with its accounts.'),
 (1, 'App page, banner', "The wallet's other Apps are not affected."), (1, 'App page, heading', 'What You Can Do'),
 (1, 'App page, option', 'Set Up Bitcoin Again'), (1, 'App page, option text', "Lensly makes the Bitcoin App again from this wallet's secret, as when you first added it. Bitcoin accounts you added later, and their names, labels and groups, are not brought back."),
 (0, 'App page, option (label of today\'s action)', 'Delete Wallet'), (1, 'App page, option text', 'Removes Seed wallet and all its Apps from this phone. Lensly asks for your App Password first.'),
 (1, 'App page, buttons', 'Set Up Bitcoin Again · Delete Wallet'), (0, 'Unchanged', 'Wallets, Wallet, Apps, Manage Apps, Tip: press and hold the wallet name for its options')])}
{dec([('Set Up Bitcoin Again', 'Lensly erases the unreadable record and makes a fresh App, as when the App is first added (option A). Accounts added later, their names, labels and groups are not brought back, as the option text says.')])}
"""))
# ---------------- 1900
S.append(("1900", "#1900 Lumio: Pairing Review Lists Address Book Changes", f"""
<p><b>Problem.</b> A pairing QR can carry an Address Book; a crafted one can map a trusted name to another address. The review listed only a count.</p>
<p><b>Decision (2026-12-07).</b> The review lists the entries that are New, Changed or Removed against the stored book, each with name, network and full address in groups of 4, and the rest as "{{n}} unchanged". Save and Update are not gated.</p>
<p><b>State today.</b> The behaviour and texts are already built on master with design-system defaults (goldens pair_review_book_changes, pair_review_book_new). This round decides the look only.</p>
<h3>Before (built, golden, night)</h3>{before('1900', [('pair_review_book_changes.png', 'Update with changes'), ('pair_review_book_new.png', 'First pairing, all New')])}
<h3>After · Update with changes (same fixture: 1 Changed, 1 New, 2 Removed, 1 unchanged)</h3>{live('1900', 'pair-review-changes')}
<p><b>What changes, looks only:</b> (1) the CHANGED eyebrow takes the caution colour (sparkText), because a changed address is the case the issue is about; (2) "Was" moves to its own caption line above the old address, behind a 2 dp rule, instead of a sans word glued to a mono run; (3) Removed entries show their address in ink2, since they leave the book; (4) a hairline between entries of one group, as the New list already has. Copy, order, buttons and behaviour are unchanged.</p>
<h3>Texts</h3>{texts([(0, 'Eyebrows', 'CHANGED · 1, NEW · 1, REMOVED · 2'), (0, 'Changed note', 'Was 0x5aAe b605 3F3E 94C9 b9A0 9f33 6694 35E7 Ef1B eAed'), (0, 'Changed note (name)', 'Was named {name}'), (0, 'Count line', '1 unchanged'), (0, 'Buttons', 'Update · Cancel')])}
"""))
# ---------------- 1924
S.append(("1924", "#1924 Lumio Bitcoin: Inscription, Rune and Unchecked Coins", f"""
<p><b>Problem.</b> Lumio could spend a coin that holds an inscription or rune, or one whose ordinals check failed, in Use Max or automatic selection, with nothing on the review.</p>
<p><b>Decision (2026-12-01, plan 2026-12-07).</b> Such coins stay out of Use Max and automatic selection unless confirmed; the confirmation is a tick on the review, with a Coins row and a warning; Use Max shows a note naming what it left out.</p>
<p><b>State today.</b> Built on master by PR #2841 with design-system defaults (ClearAirAlertNote, the shared confirm row of #1894). <b>No look change is proposed:</b> the after frames draw the built screen in the sizes and theme no golden has (day, 130%), for approval as built.</p>
<h3>Before (built, golden, night)</h3>{before('1924', [('bitcoin_send_review_held_coins.png', 'Review, tick not set'), ('bitcoin_send_amount_use_max_note.png', 'Amount, Use Max note')])}
<h3>After · Review with held coins (as built)</h3>{live('1924', 'review-held-coins')}
<h3>After · Amount page, Use Max note (as built)</h3>{live('1924', 'amount-use-max-note')}
<h3>Texts (all existing, from the plan)</h3>{texts([(0, 'Review row', 'Coins · 2 Marked, 1 Unchecked'), (0, 'Warning', 'This send spends 2 coins with inscriptions or runes and 1 coin that could not be checked. Inscriptions or runes on these coins can leave your wallet with this send.'), (0, 'Tick', 'I accept spending these coins.'), (0, 'Hint', 'Tick the box to show this send.'), (0, 'Use Max note', 'Use Max left out 1 coin with an inscription or rune and 1 coin that could not be checked. They stay in your wallet, 0.0009 BTC in total.')])}
"""))
# ---------------- 1925
S.append(("1925", "#1925 Lumio Bitcoin: Effective Fee Rate Above the Chosen One", f"""
<p><b>Problem.</b> When change is below dust Lumio adds it to the fee, so the fee can be well above the chosen rate, and the review did not say why.</p>
<p><b>Decision (2026-12-01).</b> When the effective rate is above the chosen one, the review shows it with a short reason; the row appears only then.</p>
<p><b>State today.</b> Built on master (golden bitcoin_send_review_effective_rate): row "Effective Rate" after Fee, with the reason under it. The review shows no chosen rate anywhere, so "15.0 sat/vB" alone does not say it is above anything.</p>
<h3>Before (built, golden, night)</h3>{before('1925', [('bitcoin_send_review_effective_rate.png', 'Review, change added to the fee')])}
<h3>After · the note names the chosen rate first</h3>{live('1925', 'review-effective-rate')}
<h3>Texts</h3>{texts([(0, 'Row', 'Effective Rate · 15.0 sat/vB'), (1, 'Row note, first sentence (format "You chose {rate} sat/vB.")', 'You chose 12.0 sat/vB.'), (0, 'Row note', 'Change of 330 sats was too small to send back, so it was added to the fee.')])}
"""))
# ---------------- 2806 T6
S.append(("2806-t6", "#2806 T6 Lensly: Also Signed: Its Cancel, for Bitcoin, Solana and Algorand", f"""
<p><b>Problem.</b> The pre-signed cancel is drawn for EVM only (frame presign-lensly, approved in the #2764 package). T6 needs the banner sentence and the section rows for the other three chains, naming what each cancel spends and pays.</p>
<p><b>Rules used.</b> Pattern and the two fixed sentences "Whoever holds the signed cancel can send it." and "It moves no funds away from you, and it can stop this send only if it confirms first." from the EVM frame. Cancel shapes from the #2764 package (spec-round3 §4.3): Bitcoin, all inputs of the send to one output of the same account with a higher absolute fee; Solana, 0 SOL to the sender with the same durable nonce ("lands" instead of "confirms", as the Lumio Solana cancel says); Algorand, 0 ALGO to the sender with the same lease and rounds (#2797), no fee claim. Data from the #2764 cancel frames (0.73 BTC, 2,400 SOL, 18,000 ALGO). The Lensly lease caution stays as today until #2798 decides it.</p>
<h3>Before (Lensly review today, golden, day)</h3>{before('2806-t6', [('bitcoin_review_warnings.png', 'Bitcoin review'), ('solana_plain_transfer.png', 'Solana review'), ('algorand_review_usdc_transfer.png', 'Algorand review')])}
<p class=cap>The approved EVM frame: <a href='2806-t6/html/presign-lensly-411-1.0-dark.html'>presign-lensly night</a> · <a href='2806-t6/html/presign-lensly-411-1.0-light.html'>day</a>.</p>
<h3>After · Bitcoin</h3>{live('2806-t6', 'presign-btc')}
<h3>After · Solana</h3>{live('2806-t6', 'presign-sol')}
<h3>After · Algorand</h3>{live('2806-t6', 'presign-algo')}
<p class=cap>As in the EVM frame, the chain's own detail sections (Inputs, Instructions, Transaction) sit between the banner and "Also Signed: Its Cancel" and are left out of the frames; the button reads "Hold to Sign Both".</p>
<h3>Texts</h3>{texts([
 (1, 'Bitcoin banner', 'Lensly also signs a cancel for this send: the same 2 coins back to this same account, fee 0.00003916 BTC. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first.'),
 (1, 'Bitcoin rows', 'Spends · Same 2 coins as this send / To · Your account · Savings / Amount · 0.74996084 BTC / Fee Rate · 22.0 sat/vB / Network Fee · 0.00003916 BTC'),
 (1, 'Solana banner', 'Lensly also signs a cancel for this send: 0 SOL to this same account, same nonce, max fee 105000 lamports. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it lands first.'),
 (0, 'Solana rows (labels of the approved EVM frame)', 'To · Your account · Sol 0 / Value · 0 SOL'),
 (1, 'Solana rows', 'Nonce Account · Same as this send / Priority Fee · 100000 lamports / Max Fee · 105000 lamports'),
 (1, 'Algorand banner', 'Lensly also signs a cancel for this send: 0 ALGO to this same account, same lease and rounds, fee 0.01 ALGO. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first.'),
 (0, 'Algorand rows (labels of the approved EVM frame)', 'To · Your account · Algo 0 / Value · 0 ALGO'),
 (1, 'Algorand rows', 'Lease · Same as this send / Valid Rounds · Same as this send / Fee · 0.01 ALGO'),
 (0, 'Approved (EVM frame)', 'Also Signed: Its Cancel · Hold to Sign Both · Reject'),
 (0, 'Existing Algorand caution', 'This transaction carries a lease: another transaction with the same lease cannot be confirmed until round 47,812,340.')])}
<p>Each sentence holds only if Lensly checks it before it shows anything (the T3 pattern, CancelShape): Solana, same nonce account and nonce value, 0 lamports to the signing account, fee payer the signing account; Algorand, 0 ALGO from and to the signing account, no close-to, no rekey, same lease, FirstValid, LastValid and genesis. Bitcoin: the output rule in the decision below.</p>
{dec([('Bitcoin cancel outputs', "Lensly checks that the cancel has exactly one output, to an address Lensly derives itself for the signing account (from the PSBT derivation data), worth the inputs less the fee, with a fee above the send's (option A). The banner sentences stay as drawn."), ('Solana and Algorand rows', 'The To and Value rows take the labels of the approved EVM frame (presign-lensly) and are existing text.')])}
"""))

nav = "".join(f"<a href='#{k}'>{E(t.split(':')[0])}</a>" for k, t, _ in S)
body = "".join(f"<section id='{k}'><h2>{E(t)}</h2>{c}</section>" for k, t, c in S)
page = f"""<!doctype html><meta charset=utf-8><title>AirVault Design Round 2026-12-10</title><style>
@font-face{{font-family:Archivo;src:url(3045/fonts/archivo_variable.ttf);font-weight:100 900;font-stretch:62% 125%}}
body{{font:15px/1.55 Archivo,-apple-system,Helvetica,sans-serif;font-stretch:95%;max-width:1240px;margin:0 auto;padding:20px;color:#2B2530;background:#FBF6EC}}
h1{{font-stretch:114%;font-size:28px}} h2{{font-stretch:114%;font-size:22px;margin-top:0}} h3{{font-size:16px;margin:26px 0 8px}}
nav{{position:sticky;top:0;background:#FBF6EC;padding:8px 0;border-bottom:1px solid #E6DDCC;display:flex;flex-wrap:wrap;gap:14px;z-index:3}} nav a{{color:#2A56A8}}
section{{margin:34px 0;padding-top:16px;border-top:2px solid #E6DDCC}}
.g{{display:flex;flex-wrap:wrap;gap:16px}} figure{{margin:0;width:270px}} figcaption,.cap{{font-size:12.5px;color:#665E6B}}
.ph{{width:270px;height:600px;overflow:hidden;border-radius:30px;border:6px solid #1F1C22;background:#000;position:relative;box-sizing:content-box}}
.ph iframe{{width:1080px;height:2400px;border:0;transform:scale(.25);transform-origin:0 0}} .ph img{{width:270px;height:600px;object-fit:cover;object-position:top}}
table{{border-collapse:collapse;width:100%;font-size:13.5px}} td,th{{border-bottom:1px solid #E6DDCC;padding:6px 8px;text-align:left;vertical-align:top}}
.new{{background:#F2A14A;color:#2B2530;padding:1px 6px;border-radius:6px;font-size:11px}}
.q{{background:#FFFDF8;border:1px solid #E6DDCC;border-left:4px solid #F2A14A;border-radius:12px;padding:12px 16px;margin-top:18px}} .q h4{{margin:0 0 6px}} .rec{{color:#166B35}}
@media (max-width:600px){{figure{{width:100%}} .ph{{width:calc(100% - 12px);height:auto;aspect-ratio:9/20}} .ph iframe{{transform:scale(var(--k,.3))}} body{{padding:10px}} table{{table-layout:fixed;word-break:break-word}}}}
</style>
<h1>AirVault Design Round, 2026-12-10</h1>
<p>Five items, each approved on its own. Before = real Roborazzi goldens from master; after = live HTML frames (scroll inside a phone to see the end) at 411 dp / 100% and 360 dp / 130%, day and night. <b class=new>NEW</b> marks every new string. The two earlier questions are decided; see Decisions (Owner-Approved) in #3045 and #2806 T6.</p>
<p>Every after frame shows the phone's status bar (time and icons, 40 dp, as the Clear Air design system and the approved frames draw it). The before goldens have none: Roborazzi does not draw system bars.</p>
<p><b>To approve:</b> #3045 (new state) · #1900 (four look changes) · #1924 (approve as built, no change) · #1925 (one new sentence) · #2806 T6 (three banner sentences and section rows).</p>
<nav>{nav}</nav>{body}"""
(ROOT / "review.html").write_text(page)
print("ok", len(page))
