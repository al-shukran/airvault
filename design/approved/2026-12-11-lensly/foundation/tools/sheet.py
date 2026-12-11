
import sys
from PIL import Image, ImageDraw
out, cols, *fs = sys.argv[1:]
cols=int(cols)
ims=[Image.open(f).convert('RGB') for f in fs]
w=360
ims=[i.resize((w, round(i.height*w/i.width)), Image.LANCZOS) for i in ims]
h=max(i.height for i in ims)
rows=(len(ims)+cols-1)//cols
S=Image.new('RGB',(cols*(w+12), rows*(h+26)),(255,0,255))
d=ImageDraw.Draw(S)
for n,(i,f) in enumerate(zip(ims,fs)):
    x=(n%cols)*(w+12); y=(n//cols)*(h+26)
    d.text((x+4,y+4), f.split('/')[-1], fill=(0,0,0))
    S.paste(i,(x,y+24))
S.save(out)
