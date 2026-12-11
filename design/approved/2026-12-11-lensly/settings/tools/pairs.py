import sys,json
from pathlib import Path
from PIL import Image,ImageDraw
W=Path(__file__).resolve().parent.parent
idx=json.loads((W/'tools/index.json').read_text())
variant,out,wid,cols,only_after=sys.argv[1],sys.argv[2],int(sys.argv[3]),int(sys.argv[4]),sys.argv[5]=='a'
names=[n for k,v in idx.items() if k.rsplit('-',1)[1]==variant for n in v]
per=24 if only_after else 15
def load(p): 
    i=Image.open(p).convert('RGB'); return i.resize((wid,int(i.height*wid/i.width)))
for page in range(0,len(names),per):
    cells=[]
    for n in names[page:page+per]:
        a=load(W/'png'/(n+'.png'))
        c=Image.new('RGB',(wid if only_after else wid*2+2,a.height+18),(120,0,120))
        if only_after: c.paste(a,(0,18))
        else:
            c.paste(load(W/'before-framed'/(n+'.png')),(0,18)); c.paste(a,(wid+2,18))
        ImageDraw.Draw(c).text((2,3),n,fill=(255,255,255)); cells.append(c)
    cw,ch=cells[0].width,cells[0].height
    rows=(len(cells)+cols-1)//cols
    S=Image.new('RGB',(cols*(cw+8),rows*(ch+8)),(0,160,0))
    for k,c in enumerate(cells): S.paste(c,((k%cols)*(cw+8),(k//cols)*(ch+8)))
    S.save(f'{out}{page//per}.png')
print(len(names))
