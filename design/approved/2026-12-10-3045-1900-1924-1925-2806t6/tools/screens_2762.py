"""Screens of #2762 and #2764. Sample data: names from the Lumio goldens (Air 1, PulsarNova, Family Savings and Travel Wallet, Lena Park);
tokens, names and decimals from shared/src/main/assets/registry/tokens.json; network names from registry/networks.json."""
import json, pathlib, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from kit_ui import F, frame, PNG
from kit2 import groups, short, esc, OUT

# ======================= #2762 data =======================
NETS = ["Ethereum", "Base", "Arbitrum One", "Optimism", "Polygon PoS"]
NET_TOKENS = {"Ethereum": 59, "Base": 31, "Arbitrum One": 27, "Optimism": 32, "Polygon PoS": 23}  # tokens.json counts per chainId
KNOWN = sum(NET_TOKENS.values())  # 172
SP = {
    "permit2": ("Uniswap Permit2", "0x000000000022D473030F116dDEE9F6B43aC78BA3"),
    "ur_eth": ("Uniswap Universal Router", "0x66a9893cC07D91D95644AEDD05D03f95e1dBA8Af"),
    "ur_base": ("Uniswap Universal Router", "0x6fF5693b99212Da76ad316178A184AB56D299b43"),
    "ur_arb": ("Uniswap Universal Router", "0xA51afAFe0263b40EdaEf0Df8781eA9aa03E381a3"),
    "1inch": ("1inch Aggregation Router v6", "0x111111125421cA6dc452d289314280a0f8842A65"),
    "aave_eth": ("Aave v3 Pool", "0x87870Bca3F3fD6335C3F4ce8392D69350B4fA4E2"),
    "aave_l2": ("Aave v3 Pool", "0x794a61358D6845594F94dc1DB02A252b5b4814aD"),
    "aave_base": ("Aave v3 Pool", "0xA238Dd80C259a72e81d7e4664a9801593F98d1c5"),
    "unk1": (None, "0x9c2B7a41E0d83F5a61c7D4b0e2A9F13c58E6d70B"),
    "unk2": (None, "0x4E7f1C9a83Bd2056fA1e9D7c3b8A0F64d2C5e91a"),
}
TOKEN_NAME = {"USDC": "USD Coin", "USDT": "Tether USD", "WETH": "Wrapped Ether", "UNI": "Uniswap", "CRV": "Curve DAO Token", "AAVE": "Aave",
              "DAI": "Dai Stablecoin", "COMP": "Compound", "cbETH": "Coinbase Wrapped Staked ETH", "ARB": "Arbitrum", "USD₮0": "Tether USD",
              "LINK": "ChainLink Token", "WBTC": "Wrapped BTC", "PENDLE": "Pendle"}
U = "Unlimited"
WALLETS = [
    ("Air 1", [
        ("PulsarNova", "#5", "0x102030405A6b7C8d9E0fA1b2C3d4E5f68191122B", [
            ("USDT", "Ethereum", "unk1", U), ("USDC", "Ethereum", "permit2", U), ("cbETH", "Base", "aave_base", U), ("WETH", "Base", "ur_base", U),
            ("LINK", "Arbitrum One", "1inch", U), ("UNI", "Ethereum", "permit2", "1,250 UNI"), ("CRV", "Ethereum", "1inch", "18,400.5 CRV"),
            ("AAVE", "Ethereum", "aave_eth", "40 AAVE")]),
        ("NothingLess", "#1", "0x102030406c1D92aE0b7F44c3D8e15a902b4c127a", [
            ("DAI", "Ethereum", "permit2", U), ("USDC", "Base", "permit2", U), ("COMP", "Ethereum", "ur_eth", "75 COMP")]),
        ("FelixStone", "#0", "0x102030409f8E7d6C5b4A3c2D1e0F6a7B8c9d122d", [
            ("ARB", "Arbitrum One", "permit2", U), ("WETH", "Arbitrum One", "ur_arb", U), ("USD₮0", "Arbitrum One", "1inch", "500 USD₮0")]),
    ]),
    ("Family Savings and Travel Wallet", [
        ("Long Term Savings for the Family", "#0", "0xf278cF590a1B2c3D4e5F6a7B8c9D0e1Ff25C1CDb", [
            ("USDT", "Optimism", "permit2", U), ("USDC", "Polygon PoS", "permit2", U), ("LINK", "Polygon PoS", "aave_l2", U),
            ("WETH", "Polygon PoS", "1inch", "0.75 WETH")]),
        ("Account 2", "#1", "0xf278cF5977aB3D21c9E85f04B6a319dE7c420F9a", [("DAI", "Optimism", "unk2", "3,000 DAI")]),
    ]),
    ("Air 2", [
        ("Trading", "#0", "0xA1b2c3D4e5F60718293A4b5C6d7E8f90A1b2C3d4", [
            ("WBTC", "Ethereum", "permit2", U), ("PENDLE", "Arbitrum One", "unk2", U), ("WETH", "Ethereum", "ur_eth", "2.5 WETH"),
            ("USDC", "Arbitrum One", "permit2", "10,000 USDC")]),
    ]),
]
def count(wallets, skip=None):
    n = u = 0
    for _, accts in wallets:
        for *_, rows in accts:
            for sym, net, spd, amt in rows:
                if net == skip: continue
                n += 1; u += amt == U
    return n, u
TOTAL, UNLIM = count(WALLETS)  # 23, 14

def approval_row(f, sym, net, spk, amt, last=False, state=None):
    name, a = SP[spk]
    nm = name or "Unknown Spender"
    desc = (f"{net} · {esc(nm)}<br>" + f.mono(short(a), "address", "ink2"))
    if state == "revoking":
        val, vc, vsub = "Revoking", "sparkText", "Confirming"
    else:
        val, vc, vsub = amt, ("rose" if amt == U else "ink"), ""
    return f.row(f.token_disc(sym, net), sym, desc, value=val, vcolor=vc, vsub=vsub, chevron=True, hair=not last, min_h=72)

def account_head(f, name, index, a, wallet_first=False):
    return (f"<div style='padding:{6 if wallet_first else 14}px 20px 2px'><div style='{f.r('rowTitle')}'>{esc(name)}<span style='margin-left:6px;{f.r('index', 'ink2')}'>{index}</span></div>"
            f"<div style='margin-top:2px'>{f.mono(short(a), 'address', 'ink2')}</div></div>")

def approvals_list(f, wallets, skip=None, revoking=None):
    out = []
    for wname, accts in wallets:
        n = sum(1 for *_, rows in accts for r in rows if r[1] != skip)
        out.append(f.eyebrow(f"{esc(wname)} · {n} Open", top=22, bottom=2))
        for i, (aname, idx, a, rows) in enumerate(accts):
            rows = [r for r in rows if r[1] != skip]
            if not rows: continue
            out.append(account_head(f, aname, idx, a, wallet_first=i == 0))
            for j, (sym, net, spk, amt) in enumerate(rows):
                st = "revoking" if revoking == (aname, sym, net) else None
                out.append(approval_row(f, sym, net, spk, amt, last=j == len(rows) - 1, state=st))
    return "".join(out)

def scope(f, failed=None):
    nets = [n for n in NETS if n != failed]
    known = sum(NET_TOKENS[n] for n in nets)
    nl = ", ".join(nets[:-1]) + " and " + nets[-1]
    t1 = (f"ERC-20 approvals of the {known} tokens Lumio knows on {nl}, and of the tokens you added, for every address of your 3 wallets. "
          "Lumio reads each one from the network's RPC.")
    fl = (f"<p style='margin:8px 0 0'>{failed}: not checked. Its RPC did not answer at 12:41.</p>") if failed else ""
    t2 = "Networks turned off in Networks are not checked. Lumio does not list allowances that apps hold inside Uniswap Permit2."
    return (f.eyebrow("What Lumio Checked", top=26) +
            f"<div style='padding:0 20px;{f.r('small', 'ink2')}'><p style='margin:0'>{t1}</p>{fl}<p style='margin:8px 0 0'>{t2}</p></div>")

def summary(f, n, unl, nets=5, sub=None, checked="Checked 12:41"):
    word = "Approval" if n == 1 else "Approvals"
    line = sub or f"{unl} unlimited · 3 wallets · {nets} networks"
    return (f.eyebrow(f"Open {word}", top=6, bottom=2) +
            f"<div style='padding:0 20px;{f.r('total')}'>{n}</div>" +
            f"<div style='padding:2px 20px 0;{f.r('small', 'ink2')}'>{line}</div>" +
            f"<div style='display:flex;align-items:center;justify-content:space-between;padding:2px 20px 0'><span style='{f.r('caption', 'ink3')}'>{checked}</span>"
            f"<span style='display:flex;align-items:center;gap:6px;min-height:44px;{f.r('button')}'>{f.g('REFRESH', 'ink', 18)}Check Again</span></div>" +
            f.text("An approval lets a spender move up to that amount of a token from your address, until you revoke it. Tap one to revoke it.", "small", "ink2", "4px 20px 0"))

TB = lambda f: f.topbar("Token Approvals")

def t_settings(f):
    rows = [("SUN", "Display", "Balances shown · USD · Follow system theme"), ("SEND", "Transactions", "Spam hidden · 60 s last chance before sending"),
            ("SCAN", "Wallets", "1 wallet paired"), ("EXPLORE", "Networks", "3 chains on · Bitcoin default"), ("INFO", "Data Providers", "9 of 11 sources on"),
            ("ACCOUNTS", "Address Book", "1 wallet · 2 saved addresses"), ("SHIELD", "Token Approvals", "What apps can spend from your addresses"),
            ("LOCK", "Security", "Entry gesture: Two-finger double tap"), ("INFO", "About Lumio", "Version 0.1.0 · Licences"),
            ("ALERT", "Reset Lumio", "Erase pairings and settings on this phone")]
    card = (f"<div style='margin:2px 20px 4px;padding:16px 28px 12px;border-radius:24px;background:{f.c('raised')}'>"
            f"<div style='display:flex;justify-content:space-between;align-items:baseline'><span style='{f.r('rowTitle')}'>Finish Setting Up</span><span style='{f.r('rowValue', 'ink2')}'>2 of 3</span></div>"
            f"<div style='display:flex;gap:7px;margin:12px 0 16px'>" + "".join(f"<div style='flex:1;height:4px;border-radius:2px;background:{f.c('ink') if i else f.c('hairline')}'></div>" for i in range(3)) +
            f"</div><div style='display:flex;justify-content:space-between;align-items:center;{f.r('body', 'ink')}'>Set a Duress Password{f.g('CHEVRON', 'ink2', 16)}</div></div>")
    body = card
    for i, (g, t, d) in enumerate(rows):
        new = t == "Token Approvals"
        tc = "rose" if t == "Reset Lumio" else "ink"
        gc = "rose" if t == "Reset Lumio" else "ink"
        body += f.row(f.disc(f.g(g, gc, 20)), t, d, chevron=True, hair=i < len(rows) - 1, title_color=tc, min_h=56)
    top = (f"<div style='flex:none;display:flex;align-items:center;min-height:52px;padding:6px 8px 6px 12px'>"
           f"<div style='width:36px;height:36px;border-radius:10px;background:{f.c('raised')};display:flex;align-items:center;justify-content:center'>{cube()}</div>"
           f"<div style='flex:1;padding-left:14px;{f.r('topBar')}'>Settings</div><div style='width:44px;display:flex;justify-content:center'>{f.g('LOCK', size=22)}</div></div>")
    return frame(f, top, body, tab=f.tabbar())

def cube():
    return ("<svg width='22' height='22' viewBox='0 0 24 24'><path d='M12 2.5l8.5 4.8v9.4L12 21.5l-8.5-4.8V7.3z' fill='#3D7BE0'/>"
            "<path d='M12 2.5l8.5 4.8L12 12 3.5 7.3z' fill='#8CB8FF'/><path d='M12 12v9.5l-8.5-4.8V7.3z' fill='#2F62C0'/><path d='M12 12l2 4-2 1-2-1z' fill='#F2A14A'/></svg>")

def t_scanning(f):
    done, segs = 2, 5
    card = (f"<div style='margin:6px 20px 0;padding:16px 20px 14px;border-radius:24px;background:{f.c('raised')}'>"
            f"<div style='display:flex;justify-content:space-between;align-items:baseline;gap:10px'><span style='{f.r('rowTitle')}'>Checking 5 Networks</span>"
            f"<span style='flex:none;{f.r('rowValue', 'ink2')}'>{done} of {segs}</span></div>"
            f"<div style='display:flex;gap:7px;margin:12px 0 12px'>" + "".join(f"<div style='flex:1;height:4px;border-radius:2px;background:{f.c('ink') if i < done else f.c('hairline')}'></div>" for i in range(segs)) +
            f"</div><div style='{f.r('caption', 'ink2')}'>{KNOWN} tokens · 6 addresses in 3 wallets</div></div>")
    st = {"Ethereum": ("done", "9 open"), "Base": ("done", "4 open"), "Arbitrum One": ("now", "Checking"), "Optimism": ("todo", "Waiting"), "Polygon PoS": ("todo", "Waiting")}
    nets = ""
    for i, n in enumerate(NETS):
        s, word = st[n]
        col = {"done": "ink", "now": "sparkText", "todo": "ink2"}[s]
        nets += f.row(f.disc(f.logo(n)), n, f"{NET_TOKENS[n]} tokens", value=f"<span style='display:inline-flex;align-items:center;gap:8px'>{word}{f.mark(s)}</span>", vcolor=col, hair=i < 4)
    found = f.eyebrow("Found So Far · 13", top=22, bottom=2)
    rows = WALLETS[0][1][0]
    found += account_head(f, rows[0], rows[1], rows[2], True)
    for j, r in enumerate(rows[3][:4]):
        found += approval_row(f, *r, last=j == 3)
    return frame(f, TB(f), card + f.eyebrow("Networks", top=20, bottom=0) + nets + found)

def t_list(f):
    body = summary(f, TOTAL, UNLIM) + approvals_list(f, WALLETS, revoking=("PulsarNova", "USDT", "Ethereum")) + scope(f)
    return frame(f, TB(f), body)

def t_one(f):
    w = [("Air 1", [("PulsarNova", "#5", WALLETS[0][1][0][2], [("cbETH", "Base", "aave_base", U)])])]
    body = summary(f, 1, 1, sub="Unlimited · Air 1 · Base") + approvals_list(f, w) + scope(f)
    return frame(f, TB(f), body)

def t_none(f):
    hero = (f"<div style='padding:34px 28px 6px;display:flex;flex-direction:column;align-items:center;text-align:center'>"
            f"{f.disc(f.g('SHIELD', 'gain', 28), 64)}"
            f"<div style='margin-top:16px;{f.r('titleL')}'>No Open Approvals</div>"
            f"<div style='margin-top:8px;{f.r('body', 'ink2')}'>None of your 3 wallets has an open approval for the {KNOWN} tokens Lumio knows on your 5 networks.</div>"
            f"<div style='margin-top:10px;{f.r('caption', 'ink3')}'>Checked 12:41</div>"
            f"<div style='display:flex;align-items:center;gap:6px;min-height:44px;{f.r('button')}'>{f.g('REFRESH', 'ink', 18)}Check Again</div></div>")
    return frame(f, TB(f), hero + scope(f))

def t_failed(f):
    n, u = count(WALLETS, skip="Arbitrum One")
    note = f.note("Lumio could not reach the RPC of Arbitrum One, so approvals there are not shown. The other 4 networks are listed below.",
                  "ALERT", "sparkText", title="Arbitrum One Was Not Checked", action="Try Arbitrum One Again")
    body = (note + summary(f, n, u, sub=f"{u} unlimited · 3 wallets · 4 of 5 networks") + approvals_list(f, WALLETS, skip="Arbitrum One") + scope(f, failed="Arbitrum One"))
    return frame(f, TB(f), body.replace("margin:14px 20px 0;padding:13px", "margin:4px 20px 10px;padding:13px", 1))

def spender_card(f, spk, role_label="Spender"):
    name, a = SP[spk]
    nm = name or "Unknown Spender"
    src = "Named in Lumio's spender list" if name else "No list Lumio holds names this address"
    gs = groups(a)
    grid = []
    for i, gp in enumerate(gs):
        if i == 0:
            grid.append(f"<span style='color:{f.c('ink3')}'>0x</span><span style='color:{f.c('ink')};font-weight:700'>{gp[2:]}</span>")
        elif i == len(gs) - 1:
            grid.append(f"<span style='color:{f.c('ink')};font-weight:700'>{gp}</span>")
        else:
            grid.append(f"<span style='color:{f.c('ink2')}'>{gp}</span>")
    g = " ".join(f"<span style='white-space:nowrap'>{x}</span>" for x in grid)
    inner = (f"<div style='text-transform:uppercase;{f.r('eyebrow', 'ink2')}'>{role_label}</div>"
             f"<div style='display:flex;align-items:center;gap:12px;margin-top:8px'>{f.disc(f.g('ALERT' if not name else 'SHIELD', 'sparkText' if not name else 'ink', 18))}"
             f"<div><div style='{f.r('rowTitle')}'>{nm}</div><div style='{f.r('caption', 'ink2')}'>{src}</div></div></div>"
             f"<div style='margin-top:12px;{f.r('address')}font-size:{f.r('address').split('font-size:')[1].split(';')[0]};word-spacing:0.35em'>{g}</div>")
    return f.boxed(inner, border="ink", top=10, bw=1.5)

def t_revoke(f):
    head = f.text("Revoke This USDT Approval?", "titleL", "ink", "4px 20px 0")
    body = (head + spender_card(f, "unk1") +
            f.kv("Token", "USDT", "Tether USD") + f.kv("Network", "Ethereum · ID 1", vrole="rowTitle") +
            f.kv("From", "PulsarNova #5", "Air 1 · " + f.mono(short("0x102030405A6b7C8d9E0fA1b2C3d4E5f68191122B"), "addrSmall", "ink2"), vrole="rowTitle") +
            f.kv("Allowance", f"<span style='color:{f.c('rose')}'>Unlimited</span> → 0 USDT") + f.kv("Max Fee", "0.00029 ETH", "$0.98", hair=False) +
            f.note("Revoking sets this approval to 0 once it confirms. It does not undo spends that already happened."))
    foot = f.footnote("Lensly shows this spender, token and new allowance of 0 next.") + f.primary("Show to Lensly") + f.text_actions("Cancel")
    return frame(f, f.topbar("Revoke Approval"), body, foot)

def transfer_mark(f, g="SEND", arrived=False):
    spark = "" if arrived else (f"<div style='position:absolute;right:2px;top:2px;width:22px;height:22px;transform:rotate(45deg);background:{f.c('background')};display:flex;"
                                f"align-items:center;justify-content:center'><div style='width:13px;height:13px;background:{f.c('spark')}'></div></div>")
    return f"<div style='margin:6px auto 0;position:relative;width:66px;height:66px;border-radius:50%;background:{f.c('raised')};display:flex;align-items:center;justify-content:center'>{f.g(g, 'ink', 24)}{spark}</div>"

def t_revoke_sent(f):
    a = SP["unk1"][1]
    body = (transfer_mark(f, "SHIELD") +
            f.text("Your Revoke Is on Its Way", "titleXL", "ink", "18px 20px 0", "center") +
            f.text(f"USDT on Ethereum, for Unknown Spender {f.mono_wrap(a)}", "small", "ink2", "7px 24px 0", "center") +
            f.timeline([("done", "Signed on Lensly", "Your keys never left it", "14:02", "ink2"),
                        ("done", "Sent to Ethereum", "The network accepted it", "14:02", "ink2"),
                        ("now", "Confirming", "Waiting for the network to confirm the transaction.", "now", "sparkText"),
                        ("todo", "Allowance Becomes 0", "Unknown Spender's allowance for your USDT is 0", "", "ink2")], top=18) +
            f.text("You can close this screen. Lumio keeps watching and will tell you when it lands.", "small", "ink2", "14px 24px 0", "center"))
    foot = f.primary("Done") + f.text_actions("View on Explorer")
    return frame(f, f.topbar("", back="CLOSE"), body, foot)
