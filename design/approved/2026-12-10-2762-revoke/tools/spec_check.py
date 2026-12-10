"""Fails on a frame without the status bar, with content past the screen edge, a split address group, a button under 52 dp, or a missing variant."""
import json, pathlib, sys
OUT = pathlib.Path(__file__).resolve().parents[1]
man = json.loads((OUT / "manifest.json").read_text())
keys = [r[0] for r in json.loads((OUT / "tools/data.json").read_text())["COPY"]]
bad = []
for k in keys:
    for v in ["411-1.0-light", "411-1.0-dark", "360-1.3-light", "360-1.3-dark"]:
        s = f"{k}-{v}"
        for p in (f"png/{s}.html", f"png/{s}.png", f"before/{s}.png"):
            if not (OUT / p).exists(): bad.append(f"missing {p}")
        h = (OUT / f"png/{s}.html").read_text()
        if ">9:41</span>" not in h: bad.append(f"{s}: no status bar")
        m = man[s]
        if m["wide"]: bad.append(f"{s}: {m['wide']} elements past the edge")
        if m["split"]: bad.append(f"{s}: split group")
        if any(x < 52 for x in m["heights"].get("button", [])): bad.append(f"{s}: button under 52 dp")
print("\n".join(bad) or f"OK: {len(keys)} screens, {len(keys) * 4} frames")
sys.exit(1 if bad else 0)
