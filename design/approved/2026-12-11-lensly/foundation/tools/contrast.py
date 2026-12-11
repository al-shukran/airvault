
import sys; sys.argv=['x']
P={'light':dict(bg='#FBF6EC',sheet='#FFFDF8',raised='#F2ECE0',ink='#2B2530',ink2='#665E6B',pri='#2B2530',onpri='#FBF6EC',spark='#F2A14A',sparkt='#94500C',blue='#2A56A8',rose='#B3261E',gain='#166B35'),
   'dark':dict(bg='#151317',sheet='#1F1C22',raised='#2A262E',ink='#F5EFE4',ink2='#ABA3AE',pri='#FBF6EC',onpri='#2B2530',spark='#F2A14A',sparkt='#F2A14A',blue='#8DBBFF',rose='#FF8A80',gain='#4CC07A')}
rgb=lambda h:[int(h[i:i+2],16)/255 for i in (1,3,5)]
lum=lambda c:sum(k*(v/12.92 if v<=.04045 else ((v+.055)/1.055)**2.4) for k,v in zip((.2126,.7152,.0722),c))
def cr(a,b):
    x,y=sorted([lum(a),lum(b)],reverse=True); return (x+.05)/(y+.05)
wash=lambda t,m:[.16*a+.84*b for a,b in zip(rgb(P[m][t]),rgb(P[m]['bg']))]
for fg,bg in [('ink','bg'),('ink2','bg'),('ink2','raised'),('onpri','pri'),('sparkt','bg'),('blue','bg'),('gain','bg'),('rose','bg'),('ink','raised')]:
    print(f"| {fg} on {bg} | {cr(rgb(P['light'][fg]),rgb(P['light'][bg])):.2f} | {cr(rgb(P['dark'][fg]),rgb(P['dark'][bg])):.2f} |")
for fg,t in [('sparkt','spark'),('ink','spark'),('ink','rose')]:
    print(f"| {fg} on {t} wash | {cr(rgb(P['light'][fg]),wash(t,'light')):.2f} | {cr(rgb(P['dark'][fg]),wash(t,'dark')):.2f} |")
print(f"| spark fill, glyph #2B2530 | {cr(rgb('#2B2530'),rgb('#F2A14A')):.2f} | {cr(rgb('#2B2530'),rgb('#F2A14A')):.2f} |")
