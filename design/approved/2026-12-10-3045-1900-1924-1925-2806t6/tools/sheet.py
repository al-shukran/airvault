import sys, pathlib
from PIL import Image
root = pathlib.Path(sys.argv[1]); out = sys.argv[2]; pats = sys.argv[3:]
files = []
for p in pats: files += sorted(root.glob(p))
W, H = 270, 600
im = Image.new("RGB", (W * min(len(files), 6) + 10 * min(len(files), 6), (H + 10) * ((len(files) + 5) // 6)), "white")
for i, f in enumerate(files):
    t = Image.open(f).convert("RGB").resize((W, H))
    im.paste(t, ((i % 6) * (W + 10), (i // 6) * (H + 10)))
im.save(out); print(len(files), [f.name for f in files])
