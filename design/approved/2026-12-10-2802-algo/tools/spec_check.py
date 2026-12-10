"""Fails on a frame without the status bar, content past the screen edge, a split address group, or a missing variant."""
import json, pathlib, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent))
import screens
OUT = pathlib.Path(__file__).resolve().parents[1]
man = json.loads((OUT / "manifest.json").read_text())
bad = []
for k in screens.SCREENS:
    for v in ["411-1.0-light", "411-1.0-dark", "360-1.3-light", "360-1.3-dark"]:
        s = f"{k}-{v}"
        for p in (f"png/{s}.html", f"png/{s}.png"):
            if not (OUT / p).exists(): bad.append(f"missing {p}")
        if ">9:41</span>" not in (OUT / f"png/{s}.html").read_text(): bad.append(f"{s}: no status bar")
        if man[s]["wide"]: bad.append(f"{s}: {man[s]['wide']} elements past the edge")
        if man[s]["split"]: bad.append(f"{s}: split group")
        b = f"before/{'account' if k.startswith('a-') else k}-{v}.png"
        if not (OUT / b).exists(): bad.append(f"missing {b}")
print("\n".join(bad) or f"OK: {len(screens.SCREENS)} screens, {len(screens.SCREENS) * 4} frames")
sys.exit(1 if bad else 0)
