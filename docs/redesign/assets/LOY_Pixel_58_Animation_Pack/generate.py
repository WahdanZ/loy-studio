from PIL import Image, ImageDraw, ImageFont
import math, random, json, pathlib, base64, html, zipfile
ROOT=pathlib.Path(__file__).parent; OUT=ROOT/'gifs'; OUT.mkdir(exist_ok=True)
TAU=math.tau
W='#eef0e8'; MUT='#607680'; CY='#70c9ed'; GR='#65d7a4'; RD='#ff6267'; AM='#f0bb71'; PU='#b2a1ee'; BLACK='#000000'
# 3x5 compact font, 5x7 display font is built from crisp 1-bit type below.
G={k:v for k,v in zip('ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!-/ .', ['010101111101101','110101110101110','111100100100111','110101101101110','111100110100111','111100110100100','111100101101111','101101111101101','111010010010111','001001001101111','101101110101101','100100100100111','101111111101101','101111111111101','111101101101111','110101110100100','111101101111001','110101110101101','111100111001111','111010010010010','101101101101111','101101101101010','101101111111101','101101010101101','101101010010010','111001010100111','111101101101111','010110010010111','111001111100111','111001111001111','101101111001001','111100111001111','111100111101111','111001010010010','111101111101111','111101111001111','010010010000010','000000111000000','001001010100100','000000000000000','000000000000010'])}
def txt(d,s,y,col=W,scale=1,x=None):
 s=s.upper(); w=(len(s)*4-1)*scale; x=(64-w)//2 if x is None else x
 for i,c in enumerate(s):
  for j,b in enumerate(G.get(c,G[' '])):
   if b=='1':
    a=x+(i*4+j%3)*scale; z=y+(j//3)*scale; d.rectangle((a,z,a+scale-1,z+scale-1),fill=col)
def title(d,s,col=W,y=51): txt(d,s,y,col,2 if len(s)<=7 else 1)
def ellipse(d,xy,c,outline=None,width=1):d.ellipse(tuple(round(v) for v in xy),fill=c,outline=outline,width=width)
def line(d,pts,c,w=1):d.line([(round(x),round(y)) for x,y in pts],fill=c,width=w)
def poly(d,pts,c):d.polygon([(round(x),round(y)) for x,y in pts],fill=c)
def rect(d,xy,c):d.rectangle(tuple(round(v) for v in xy),fill=c)
def ring(d,x,y,r,c,w=2):ellipse(d,(x-r,y-r,x+r,y+r),None,c,w)
def arc(d,xy,a,b,c,w=2):d.arc(tuple(round(v) for v in xy),round(a),round(b),fill=c,width=w)
def rgb(c):return tuple(bytes.fromhex(c.lstrip('#')))
def shade(c,f):return tuple(max(0,min(255,round(v*f))) for v in rgb(c))
def mix(a,b,t):return tuple(round(x+(y-x)*t) for x,y in zip(rgb(a),rgb(b)))
def stars(d,n,t=0,area=(0,0,63,42),seed=2):
 r=random.Random(seed); x0,y0,x1,y1=area
 for j in range(n):
  x=r.randint(x0,x1); y=r.randint(y0,y1); c=['#263a54','#51677d','#a8bac8'][int((j+t*3)%3)] if j%5==0 else '#35465f'; d.point((x,y),fill=c)
def gradient(d,a,b,y0=0,y1=63):
 for y in range(y0,y1+1):rect(d,(0,y,63,y),mix(a,b,(y-y0)/max(1,y1-y0)))
def moon(d,x,y,r=8,c=AM,bg=BLACK):ellipse(d,(x-r,y-r,x+r,y+r),c);ellipse(d,(x-r+5,y-r-3,x+r+5,y+r-3),bg)
def pine(d,x,y,h,c):
 rect(d,(x-1,y-h//4,x+1,y),c)
 for j in range(3):
  z=y-h+j*h*.24; w=h*(.18+j*.07);poly(d,[(x,z),(x-w,z+h*.5),(x+w,z+h*.5)],c)
def cloud(d,x,y,c='#c6d9e5'):
 ellipse(d,(x,y+5,x+15,y+14),c);ellipse(d,(x+7,y,x+22,y+14),c);ellipse(d,(x+17,y+5,x+30,y+14),c);rect(d,(x+5,y+9,x+25,y+14),c)
def fish(d,x,y,c=AM,flip=False):
 s=-1 if flip else 1
 def p(a,b):return (x+a*s,y+b)
 poly(d,[p(-8,0),p(-4,-4),p(3,-5),p(8,-2),p(9,1),p(4,4),p(-4,4)],c);poly(d,[p(-7,0),p(-13,-5),p(-13,5)],shade(c,.75));rect(d,(*p(5,-2),*p(5,-2)),BLACK);line(d,[p(-3,-3),p(-3,3)],shade(c,.72))
def check(d,x,y,c=GR):line(d,[(x-10,y),(x-3,y+7),(x+11,y-8)],c,4)
def cross(d,x,y,c=RD):line(d,[(x-9,y-9),(x+9,y+9)],c,4);line(d,[(x+9,y-9),(x-9,y+9)],c,4)
def cup(d,t,cozy=False):
 c='#e1b889' if cozy else AM; ellipse(d,(13,22,43,29),'#ead4af' if cozy else c);rect(d,(13,25,43,40),c);ellipse(d,(13,32,43,47),c);ellipse(d,(16,23,40,27),'#6f4028');arc(d,(39,25,53,41),260,100,c,3);line(d,[(9,47),(49,47)],'#665044',2)
 for k in range(3):
  x=20+k*8; pts=[(x+2*math.sin(j*.5+t*TAU+k),19-j) for j in range(14)];line(d,pts,shade(W,.35+.2*math.sin(t*TAU+k)),1)
def heart(d,x,y,s,c):
 pts=[(-1,-6),(-6,-11),(-12,-11),(-17,-6),(-17,1),(-12,8),(0,19),(12,8),(17,1),(17,-6),(12,-11),(6,-11),(1,-6)];poly(d,[(x+a*s,y+b*s) for a,b in pts],c)
def mountains(d,t,aurora=False,fire=False):
 gradient(d,'#060c1c','#17354b');stars(d,30,t,area=(0,0,63,30));
 if aurora:
  for j,c in enumerate(['#1e5260','#327f78','#64c4a0']):
   for x in range(64):
    y=10+j*3+5*math.sin(x*.11+t*TAU)+3*math.sin(x*.23-t*TAU);line(d,[(x,y),(x,y+7-j*2)],shade(c,.75+.25*math.sin(x*.3+t*TAU)))
 else:moon(d,49,11,6,'#d5e4c6','#091225')
 poly(d,[(0,43),(12,23),(22,36),(33,18),(48,36),(57,26),(63,38),(63,63),(0,63)],'#2b465d');poly(d,[(26,29),(33,18),(41,30),(33,27)],'#8ba8b5');poly(d,[(0,47),(12,38),(25,49),(41,32),(63,48),(63,63),(0,63)],'#102a36');
 for x,h in [(3,14),(12,9),(51,10),(61,17)]:pine(d,x,63,h,'#091c23')
def flames(d,t,x=32,y=56,s=1):
 for k,c in [(0,'#6d2625'),(1,'#d94e30'),(2,'#f78c3a'),(3,'#ffd275'),(4,'#fff0b0')]:
  w=(15-k*2.3)*s; h=(29-k*4.8)*s; bend=math.sin(t*TAU+k*.7)*4*s;poly(d,[(x-w,y),(x-w*.83,y-h*.38),(x-w*.32,y-h*.72),(x+bend,y-h),(x+w*.35,y-h*.55),(x+w*.7,y-h*.7),(x+w,y-h*.2),(x+w*.65,y)],c)
 for i in range(5):
  u=(t+i*.21)%1; xx=x+math.sin(u*5+i)*9*s; yy=y-20*s-u*19*s;rect(d,(xx,yy,xx,yy),shade(AM,1-u*.7))
def ocean(d,t,sunset=True):
 gradient(d,'#18162c','#9c5460',0,31);ellipse(d,(22,12,42,32),'#f7ba77');rect(d,(0,32,63,63),'#12384c');
 for y in range(34,64,3):
  for x in range(64):
   z=math.sin(x*.23+y*.23+t*TAU); yy=y+round(z*1.6); c='#5aa1ba' if z>.52 else '#265872';d.point((x,yy),fill=c)
  if y<57:
   w=round((y-30)*.27); x=32+round(3*math.sin(y+t*TAU));line(d,[(x-w,y),(x+w,y)],'#e2a46d' if y%2 else '#ad775e')
def aquarium(d,t,diver=False,deep=False):
 gradient(d,'#092e49','#051020');
 for j in range(5):
  x=7+j*13;poly(d,[(x,0),(x+5,0),(x+20,38),(x+13,38)],'#103a50')
 poly(d,[(0,55),(9,51),(18,57),(31,54),(45,51),(63,57),(63,63),(0,63)],'#263747')
 for j in range(6):
  x=3+j*11; h=8+j%3*5; line(d,[(x+2*math.sin(k*.35+t*TAU+j),63-k) for k in range(h)],['#2a9e85','#527a84','#bc6c77'][j%3],2)
 if deep:
  poly(d,[(8,48),(15,34),(39,34),(48,45),(40,52),(10,52)],'#394950');rect(d,(23,26,28,35),'#647776');line(d,[(11,35),(43,35)],'#516870',2)
  for x in [19,27,35]:rect(d,(x,39,x+3,42),'#071c2b')
 if diver:
  x=21+4*math.sin(t*TAU);y=25+2*math.sin(t*TAU);line(d,[(x-8,y+2),(x-16,y+7),(x-23,y+4+3*math.sin(t*TAU))],CY,3);line(d,[(x-9,y+4),(x-17,y+12),(x-24,y+9-3*math.sin(t*TAU))], '#327a99',3);poly(d,[(x-13,y-4),(x+1,y-5),(x+6,y+4),(x-9,y+8)],'#24506c');rect(d,(x-11,y-9,x+1,y-5),AM);ellipse(d,(x+2,y-6,x+12,y+4),'#1d3851');rect(d,(x+6,y-4,x+13,y-1),CY);line(d,[(x+1,y+3),(x+9,y+9),(x+14,y+6)],'#588da3',2)
  for j in range(4):
   u=(t+j*.25)%1;ring(d,x+12+math.sin(u*5)*3,y-7-u*19,1+(j%2),'#669eac',1)
 else:
  fish(d,15+8*math.sin(t*TAU),24,AM);fish(d,48+7*math.sin(t*TAU+1),40,CY,True)
 for j in range(7):
  x=(j*17+9)%64; y=56-((t+j*.13)%1)*49;ring(d,x,y,1,'#335f77',1)
def rain(d,t,city=False,night=False):
 gradient(d,'#040916' if night else '#172b40','#101c30' if night else '#3a4e65');
 if night:moon(d,47,11,6,'#b5c8d3','#080f20')
 for j in range(11):
  x=j*6;h=11+(j*17)%27;rect(d,(x,63-h,x+5,63),'#111a2b')
  for k in range(3):
   if (j+k)%3!=0:rect(d,(x+2,66-h+k*6,x+3,67-h+k*6),'#bd996d' if j%3 else '#557f9a')
 if city:
  rect(d,(0,48,63,63),'#152a39');rect(d,(7,23,24,49),'#313a4a');rect(d,(9,25,22,29),'#b66d78');txt(d,'CAFE',25,'#ffca94',1,8);rect(d,(12,35,20,48),'#ad744e');line(d,[(11,51),(17,61)],'#7c5060',2);line(d,[(21,51),(31,62)],'#36586f',2)
 for j in range(26):
  x=(j*19+3)%64; y=(j*11+t*64)%66-2;line(d,[(x,y),(x-2,y+5)],'#3e7393' if j%3 else '#6b9db2')
 if not city:rect(d,(0,0,63,2),'#0b101b');rect(d,(30,0,33,63),'#0d1420');rect(d,(0,30,63,33),'#0d1420')
def jelly(d,t):
 gradient(d,'#060f29','#071d32');stars(d,34,t,area=(0,0,63,63));
 for k,(x,y,r) in enumerate([(19,20,12),(46,40,9)]):
  y+=3*math.sin(t*TAU+k);w=r*(.9+.13*math.sin(t*TAU+k));ellipse(d,(x-w,y-r*.7,x+w,y+r*.5),'#455c9b');arc(d,(x-w,y-r*.7,x+w,y+r*.5),180,360,'#89cce1',2);rect(d,(x-w,y+1,x+w,y+4),'#619bbf')
  for j in range(5):
   xx=x-w+2+j*(2*w-4)/4;line(d,[(xx+2*math.sin(a*.3+t*TAU+j),y+4+a) for a in range(14 if k==0 else 10)],'#669cbe' if j%2 else '#8b83c6')
def synth(d,t):
 gradient(d,'#090b24','#3c1640',0,35);stars(d,25,t,area=(0,0,63,25));
 for y in range(10,35):
  if y>22 and y%4==0:continue
  w=math.sqrt(max(0,14**2-(y-23)**2));line(d,[(32-w,y),(32+w,y)],mix('#ffd28a','#df527f',(y-10)/24))
 poly(d,[(0,36),(12,21),(21,35),(28,29),(36,36),(49,20),(63,35),(63,63),(0,63)],'#261c43');rect(d,(0,38,63,63),'#111026');
 for x in [-40,-8,16,32,48,72,104]:line(d,[(32+(x-32)*.12,38),(x,63)],'#9e3c8f')
 for i in range(6):
  u=(t+i/6)%1;y=38+25*u*u;line(d,[(0,y),(63,y)],'#733369')
 poly(d,[(29,38),(35,38),(56,63),(8,63)],'#16172d');line(d,[(29,38),(8,63)],CY);line(d,[(35,38),(56,63)],CY)
 for i in range(4):
  u=(t+i/4)%1;y=39+25*u*u;line(d,[(32,y),(32,y+1+u*3)],'#e6a4d2',1+int(u*2))
def render(i,t):
 im=Image.new('RGB',(64,64),BLACK);d=ImageDraw.Draw(im);a=t*TAU
 if i==1:
  blink=max(.1,1-abs(math.sin(a))**24); gaze=4*math.sin(a); 
  for x in [17,47]:
   h=13*blink;d.rounded_rectangle((x-12,32-h,x+12,32+h),radius=5,fill='#173e4b');d.rounded_rectangle((x-10,32-h+1,x+10,32+h-1),radius=4,fill=CY);ellipse(d,(x+gaze-4,32-5*blink,x+gaze+4,32+5*blink),'#12354b');d.point((round(x+gaze+1),30),fill=W)
 elif i==2: heart(d,32,28,1.14+.10*math.sin(a), '#e96583');heart(d,32,28,.83+.08*math.sin(a),'#ff8498');line(d,[(13,54),(24,54),(28,50),(32,58),(36,52),(40,54),(51,54)],'#733b54')
 elif i==3:
  for j in range(16):
   x=j*4+1;head=(t*64+(j*17)%64)%64
   for k in range(13):
    y=(head-k*3)%64; c=shade(GR,max(.08,1-k/13));rect(d,(x,y,x+1,y+1),c)
 elif i==4: flames(d,t,32,61,1.65);rect(d,(0,62,63,63),'#682b29')
 elif i==58:
  gradient(d,'#060e20','#102b3b');
  for j,c in enumerate(['#163d59','#236b80','#3e9a9e','#91c4bc']):
   for x in range(64):
    y=31+9*math.sin(x*.092+a+j*.36)+j*3+4*math.sin(x*.19-a);line(d,[(x,y),(x,y+7-j)],c)
 elif i==5:
  for y in range(64):
   for x in range(64):
    v=math.sin(x*.13+y*.12+a)+.7*math.sin(y*.2-x*.08-a); u=(v+1.7)/3.4; p=['#071626','#233c6d','#587fa5','#a591ca','#e3aa8c'] if i==5 else ['#050c1c','#102d45','#285c78','#4da7aa','#b3d8c3'];q=min(3,int(u*4));im.putpixel((x,y),mix(p[q],p[q+1],round((u*4-q)*5)/5))
 elif i==6:
  for j in range(5):ellipse(d,((j*15+8-t*60)%64-1,30,(j*15+8-t*60)%64+1,32),'#dacda5')
  d.pieslice((9,12,47,50),round(18+25*abs(math.sin(a*2))),round(342-25*abs(math.sin(a*2))),fill='#f4cd5f');d.point((30,21),fill=BLACK)
 elif i==7 or i==16:
  if i==16:
   arc(d,(11,5,53,45),180,360,PU,4);d.rounded_rectangle((8,23,17,39),3,fill=PU);d.rounded_rectangle((47,23,56,39),3,fill=PU);title(d,'VIBE',PU)
  for j in range(9 if i==7 else 5):
   h=round(4+(24 if i==7 else 13)*(0.5+.5*math.sin(a*2+j*1.4)));x=(5+j*6) if i==7 else (22+j*5);base=51 if i==7 else 40
   for y in range(base-h,base,3):rect(d,(x,y,x+3,y+1),mix('#3c9da4','#e0c38f',(base-y)/30))
 elif i==8:
  for j in range(42):
   ang=j*2.399;u=(t+(j*31%97)/97)%1;r=u*u*44;x=32+math.cos(ang)*r;y=32+math.sin(ang)*r;line(d,[(x,y),(32+math.cos(ang)*max(0,r-4*u),32+math.sin(ang)*max(0,r-4*u))],shade(CY,.2+.8*u),1)
 elif i==48:
  for j in range(4):
   r=8+j*6+2*math.sin(a-j*.5);ring(d,32,25,r,shade(GR,.75-j*.15),1)
  ellipse(d,(28,21,36,29),shade(GR,.8+.2*math.sin(a)));title(d,'BREATHE',GR)
 elif i in [9,14]:
  c=CY if i==9 else RD if i==14 else GR;ring(d,32,25,18,'#17303b',2);arc(d,(14,7,50,43),a*180/math.pi-90,a*180/math.pi+170,c,2);ring(d,32,25,9,shade(c,.45),1)
  if i==14:ellipse(d,(24,17,40,33),RD);line(d,[(32,17),(32,13),(36,12)],GR,2)
  else:ellipse(d,(28,21,36,29),shade(c,.8+.2*math.sin(a)))
  title(d,'FLOW' if i==14 else 'FOCUS',c)
 elif i==10:
  line(d,[(21,12),(9,25),(21,38)],GR,3);line(d,[(43,12),(55,25),(43,38)],GR,3);line(d,[(36,9),(28,41)],GR,3);rect(d,(45,43,45+round(5*(.5+.5*math.sin(a))),44),shade(GR,.5));title(d,'CODING')
 elif i==51:
  d.rounded_rectangle((7,9,56,42),5,outline=shade(RD,.55+.2*math.sin(a)),width=2);ellipse(d,(12,14,19,21),RD);txt(d,'ON',24,W,2,24);txt(d,'AIR',49,RD,2)
  for j in range(6):
   h=2+round(5*(.5+.5*math.sin(a+j)));rect(d,(12+j*7,37-h,15+j*7,37),shade(RD,.7))
 elif i==11:
  ring(d,32,19,12,shade(RD,.4),2);ellipse(d,(24,11,40,27),shade(RD,.8+.2*math.sin(a)));txt(d,'ON',34,W,2);txt(d,'AIR',48,RD,2)
 elif i==12:
  ring(d,32,25,18,shade(RD,.78+.22*math.sin(a)),4);rect(d,(19,22,45,27),W);title(d,'DND',RD)
 elif i in [13,49]:cup(d,t,i==49);title(d,'BREAK',AM)
 elif i==15:
  d.rounded_rectangle((7,13,57,41),radius=10,fill='#262c4d',outline=PU,width=2);rect(d,(16,21,20,33),CY);rect(d,(12,25,24,29),CY)
  for j in range(4):x=43+round(6*math.cos(j*TAU/4));y=27+round(6*math.sin(j*TAU/4));ellipse(d,(x-2,y-2,x+2,y+2),[GR,AM,RD,PU][j] if (int(t*4)%4)==j else shade([GR,AM,RD,PU][j],.7))
  title(d,'PLAY',PU)
 elif i==17:
  line(d,[(30,9),(13,9),(13,42),(30,42)],MUT,3);x=round(2*math.sin(a));line(d,[(22+x,25),(48+x,25),(40+x,17),(48+x,25),(40+x,33)],CY,3);title(d,'AWAY',CY)
 elif i in [18,22]:
  moon(d,30,24,17,AM if i==18 else '#b84f42');stars(d,6,t,area=(40,5,61,34));title(d,'DONE' if i==18 else 'NIGHT',AM if i==18 else '#b84f42')
 elif i==19:
  ring(d,32,26,17,'#c8d3d5',2);ellipse(d,(18,12,46,40),'#24363b');ellipse(d,(23,18,41,33),'#dca46c');ellipse(d,(27,20,37,30),'#f5d07d');rect(d,(22,31,27,34),GR);rect(d,(36,16,40,19),RD);line(d,[(9,13),(9,41)],MUT,2);line(d,[(55,13),(55,41)],MUT,2);title(d,'LUNCH',AM);d.point((32,round(13+math.sin(a))),fill=W)
 elif i==20:
  y=24+round(2*math.sin(a));rect(d,(12,y-3,52,y+3),'#b6c6c7');d.rounded_rectangle((7,y-13,17,y+13),3,fill=GR);d.rounded_rectangle((47,y-13,57,y+13),3,fill=GR);title(d,'WORKOUT',GR)
 elif i==21:
  for x in [8,33]:d.rounded_rectangle((x,12,x+23,41),2,fill='#c2c8bb');rect(d,(x+3,15,x+20,37),'#24303a');
  for y in [19,24,29,34]:line(d,[(13,y),(27,y)],MUT);line(d,[(38,y),(52,y)],MUT)
  if t>.6:poly(d,[(32,13),(32+15*math.sin((t-.6)/.4*math.pi),16),(32+15*math.sin((t-.6)/.4*math.pi),37),(32,40)],'#f0e5c6')
  title(d,'READING',CY)
 elif i==23:
  d.rounded_rectangle((13,9,51,43),4,fill='#182835',outline=MUT);rect(d,(13,10,51,18),AM);rect(d,(20,5,23,14),W);rect(d,(41,5,44,14),W);ring(d,32,30,8,shade(AM,.8+.2*math.sin(a)));line(d,[(32,24),(32,30),(37,32)],W,2);title(d,'MEETING',AM)
 elif i==24:
  for x,y,sx,sy in [(8,9,1,1),(55,9,-1,1),(8,44,1,-1),(55,44,-1,-1)]:line(d,[(x+8*sx,y),(x,y),(x,y+8*sy)],MUT,2)
  ellipse(d,(21,15,43,37),shade(RD,.8+.2*math.sin(a)));title(d,'REC',RD)
 elif i==25:
  ellipse(d,(40,6,54,20),AM);ellipse(d,(6,34,53,46),'#ba925c');rect(d,(0,43,63,46),'#2d7789');line(d,[(25,37),(21,19),(23,11)],'#9d704a',3)
  for x,y in [(7,15),(11,6),(32,5),(39,14),(32,22)]:line(d,[(23,12),(x+round(2*math.sin(a+y)),y)],GR,2)
  title(d,'OOO',AM)
 elif i==26:
  x=round(2*math.sin(a));line(d,[(5,44),(59,44)],MUT);poly(d,[(11+x,25),(20+x,15),(38+x,15),(48+x,25),(53+x,27),(53+x,39),(9+x,39),(9+x,29)],CY);poly(d,[(23+x,18),(36+x,18),(44+x,25),(18+x,25)],'#173b51');ellipse(d,(15+x,34,25+x,44),'#34414c');ellipse(d,(39+x,34,49+x,44),'#34414c');rect(d,(48+x,28,52+x,30),AM);txt(d,'ON MY WAY',54,CY)
 elif i==27:
  y=round(2*math.sin(a));poly(d,[(32,5+y),(43,24+y),(42,39+y),(22,39+y),(21,24+y)],'#d6e1e1');poly(d,[(22,27+y),(14,40+y),(22,39+y)],GR);poly(d,[(42,27+y),(50,40+y),(42,39+y)],GR);ellipse(d,(27,20+y,37,30+y),CY);poly(d,[(27,40+y),(32,47+round(3*math.sin(a*2))),(37,40+y)],AM);title(d,'SHIP IT',GR)
 elif i in [28,50]:
  c=RD if i==28 else GR;ring(d,32,23,17,shade(c,.45+.15*math.sin(a)),2);(cross if i==28 else check)(d,32,23,c);txt(d,'BUILD',44,MUT);title(d,'FAILED' if i==28 else 'PASSED',c,53)
 elif i==29:aquarium(d,t)
 elif i==30 or i==45:rain(d,t,False,i==45)
 elif i==31:
  gradient(d,'#111a2b','#263143');ellipse(d,(7,40,57,60),'#4a3a55');ellipse(d,(16,25,51,51),'#d08a58');ellipse(d,(13,18,34,39),'#e4a06a');poly(d,[(15,25),(15,11),(24,21)],'#e4a06a');poly(d,[(24,21),(31,12),(32,28)],'#e4a06a');line(d,[(18,29),(21,31),(24,29)],'#633c37');line(d,[(28,29),(30,30)],'#633c37');arc(d,(34,29,56,51),270,110,'#b5724d',5);txt(d,'Z',max(3,18-round(t*12)),CY,1,43)
 elif i==32:ocean(d,t)
 elif i==33:
  gradient(d,'#224e7a','#88aab5');ellipse(d,(42,7,57,22),'#f4cd8f');cloud(d,4+7*math.sin(a),18);cloud(d,25+6*math.sin(a+2),39,'#a6c1d3')
 elif i==34:
  rect(d,(8,3,55,60),'#101725');
  for x in range(8,56,8):line(d,[(x,3),(x,60)],'#1b2734')
  for y in range(4,61,8):line(d,[(8,y),(55,y)],'#1b2734')
  for x,y,c in [(8,52,RD),(16,52,RD),(24,52,PU),(40,52,CY),(48,52,CY),(16,44,AM),(40,44,CY),(48,44,GR),(48,36,GR)]:rect(d,(x+1,y+1,x+7,y+7),c)
  y=4+int(t*4)*8
  for x,z in [(24,y),(32,y),(32,y+8),(40,y+8)]:rect(d,(x+1,z+1,x+7,z+7),GR)
 elif i in [35,36]:
  gradient(d,'#0b1227','#171b35');stars(d,25,t,area=(0,0,63,45));moon(d,15 if i==35 else 32,16 if i==35 else 22,9 if i==35 else 15,'#eed18c','#0b1227')
  if i==35:
   x=35+2*math.sin(a);line(d,[(32,0),(x,10)],AM);poly(d,[(x,8),(x-10,17),(x-8,39),(x,44),(x+8,39),(x+10,17)],'#a37343');rect(d,(x-5,18,x+5,36),shade(AM,.85+.15*math.sin(a)));title(d,'RAMADAN',AM)
  else:txt(d,'EID',44,AM,2);txt(d,'MUBARAK',55,GR)
 elif i==37:
  stars(d,18,t,area=(0,0,63,46))
  for j,(x,y,c) in enumerate([(16,20,AM),(44,13,PU),(40,35,CY)]):
   u=(t+j*.33)%1
   for k in range(12):ang=k*TAU/12;rr=3+15*u;d.point((round(x+rr*math.cos(ang)),round(y+rr*math.sin(ang))),fill=shade(c,1-u*.6))
  title(d,'NEW YEAR',AM)
 elif i==38:
  ellipse(d,(12,44,52,51),'#9f7a85');rect(d,(16,30,48,44),'#d78ca2');ellipse(d,(16,25,48,35),'#f0c7c1');rect(d,(17,38,47,41),'#f1cfc1');
  for x in [24,32,40]:rect(d,(x-1,16,x+1,28),CY);ellipse(d,(x-2,10+math.sin(a+x),x+2,15),AM)
  txt(d,'BIRTHDAY',55,W)
 elif i==39:
  gradient(d,'#142339','#354e64');rect(d,(0,55,63,63),'#a7bec9');ellipse(d,(18,29,46,58),'#c5dbe0');ellipse(d,(22,12,42,33),'#e1e9e8');rect(d,(22,8,42,14),'#273344');rect(d,(27,2,37,9),'#273344');rect(d,(22,30,42,34),RD);poly(d,[(33,22),(43,25),(33,27)],AM);d.point((28,21),fill=BLACK)
  for j in range(17):d.point(((j*19)%64,round((j*13+t*64)%64)),fill='#cfdee1')
 elif i==40:
  gradient(d,'#0c1024','#291d30');moon(d,52,10,7,AM,'#0c1024');ellipse(d,(10,17,54,52),'#bc5c33');ellipse(d,(19,15,45,54),'#e78a43');rect(d,(30,9,35,19),'#63896b');poly(d,[(18,32),(25,23),(29,32)],'#512d2e');poly(d,[(35,32),(42,23),(46,32)],'#512d2e');poly(d,[(20,39),(44,39),(39,47),(25,47)],shade(AM,.8+.2*math.sin(a)))
 elif i==41:aquarium(d,t,True)
 elif i==42:synth(d,t)
 elif i==43:mountains(d,t,fire=True);ellipse(d,(17,53,47,60),'#4c5053');line(d,[(19,53),(42,59)],'#936240',4);line(d,[(22,59),(44,53)],'#ad7245',4);flames(d,t,32,53,.8)
 elif i==44:jelly(d,t)
 elif i==46:mountains(d,t,True)
 elif i==47:
  d.rounded_rectangle((3,7,60,56),3,fill='#0d1e27',outline='#34535b');rect(d,(4,8,59,15),'#1c303a');
  for j,c in enumerate([RD,AM,GR]):ellipse(d,(8+j*5,10,10+j*5,12),c)
  for j in range(7):
   y=20+j*4;w=9+(j*17+int(t*5)*7)%35;line(d,[(10+(j%3)*3,y),(min(54,10+(j%3)*3+w),y)],[GR,CY,AM][j%3]);
  rect(d,(9,49,11+round(4*abs(math.sin(a))),51),GR)
 elif i==52:
  stars(d,25,t,area=(0,0,63,63));
  for j in range(12):
   x=7+j%4*14+2*math.sin(a);y=8+j//4*12;poly(d,[(x,y+3),(x+2,y+3),(x+2,y),(x+4,y),(x+4,y+2),(x+7,y+2),(x+7,y),(x+9,y),(x+9,y+3),(x+11,y+3),(x+11,y+8),(x+8,y+8),(x+8,y+6),(x+3,y+6),(x+3,y+8),(x,y+8)],GR if j<8 else PU);rect(d,(x+3,y+3,x+3,y+4),BLACK);rect(d,(x+7,y+3,x+7,y+4),BLACK)
  x=32+9*math.sin(a);poly(d,[(x,51),(x-3,55),(x-9,57),(x+9,57),(x+3,55)],CY);rect(d,(x,50-t*30,x,53-t*30),AM)
 elif i==53:
  gradient(d,'#121d25','#34505a');ellipse(d,(43,8,55,20),'#eac78e');poly(d,[(0,50),(18,33),(31,47),(49,28),(63,44),(63,63),(0,63)],'#2a4245');rect(d,(0,50,63,63),'#152b2c');ellipse(d,(7,53,57,60),'#52625a');line(d,[(30,52),(31,36),(27,25),(35,17)],'#91715c',4);line(d,[(31,35),(17,24),(12,18)],'#91715c',3);line(d,[(30,29),(45,23)],'#91715c',3)
  for j,(x,y,r) in enumerate([(13,17,8),(22,23,9),(35,13,10),(46,22,9),(36,28,7)]):ellipse(d,(x-r,y-r//2,x+r,y+r//2),['#357f69','#51977a','#6aab83'][j%3]);d.point((round(x+math.sin(a+j)*r),y),fill='#b2c49a')
  for j in range(7):line(d,[(8+j*7,57+j%2),(12+j*7,57+j%2)],'#839080')
 elif i==54:aquarium(d,t,True,True)
 elif i==55:rain(d,t,True)
 elif i==56:
  gradient(d,'#050b19','#101a30');stars(d,44,t,area=(0,0,63,63));arc(d,(4,22,60,45),0,360,'#637e91',1);ellipse(d,(17,12,47,42),'#3e7f9d');
  for y in range(15,40,5):
   w=math.sqrt(max(0,15**2-(y-27)**2));line(d,[(32-w,y),(32+w,y)],mix('#91c5c4','#2f567d',(y-15)/25),2)
  arc(d,(4,22,60,45),0,180,'#a2b8c6',2);x=32+28*math.cos(a);y=33+12*math.sin(a);ellipse(d,(x-2,y-2,x+2,y+2),AM)
 elif i==57:
  gradient(d,'#153a3e','#09252f');
  for k in range(3):
   x=32+19*math.cos(a+k*TAU/3);y=32+17*math.sin(a+k*TAU/3);ang=a+k*TAU/3+math.pi/2;co=['#efad79','#e9e3bf','#c6b1cd'][k]
   def p(u,v):return (x+u*math.cos(ang)-v*math.sin(ang),y+u*math.sin(ang)+v*math.cos(ang))
   poly(d,[p(-9,0),p(-4,-4),p(5,-4),p(10,0),p(5,4),p(-4,4)],co);poly(d,[p(-8,0),p(-15,-5),p(-13,0),p(-15,5)],shade(co,.8));poly(d,[p(-3,-3),p(1,-3),p(3,2),p(-1,3)],'#b75f50');d.point(tuple(round(v) for v in p(6,-2)),fill=BLACK)
  for x,y in [(7,12),(52,50),(8,54)]:ellipse(d,(x-6,y-5,x+6,y+5),'#467963');poly(d,[(x,y),(x+6,y-2),(x+6,y+2)],'#12333a');ellipse(d,(x-2,y-2,x+2,y+2),'#dba2ad')
 return im
NAMES='cyber_eyes pulsing_heart matrix_rain retro_fire rainbow_wave pacman_chomp equalizer_bars starfield_warp mode_deep_focus mode_coding mode_on_air_meeting mode_do_not_disturb mode_coffee_break mode_pomodoro mode_gaming_chill mode_music_vibe mode_away_brb mode_done_offline mode_lunch mode_workout mode_reading mode_sleep mode_meeting_soon mode_recording mode_out_of_office mode_on_my_way mode_ship_it mode_build_failed aquarium rain_window sleeping_cat ocean_waves cloudy_sky falling_blocks ramadan_lantern eid_mubarak new_year birthday winter halloween underwater_diver synthwave_highway midnight_campfire deep_sea_jellyfish rainy_window_night northern_lights coding_terminal deep_focus_zen coffee_break_cozy build_successful on_air_neon alien_wave zen_garden deep_ocean midnight_city planet_orbit koi_pond flow'.split()
LABELS='Cyber Eyes|Pulsing Heart|Matrix Rain|Retro Fire|Rainbow Wave|Chomp|Equalizer|Starfield Warp|Deep Focus|Coding|On Air|Do Not Disturb|Coffee Break|Pomodoro|Gaming|Lo-Fi Vibe|Be Right Back|Done for Today|Lunch|Workout|Reading|Sleep|Meeting Soon|Recording|Out of Office|On My Way|Ship It|Build Failed|Aquarium|Rainy Window|Sleeping Cat|Ocean Sunset|Cloudy Sky|Falling Blocks|Ramadan Lantern|Eid Mubarak|New Year|Birthday|Winter|Halloween|Underwater Diver|Synthwave Highway|Midnight Campfire|Deep Sea Jellyfish|Rainy Window (Night)|Northern Lights|Coding Terminal|Deep Focus (Zen)|Coffee Break (Cozy)|Build Successful|On Air (Neon)|Alien Wave|Zen Garden|Deep Ocean|Midnight City|Planet Orbit|Koi Pond|Flow'.split('|')
ESS=set(range(9,29))|{47,48,49,50,51}; PLAY={1,2,6,7,31,34,35,36,37,38,39,40,52}
meta=[]; thumbs=[]
for i,(name,label) in enumerate(zip(NAMES,LABELS),1):
 n=24 if i in ESS else 32; dur=120 if i in ESS else 100
 if i in (53,54,55,56,57,58,29,30,32,33,41,43,44,45,46):dur=150
 frames=[render(i,j/n) for j in range(n)]; p=OUT/f'{i:02}_{name}.gif';frames[0].save(p,save_all=True,append_images=frames[1:],duration=dur,loop=0,optimize=True,disposal=2)
 with Image.open(p) as g:
  count=g.n_frames; assert g.size==(64,64) and count>1 and g.info['loop']==0,(i,count); length=0
  for j in range(count):g.seek(j);length+=g.info.get('duration',0)
 meta.append(dict(id=i,file=p.name,title=label,collection='Essential' if i in ESS else 'Play' if i in PLAY else 'Atmosphere',frames=count,duration_ms=length,bytes=p.stat().st_size,width=64,height=64,loop='infinite',status='candidate; physical hardware not tested'))
 thumbs.append(frames[n//8]);print(i,p.name,count,p.stat().st_size,flush=True)
(ROOT/'manifest.json').write_text(json.dumps(meta,indent=2))
font=ImageFont.truetype('/usr/share/fonts/truetype/lato/Lato-Regular.ttf',12);bold=ImageFont.truetype('/usr/share/fonts/truetype/lato/Lato-Bold.ttf',20)
cols=8; cellw=154; cellh=164; header=80; rows=math.ceil(len(meta)/cols)
sheet=Image.new('RGB',(cols*cellw+24,header+rows*cellh+12),'#111720');ds=ImageDraw.Draw(sheet);ds.text((16,13),'LOY Pixel — 58 animation candidates',font=bold,fill='#eef1ef');ds.text((16,43),'Native 64×64 · Essential / Atmosphere / Play · representative frames at 2×',font=font,fill='#a6b6c2')
for j,(m,im) in enumerate(zip(meta,thumbs)):
 x=16+j%cols*cellw;y=header+j//cols*cellh;sheet.paste(im.resize((128,128),Image.Resampling.NEAREST),(x,y));ds.rectangle((x-1,y-1,x+128,y+128),outline='#33414f');ds.text((x,y+131),f'{m["id"]:02} {m["title"]}',font=font,fill='#edf1f4');ds.text((x,y+147),f'{m["frames"]}f · {m["bytes"]/1024:.1f} KiB',font=font,fill='#a0afbf')
sheet.save(ROOT/'preview.png')
cards=[]
for m in meta:
 data=base64.b64encode((OUT/m['file']).read_bytes()).decode();cards.append(f'<article data-group="{m["collection"]}"><img src="data:image/gif;base64,{data}" alt="{html.escape(m["title"])}"><h2>{m["id"]:02} {html.escape(m["title"])}</h2><p>{m["collection"]} · {m["frames"]} frames · {m["bytes"]/1024:.1f} KiB</p><a download="{m["file"]}" href="data:image/gif;base64,{data}">Save GIF</a></article>')
(ROOT/'gallery.html').write_text('''<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>LOY Pixel — Animation candidates</title><style>body{font:15px system-ui;background:#10151c;color:#edf1f4;max-width:1440px;margin:auto;padding:24px}h1{font-size:28px}p{color:#a1b0be}main{display:grid;grid-template-columns:repeat(auto-fill,minmax(160px,1fr));gap:16px}article{background:#18212b;padding:12px;border-radius:8px}article[hidden]{display:none}img{width:100%;aspect-ratio:1;image-rendering:pixelated;display:block;background:black}h2{font-size:15px;margin:12px 0 4px}article p{font-size:12px}button,a{color:#9acbf6}button{background:#253444;border:1px solid #506071;border-radius:5px;padding:8px;margin:0 5px 16px 0;cursor:pointer}</style><h1>LOY Pixel · 58 animations</h1><p>Native 64×64 GIF candidates. Preview loops in motion. No hardware commands are sent.</p><nav><button onclick="filter('All')">All</button><button onclick="filter('Essential')">Essential</button><button onclick="filter('Atmosphere')">Atmosphere</button><button onclick="filter('Play')">Play</button><button onclick="filter('New')">New 53–58</button></nav><main>'''+''.join(cards)+'''</main><script>function filter(g){document.querySelectorAll('article').forEach((a,i)=>a.hidden=g!=='All'&&(g==='New'?i<52:a.dataset.group!==g))}</script></html>''')
(ROOT/'README.md').write_text('''# LOY Pixel — 58 candidate animations\n\nAll 58 GIFs are native 64×64, infinitely looping, procedurally drawn original candidate designs. Files 01–52 use the existing catalog names as discussed; 53–58 are new. The original assets are not included or overwritten. Review each candidate against your current catalog: some may be better retained as originals. These are static-data animations, not live timers, audio visualizers, RTC clocks, or device state indicators. No BLE or physical playback testing has been performed. The manifest records actual GIF frame counts, total durations and file sizes. Hardware payload size must be measured using the repository encoder. Open gallery.html offline to play each GIF, filter collections, and save individual files. Preview.png shows representative frames. generate.py is reproducible with Python and Pillow.\n''')
