import sys,glob,os
from PIL import Image,ImageDraw,ImageChops
# usage: sheet.py out.png width_each cols files...
out,w,cols,files=sys.argv[1],int(sys.argv[2]),int(sys.argv[3]),sys.argv[4:]
ims=[]
for f in files:
    i=Image.open(f).convert('RGB'); i=i.resize((w,int(i.height*w/i.width)))
    c=Image.new('RGB',(w,i.height+18),(120,0,120)); c.paste(i,(0,18)); ImageDraw.Draw(c).text((2,3),os.path.basename(f)[:-4],fill=(255,255,255)); ims.append(c)
rows=[ims[k:k+cols] for k in range(0,len(ims),cols)]
H=sum(max(i.height for i in r)+6 for r in rows)
S=Image.new('RGB',(cols*(w+6),H),(0,160,0)); y=0
for r in rows:
    for k,i in enumerate(r): S.paste(i,(k*(w+6),y))
    y+=max(i.height for i in r)+6
S.save(out)
