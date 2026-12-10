"""The Spender card of the approved t-revoke frame (screens_2762.spender_card), unchanged."""
from kit2 import groups

def card(f, spender, role_label="Spender"):
    nm, a = spender
    name = None if nm == "Unknown Spender" else nm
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

