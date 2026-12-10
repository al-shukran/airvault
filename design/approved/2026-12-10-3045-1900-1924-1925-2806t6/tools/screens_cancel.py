"""Round 3 of #2764: Cancel (straight-through) and Replace (advanced) on EVM, Bitcoin, Solana and Algorand, plus the Lensly cancel review.

Base: round-2 kit and screens (kit_ui.py, screens_2764.py). Facts: round3/replacement-avenues.md, round3/solana/source-findings.md.
Sample data is illustrative: txids are sha256 of a seed and do not exist on chain; addresses are well-formed samples.
"""
import hashlib, pathlib, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from kit_ui import F, frame
from kit2 import groups, short, esc
from screens_2764 import hero, diamond, slider
from screens_2762 import transfer_mark
import lensly_kit as LK

def hx(seed, n):
    return hashlib.sha256(seed.encode()).hexdigest()[:n]
def b58(seed, n):
    al = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    h = hashlib.sha512(seed.encode()).digest() + hashlib.sha512((seed + "+").encode()).digest()
    return "".join(al[b % 58] for b in h[:n])
def b32(seed, n):
    al = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    h = hashlib.sha512(seed.encode()).digest() + hashlib.sha512((seed + "+").encode()).digest()
    return "".join(al[b % 32] for b in h[:n])
def sid(t):
    g = groups(t)
    return " ".join(g[:2]) + " … " + " ".join(g[-2:])
def nb(t):
    return t.replace(" ", "&nbsp;")

OWN_ETH = "0x102030405060708090112131415161718191122D"
WRONG_ETH = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2"
LENA_ETH = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
OWN_BTC = "bc1qk3v8d2x7m9wq4hn5tz6yj0pr8cfe3lsa2u7k2m"
WRONG_BTC = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"
LENA_BTC = "bc1q5nvh3pwxgxu24erzjqlyf4x067r4yz3umy38l0"
OWN_SOL = "9wQd" + b58("own-sol", 36) + "Vb8a"
WRONG_SOL = "4Nd1" + b58("wrong-sol", 36) + "DB4T"
LENA_SOL = "7tark5iZaRrMfGKtKy1aqpGuRgoxbE6ec7Z5Qa4Jc5xr"
NONCE_ACCT = "HnS18W5oqY7uRb2fDz3JN6tPcGi4Lk9VeXa2mQwT3pZr"
OWN_ALGO = "QW3T" + b32("own-algo", 52) + "G4"
WRONG_ALGO = "MXQ4" + b32("wrong-algo", 52) + "EQ"
LENA_ALGO = "IJBEEQSCK3RTYHWJ6GHBQ5MJ2NV3XUCDLW4PGY7KZFAOS6TERV2Q5XH4AM"
LEASE = "K7f2Qm9xTz3vLp8Wd1Ry6NcJ4hGs0BaEuYkXo5iMqVw="

# Per chain: every number and fact sentence the screens use.
CH = {
 "eth": dict(sym="ETH", amt="4.85 ETH", fiat="$20,785.65", net="Ethereum", own="PulsarNova", idx="#5", wallet="Air 1", own_addr=OWN_ETH,
   wrong=WRONG_ETH, lena=LENA_ETH, logo="ETH", netlogo="Ethereum", ago="9 min ago",
   tx=["0x" + hx("eth-1", 64), "0x" + hx("eth-2", 64), "0x" + hx("eth-3", 64)],
   fee1="Max fee 0.0000504 ETH · 2.4 gwei", feeC="Max fee 0.000294 ETH · 14 gwei",
   stuck="Its max fee, 2.4 gwei, is below what blocks take now, about 6.8 gwei, so it can wait for a long time.",
   slot_label="Same Nonce", slot="Nonce 41", slot_sub="The nonce of your send",
   c_sends="0 ETH", c_sends_sub="To PulsarNova #5, your own address",
   c_fee="0.000294 ETH", c_fee_sub="At most · 14 gwei, above your send's 2.4 gwei",
   c_lead="Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the two can confirm.",
   win="Your 4.85 ETH stays in PulsarNova. You pay only the cancel's fee, at most 0.000294 ETH.",
   rule="The higher fee most likely wins, but your send can still confirm first.",
   step="Waiting for the network to confirm the transaction.", block="In block 21,404,117", paid="0.000189 ETH",
   ),
 "usdc": dict(sym="USDC", amt="25,000 USDC", fiat="$25,000.00", net="Ethereum", own="PulsarNova", idx="#5", wallet="Air 1", own_addr=OWN_ETH,
   wrong=WRONG_ETH, lena=LENA_ETH, logo="USDC", netlogo="Ethereum", ago="9 min ago",
   tx=["0x" + hx("usdc-1", 64), "0x" + hx("usdc-2", 64)],
   fee1="Max fee 0.000156 ETH · 2.4 gwei", feeC="Max fee 0.000294 ETH · 14 gwei",
   stuck="Its max fee, 2.4 gwei, is below what blocks take now, about 6.8 gwei, so it can wait for a long time.",
   slot_label="Same Nonce", slot="Nonce 41", slot_sub="The nonce of your send",
   c_sends="0 ETH", c_sends_sub="To PulsarNova #5, your own address. No USDC moves.",
   c_fee="0.000294 ETH", c_fee_sub="At most · 14 gwei, above your send's 2.4 gwei",
   c_lead="Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the two can confirm.",
   win="Your 25,000 USDC stays in PulsarNova. You pay only the cancel's fee, at most 0.000294 ETH.",
   rule="The higher fee most likely wins, but your send can still confirm first.",
   step="Waiting for the network to confirm the transaction.", block="In block 21,404,117", paid="0.000189 ETH"),
 "btc": dict(sym="BTC", amt="0.73 BTC", fiat="$79,145.87", net="Bitcoin", own="Savings", idx="", wallet="Air 1", own_addr=OWN_BTC,
   wrong=WRONG_BTC, lena=LENA_BTC, logo="BTC", netlogo="BTC", ago="38 min ago",
   tx=[hx("btc-1", 64), hx("btc-2", 64), hx("btc-3", 64)],
   fee1="Fee 0.00000627 BTC · 3 sat/vB", feeC="Fee 0.00003916 BTC · 22 sat/vB",
   stuck="Its fee, 3 sat/vB, is below what blocks take now, about 18 sat/vB, so it can wait for hours or days.",
   slot_label="Same Coins", slot="2 Coins", slot_sub="The coins your send spends",
   c_sends="0.74996084 BTC", c_sends_sub="Both coins, less the fee, to Savings, your own address",
   c_fee="0.00003916 BTC", c_fee_sub="22 sat/vB, above your send's 3 sat/vB",
   c_lead="Lumio spends the same 2 coins as your send, back to your own address, with a higher fee. Only one of the two can confirm.",
   win="The 0.73 BTC stays with you: 0.74996084 BTC comes back to Savings, both coins less the cancel's fee.",
   rule="The higher fee most likely wins, but if a block already holds your send, the cancel is refused.",
   step="Usually 10–60 minutes for the first confirmation", block="In block 874,302", paid="0.00003916 BTC"),
 "sol": dict(sym="SOL", amt="2,400 SOL", fiat="$442,080.00", net="Solana", own="Sol 0", idx="", wallet="Air 1", own_addr=OWN_SOL,
   wrong=WRONG_SOL, lena=LENA_SOL, logo="SOL", netlogo="SOL", ago="2 min ago",
   tx=[b58("sol-1", 88), b58("sol-2", 88), b58("sol-3", 88)],
   fee1="Fee 0.0000059 SOL", feeC="Fee 0.000105 SOL",
   stuck="Sends from your nonce account do not expire, so this one can still land at any time.",
   slot_label="Same Nonce", slot=short(NONCE_ACCT), slot_sub="Your nonce account, as your send uses it",
   c_sends="0 SOL", c_sends_sub="To Sol 0, your own address",
   c_fee="0.000105 SOL", c_fee_sub="Priority fee 0.0001 SOL",
   c_lead="Lumio sends 0 SOL to your own address with the same nonce as your send. Only one of the two can land.",
   win="The 2,400 SOL stays in Sol 0. You pay only the cancel's fee, 0.000105 SOL.",
   rule="The one a leader processes first lands, not the one with the higher fee. A higher priority fee can get it processed sooner.",
   step="Waiting for the network to confirm the transaction.", block="In slot 301,447,912", paid="0.000105 SOL"),
 "algo": dict(sym="ALGO", amt="18,000 ALGO", fiat="$3,420.00", net="Algorand", own="Algo 0", idx="", wallet="Air 1", own_addr=OWN_ALGO,
   wrong=WRONG_ALGO, lena=LENA_ALGO, logo="ALGO", netlogo="ALGO", ago="16 min ago",
   tx=[b32("algo-1", 52), b32("algo-2", 52), b32("algo-3", 52)],
   fee1="Fee 0.001 ALGO", feeC="Fee 0.01 ALGO",
   stuck="It can confirm until round 47,812,340, about 31 min from now. After that round it can never confirm.",
   slot_label="Same Lease", slot=" ".join(groups(LEASE)[:2]) + " …", slot_sub="Your send's lease, until round 47,812,340",
   c_sends="0 ALGO", c_sends_sub="To Algo 0, your own address",
   c_fee="0.01 ALGO", c_fee_sub="Above your send's 0.001 ALGO",
   c_lead="Lumio sends 0 ALGO to your own address with your send's lease and rounds, and a higher fee. Only one of the two can confirm.",
   win="The 18,000 ALGO stays in Algo 0. You pay only the cancel's fee, 0.01 ALGO.",
   rule="Only one can confirm, until round 47,812,340.",
   step="Waiting for the network to confirm the transaction.", block="In round 47,811,766", paid="0.01 ALGO"),
}
NETNAME = {"eth": "Ethereum", "usdc": "Ethereum", "btc": "Bitcoin Mainnet", "sol": "Solana Mainnet", "algo": "Algorand Mainnet"}

# ---------------- pieces ----------------
def to_card(f, addr, who=None, eyebrow="To", top=10, changed=""):
    if who:
        disc, name, desc = f.mono_disc(who[0]), who[1], f"<div style='{f.r('caption', 'ink2')}'>{who[2]}</div>"
    else:
        disc, name, desc = f.mono_disc("N"), "Not in address book", ""
    ch = f"<div style='margin-top:10px;{f.r('caption', 'ink2')}'>{changed}</div>" if changed else ""
    inner = (f"<div style='text-transform:uppercase;{f.r('eyebrow', 'ink2')}'>{eyebrow}</div>"
             f"<div style='display:flex;align-items:center;gap:12px;margin-top:8px'>{disc}<div style='min-width:0'><div style='{f.r('rowTitle')}'>{name}</div>{desc}</div></div>"
             f"<div style='margin-top:10px'>{f.addr(addr)}</div>{ch}")
    return f.boxed(inner, border="ink", top=top, bw=1.5)

def kv(f, label, value, sub="", hair=True, action="", vrole="rowValue"):
    sb = f"<div style='{f.r('caption', 'ink2')}text-align:right;margin-top:1px'>{sub}</div>" if sub else ""
    ac = f"<div style='text-align:right;margin-top:4px;{f.r('button', 'ink')}text-decoration:underline;text-underline-offset:3px'>{action}</div>" if action else ""
    hb = f"border-bottom:1px solid {f.c('hairline')};" if hair else ""
    return (f"<div data-m='kv' style='display:flex;align-items:flex-start;justify-content:space-between;gap:14px;margin:0 20px;padding:12px 0;{hb}'>"
            f"<div style='flex:none;max-width:42%;{f.r('body', 'ink2')}'>{label}</div><div style='min-width:0;text-align:right'><div style='{f.r(vrole)}'>{value}</div>{sb}{ac}</div></div>")

def outcome_box(f, c, lose):
    def line(mark, title, body):
        return (f"<div style='display:flex;gap:12px;padding:10px 0'><div style='flex:none;padding-top:1px'>{mark}</div>"
                f"<div style='min-width:0'><div style='{f.r('rowTitle')}'>{title}</div><div style='{f.r('small', 'ink2')}margin-top:2px'>{body}</div></div></div>")
    m1 = f.mark("done", "gain")
    m2 = f.mark("off", "rose")
    verb = "lands" if c["sym"] == "SOL" else "confirms"
    inner = (line(m1, f"If the Cancel {verb.capitalize()} First", c["win"]) + f"<div style='height:1px;background:{f.c('hairline')}'></div>" +
             line(m2, f"If Your Send {verb.capitalize()} First", lose) +
             f"<div style='margin-top:4px;padding:10px 12px;border-radius:12px;background:{f.c('raised')};{f.r('small', 'ink')}'>{c['rule']}</div>")
    return f"<div data-m='outcome' style='margin:16px 20px 0;border:1px solid {f.c('hairline')};border-radius:20px;background:{f.c('sheet')};padding:6px 16px 14px'>{inner}</div>"

STATUS = {"Pending": ("now", "sparkText"), "Confirmed": ("done", "gain"), "Replaced": ("off", "ink3"), "Dropped": ("off", "ink3"), "Expired": ("off", "ink3")}

def attempts(f, rows, label=None, top=22):
    """rows: (n, kind, status, fee, sent, txid, reason[, tone]). tone: gain (wanted outcome), rose (the opposite), None (neutral)."""
    steps = []
    for n, kind, status, fee, sent, tid, reason, *tn in rows:
        state, col = STATUS[status]
        tone = tn[0] if tn else None
        if tone: col = tone
        det = (f"{fee}<br>Sent {sent} · <span style='white-space:nowrap'><span style='{f.r('caption', 'ink2')}font-family:\"JBMono\";font-variation-settings:\"wght\" 400;letter-spacing:-0.01em'>{sid(tid)}</span>"
               f"<span style='display:inline-block;vertical-align:-2px;margin-left:4px'>{f.g('SEND', 'ink2', 13, 2)}</span></span><br>"
               f"<span style='color:{f.c('ink' if status in ('Pending', 'Confirmed') else 'ink2')}'>{reason}</span>")
        title = f"Attempt {n}" + (f"<span style='color:{f.c('ink2')}'> · {kind}</span>" if kind else "")
        steps.append((state, title, det, status, col, tone))
    lab = label or f"Attempts, Oldest First · {len(rows)}"
    return f.eyebrow(lab, top=top, bottom=0) + f.timeline(steps, top=8)

def note(f, body, g="INFO", tone="ink2", title=""):
    return f.note(body, g, tone, title)

def text_actions(f, *labels):
    return f.text_actions(*labels)

def pending_card(f, desc, top=16):
    def row(title, d, disc=""):
        lft = f"<div style='flex:none'>{disc}</div>" if disc else ""
        return (f"<div style='display:flex;align-items:center;gap:12px;padding:14px 16px 14px 18px'>{lft}<div style='flex:1;min-width:0'>"
                f"<div style='{f.r('rowTitle')}'>{title}</div><div style='{f.r('caption', 'ink2')}margin-top:2px'>{d}</div></div>{f.g('CHEVRON', 'ink2', 16)}</div>")
    cancel_disc = f.disc(f.g("CLOSE", "ink", 16, 2), size=32, bg="background")
    return (f"<div data-m='pending-card' style='margin:{top}px 20px 0;border-radius:20px;background:{f.c('raised')}'>"
            + row("Pending Send", desc) + f"<div style='height:1px;background:{f.c('hairline')};margin:0 16px 0 18px'></div>"
            + row("Cancel This Send", "Wrong address or amount? Lumio can try to stop it before it confirms.", cancel_disc) + "</div>")

def steps_bar(f, n=3, at=1):
    out = []
    for i in range(n):
        x = i / (n - 1) * 100
        if i < at:
            m = f"<div style='width:12px;height:12px;transform:rotate(45deg);background:{f.c('ink')}'></div>"
        elif i == at:
            m = (f"<div style='width:22px;height:22px;transform:rotate(45deg);background:color-mix(in srgb,{f.c('spark')} 30%,transparent);display:flex;align-items:center;justify-content:center'>"
                 f"<div style='width:12px;height:12px;background:{f.c('spark')}'></div></div>")
        else:
            m = f"<div style='width:11px;height:11px;transform:rotate(45deg);border:1.5px solid {f.c('ink3')};background:{f.c('background')}'></div>"
        out.append(f"<div style='position:absolute;left:calc({x}% - 11px);top:0;width:22px;height:22px;display:flex;align-items:center;justify-content:center'>{m}</div>")
    done = at / (n - 1) * 100
    return (f"<div style='position:relative;height:22px;margin:4px 28px 0'><div style='position:absolute;left:0;right:0;top:10.5px;height:1.5px;background:{f.c('hairline')}'></div>"
            f"<div style='position:absolute;left:0;width:{done}%;top:10.5px;height:1.5px;background:{f.c('ink')}'></div>{''.join(out)}</div>")

def qr_svg(data, size=230):
    import qrcode
    q = qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_L, border=0)
    q.add_data(data); q.make(fit=True)
    m = q.get_matrix(); n = len(m)
    rects = "".join(f"<rect x='{x}' y='{y}' width='1.02' height='1.02'/>" for y, r in enumerate(m) for x, v in enumerate(r) if v)
    return f"<svg width='{size}' height='{size}' viewBox='0 0 {n} {n}' shape-rendering='crispEdges' fill='#111'>{rects}</svg>"

# ---------------- entry points ----------------
SENT_HEAD = {"eth": "Your ETH Is on Its Way", "usdc": "Your USDC Is on Its Way", "btc": "Your BTC Is on Its Way", "sol": "Your SOL Is on Its Way", "algo": "Your ALGO Is on Its Way"}
def e_sent(f, ch):
    c = CH[ch]
    body = (transfer_mark(f) + f.text(SENT_HEAD[ch], "titleXL", "ink", "18px 20px 0", "center") +
            f.text(f"{c['amt']} to {f.mono_wrap(c['wrong'])}", "small", "ink2", "7px 24px 0", "center") +
            f.timeline([("done", "Signed on Lensly", "Your keys never left it", "14:02", "ink2"),
                        ("done", f"Sent to {NETNAME[ch]}", "The network accepted it", "14:02", "ink2"),
                        ("now", "Confirming", c["step"], "now", "sparkText"),
                        ("todo", f"In {f.mono_wrap(c['wrong'], 'address', 'ink2')}", "Funds reach the recipient", "", "ink2")], top=18) +
            f.text("You can close this screen. Lumio keeps watching and will tell you when it lands.", "small", "ink2", "14px 24px 0", "center") +
            pending_card(f, "Every attempt, and what you can still change"))
    foot = f.primary("Done") + f.text_actions("View on Explorer")
    return frame(f, f.topbar("", back="CLOSE"), body, foot)

def e_txdetail(f):
    c = CH["eth"]
    h = hero(f, "Sent 4.85 ETH", f"{diamond(f)}Confirming · 7 Dec · 14:02 · {c['fiat']}", g="SEND")
    frm = (f.eyebrow("From", top=22, bottom=0) +
           f.row(f.mono_disc("PN"), "PulsarNova", f"Your account · Air 1<br>{f.mono(short(OWN_ETH), 'addrSmall', 'ink2')}", chevron=True, hair=False, index="#5"))
    body = (h + pending_card(f, "1 attempt · not confirmed yet · max fee 2.4 gwei", top=14) + to_card(f, c["wrong"], top=14) + frm +
            kv(f, "Network", "Ethereum", hair=False, vrole="rowTitle") + kv(f, "Max Fee", "0.0000504 ETH", "Attempt 1, if it confirms", hair=False) +
            kv(f, "Hash", f"<span style='white-space:nowrap'>{sid(c['tx'][0])}</span>", "Attempt 1", hair=False) +
            f"<div style='padding:14px 20px 0;{f.r('button')}'>View on Explorer</div>")
    return frame(f, f.topbar("Sent 4.85 ETH"), body)

# ---------------- Pending Send, Cancel first ----------------
def pending(f, ch):
    c = CH[ch]
    h = hero(f, f"Sending {c['amt']}", f"{diamond(f)}Not confirmed · sent 14:02, {nb(c['ago'])}")
    rows = [(1, "", "Pending", c["fee1"], "14:02", c["tx"][0], "Waiting for a block." if ch == "btc" else
             ("Can land until an attempt uses the nonce." if ch == "sol" else ("Can confirm until round 47,812,340." if ch == "algo" else "Waiting for a block.")))]
    body = h + to_card(f, c["wrong"]) + note(f, c["stuck"], "CLOCK") + attempts(f, rows)
    foot = f.primary("Cancel This Send") + f.text_actions("Replace Send", "View on Explorer", "Close")
    return frame(f, f.topbar("Pending Send"), body, foot)

def pending_algo_nolease(f):
    c = CH["algo"]
    h = hero(f, f"Sending {c['amt']}", f"{diamond(f)}Not confirmed · sent 14:02, 16&nbsp;min ago")
    rows = [(1, "", "Pending", c["fee1"], "14:02", c["tx"][0], "Can confirm until round 47,812,340.")]
    n = note(f, "This send was made before Lumio added a lease to its Algorand sends, so it cannot be cancelled or replaced. "
                "It can confirm until round 47,812,340, about 31 min from now. After that round it can never confirm.", "CLOCK")
    body = h + to_card(f, c["wrong"]) + n + attempts(f, rows)
    foot = f.primary("Close") + f.text_actions("View on Explorer")
    return frame(f, f.topbar("Pending Send"), body, foot)

# ---------------- Cancel review in Lumio ----------------
def cancel_review(f, ch, mode="sign"):
    """mode: sign (Lensly signs now), presigned (signed with the send), presigned-low (signed, fee now too low)."""
    c = CH[ch]
    yours = (f"<div style='text-transform:uppercase;{f.r('eyebrow', 'ink2')}'>Your Send · Attempt 1 · Pending</div>"
             f"<div style='margin-top:8px;{f.r('rowTitle')}'>{c['amt']}</div><div style='{f.r('caption', 'ink2')}margin-top:2px'>{c['fee1']}</div>"
             f"<div style='{f.r('small', 'ink2')}margin-top:4px'>To {f.mono_wrap(c['wrong'])} · Not in address book</div>")
    fee_sub = c["c_fee_sub"]
    action = "Change Fee"
    if mode.startswith("presigned"):
        fee_sub = "Set at 14:02, when Lensly signed it"
        action = ""
    lose = f"The cancel is refused and costs nothing. The {c['amt']} reaches {f.mono_wrap(c['wrong'])}."
    extra = ""
    if mode == "presigned-low":
        extra = note(f, "Fees rose since 14:02. Blocks take about 16 gwei now, above this cancel's 14 gwei, so it can wait too. "
                        "A new cancel signed on Lensly can pay more.", "CLOCK", "sparkText", "This Cancel's Fee Is Low Now")
    body = (f.text(f"Cancel Your {c['amt']} Send?", "titleL", "ink", "4px 20px 0") +
            f.text(c["c_lead"], "small", "ink2", "6px 20px 0") +
            f.boxed(yours, top=14) + extra +
            kv(f, "Cancel Sends", c["c_sends"], c["c_sends_sub"]) +
            kv(f, c["slot_label"], c["slot"], c["slot_sub"], vrole="rowValue") +
            kv(f, "Fee", c["c_fee"], fee_sub, action=action) +
            kv(f, "Network", NETNAME[ch], hair=False, vrole="rowTitle") +
            outcome_box(f, c, lose))
    if mode == "sign":
        foot = (f.footnote("Lensly signs the cancel next. Lumio sends it the moment it reads Lensly's reply.") +
                f.primary("Cancel This Send") + f.text_actions("Go Back"))
    elif mode == "presigned":
        foot = (f.footnote("Lensly signed this cancel with your send at 14:02. Lumio sends it the moment you tap.") +
                f.primary("Cancel This Send") + f.text_actions("Go Back"))
    else:
        foot = (f.footnote("Lensly signs a new cancel at today's fee.") + f.primary("Sign a New Cancel on Lensly") +
                f.text_actions("Send the Signed Cancel Now", "Go Back"))
    return frame(f, f.topbar("Cancel Send"), body, foot)

# ---------------- Lensly round trip, as Lumio shows it ----------------
def cancel_qr(f):
    strip = (f"<div style='display:flex;align-items:center;justify-content:space-between;margin:10px 20px 0;{f.r('small', 'ink2')}'>"
             f"<span style='display:flex;align-items:center;gap:8px'>{f.g('PHONE', 'ink2', 18)}Lumio</span>"
             + "".join(f"<span style='width:5px;height:5px;border-radius:50%;background:{f.c('ink3')}'></span>" if i != 2 else
                       f"<span style='width:9px;height:9px;transform:rotate(45deg);background:{f.c('spark')}'></span>" for i in range(5)) +
             f"<span style='display:flex;align-items:center;gap:8px'>Lensly{f.g('PHONE', 'ink2', 18)}</span></div>")
    qr = qr_svg("UR:ETH-SIGN-REQUEST/OLADTPDAGDWMZTFTZORNGEFGWNNLGAOHKIOEHDGOEMBTNTMKHFHLGKOE" + "X" * 40)
    body = (steps_bar(f) + strip + f.text("Show This Cancel to Lensly", "titleXL", "ink", "18px 20px 0") +
            f"<div style='margin:16px auto 0;width:236px;height:236px;border-radius:24px;background:#FFFFFF;display:flex;align-items:center;justify-content:center'>{qr_svg('UR:ETH-SIGN-REQUEST/' + hx('qr', 120).upper(), 172)}</div>" +
            f.text("This code moves. Hold steady until Lensly shows the details.", "small", "ink2", "10px 24px 0", "center") +
            f"<div style='display:flex;align-items:center;justify-content:center;gap:8px;margin-top:4px;{f.r('small', 'ink2')}'>{f.g('SUN', 'ink2', 16)}Brightness raised while the code shows</div>" +
            f.text("Lensly shows: send 0 ETH to PulsarNova, nonce 41, max fee 0.000294 ETH.", "small", "ink", "16px 24px 0", "center"))
    foot = f.primary("Next: Scan Lensly's Reply") + f.text_actions("Go Back")
    return frame(f, f.topbar("Lensly Signs"), body, foot)

def camera(f, progress=None):
    br = ""
    for (x, y, r) in [(0, 0, 0), (1, 0, 90), (1, 1, 180), (0, 1, 270)]:
        br += (f"<div style='position:absolute;{'right' if x else 'left'}:28%;{'bottom' if y else 'top'}:16%;width:30px;height:30px;"
               f"border-{'top' if not y else 'bottom'}:3px solid #F5EFE4;border-{'left' if not x else 'right'}:3px solid #F5EFE4;"
               f"border-{'top' if not y else 'bottom'}-{'left' if not x else 'right'}-radius:10px'></div>")
    pg = ""
    if progress:
        n, k = progress
        segs = "".join(f"<div style='flex:1;height:4px;border-radius:2px;background:{'#F2A14A' if i < k else '#3A3540'}'></div>" for i in range(n))
        pg = (f"<div style='position:absolute;left:22px;right:22px;bottom:18px'><div style='text-align:center;{f.r('index', 'ink')}color:#F5EFE4'>Reading Lensly's reply · {k} of {n}</div>"
              f"<div style='display:flex;gap:4px;margin-top:8px'>{segs}</div></div>")
    return (f"<div style='position:relative;margin:12px 20px 0;height:300px;border-radius:24px;overflow:hidden;"
            f"background:radial-gradient(circle at 50% 38%,#2A2733 0,#151317 55%,#0C0B0E 100%)'>{br}{pg}</div>")

def cancel_scan(f):
    body = (steps_bar(f) + camera(f, (9, 6)) + f.text("Point at Lensly's Reply", "titleL", "ink", "16px 20px 0") +
            f.text("Lumio sends the cancel the moment it reads the whole reply. There is nothing else to tap.", "body", "ink2", "6px 20px 0"))
    foot = f.footnote("Lensly showed something you didn't expect? Reject it there.") + f.text_actions("Go Back")
    return frame(f, f.topbar("Lensly Signs"), body, foot)

def cancel_sent(f, ch):
    c = CH[ch]
    verb = "lands" if ch == "sol" else "confirms"
    body = (transfer_mark(f, "CLOSE") + f.text("Your Cancel Is on Its Way", "titleXL", "ink", "18px 20px 0", "center") +
            f.text(f"If it {verb} first, your {c['amt']} send to {f.mono_wrap(c['wrong'])} can no longer {'land' if ch == 'sol' else 'confirm'}.", "small", "ink2", "7px 24px 0", "center") +
            f.timeline([("done", "Signed on Lensly", "Your keys never left it", "14:11", "ink2"),
                        ("done", f"Sent to {NETNAME[ch]}", "The network accepted it", "14:11", "ink2"),
                        ("now", "Confirming", f"Only one can {'land' if ch == 'sol' else 'confirm'}: your send or this cancel.", "now", "sparkText"),
                        ("todo", f"{c['amt']} Stays With You", f"If the cancel {verb} first", "", "ink2")], top=18) +
            f.text("You can close this screen. Lumio keeps watching and will tell you which one confirmed.", "small", "ink2", "14px 24px 0", "center") +
            f.link_card("Pending Send", "Your send and the cancel, and which one confirms", top=16))
    foot = f.primary("Done") + f.text_actions("View on Explorer")
    return frame(f, f.topbar("", back="CLOSE"), body, foot)

def cancelling(f):
    c = CH["eth"]
    h = hero(f, "Cancelling Your Send", f"{diamond(f)}Not confirmed · cancel sent 14:11")
    rows = [(1, "Your send", "Pending", c["fee1"], "14:02", c["tx"][0], "Can confirm until an attempt uses nonce 41."),
            (2, "Cancel", "Pending", c["feeC"], "14:11", c["tx"][1], "Can confirm until an attempt uses nonce 41.")]
    n = note(f, "Both are signed and use nonce 41, so only one can confirm. If the cancel confirms first, your 4.85 ETH stays in PulsarNova.", "INFO")
    body = h + to_card(f, c["wrong"]) + n + attempts(f, rows)
    foot = f.primary("Close") + f.text_actions("Replace Send", "View on Explorer")
    return frame(f, f.topbar("Pending Send"), body, foot)

# ---------------- outcomes ----------------
def cancelled(f, ch):
    c = CH[ch]
    land = "landed" if ch == "sol" else "confirmed"
    used = {"eth": "The cancel used nonce 41. It can no longer confirm.", "sol": "The cancel used the nonce. It can no longer land.",
            "btc": "The cancel spent its coins. It can no longer confirm.", "algo": "The cancel used the lease. It can no longer confirm."}[ch]
    rows = [(1, "Your send", "Dropped" if ch == "sol" else "Replaced", c["fee1"], "14:02", c["tx"][0], used),
            (2, "Cancel", "Confirmed", c["feeC"], "14:11", c["tx"][1], f"{c['block']} at 14:12. This one won.", "gain")]
    stays = {"eth": "The 4.85 ETH is still in PulsarNova.", "sol": "The 2,400 SOL is still in Sol 0.",
             "btc": "0.74996084 BTC is back in Savings.", "algo": "The 18,000 ALGO is still in Algo 0."}[ch]
    n = note(f, f"Your cancel {land} at 14:12, so your send to {f.mono_wrap(c['wrong'])} can no longer {'land' if ch == 'sol' else 'confirm'}. "
                f"{stays} The cancel cost {c['paid']}.", "CHECK", "gain")
    h = hero(f, "Send Cancelled", f"Cancel {land} · 14:12", state="done", tone="gain")
    body = h + to_card(f, c["wrong"], eyebrow="Was Going To") + n + attempts(f, rows)
    foot = f.primary("Close") + f.text_actions("View on Explorer")
    return frame(f, f.topbar("Cancelled Send"), body, foot)

def cancel_failed(f, ch):
    c = CH[ch]
    land = "landed" if ch == "sol" else "confirmed"
    slot = {"eth": "nonce 41", "sol": "the nonce", "btc": "the coins", "algo": "the lease"}[ch]
    rows = [(1, "Your send", "Confirmed", c["fee1"], "14:02", c["tx"][0], f"{c['block']} at 14:11. This one won.", "rose"),
            (2, "Cancel", "Dropped", c["feeC"], "14:11", c["tx"][1], f"Your send used {slot} first. The cancel can no longer {'land' if ch == 'sol' else 'confirm'}.", "rose")]
    n = note(f, f"Your send {land} at 14:11, just before the cancel. The cancel was refused and cost nothing. "
                f"A {land} send cannot be reversed.", "INFO", "rose", "The Cancel Came Too Late")
    nxt = note(f, f"Only whoever holds {f.mono_wrap(c['wrong'])} can send the {c['sym']} back. If you know who that is, or it is an exchange's "
                  f"deposit address, contact them and give them the transaction ID.", "HAND", "ink2", "What You Can Do Now")
    h = hero(f, f"Sent {c['amt']}", f"{land.capitalize()} · 14:11 · {c['fiat']}", state="done", tone="rose")
    body = h + to_card(f, c["wrong"]) + n + nxt + attempts(f, rows)
    foot = f.primary("Copy Transaction ID") + f.text_actions("View on Explorer", "Close")
    return frame(f, f.topbar("Confirmed Send"), body, foot)

def btc_history(f):
    c = CH["btc"]
    rows = [(1, "Your send", "Replaced", "Fee 0.00000627 BTC · 3 sat/vB", "14:02", c["tx"][0], "Attempt 2 took its place."),
            (2, "Replace", "Replaced", "Fee 0.00001881 BTC · 9 sat/vB", "14:31", c["tx"][1], "Attempt 3 took its place."),
            (3, "Cancel", "Confirmed", "Fee 0.00004272 BTC · 24 sat/vB", "14:48", c["tx"][2], "In block 874,302 at 15:06. This one won.", "gain")]
    n = note(f, "The cancel, attempt 3, confirmed at 15:06. Attempts 1 and 2 can no longer confirm, and their fees were never paid. "
                "0.74995728 BTC is back in Savings: both coins, less the cancel's fee of 0.00004272 BTC.", "CHECK", "gain")
    h = hero(f, "Send Cancelled", "Cancel confirmed · 15:06", state="done", tone="gain")
    body = h + to_card(f, c["wrong"], eyebrow="Was Going To") + n + attempts(f, rows)
    foot = f.primary("Close") + f.text_actions("View on Explorer")
    return frame(f, f.topbar("Cancelled Send"), body, foot)

# ---------------- Replace (advanced) ----------------
def replace_edit(f, ch):
    c = CH[ch]
    lead = {"eth": "The replacement uses your send's nonce, 41, so only one of the two can confirm. Change what you need.",
            "btc": "The replacement spends the same 2 coins as your send, so only one of the two can confirm. Change what you need.",
            "sol": "The replacement uses the same nonce as your send, so only one of the two can land. Change what you need.",
            "algo": "The replacement uses your send's lease and rounds, so only one of the two can confirm. Change what you need."}[ch]
    fee = {"eth": ("0.000294 ETH", "Fast · 14 gwei · was 2.4 gwei"), "btc": ("0.00003916 BTC", "Fast · 22 sat/vB · was 3 sat/vB"),
           "sol": ("0.000105 SOL", "Priority fee 0.0001 SOL · was 0.0000009 SOL"), "algo": ("0.01 ALGO", "Was 0.001 ALGO")}[ch]
    rows = [(1, "", "Pending", c["fee1"], "14:02", c["tx"][0], "Waiting for a block." if ch in ("eth", "btc") else
             ("Can land until an attempt uses the nonce." if ch == "sol" else "Can confirm until round 47,812,340."))]
    card = to_card(f, c["wrong"], top=14)
    body = (f.text(f"Replace Your {c['amt']} Send", "titleL", "ink", "4px 20px 0") + f.text(lead, "small", "ink2", "6px 20px 0") +
            card + f"<div style='display:flex;justify-content:flex-end;margin:6px 20px 0;{f.r('button')}text-decoration:underline;text-underline-offset:3px'>Change Recipient</div>" +
            kv(f, "Amount", c["amt"], "Same as attempt 1", action="Change") +
            kv(f, "Fee", fee[0], fee[1], action="Change") +
            kv(f, c["slot_label"], c["slot"], "Fixed: this is what makes it a replacement", hair=False) +
            attempts(f, rows, "Already Sent · 1"))
    foot = f.primary("Review Replacement") + f.text_actions("Go Back")
    return frame(f, f.topbar("Replace Send"), body, foot)

def replace_review(f, ch):
    c = CH[ch]
    land = "land" if ch == "sol" else "confirm"
    fee = {"eth": ("0.000294 ETH", "At most · 14 gwei · was 2.4 gwei"), "btc": ("0.00003916 BTC", "22 sat/vB · was 3 sat/vB"),
           "sol": ("0.000105 SOL", "Priority fee 0.0001 SOL"), "algo": ("0.01 ALGO", "Was 0.001 ALGO")}[ch]
    rows = [(1, "", "Pending", c["fee1"], "14:02", c["tx"][0], "Waiting for a block." if ch in ("eth", "btc") else
             ("Can land until an attempt uses the nonce." if ch == "sol" else "Can confirm until round 47,812,340."))]
    body = (f.text(f"Replace Your Send with {c['amt']} to Lena Park?", "titleL", "ink", "4px 20px 0") +
            to_card(f, c["lena"], ("LP", "Lena Park", "Address book"), top=14,
                    changed=f"Changed · attempt 1 goes to {f.mono_wrap(c['wrong'])}") +
            kv(f, "Amount", c["amt"], "Same as attempt 1") + kv(f, "Fee", fee[0], fee[1]) +
            kv(f, c["slot_label"], c["slot"], "Same as attempt 1") + kv(f, "Network", NETNAME[ch], hair=False, vrole="rowTitle") +
            note(f, f"Both are signed. Only one can {land}. If attempt 1 {land}s first, this replacement is refused and costs nothing, "
                    f"and {c['amt']} reaches {f.mono_wrap(c['wrong'])}.", "INFO") +
            attempts(f, rows, "Already Sent · 1"))
    foot = f.footnote("Lensly shows this same address, amount and fee next.") + f.primary("Show to Lensly") + f.text_actions("Go Back")
    return frame(f, f.topbar("Review"), body, foot)

# ---------------- Lensly: the cancel review ----------------
def _lsent(f, verb, amt_sym, own, own_addr, to_name, to_addr):
    s = LK.smono
    return (f"{verb} {s(f, amt_sym)} from {LK.sname(f, own)} ({s(f, short(own_addr))}) to {LK.sname(f, to_name)} ({s(f, short(to_addr))})?")

def lensly_cancel(f, ch):
    f = LK.LF(f.t, f.w, f.sc)
    if ch == "eth":
        facts = [LK.lfact(f, "Nonce", "41", True), LK.lfact(f, "Gas Limit", "21000", True), LK.lfact(f, "Max Fee per Gas", "14 gwei"),
                 LK.lfact(f, "Max Priority Fee", "2 gwei"), LK.lfact(f, "Max Fee", "0.000294 ETH", True)]
        ban = LK.lbanner(f, ["Cancel of nonce 41. This sends 0 ETH to this same account. It can stop a pending transaction that uses nonce 41, "
                             "but only if this one confirms first."])
        det = LK.lsection(f, "Transaction", LK.lfact(f, "From", "Your account · PulsarNova") + LK.laddr(f, OWN_ETH, "Ethereum") +
                          LK.lfact(f, "To", "Your account · PulsarNova") + LK.laddr(f, OWN_ETH, "Ethereum") + LK.lfact(f, "Value", "0 ETH", True))
        return LK.lframe(f, "Cancel Transaction", "Ethereum", "Chain ID 1", "PulsarNova", "Air 1", OWN_ETH, "Ethereum",
                         _lsent(f, "Send", "0 ETH", "PulsarNova", OWN_ETH, "PulsarNova", OWN_ETH), facts, ban, det)
    if ch == "btc":
        facts = [LK.lfact(f, "Network Fee", "0.00003916 BTC", True), LK.lfact(f, "Fee Rate", "22.0 sat/vB"),
                 LK.lfact(f, "Inputs", "2", True), LK.lfact(f, "Outputs", "1 · this wallet")]
        ban = LK.lbanner(f, ["Every output goes back to this wallet. This spends 2 coins: it can stop a pending send that spends any of them, "
                             "but only if this one confirms first."])
        det = LK.lsection(f, "Inputs", LK.lfact(f, "Input 0", "0.50000000 BTC", True) + f"<div style='{f.r('L_body', 'ink2')}'>Owned by this wallet, so Lensly signs it</div>" +
                          LK.lfact(f, "Input 1", "0.25000000 BTC", True) + f"<div style='{f.r('L_body', 'ink2')}'>Owned by this wallet, so Lensly signs it</div>")
        return LK.lframe(f, "Review", "Bitcoin", "", "Savings", "Air 1", OWN_BTC, "BTC",
                         _lsent(f, "Send", "0.74996084 BTC", "Savings", OWN_BTC, "Savings", OWN_BTC), facts, ban, det)
    if ch == "sol":
        facts = [LK.lfact(f, "Instructions", "3", True), LK.lfact(f, "Nonce Account", short(NONCE_ACCT), True),
                 LK.lfact(f, "Base Fee", "5000 lamports", True), LK.lfact(f, "Priority Fee", "100000 lamports", True), LK.lfact(f, "Max Fee", "105000 lamports", True)]
        ban = LK.lbanner(f, ["This uses the durable nonce of your nonce account and sends 0 SOL to this same account. A pending send that uses the same nonce "
                             "can no longer land if this one lands first."])
        det = LK.lsection(f, "Instructions", LK.lfact(f, "1.", "Advance Nonce") + LK.lfact(f, "2.", "Set Compute Unit Price") + LK.lfact(f, "3.", "Transfer 0 SOL"))
        return LK.lframe(f, "Review", "Solana", "", "Sol 0", "Air 1", OWN_SOL, "SOL",
                         _lsent(f, "Send", "0 SOL", "Sol 0", OWN_SOL, "Sol 0", OWN_SOL), facts, ban, det)
    facts = [LK.lfact(f, "Fee", "0.01 ALGO", True), LK.lfact(f, "Valid Rounds", "47,811,340 – 47,812,340", True),
             LK.lfact(f, "Lease", " ".join(groups(LEASE)[:2]) + " …", True)]
    ban = LK.lbanner(f, ["This uses a lease and sends 0 ALGO to this same account. A pending transaction with the same lease can no longer confirm "
                         "if this one confirms first. Until round 47,812,340, no other transaction with this lease can confirm."],)
    det = LK.lsection(f, "Transaction", LK.lfact(f, "Sender", "Your account · Algo 0") + LK.laddr(f, OWN_ALGO, "ALGO") +
                      LK.lfact(f, "Receiver", "Your account · Algo 0") + LK.laddr(f, OWN_ALGO, "ALGO") + LK.lfact(f, "Amount", "0 ALGO", True))
    return LK.lframe(f, "Review", "Algorand Mainnet", "Genesis ID mainnet-v1.0", "Algo 0", "Air 1", OWN_ALGO, "ALGO",
                     _lsent(f, "Send", "0 ALGO", "Algo 0", OWN_ALGO, "Algo 0", OWN_ALGO), facts, ban, det)

def lensly_presign(f):
    f = LK.LF(f.t, f.w, f.sc)
    s = LK.smono
    sentence = f"Send {s(f, '4.85 ETH')} from {LK.sname(f, 'PulsarNova')} ({s(f, short(OWN_ETH))}) to {s(f, ' '.join(groups(WRONG_ETH)))}?"
    facts = [LK.lfact(f, "Nonce", "41", True), LK.lfact(f, "Gas Limit", "21000", True), LK.lfact(f, "Max Fee per Gas", "2.4 gwei"),
             LK.lfact(f, "Max Fee", "0.0000504 ETH", True)]
    ban = LK.lbanner(f, ["This address has never received a transaction on this network.",
                         "Lensly also signs a cancel for this send: 0 ETH to this same account, nonce 41, max fee 0.000294 ETH. "
                         "Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first."],
                     title="2 Warnings — Review before Signing")
    det = LK.lsection(f, "Also Signed: Its Cancel", LK.lfact(f, "To", "Your account · PulsarNova") + LK.lfact(f, "Value", "0 ETH", True) +
                      LK.lfact(f, "Nonce", "41", True) + LK.lfact(f, "Max Fee per Gas", "14 gwei") + LK.lfact(f, "Max Fee", "0.000294 ETH", True))
    return LK.lframe(f, "Native Transfer", "Ethereum", "Chain ID 1", "PulsarNova", "Air 1", OWN_ETH, "Ethereum", sentence, facts, ban, det,
                     hold="Hold to Sign Both")
