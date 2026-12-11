from pathlib import Path
from PIL import Image
for f in (Path(__file__).resolve().parent.parent/'before').glob('*.png'):
    im = Image.open(f).convert('RGB')
    if im.size == (720,1600): continue
    c = Image.new('RGB', (720,1600), im.getpixel((im.width-1, im.height-1))); c.paste(im,(0,0))
    for x in range(im.width, 720): c.paste(im.crop((im.width-1,0,im.width,im.height)), (x,0))
    for y in range(im.height, 1600): c.paste(c.crop((0,im.height-1,720,im.height)), (0,y))
    c.save(f)
