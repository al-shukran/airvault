#!/usr/bin/env python3
"""python3 -I kit_sheet.py -> kit/contact-<variant>.png : the five kit pages side by side."""
from pathlib import Path
from PIL import Image
K = Path(__file__).resolve().parent.parent / 'kit'
for v in ('d', 'n', 's', 'sn'):
    ims = [Image.open(K / f'kit-{n}-{v}.png').convert('RGB') for n in ('controls', 'camera', 'sheet', 'dialog', 'dialogred')]
    out = Image.new('RGB', (sum(i.width for i in ims) + 80, max(i.height for i in ims)), (128, 128, 128)); x = 0
    for i in ims: out.paste(i, (x, 0)); x += i.width + 20
    out.save(K / f'contact-{v}.png')
