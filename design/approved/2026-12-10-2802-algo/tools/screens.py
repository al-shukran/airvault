"""#2802 screens: the Algorand account Activity tab and the Algorand transaction page.
Components copied from lumio/ui (origin/master): AccountScreen.kt, ActivityRows.kt (account rows are frame=false), TxDetailScreen.kt,
PendingSendCard.kt, WalletRows.kt ChainFailureNote, WalletLoading.kt LoadingRow, TxIcons.kt. No new component."""
from kit_ui import F, frame
from kit2 import groups

OWN = "VCMJKWOY5P5P7SKMZFFOCEROPJCZOTIJMNIYNUCKH7LRO45JMJP6UYBIJA"
OTHER = "IJBEEQSCIJBEEQSCIJBEEQSCIJBEEQSCIJBEEQSCIJBEEQSCIJBDK4WCG4"
WALLET = "Family Savings and Travel Wallet"
TXID = "7MK6WLKFBPC323ATSEKNEKUTQZ23TCCM75SJNSFAHEM65GYJ5ANQ"
TX_GLYPH = {"RECEIVED": ["M17 7L7 17M15 17H7V9"], "SENT": ["M7 17L17 7M9 7h8v8"], "SETTLED": ["M5 12.5l4.5 4.5L19 7.5"],
            "SELF": ["M7.5 4.5v15M4 16.5l3.5 3.5 3.5-3.5M16.5 19.5v-15M13 7.5l3.5-3.5 3.5 3.5"], "FAILED": ["M12 4l8.5 15H3.5z", "M12 10v4M12 16.8v.1"]}

def tg(f, name, color, size=24):
    d = "".join(f"<path d='{p}'/>" for p in TX_GLYPH[name])
    return (f"<svg width='{size}' height='{size}' viewBox='0 0 24 24' fill='none' stroke='{f.c(color)}' stroke-width='1.6' stroke-linecap='round' "
            f"stroke-linejoin='round' style='flex:none;display:block'>{d}</svg>")

def spark(f, side, extra=""):
    return (f"<span style='display:inline-block;flex:none;width:{side}px;height:{side}px;background:{f.c('spark')};transform:rotate(45deg);{extra}'></span>")

def nb(s):
    return s.replace(" ", " ")

def ends(a):
    g = groups(a)
    return nb(" ".join(g[:2])) + " … " + nb(" ".join(g[-2:]))

def addr_line(f, a, color="ink"):
    h, t = ends(a).split("… ")
    return (f"<span style='{f.r('address', color)}letter-spacing:0'>{h}<span style='color:{f.c('ink2')}'>… </span>{t}</span>")

# ---------------------------------------------------------------- account page
def account_head(f, tab="Activity"):
    ident = (f"<div style='padding:2px 20px 8px'><div style='{f.r('body', 'ink2')}'>{WALLET}</div>"
             f"<div style='display:flex;align-items:center;gap:8px;margin-top:2px'>{addr_line(f, OWN)}{f.g('COPY', 'ink2', 16)}</div></div>")
    total = (f"<div style='padding:8px 20px'>{f.eyebrow('Total', pad=0)}<div style='{f.r('total')}'>12<span style='color:{f.c('ink2')}'>.5</span> ALGO</div>"
             f"<div style='{f.r('rowValue', 'ink2')}'>$2.31</div><div style='{f.r('label', 'ink2')}font-weight:400;font-variation-settings:\"wght\" 400,\"wdth\" 92;margin-top:4px'>Updated 3 min ago</div></div>")
    send = (f"<div style='display:flex;align-items:center;gap:8px;min-height:40px;padding:0 22px;border-radius:24px;background:{f.c('primary')};{f.r('button', 'onPrimary', 'font-size:' + str(14 * f.sc) + 'px;')}'>"
            f"{f.g('SEND', 'onPrimary', 16)}Send</div>")
    recv = f"<div style='display:flex;align-items:center;gap:8px;{f.r('button', 'ink', 'font-size:' + str(14 * f.sc) + 'px;')}'>{f.g('RECEIVE', 'ink', 16)}Receive</div>"
    acts = f"<div style='padding:8px 20px;display:flex;align-items:center;gap:16px'>{send}{recv}</div>"
    def t(n):
        on = n == tab
        return (f"<div style='padding:14px 0 12px;{f.r('rowTitle', 'ink' if on else 'ink2')}border-bottom:2px solid {f.c('ink') if on else 'transparent'};margin-bottom:-1px'>{n}</div>")
    tabs = f"<div style='margin:0 20px;display:flex;gap:24px;border-bottom:1px solid {f.c('hairline')}'>{t('Assets')}{t('Activity')}</div>"
    return ident + total + acts + tabs

def act_row(f, glyph_name, title, detail, amount, usd="", incoming=False, pending=False, address=None, word="To", dim=False, divider=True):
    sp_ = spark(f, 7, "margin:0 6px 1px 1px;") if pending else ""
    color = "blue" if glyph_name == "RECEIVED" else ("ink2" if dim else "ink")
    disc = f.disc(tg(f, glyph_name, color, 18))
    acol = "blue" if incoming else ("ink2" if dim else "ink")
    val = f"<div style='{f.r('rowValue', acol)}'>{amount}</div>" + (f"<div style='{f.r('body', 'ink2')}'>{usd}</div>" if usd else "")
    foot = ""
    if address:
        foot = (f"<div style='padding:2px 0 0 48px'><span style='{f.r('body', 'ink2')}'>{word}</span> {addr_line(f, address)}</div>")
    line = f"<div style='height:1px;background:{f.c('hairline')};margin:0 20px 0 68px'></div>" if divider else ""
    return (line + f"<div class='ar' data-m='actrow' style='min-height:64px;padding:8px 20px;display:flex;flex-direction:column;justify-content:center'>"
            f"<div class='top' style='display:flex;align-items:center;gap:12px'>{disc}<div class='col' style='flex:1;min-width:0'><div style='{f.r('rowTitle')}white-space:nowrap'><span class='tt'>{title}</span></div>"
            f"<div style='{f.r('body', 'ink2')}'>{sp_}{detail}</div></div><div class='val' style='flex:none;text-align:right;width:max-content'>{val}</div></div>{foot}</div>")

# Approved large-text D3 C (design/approved/large-text/spec.md): when one row of the group cannot hold its title on one line beside its value, every row
# of the group draws the value under the description, start-aligned, 2 dp under it.
STACK = """<script>document.fonts.ready.then(()=>{const rows=[...document.querySelectorAll('.ar')];
const need=rows.some(r=>{const t=r.querySelector('.top'),v=r.querySelector('.val');const free=t.offsetWidth-36-12-12;
 return r.querySelector('.tt').offsetWidth+v.offsetWidth>free||v.offsetWidth>free*0.62});
if(need)rows.forEach(r=>{const v=r.querySelector('.val');v.style.textAlign='left';v.style.width='auto';v.style.marginTop='2px';r.querySelector('.col').appendChild(v);r.querySelector('.top').dataset.stacked=1;});});</script>"""

def rows(f):
    r = [
        ("SENT", "Sent", "Confirming · To Lena Park · Algorand", "−250 ALGO", "$46.25", dict(pending=True, divider=False)),
        ("RECEIVED", "Received", "Algorand · 17:41", "+4,567.654321 ALGO", "$845.02", dict(incoming=True, address=OTHER, word="From")),
        ("SENT", "Sent", "To Lena Park · Algorand · 16:05", "−18,250.75 USDC", "$18,250.75", {}),
        ("RECEIVED", "Received", "Algorand · 14:30", "+5,000 ASA 2200000001", "", dict(incoming=True, address=OTHER, word="From")),
        ("SELF", "Opted In", "USDC · Algorand · 12:02", "Fee only", "", {}),
        ("FAILED", "Not Sent", "To Lena Park · Algorand · 09:12", "250 ALGO", "", dict(dim=True)),
    ]
    return "".join(act_row(f, g, t, d, a, u, **kw) for g, t, d, a, u, kw in r)

def long_rows(f):
    r = [
        ("RECEIVED", "Received", "Algorand · 17:41", "+1,234,567.654321 ALGO", "$228,395.02", dict(incoming=True, address=OTHER, word="From", divider=False)),
        ("RECEIVED", "Received", "Algorand · 14:30", "+5,000,000,000 ASA 2200000001", "", dict(incoming=True, address=OTHER, word="From")),
        ("SENT", "Sent", "To Lena Park · Algorand · 16:05", "−18,250,000.123456 USDC", "$18,250,000.12", {}),
    ]
    return "".join(act_row(f, g, t, d, a, u, **kw) for g, t, d, a, u, kw in r)

def account(f, content):
    return frame(f, f.topbar("PulsarNova", index="#5"), account_head(f) + content + STACK)

def line_(f, text):
    return f"<div style='padding:12px 20px;{f.r('body', 'ink2')}'>{text}</div>"

def failure(f, text):
    return (f"<div data-m='failnote' style='display:flex;align-items:center;padding:4px 20px;min-height:48px'><span style='flex:none;width:8px;height:8px;border-radius:50%;background:{f.c('spark')}'></span>"
            f"<div style='flex:1;margin-left:8px;{f.r('body', 'ink2')}'>{text}</div><div style='flex:none;margin-left:8px;{f.r('button')}'>Retry</div></div>")

def skeleton(f):
    return f"<div style='height:62px;padding:0 20px;display:flex;align-items:center'><div style='width:50%;height:16px;border-radius:6px;background:{f.c('raised')}'></div></div>"

# ---------------------------------------------------------------- transaction page
def hero(f, glyph_name, color, title, summary, pending=False, failed=False):
    ring = f"border:2px solid {f.c('rose')};background:transparent;" if failed else f"background:{f.c('raised')};"
    mark = (f"<span style='position:absolute;right:2px;top:2px;width:7px;height:7px;transform:rotate(45deg);background:{f.c('spark')}'></span>") if pending else ""
    sp_ = spark(f, 5, "margin:0 8px 1px 0;") if pending else ""
    return (f"<div data-m='hero' style='display:flex;align-items:center;gap:16px;padding:16px 20px'>"
            f"<div style='flex:none;position:relative;width:56px;height:56px;border-radius:50%;box-sizing:border-box;{ring}display:flex;align-items:center;justify-content:center'>{tg(f, glyph_name, color)}{mark}</div>"
            f"<div style='flex:1;min-width:0'><div style='{f.r('titleL')}'>{title}</div><div style='{f.r('body', 'ink2')}'>{sp_}{summary}</div></div></div>")

def pending_card(f, summary):
    def row(left, title, sub):
        return (f"<div style='display:flex;align-items:center;gap:12px;padding:14px 16px 14px 18px'>{left}<div style='flex:1;min-width:0'>"
                f"<div style='{f.r('rowTitle')}'>{title}</div><div style='{f.r('caption', 'ink2')}margin-top:2px'>{sub}</div></div>{f.g('CHEVRON', 'ink2', 16)}</div>")
    x = f"<div style='flex:none;width:32px;height:32px;border-radius:50%;background:{f.c('background')};display:flex;align-items:center;justify-content:center'>{f.g('CLOSE', 'ink', 16, 2)}</div>"
    return (f"<div data-m='pendingcard' style='margin:16px 20px 0;border-radius:20px;background:{f.c('raised')};overflow:hidden'>"
            + row("", "Pending Send", summary) + f"<div style='height:1px;margin:0 16px 0 18px;background:{f.c('hairline')}'></div>"
            + row(x, "Cancel This Send", "Wrong address or amount? Lumio can try to stop it before it confirms.") + "</div>")

def grid(f, a):
    gs = groups(a)
    sp_ = " ".join(f"<span style='color:{f.c('ink' if i % 2 == 0 else 'ink2')};white-space:nowrap'>{g}</span>" for i, g in enumerate(gs))
    return f"<div data-m='grid' style='{f.r('address', extra='font-size:' + str(round(14.5 * f.sc, 2)) + 'px;line-height:' + str(round(22 * f.sc, 2)) + 'px;')}padding:8px 0 4px'>{sp_}</div>"

def mono_ring(f, text, known):
    if known:
        return f.disc(f"<span style='{f.r('label')}'>{text}</span>")
    return (f"<div style='flex:none;width:36px;height:36px;border-radius:50%;box-sizing:border-box;border:1.6px dashed {f.c('ink3')};display:flex;align-items:center;justify-content:center;{f.r('label')}'>?</div>")

def check_card(f, eyebrow, address, name, detail, known, letters="?"):
    return (f"<div data-m='checkcard' style='margin:8px 20px;border-radius:18px;border:1.5px solid {f.c('ink')};background:{f.c('sheet')};padding:8px 14px'>"
            f"{f.eyebrow(eyebrow, pad=0)}<div style='display:flex;align-items:center;gap:12px'>{mono_ring(f, letters, known)}<div style='flex:1;min-width:0'>"
            f"<div style='{f.r('rowTitle')}'>{name}</div><div style='{f.r('body', 'ink2')}'>{detail}</div></div>{f.g('CHEVRON', 'ink3', 24)}</div>{grid(f, address)}</div>")

def sectioned(f, label):
    return f.eyebrow(label, top=34, bottom=6)

def own_row(f, name="PulsarNova #5", letters="P5"):
    return (f"<div data-m='partyrow' style='min-height:54px;padding:8px 20px'><div style='display:flex;align-items:center;gap:12px'>{mono_ring(f, letters, True)}"
            f"<div style='flex:1;min-width:0'><div style='{f.r('rowTitle')}white-space:nowrap;overflow:hidden;text-overflow:ellipsis'>{name}</div><div style='{f.r('body', 'ink2')}'>Your account</div></div>"
            f"{f.g('CHEVRON', 'ink3', 24)}</div><div style='padding:2px 0 0 48px'>{addr_line(f, OWN)}</div></div>")

def kv(f, label, value, note=""):
    nt = f"<div style='{f.r('caption', 'ink2')}margin-top:1px'>{note}</div>" if note else ""
    return (f"<div data-m='kv' style='display:flex;align-items:center;gap:14px;padding:8px 20px'><div style='flex:1;min-width:0;{f.r('body', 'ink2')}'>{label}</div>"
            f"<div style='text-align:right'><div style='{f.r('rowValue')}'>{value}</div>{nt}</div></div>")

def details(f, items, hash_=True, attempt=None):
    out = "<div style='height:24px'></div>" + "".join(kv(f, *i) for i in items)
    if hash_:
        a = f"<div style='{f.r('caption', 'ink2')}margin-top:1px'>{attempt}</div>" if attempt else ""
        h = ends(TXID)
        out += (f"<div data-m='kv' style='display:flex;align-items:center;gap:14px;padding:8px 20px'><div style='flex:1;{f.r('body', 'ink2')}'>Hash</div>"
                f"<div style='text-align:right;max-width:72%'><div style='{f.r('rowValue')}'>{h}</div>{a}</div></div>")
        out += f"<div style='height:16px'></div><div data-m='explorer' style='padding:0 20px;min-height:48px;display:flex;align-items:center;{f.r('button')}'>View on Explorer</div>"
    return out

def page(f, title, body):
    return frame(f, f.topbar(title), body)

def t_sent(f):
    t = "Sent 18,250.75 USDC"
    return page(f, t, hero(f, "SETTLED", "blue", t, "7 Dec · 14:02 · Confirmed · $18,250.75")
                + check_card(f, "To", OTHER, "Lena Park", "Address Book", True, "LP") + sectioned(f, "From") + own_row(f)
                + details(f, [("Network", "Algorand"), ("Asset ID", "31566704"), ("Fee", "0.001 ALGO"), ("Block", "47,811,342")]))

def t_pending(f):
    t = "Sent 1,234,567.654321 ALGO"
    return page(f, t, hero(f, "SENT", "ink", t, "Confirming · 7 Dec · 14:02 · $228,395.02", pending=True)
                + pending_card(f, "1 attempt · not confirmed yet")
                + check_card(f, "To", OTHER, "Not in Address Book", "Tap to add it on Lensly", False) + sectioned(f, "From") + own_row(f)
                + details(f, [("Network", "Algorand"), ("Fee", "0.001 ALGO", "Attempt 1, if it confirms")], attempt="Attempt 1"))

def t_received(f):
    t = "Received 5,000,000,000 ASA 2200000001"
    return page(f, t, hero(f, "RECEIVED", "blue", t, "7 Dec · 14:30 · Confirmed")
                + check_card(f, "From", OTHER, "Not in Address Book", "Tap to add it on Lensly", False) + sectioned(f, "To") + own_row(f)
                + details(f, [("Network", "Algorand"), ("Asset ID", "2200000001"), ("Block", "47,811,901")]))

def t_failed(f):
    t = "Not Sent 250 ALGO"
    note = (f"<div data-m='failline' style='margin:0 20px;padding:13px 14px;border-radius:14px;background:{f.c('raised')};display:flex;gap:10px'>{f.g('ALERT', 'rose', 18)}"
            f"<div style='flex:1;{f.r('body')}'>This transaction was not confirmed and can no longer confirm. It moved nothing and paid no fee.</div></div>")
    return page(f, t, hero(f, "FAILED", "rose", t, "7 Dec · 09:12 · Failed", failed=True) + note
                + check_card(f, "To", OTHER, "Lena Park", "Address Book", True, "LP") + sectioned(f, "From") + own_row(f)
                + details(f, [("Network", "Algorand"), ("Fee", "None")], hash_=False))

def t_optin(f):
    t = "Opted In to USDC"
    return page(f, t, hero(f, "SELF", "ink", t, "7 Dec · 12:02 · Confirmed") + sectioned(f, "From") + own_row(f)
                + details(f, [("Network", "Algorand"), ("Asset ID", "31566704"), ("Fee", "0.001 ALGO"), ("Block", "47,810,115")]))

SCREENS = {
    "a-today": lambda f: account(f, line_(f, "Activity is not read for Algorand yet.")),
    "a-rows": lambda f: account(f, rows(f)),
    "a-long": lambda f: account(f, long_rows(f)),
    "a-loading": lambda f: account(f, skeleton(f)),
    "a-empty": lambda f: account(f, line_(f, "No activity yet. Your first receive will appear here.")),
    "a-failed": lambda f: account(f, "<div style='height:8px'></div>" + failure(f, "Algorand activity could not be read.")),
    "a-stale": lambda f: account(f, "<div style='height:8px'></div>" + failure(f, "Algorand activity could not be read.") + rows(f)),
    "t-sent": t_sent, "t-pending": t_pending, "t-received": t_received, "t-failed": t_failed, "t-optin": t_optin,
}
