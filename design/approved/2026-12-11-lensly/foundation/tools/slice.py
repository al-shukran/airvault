
import sys
from PIL import Image
Image.MAX_IMAGE_PIXELS=None
src, out, h, width = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
im=Image.open(src).convert('RGB'); n=0
cols=[im.crop((0,y,im.width,min(y+h,im.height))) for y in range(0,im.height,h)]
per=int(sys.argv[5])
for i in range(0,len(cols),per):
    g=cols[i:i+per]; S=Image.new('RGB',(im.width*len(g)+10*(len(g)-1),h),(255,0,255))
    for j,c in enumerate(g): S.paste(c,(j*(im.width+10),0))
    if S.width>width: S=S.resize((width, round(S.height*width/S.width)), Image.LANCZOS)
    S.save(f'{out}-{i//per}.png')
    n+=1
print(n)
