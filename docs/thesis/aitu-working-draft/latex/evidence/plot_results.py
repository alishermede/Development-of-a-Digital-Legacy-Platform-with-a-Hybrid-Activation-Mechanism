from pathlib import Path
import json,csv
from reportlab.pdfgen import canvas
from reportlab.lib.colors import HexColor,Color
D=Path(__file__).resolve().parent;F=D.parent/"figures"
data=json.loads((D/"device-measurements-2026-12-09.json").read_text(encoding="utf-8"))
palette=['#24594C','#427C9D','#A06A32','#755A92','#667254']
names=['POCO F6','iPhone 15 Pro','Redmi 10C','ASUS Firefox','ASUS Chrome']
medians=[x['reportedMediansMs'] for x in data['devices']]
assert medians==[[33,59,267,553,33],[16,28,92,193,12],[133,217,648,1280,62],[97,167,517,1068,28],[79,139,438,891,28]]
with (D/'benchmark-medians.csv').open('w',newline='',encoding='utf-8') as f:
 w=csv.writer(f);w.writerow(['session','19MiB_2_ms','32MiB_2_ms','64MiB_3_ms','128MiB_3_ms','capsule_10MB_ms']);w.writerows(zip(names,*zip(*medians)))

def frame(name,title,ylabel,maxy,step):
 c=canvas.Canvas(str(F/(name+'.pdf')),pagesize=(600,350));c.setTitle(title)
 c.setFont('Helvetica-Bold',13);c.drawString(62,326,title)
 c.setFont('Helvetica',10);c.drawString(62,307,ylabel)
 for y in range(0,maxy+1,step):
  py=65+y/maxy*220;c.setStrokeColor(Color(.87,.88,.87));c.line(62,py,572,py)
  c.setFillColor(HexColor('#333333'));c.drawRightString(53,py-3,str(y))
 c.setStrokeColor(HexColor('#333333'));c.line(62,65,572,65)
 return c,lambda v:65+v/maxy*220
def bars(name,title,values,maxy,step):
 c,Y=frame(name,title,'Reported median (ms); 10 iterations per session',maxy,step)
 for i,(label,v) in enumerate(zip(names,values)):
  x=72+i*101;c.setFillColor(HexColor(palette[i]));c.rect(x,65,65,Y(v)-65,fill=1,stroke=0)
  c.setFillColor(HexColor('#222222'));c.setFont('Helvetica-Bold',11);c.drawCentredString(x+32.5,Y(v)+6,str(v))
  c.setFont('Helvetica',9);c.drawCentredString(x+32.5,46,label)
 c.setFont('Helvetica',9);c.drawString(62,20,'Source: DIP-29 browser exports, 9 December 2026. Network transfer excluded.')
 c.save()
bars('benchmark-default','Argon2id: 64 MiB, 3 iterations',[x[2] for x in medians],800,200)
bars('benchmark-capsule','10 MB capsule: encryption, splitting and sealing',[x[4] for x in medians],80,20)
c,Y=frame('benchmark-candidates','Argon2id parameter comparison','Reported median (ms); 10 iterations per setting',1500,300)
for i,(label,vals) in enumerate(zip(names,medians)):
 c.setStrokeColor(HexColor(palette[i]));c.setFillColor(HexColor(palette[i]));c.setLineWidth(1.8)
 for j in range(3):c.line(85+j*145,Y(vals[j]),85+(j+1)*145,Y(vals[j+1]))
 for j in range(4):c.circle(85+j*145,Y(vals[j]),3,fill=1,stroke=0)
 c.setFont('Helvetica',9);c.drawString(74+i*103,16,label)
c.setFillColor(HexColor('#222222'));c.setFont('Helvetica',10)
for j,label in enumerate(['19 MiB / 2','32 MiB / 2','64 MiB / 3','128 MiB / 3']):c.drawCentredString(85+j*145,45,label)
c.save()

rows=[('p = 0',0,0),('p = 0.05',.7,.5),('p = 0.20',9.1,11.2)]
with (D/'model-false-release.csv').open('w',newline='',encoding='utf-8') as f:
 w=csv.writer(f);w.writerow(['mistake_probability','absence_30_days_percent','absence_60_days_percent']);w.writerows(rows)
c,Y=frame('model-results','Historical activation model: living owners','False releases (%); 1,000 worlds per cell',15,3)
for j,(label,a,b) in enumerate(rows):
 for n,v in enumerate([a,b]):
  x=114+j*160+n*42;c.setFillColor(HexColor(palette[n]));c.rect(x,65,32,Y(v)-65,fill=1,stroke=0)
  c.setFont('Helvetica-Bold',10);c.drawCentredString(x+16,Y(v)+6,str(v))
 c.setFillColor(HexColor('#222222'));c.setFont('Helvetica',11);c.drawCentredString(150+j*160,43,label)
for i,label in enumerate(['30-day absence','60-day absence']):
 c.setFillColor(HexColor(palette[i]));c.rect(150+i*170,15,10,10,fill=1,stroke=0);c.setFillColor(HexColor('#222222'));c.setFont('Helvetica',10);c.drawString(166+i*170,16,label)
c.save()

print("Regenerated four evidence charts.")
