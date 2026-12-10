"""Screens of #2764: entry points (Activity, transaction page, sent screen) and Pending Send on Bitcoin, Algorand and Solana."""
import pathlib, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from kit_ui import F, frame
from kit2 import groups, short, esc
from screens_2762 import transfer_mark

def hx(seed, n):
    import hashlib
    return hashlib.sha256(seed.encode()).hexdigest()[:n]

def gtxt(a):
    return " ".join(groups(a))
def sid(t):
    g = groups(t)
    return " ".join(g[:2]) + " … " + " ".join(g[-2:])

LENA_BTC = "bc1q5nvh3pwxgxu24erzjqlyf4x067r4yz3umy38l0"
LENA_ALGO = "IJBEEQSCK3RTYHWJ6GHBQ5MJ2NV3XUCDLW4PGY7KZFAOS6TERV2Q5XH4AM"
LENA_SOL = "7tark5iZaRrMfGKtKy1aqpGuRgoxbE6ec7Z5Qa4Jc5xr"
NONCE_ACCT = "HnS18W5oqY7uRb2fDz3JN6tPcGi4Lk9VeXa2mQwT3pZr"

CHAIN = {
    "btc": dict(sym="BTC", amt="0.0042 BTC", fiat="$455.36", net="Bitcoin Mainnet", to=LENA_BTC, acct="Savings", acct_addr="bc1qk3…7k2m"),
    "algo": dict(sym="ALGO", amt="250 ALGO", fiat="$47.50", net="Algorand Mainnet", to=LENA_ALGO, acct="Algo 0", acct_addr="IJBE EQSC … K4WC G4"),
    "sol": dict(sym="SOL", amt="12.5 SOL", fiat="$2,302.50", net="Solana Mainnet", to=LENA_SOL, acct="Sol 0", acct_addr="9wQd hTf1 … mK3c Vb8a"),
}
BTC_TX = [hx("btc-attempt-1", 64), hx("btc-attempt-2", 64), hx("btc-attempt-3", 64)]
BTC_FEE = [("0.00000423 BTC", "3 sat/vB"), ("0.00000846 BTC", "6 sat/vB"), ("0.00001974 BTC", "14 sat/vB")]
BTC_AT = ["14:02", "14:51", "15:37"]
ALGO_TX = ["KQ3VZ7M2XHN5BWDTRYF4JLCE6PSAGU2OI7KNHMXDWQZR4TB5LYEA", "W5RFHT2ZQNCJ7EKYVM4BPXL6DGU3OAIS2RKWNMZQT7HCYD5FBVJE",
           "7XNQB2KDZW4HTCYR6MFJVLP3EGSUA5OIKB2NRQXWMZ7DHT4CYFLA"]
SOL_TX = ["5VERv8LnQk2HwxP4zT9dMbR7cYfJ3uGsA6eNpK1oWiZq8BtXhDmL2vCyF5aE9jUr4Ss7nGkPbQ3wTd6xYoHzMfNc9pQs3kRt",
          "3hWqZ8mXbN5vRtJ2cKdLpF7yGs4aE9oUiQ6wT1nBxVzM3kHfPrYd8eCjS2gLmA5uWq7tXoNbR4vKzHyD9cFsJ6pE1aGh",
          "2Mn7KxQvTb4RwZy9HcJpLd3FsG8aE5oNi6UtB1qWrXmV2kYfCzP7hDjS4gLnA9eWu3tQoMbR8vKxHyZ5cFsJ1pT6aWd2"]
SOL_FEE = ["0.000005 SOL", "0.00005 SOL", "0.000105 SOL"]

def to_card(f, ch, name="Lena Park", desc="Address book"):
    a = CHAIN[ch]["to"]
    inner = (f"<div style='text-transform:uppercase;{f.r('eyebrow', 'ink2')}'>To</div>"
             f"<div style='display:flex;align-items:center;gap:12px;margin-top:8px'>{f.mono_disc('LP')}<div><div style='{f.r('rowTitle')}'>{name}</div>"
             f"<div style='{f.r('caption', 'ink2')}'>{desc}</div></div></div><div style='margin-top:10px'>{f.addr(a)}</div>")
    return f.boxed(inner, border="ink", top=10, bw=1.5)

def hero(f, title, summary, state="pending", g="SEND", tone=None):
    mark = ""
    if state == "pending":
        mark = (f"<div style='position:absolute;right:-1px;top:2px;width:18px;height:18px;transform:rotate(45deg);background:{f.c('background')};display:flex;"
                f"align-items:center;justify-content:center'><div style='width:10px;height:10px;background:{f.c('spark')}'></div></div>")
    icon = {"pending": f.g(g, "ink", 22), "done": f.g("CHECK", tone or "blue", 22), "expired": f.g("CLOCK", tone or "ink2", 22)}[state]
    return (f"<div style='display:flex;align-items:center;gap:16px;padding:6px 20px 4px'>"
            f"<div style='flex:none;position:relative;width:56px;height:56px;border-radius:50%;background:{f.c('raised')};display:flex;align-items:center;justify-content:center'>{icon}{mark}</div>"
            f"<div style='min-width:0'><div style='{f.r('titleL')}'>{title}</div><div style='{f.r('body', 'ink2')}margin-top:2px'>{summary}</div></div></div>")

def diamond(f):
    return f"<span style='display:inline-block;width:7px;height:7px;transform:rotate(45deg);background:{f.c('spark')};margin:0 7px 1px 2px'></span>"

STATUS = {"Pending": ("now", "sparkText"), "Confirmed": ("done", "gain"), "Replaced": ("off", "ink3"), "Dropped": ("off", "ink3"), "Expired": ("off", "ink3")}

def attempt_steps(f, attempts):
    """attempts: (n, status, fee_line, sent, txid_short, reason[, tone]). tone: gain (wanted outcome), rose (the opposite), None (neutral)."""
    steps = []
    for n, status, fee, sent, tid, reason, *tn in attempts:
        state, col = STATUS[status]
        tone = tn[0] if tn else None
        if tone: col = tone
        det = (f"{fee}<br>Sent {sent} · <span style='white-space:nowrap'><span style='{f.r('caption', 'ink2')}font-family:\"JBMono\";font-variation-settings:\"wght\" 400;letter-spacing:-0.01em'>{tid}</span>"
               f"<span style='display:inline-block;vertical-align:-2px;margin-left:4px'>{f.g('SEND', 'ink2', 13, 2)}</span></span><br>"
               f"<span style='color:{f.c('ink' if status in ('Pending', 'Confirmed') else 'ink2')}'>{reason}</span>")
        steps.append((state, f"Attempt {n}", det, status, col, tone))
    return steps

def attempts_block(f, attempts, label=None):
    n = len(attempts)
    return f.eyebrow(label or f"Attempts, Oldest First · {n}", top=22, bottom=0) + f.timeline(attempt_steps(f, attempts), top=8)

def pending_frame(f, ch, title, hero_html, note_html, attempts, foot, label=None):
    body = hero_html + to_card(f, ch) + note_html + attempts_block(f, attempts, label)
    return frame(f, f.topbar(title), body, foot)

# ---------- Bitcoin ----------
def btc_attempt(i, status, reason, tone=None):
    return (i + 1, status, f"Fee {BTC_FEE[i][0]} · {BTC_FEE[i][1]}", BTC_AT[i], sid(BTC_TX[i]), reason, tone)

def b1(f):
    at = [btc_attempt(0, "Pending", "Waiting for a block.")]
    note = f.note("Its fee, 3 sat/vB, is below what blocks take now, about 14 sat/vB. It can wait for hours or days. "
                  "You can replace it with a higher fee.", "CLOCK", "ink2")
    h = hero(f, "Sending 0.0042 BTC", f"{diamond(f)}Not confirmed · sent 14:02, 2&nbsp;h 14&nbsp;min ago")
    foot = f.primary("Replace with a Higher Fee") + f.text_actions("View on Explorer", "Close")
    return pending_frame(f, "btc", "Pending Send", h, note, at, foot)

def b4(f):
    at = [btc_attempt(0, "Replaced", "Attempt 2 took its place."), btc_attempt(1, "Replaced", "Attempt 3 took its place."),
          btc_attempt(2, "Pending", "Waiting for a block.")]
    note = f.note("3 attempts went out. Only one can confirm, because each spends the same coins. Lena Park is paid 0.0042 BTC once.", "INFO", "ink2")
    h = hero(f, "Sending 0.0042 BTC", f"{diamond(f)}Not confirmed · first sent 14:02, 1&nbsp;h 51&nbsp;min ago")
    foot = f.primary("Replace with a Higher Fee") + f.text_actions("View on Explorer", "Close")
    return pending_frame(f, "btc", "Pending Send", h, note, at, foot)

def b5(f):
    at = [btc_attempt(0, "Replaced", "Attempt 2 took its place."), btc_attempt(1, "Replaced", "Attempt 3 took its place."),
          btc_attempt(2, "Confirmed", "In block 874,213 at 15:58. This one won.", "gain")]
    note = f.note("Attempt 3 confirmed at 15:58. Lena Park received 0.0042 BTC once. Attempts 1 and 2 can no longer confirm, and their fees were never paid.",
                  "CHECK", "gain")
    h = hero(f, "Sent 0.0042 BTC", "Confirmed · 15:58 · $455.36", state="done", tone="gain")
    foot = f.primary("Close") + f.text_actions("View on Explorer")
    return pending_frame(f, "btc", "Confirmed Send", h, note, at, foot)

def slider(f, pos=0.78, labels=("Slow", "Normal", "Fast"), on=2):
    x = pos * 100
    track = (f"<div style='position:relative;height:28px;margin:4px 8px 0'><div style='position:absolute;left:0;right:0;top:13px;height:3px;border-radius:2px;background:{f.c('hairline')}'></div>"
             f"<div style='position:absolute;left:0;width:{x}%;top:13px;height:3px;border-radius:2px;background:{f.c('ink')}'></div>"
             f"<div style='position:absolute;left:calc({x}% - 14px);top:0;width:28px;height:28px;border-radius:50%;background:{f.c('ink')}'></div></div>")
    lab = "".join(f"<span style='{f.r('label' if i == on else 'small', 'ink' if i == on else 'ink2')}'>{l}</span>" for i, l in enumerate(labels))
    return track + f"<div style='display:flex;justify-content:space-between;margin-top:6px'>{lab}</div>"

def b2(f):
    at = [btc_attempt(0, "Pending", "Waiting for a block.")]
    fee = (f"<div style='margin:16px 20px 0'><div style='display:flex;justify-content:space-between;align-items:baseline;gap:10px'><span style='{f.r('titleL')}'>New Fee</span>"
           f"<span style='{f.r('rowValue')}'>14 sat/vB</span></div><div style='{f.r('small', 'ink2')}margin-top:2px'>Usually 10–60 minutes for the first confirmation</div>"
           f"<div style='margin-top:14px'>{slider(f)}</div></div>")
    body = (f.text("Raise the Fee of This Send?", "titleL", "ink", "4px 20px 0") +
            f.text("Lumio builds a new version of the same send: the same coins, recipient and amount, with a higher fee. Lensly signs it.", "small", "ink2", "6px 20px 0") +
            fee + f.kv("Fee", "0.00001974 BTC", "Was 0.00000423 BTC · 3 sat/vB") +
            f.kv("Lowest Allowed", "4 sat/vB", "Below this, nodes can refuse the replacement", hair=False) +
            attempts_block(f, at, "Already Sent · 1"))
    foot = f.primary("Review Replacement") + f.text_actions("Cancel")
    return frame(f, f.topbar("Replace Send"), body, foot)

def b3(f):
    at = [btc_attempt(0, "Pending", "Waiting for a block.")]
    body = (f.text("Replace Attempt 1 with a Higher Fee?", "titleL", "ink", "4px 20px 0") + to_card(f, "btc") +
            f.kv("Amount", "0.0042 BTC", "Same as attempt 1") + f.kv("Fee", "0.00001974 BTC", "14 sat/vB · was 3 sat/vB") +
            f.kv("Spends", "2 Inputs", "The same coins as attempt 1") + f.kv("Network", "Bitcoin Mainnet", vrole="rowTitle", hair=False) +
            f.note("Both attempts are signed. Only one can confirm. If attempt 1 confirms first, this one is refused and you pay only attempt 1's fee.", "INFO", "ink2") +
            attempts_block(f, at, "Already Sent · 1"))
    foot = f.footnote("Lensly shows this same address, amount and fee next.") + f.primary("Show to Lensly") + f.text_actions("Cancel")
    return frame(f, f.topbar("Review"), body, foot)

# ---------- Algorand ----------
def algo_attempt(i, status, reason, sent, tone=None):
    return (i + 1, status, "Fee 0.001 ALGO", sent, sid(ALGO_TX[i]), reason, tone)

def a1(f):
    at = [algo_attempt(0, "Pending", "Can confirm until round 47,812,340.", "14:02")]
    note = f.note("This send can still confirm until round 47,812,340, about 31 min from now. Lumio offers a new send only after that round, "
                  "so the two can never both confirm.", "CLOCK", "ink2")
    h = hero(f, "Sending 250 ALGO", f"{diamond(f)}Not confirmed · sent 14:02, 16&nbsp;min ago")
    foot = f.primary("Close") + f.text_actions("View on Explorer")
    return pending_frame(f, "algo", "Pending Send", h, note, at, foot)

def a2(f):
    at = [algo_attempt(0, "Expired", "Round 47,812,340 passed. It can no longer confirm.", "14:02", "rose")]
    note = f.note("No ALGO left your account. Attempt 1 expired at round 47,812,340 and can never confirm. You can send it again: Lensly signs a new send.",
                  "INFO", "ink2")
    h = hero(f, "250 ALGO Not Sent", "Expired · 14:49", state="expired", tone="rose")
    foot = f.primary("Send Again") + f.text_actions("View on Explorer", "Close")
    return pending_frame(f, "algo", "Expired Send", h, note, at, foot)

def a3(f):
    at = [algo_attempt(0, "Expired", "Round 47,812,340 passed. It can no longer confirm.", "14:02", "rose")]
    body = (f.text("Send 250 ALGO to Lena Park Again?", "titleL", "ink", "4px 20px 0") + to_card(f, "algo") +
            f.kv("Amount", "250 ALGO") + f.kv("Fee", "0.001 ALGO") + f.kv("Valid Until", "Round 47,813,410", "About 47 min after it is sent") +
            f.kv("Network", "Algorand Mainnet", vrole="rowTitle", hair=False) +
            f.note("Attempt 1 expired, so it can never confirm. Only this new send can pay Lena Park.", "INFO", "ink2") +
            attempts_block(f, at, "Already Sent · 1"))
    foot = f.footnote("Lensly shows this same address, amount and fee next.") + f.primary("Show to Lensly") + f.text_actions("Cancel")
    return frame(f, f.topbar("Review"), body, foot)

def a4(f):
    at = [algo_attempt(0, "Expired", "Round 47,812,340 passed. It can no longer confirm.", "14:02"),
          algo_attempt(1, "Expired", "Round 47,813,410 passed. It can no longer confirm.", "14:55"),
          algo_attempt(2, "Confirmed", "In round 47,814,502 at 15:44. This one won.", "15:44", "gain")]
    note = f.note("Attempt 3 confirmed at 15:44. Lena Park received 250 ALGO once. Attempts 1 and 2 expired without confirming, so they cost nothing.",
                  "CHECK", "gain")
    h = hero(f, "Sent 250 ALGO", "Confirmed · 15:44 · $47.50", state="done", tone="gain")
    foot = f.primary("Close") + f.text_actions("View on Explorer")
    return pending_frame(f, "algo", "Confirmed Send", h, note, at, foot)

# ---------- Solana ----------
def sol_attempt(i, status, reason, sent, tone=None):
    return (i + 1, status, f"Fee {SOL_FEE[i]}", sent, sid(SOL_TX[i]), reason, tone)

def s1(f):
    at = [sol_attempt(0, "Pending", "Can confirm until an attempt uses the nonce.", "14:02")]
    note = f.note("Sends from your nonce account do not expire, so this one can still confirm at any time. A replacement with a higher fee uses the same nonce: "
                  "only one of the two can confirm.", "CLOCK", "ink2")
    h = hero(f, "Sending 12.5 SOL", f"{diamond(f)}Not confirmed · sent 14:02, 3&nbsp;min ago")
    foot = f.primary("Replace with a Higher Fee") + f.text_actions("View on Explorer", "Close")
    return pending_frame(f, "sol", "Pending Send", h, note, at, foot)

def s2(f):
    at = [sol_attempt(0, "Pending", "Can confirm until an attempt uses the nonce.", "14:02")]
    body = (f.text("Replace Attempt 1 with a Higher Fee?", "titleL", "ink", "4px 20px 0") + to_card(f, "sol") +
            f.kv("Amount", "12.5 SOL", "Same as attempt 1") + f.kv("Fee", "0.00005 SOL", "Priority fee 0.000045 SOL · was 0.000005 SOL") +
            f.kv("Nonce Account", f"<span style='{f.r('address')}'>{short(NONCE_ACCT)}</span>", "The same nonce as attempt 1") +
            f.kv("Network", "Solana Mainnet", vrole="rowTitle", hair=False) +
            f.note("Both attempts are signed and use the same nonce. Only one can confirm: the first to land uses the nonce, and the other can no longer confirm.",
                   "INFO", "ink2") + attempts_block(f, at, "Already Sent · 1"))
    foot = f.footnote("Lensly shows this same address, amount and fee next.") + f.primary("Show to Lensly") + f.text_actions("Cancel")
    return frame(f, f.topbar("Review"), body, foot)

def s3(f):
    r = "Can confirm until an attempt uses the nonce."
    at = [sol_attempt(0, "Pending", r, "14:02"), sol_attempt(1, "Pending", r, "14:06"), sol_attempt(2, "Pending", r, "14:09")]
    note = f.note("All 3 attempts are signed and use the same nonce. Only one can confirm. Lena Park is paid 12.5 SOL once.", "INFO", "ink2")
    h = hero(f, "Sending 12.5 SOL", f"{diamond(f)}Not confirmed · first sent 14:02, 9&nbsp;min ago")
    foot = f.primary("Replace with a Higher Fee") + f.text_actions("View on Explorer", "Close")
    return pending_frame(f, "sol", "Pending Send", h, note, at, foot)

def s4(f):
    d = "Attempt 2 used the nonce. It can no longer confirm."
    at = [sol_attempt(0, "Dropped", d, "14:02"), sol_attempt(1, "Confirmed", "In slot 301,447,912 at 14:09. This one won.", "14:06", "gain"),
          sol_attempt(2, "Dropped", d, "14:09")]
    note = f.note("Attempt 2 confirmed at 14:09. Lena Park received 12.5 SOL once. Attempts 1 and 3 can no longer confirm, and you paid only attempt 2's fee.",
                  "CHECK", "gain")
    h = hero(f, "Sent 12.5 SOL", "Confirmed · 14:09 · $2,302.50", state="done", tone="gain")
    foot = f.primary("Close") + f.text_actions("View on Explorer")
    return pending_frame(f, "sol", "Confirmed Send", h, note, at, foot)

# ---------- entry points ----------
def act_row(f, g, title, desc, val, vsub, vcolor="ink", hair=True):
    return f.row(f.disc(f.g(g, "ink", 18)), title, desc, value=val, vsub=vsub, vcolor=vcolor, hair=hair, min_h=72)

def e_activity(f):
    filt = (f"<div style='padding:10px 20px 0;{f.r('body', 'ink2')}'>Showing <b style='color:{f.c('ink')};border-bottom:2px dotted {f.c('ink')}'>all chains</b>, all accounts, "
            f"<b style='color:{f.c('ink')};border-bottom:2px dotted {f.c('ink')}'>newest</b> first.</div>"
            f"<div style='display:flex;justify-content:space-between;align-items:center;padding:14px 20px 0'><span style='{f.r('small', 'ink2')}'>3 spam transactions hidden</span>"
            f"<span style='{f.r('button')}'>Show</span></div>")
    body = (filt + f.eyebrow("Today", top=14, bottom=0) +
            act_row(f, "SEND", "Sent", f"{diamond(f)}Confirming · 3&nbsp;attempts · To Lena Park · Bitcoin", "-0.0042 BTC", "$455.36") +
            act_row(f, "SEND", "Sent", f"{diamond(f)}Confirming · To FelixStone · Arbitrum", "-0.5 ETH", "$2,142.85") +
            act_row(f, "RECEIVE", "Received", "From Exchange Deposit · Base · 2 h", "+1 ETH", "$4,285.70", "blue") +
            act_row(f, "SEND", "Contract Call", "Ethereum · 6 h", "0.0012 ETH", "Fee only", hair=False) +
            f.eyebrow("Yesterday", top=24, bottom=0) +
            act_row(f, "SEND", "Sent", "Algorand · 18:20", "0.001 ALGO", "Fee only") +
            act_row(f, "RECEIVE", "Received", "From Lena Park · Solana · 09:12", "+12.5 SOL", "$2,302.50", "blue", hair=False) +
            f.eyebrow("18 Nov", top=24, bottom=0) +
            act_row(f, "SEND", "Sent", "To Exchange Deposit · Ethereum · 16:45", "-5,000 USDC", "$5,000.00", hair=False))
    return frame(f, f.topbar("Activity"), body)

def e_txdetail(f):
    h = hero(f, "Sent 0.0042 BTC", f"{diamond(f)}Confirming · 7 Dec · 14:02 · $455.36", g="SEND")
    frm = (f.eyebrow("From", top=22, bottom=0) +
           f.row(f.mono_disc("SA"), "Savings", f"Your account<br>{f.mono(CHAIN['btc']['acct_addr'], 'address', 'ink2')}", chevron=True, hair=False))
    body = (h + f.link_card("Pending Send", "3&nbsp;attempts · none confirmed yet · newest pays 14&nbsp;sat/vB") + to_card(f, "btc") + frm +
            f.kv("Network", "Bitcoin Mainnet", hair=False) + f.kv("Fee", "0.00001974 BTC", "Attempt 3, if it confirms", hair=False) +
            f.kv("Hash", f"<span style='white-space:nowrap'>{sid(BTC_TX[2])}</span>", "Attempt 3", hair=False) +
            f"<div style='padding:14px 20px 0;{f.r('button')}'>View on Explorer</div>")
    return frame(f, f.topbar("Sent 0.0042 BTC"), body)

SENT_COPY = {
    "btc": ("Your BTC Is on Its Way", "0.0042 BTC to", "Usually 10–60 minutes for the first confirmation", "Every attempt, and a higher fee if it is slow"),
    "algo": ("Your ALGO Is on Its Way", "250 ALGO to", "Waiting for the network to confirm the transaction.", "Every attempt, and the round it expires"),
    "sol": ("Your SOL Is on Its Way", "12.5 SOL to", "Waiting for the network to confirm the transaction.", "Every attempt, and a higher fee if it is slow"),
}
def e_sent(f, ch):
    head, lead, timing, link = SENT_COPY[ch]
    c = CHAIN[ch]
    to = gtxt(c["to"])
    body = (transfer_mark(f) + f.text(head, "titleXL", "ink", "18px 20px 0", "center") +
            f.text(f"{lead} {f.mono_wrap(c['to'])}", "small", "ink2", "7px 24px 0", "center") +
            f.timeline([("done", "Signed on Lensly", "Your keys never left it", "14:02", "ink2"),
                        ("done", f"Sent to {c['net']}", "The network accepted it", "14:02", "ink2"),
                        ("now", "Confirming", timing, "now", "sparkText"),
                        ("todo", f"In {f.mono_wrap(c['to'], 'address', 'ink2')}", "Funds reach the recipient", "", "ink2")], top=18) +
            f.text("You can close this screen. Lumio keeps watching and will tell you when it lands.", "small", "ink2", "14px 24px 0", "center") +
            f.link_card("Pending Send", link, top=16))
    foot = f.primary("Done") + f.text_actions("View on Explorer")
    return frame(f, f.topbar("", back="CLOSE"), body, foot)
