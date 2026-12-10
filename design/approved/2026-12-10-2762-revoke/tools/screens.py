"""#2762 T6 D4: the revoke states the approved package lacks. Frames reuse kit2/kit_ui (the approved package's kit)."""
from eth_hash.auto import keccak
from kit_ui import F, frame
from kit2 import groups, short, esc, LOGO

def eip55(a):
    h = a[2:].lower()
    d = keccak(h.encode()).hex()
    return "0x" + "".join(c.upper() if int(d[i], 16) >= 8 else c for i, c in enumerate(h))

WALLET = "Family Savings and Travel Wallet"          # 32 characters, DISPLAY_NAME_MAX_LENGTH
ACCT = "Long Term Savings for the Family"            # 32 characters
ACCT_ADDR = eip55("0xf278cf590a1b2c3d4e5f6a7b8c9d0e1ff25c1cdb")
UR = ("Uniswap Universal Router", eip55("0xa51afafe0263b40edaef0df8781ea9aa03e381a3"))
UNK = ("Unknown Spender", eip55("0x9c2b7a41e0d83f5a61c7d4b0e2a9f13c58e6d70b"))
INCH = ("1inch Aggregation Router v6", eip55("0x111111125421ca6dc452d289314280a0f8842a65"))
LONG = "PT-weETH-26DEC2025-SY-LP"                    # 24 characters, CustomTokenLookup.MAX_SYMBOL
TOKEN_NAME = {"USDC": "USD Coin", "USDT": "Tether USD", LONG: "PT ether.fi weETH 26 Dec 2025 SY LP", "DAI": "Dai Stablecoin", "USD₮0": "Tether USD"}
FROM = lambda f: f.mono(short(ACCT_ADDR), "addrSmall", "ink2")

def nb(a, f):
    return f.mono_wrap(a, "addrSmall", "ink2")

# ---------------- shipped components (SendTransferPages.kt, SignedSendSteps.kt) ----------------
def mark76(f, glyph="SHIELD", arrived=False, failed=False):
    """TransferMark (76 dp, 30 dp glyph, amber diamond) and SendOutcomePage's rose outlined alert."""
    if failed:
        return (f"<div data-m='mark' style='margin:8px auto 0;width:76px;height:76px;border-radius:50%;border:2px solid {f.c('rose')};"
                f"display:flex;align-items:center;justify-content:center'>{f.g('ALERT', 'rose', 30)}</div>")
    spark = "" if arrived else (f"<div style='position:absolute;right:4px;top:2px;width:18px;height:18px;transform:rotate(45deg);background:{f.c('background')};display:flex;"
                                f"align-items:center;justify-content:center'><div style='width:10px;height:10px;background:{f.c('spark')}'></div></div>")
    return (f"<div data-m='mark' style='margin:8px auto 0;position:relative;width:76px;height:76px;border-radius:50%;background:{f.c('raised')};display:flex;align-items:center;"
            f"justify-content:center'>{f.g('CHECK' if arrived else glyph, 'blue' if arrived else 'ink', 30)}{spark}</div>")

def heading(f, t, size="titleXL"):
    extra = ""
    if size == "outcome":
        from kit2 import sp
        s = sp(24, f.sc); extra = f"font-size:{s:.3f}px;line-height:{s * 1.125:.3f}px;"
    return f"<div data-m='heading' style='padding:18px 20px 0;text-align:center;{f.r('titleXL')}{extra}overflow-wrap:anywhere'>{t}</div>"

def summary(f, sym, net, spender):
    name, a = spender
    return f.text(f"{sym} on {net}, for {name} {nb(a, f)}", "small", "ink2", "7px 24px 0", "center")

def sent_steps(f, net, last, third=None):
    third = third or ("done", "Confirming", "Confirmed by the network", "", "ink2")
    return f.timeline([("done", "Signed on Lensly", "Your keys never left it", "14:02", "ink2"),
                       ("done", f"Sent to {net}", "The network accepted it", "14:02", "ink2"), third, last], top=18)

def below(f, t):
    return f.text(t, "small", "ink2", "14px 24px 0", "center")

def page_sent(f, body, primary="Done", *actions):
    return frame(f, f.topbar("", back="CLOSE"), body, f.primary(primary) + f.text_actions(*(actions or ("View on Explorer",))))

def outcome_note(f, label, text, first):
    return (f"<div data-m='outcome-note' style='margin:{21 if first else 10}px 20px 0;padding:11px 14px;border-radius:14px;background:{f.c('raised')}'>"
            f"<div style='text-transform:uppercase;margin-bottom:4px;{f.r('eyebrow', 'ink2')}'>{label}</div>"
            f"<div style='{f.r('label')}font-weight:400;font-variation-settings:\"wght\" 400,\"wdth\" 92'>{text}</div></div>")

def page_outcome(f, head, body, happened, can, primary, secondary):
    inner = (mark76(f, failed=True) + heading(f, head, "outcome") + f.text(body, "body", "ink", "14px 20px 0", "center") +
             outcome_note(f, "What Happened", happened, True) + outcome_note(f, "What You Can Do", can, False))
    return frame(f, f.topbar("", back="CLOSE"), inner, f.primary(primary) + f.text_actions(secondary))

# ---------------- sent, after the receipt ----------------
def rs_done(f):
    body = (mark76(f, arrived=True) + heading(f, "Your USDC Approval Is Revoked") + summary(f, "USDC", "Arbitrum One", UR) +
            sent_steps(f, "Arbitrum One", ("done", "Allowance Is 0", f"{UR[0]}'s allowance for your USDC is 0", "", "ink2", "gain")))
    return page_sent(f, body)

def rs_unread(f):
    body = (mark76(f) + heading(f, "Your Allowance Is Not Checked Yet") + summary(f, "USDT", "Ethereum", UNK) +
            sent_steps(f, "Ethereum", ("now", "Checking the Allowance", "Lumio could not read it yet. It may still be above 0.", "now", "sparkText")) +
            below(f, "You can close this screen. Lumio keeps trying until it reads the allowance or you lock Lumio."))
    return page_sent(f, body)

def rs_notzero(f):
    body = (mark76(f, failed=True) + heading(f, "The Approval Is Still Open") + summary(f, "USDC", "Arbitrum One", UR) +
            sent_steps(f, "Arbitrum One", ("off", "Allowance Is Not 0", "It reads Unlimited, so the spender can still move your USDC.", "", "ink2", "rose")) +
            below(f, "A new revoke shows every detail again before Lensly signs it."))
    return page_sent(f, body, "Revoke Again", "Done", "View on Explorer")

# ---------------- reverted, dropped, not taken, unknown ----------------
def who(f, spender):
    return f"{spender[0]} {nb(spender[1], f)}"

def rs_reverted(f):
    return page_outcome(f, "It Did Not Go Through",
        f"The revoke did not run, so it changed nothing. {who(f, UNK)} may still be able to move your USDT.",
        "The network took the revoke, then did not complete it. You still paid the network fee.",
        "The explorer shows the reason. A new revoke shows every detail again before Lensly signs it.",
        "Back to Token Approvals", "View on Explorer")

def rs_dropped(f):
    return page_outcome(f, "Your Revoke Did Not Confirm",
        f"Another transaction used its nonce, so this revoke can no longer confirm. {who(f, UNK)} may still be able to move your {LONG}.",
        f"A confirmed transaction from {ACCT} used nonce 41. This revoke was dropped, and you paid no fee for it.",
        "Check the account's activity to see what used the nonce. A new revoke shows every detail again before Lensly signs it.",
        "Back to Token Approvals", "View on Explorer")

def rs_nottaken(f):
    return page_outcome(f, "Nothing Was Sent",
        f"The network did not take this revoke, so it changed nothing. {who(f, UR)} may still be able to move your USDC.",
        "The transaction could not be sent. Check the balance, then try again.",
        "Try Again sends the same signed transaction. Lensly does not need to sign it again.",
        "Try Again", "Back to Token Approvals")

def rs_unknown(f):
    return page_outcome(f, "We Couldn't Confirm It Was Sent",
        f"Your revoke may have reached the network. Until it confirms, {who(f, UNK)} may still be able to move your USDT.",
        "This try failed, and the network may already have the transaction.",
        "Check the account's activity before you try again. Try Again sends the same signed transaction, and the network may answer that it already has it.",
        "Try Again", "Back to Token Approvals")

# ---------------- the review that cannot be built ----------------
def spender_block(f, spender):
    from screens_card import card
    return card(f, spender)

def review_rows(f, sym, net, chain, allowance, fee=None):
    out = (f.kv("Token", sym, TOKEN_NAME[sym]) + f.kv("Network", f"{net} · ID {chain}", vrole="rowTitle") +
           f.kv("From", f"{ACCT} #0", f"{esc(WALLET)}<br>{FROM(f)}", vrole="rowTitle") +
           f.kv("Allowance", f"<span style='color:{f.c('rose')}'>{allowance}</span> → 0 {sym}", hair=bool(fee)))
    if fee:
        out += f.kv("Max Fee", fee[0], fee[1], hair=False)
    return out

def page_review(f, title, text, spender, sym, net, chain, allowance, fee=None, glyph="ALERT"):
    note = f.note(text, glyph, "sparkText", title=title).replace("margin:14px 20px 0;", "margin:4px 20px 0;", 1)
    body = note + spender_block(f, spender) + review_rows(f, sym, net, chain, allowance, fee)
    return frame(f, f.topbar("Revoke Approval"), body, f.primary("Try Again") + f.text_actions("Cancel"))

def rv_readfail(f):
    return page_review(f, "Lumio Could Not Prepare This Revoke",
        "Lumio could not read what this revoke needs from Arbitrum One, so it did not build it. Nothing was signed or sent.",
        UR, "USDC", "Arbitrum One", 42161, "Unlimited")

def rv_estimate(f):
    return page_review(f, "Lumio Did Not Build This Revoke",
        "Lumio got no gas estimate for it from Arbitrum One, so it could fail and still cost a fee. Nothing was signed or sent.",
        UNK, LONG, "Arbitrum One", 42161, "Unlimited")

def rv_nofunds(f):
    return page_review(f, "Not Enough ETH for the Network Fee",
        "This account holds 0.00001 ETH on Arbitrum One, and the revoke can cost up to 0.00029 ETH. Add ETH, then try again.",
        UR, "USDC", "Arbitrum One", 42161, "Unlimited", ("0.00029 ETH", "$0.98"))

def rv_zero(f):
    hero = (f"<div style='padding:34px 28px 6px;display:flex;flex-direction:column;align-items:center;text-align:center'>"
            f"{f.disc(f.g('SHIELD', 'gain', 28), 64)}"
            f"<div data-m='heading' style='margin-top:16px;{f.r('titleL')}'>Nothing to Revoke</div>"
            f"<div style='margin-top:8px;{f.r('body', 'ink2')}'>{who(f, UNK)} has an allowance of 0 for your USDT on Ethereum now. There is no fee to pay.</div></div>")
    return frame(f, f.topbar("Revoke Approval"), hero, f.primary("Back to Token Approvals"))

# ---------------- the list ----------------
def account_head(f, name, index, a, first):
    return (f"<div style='padding:{6 if first else 14}px 20px 2px'><div style='{f.r('rowTitle')}'>{esc(name)}<span style='margin-left:6px;{f.r('index', 'ink2')}'>{index}</span></div>"
            f"<div style='margin-top:2px'>{f.mono(short(a), 'address', 'ink2')}</div></div>")

def row(f, sym, net, spender, value, sub, vcolor, subcolor="ink2", last=False):
    desc = f"{net} · {esc(spender[0])}<br>" + f.mono(short(spender[1]), "address", "ink2")
    if sym in LOGO:
        left = f.token_disc(sym, net)
    else:  # a token the user added: initials, with the network badge
        left = f.token_disc("USDC", net).replace(f.logo("USDC"), f"<span style='{f.r('label')}'>{sym[:2]}</span>", 1)
    html = f.row(left, sym, desc, value=value, vcolor=vcolor, vsub=sub or "", chevron=True, hair=not last, min_h=72)
    if sub:
        html = html.replace(f"{f.r('caption', 'ink2')}margin-top:1px'>{sub}</div>", f"{f.r('caption', subcolor)}margin-top:1px'>{sub}</div>", 1)
    return html

def list_failed(f):
    top = (f.eyebrow("Open Approvals", top=6, bottom=2) + f"<div style='padding:0 20px;{f.r('total')}'>4</div>" +
           f"<div style='padding:2px 20px 0;{f.r('small', 'ink2')}'>2 unlimited · 3 wallets · 5 networks</div>" +
           f"<div style='display:flex;align-items:center;justify-content:space-between;padding:2px 20px 0'><span style='{f.r('caption', 'ink3')}'>Checked 12:41</span>"
           f"<span style='display:flex;align-items:center;gap:6px;min-height:44px;{f.r('button')}'>{f.g('REFRESH', 'ink', 18)}Check Again</span></div>" +
           f.text("An approval lets a spender move up to that amount of a token from your address, until you revoke it. Tap one to revoke it.", "small", "ink2", "4px 20px 0"))
    # row order as ApprovalsPage: Unlimited first, then the rest, each by network
    rows = (f.eyebrow(f"{esc(WALLET)} · 4 Open", top=22, bottom=2) + account_head(f, ACCT, "#0", ACCT_ADDR, True) +
            row(f, "USDT", "Ethereum", UNK, "Unlimited", "Not checked", "rose", "sparkText") +
            row(f, "USDC", "Arbitrum One", UR, "Unlimited", "Revoke failed", "rose", "sparkText") +
            row(f, LONG, "Arbitrum One", UNK, f"12.5 {LONG}", "Revoke failed", "ink", "sparkText") +
            row(f, "DAI", "Optimism", INCH, "3,000 DAI", "Still open", "ink", "sparkText", last=True))
    return frame(f, f.topbar("Token Approvals"), top + rows)

# ---------------- nothing to check ----------------
def page_unchecked(f, body, action):
    note = f.note(body, "ALERT", "sparkText", title="Approvals Were Not Checked", action=action).replace("margin:14px 20px 0;", "margin:4px 20px 0;", 1)
    return frame(f, f.topbar("Token Approvals"), note)

def no_network(f):
    return page_unchecked(f, "No network with token approvals is on, so Lumio checked nothing. Turn on Ethereum, Base or another one in Networks.", "Open Networks")

def no_address(f):
    return page_unchecked(f, "None of your wallets has an Ethereum address, so Lumio checked nothing. Add an Ethereum account in Lensly, then pair again.", "Open Wallets")

def before_unchecked(f):
    """What master draws for both states (ApprovalsPage.Unchecked, TokenApprovalsScreen.kt): no screenshot exists, so drawn from the code."""
    body = (f.eyebrow("What Lumio Checked", top=26) + f"<div style='padding:0 20px;{f.r('small', 'ink2')}'><p style='margin:0'>Networks turned off in Networks are not checked. "
            "Lumio does not list allowances that apps hold inside Uniswap Permit2.</p></div>")
    return frame(f, f.topbar("Token Approvals"), body)

SCREENS = {f.__name__.replace("_", "-"): f for f in (
    rs_done, rs_unread, rs_notzero, rs_reverted, rs_dropped, rs_nottaken, rs_unknown,
    rv_readfail, rv_estimate, rv_nofunds, rv_zero, list_failed, no_network, no_address)}
