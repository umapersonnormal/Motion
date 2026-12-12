"""Removes a constant sideways tilt of the head from a KineTrace BVH (the median tilt of the head relative to the
chest), keeping every movement around it; neck and head are rebuilt as KineTrace 1.0.4 does (neck = 60%)."""
import sys, math, statistics as st
def qmul(a, b):
    w1,x1,y1,z1=a; w2,x2,y2,z2=b
    return (w1*w2-x1*x2-y1*y2-z1*z2, w1*x2+x1*w2+y1*z2-z1*y2, w1*y2-x1*z2+y1*w2+z1*x2, w1*z2+x1*y2-y1*x2+z1*w2)
def conj(q): return (q[0],-q[1],-q[2],-q[3])
def axis(ax, deg):
    h=math.radians(deg)/2; s=math.sin(h)
    return (math.cos(h), s if ax=='X' else 0, s if ax=='Y' else 0, s if ax=='Z' else 0)
def rot(q, v): return qmul(qmul(q,(0,)+tuple(v)),conj(q))[1:]
def slerp(a, b, t):
    d=sum(x*y for x,y in zip(a,b))
    if d<0: b=tuple(-x for x in b); d=-d
    if d>0.9995: r=tuple(x+(y-x)*t for x,y in zip(a,b))
    else:
        th=math.acos(min(1,d)); s0=math.sin((1-t)*th)/math.sin(th); s1=math.sin(t*th)/math.sin(th); r=tuple(s0*x+s1*y for x,y in zip(a,b))
    n=math.sqrt(sum(x*x for x in r)); return tuple(x/n for x in r)
def zxy(q):  # R = Rz(a) Rx(b) Ry(c) -> degrees (a, b, c)
    w,x,y,z=q
    m01=2*(x*y-w*z); m11=1-2*(x*x+z*z); m20=2*(x*z-w*y); m21=2*(y*z+w*x); m22=1-2*(x*x+y*y)
    return math.degrees(math.atan2(-m01,m11)), math.degrees(math.asin(max(-1,min(1,m21)))), math.degrees(math.atan2(-m20,m22))
src, dst = sys.argv[1], sys.argv[2]
text=open(src).read().split('\n')
names=[]; chans=[]
for l in text:
    t=l.split()
    if not t: continue
    if t[0] in ('ROOT','JOINT'): names.append(t[1])
    if t[0]=='CHANNELS': chans.append(t[2:])
    if t[0]=='MOTION': break
mi=text.index('MOTION'); head=text[:mi+3]
rows=[list(map(float,l.split())) for l in text[mi+3:] if l.strip()]
idx={}; c=0
for n,ch in zip(names,chans): idx[n]=(c,ch); c+=len(ch)
for n in ('Neck','Head'): assert idx[n][1]==['Zrotation','Xrotation','Yrotation'], idx[n]
def local(fr,n):
    c,ch=idx[n]; q=(1,0,0,0)
    for i,a in enumerate(ch): q=qmul(q,axis(a[0],fr[c+i]))
    return q
rels=[qmul(local(fr,'Neck'),local(fr,'Head')) for fr in rows]
def roll(q): u=rot(q,(0,1,0)); return math.degrees(math.atan2(-u[0],u[1]))
bias=st.median(roll(q) for q in rels)
fix=axis('Z',-bias)
after=[]
for fr,q in zip(rows,rels):
    q2=qmul(q,fix)
    neck=slerp((1,0,0,0),q2,0.6); hd=qmul(conj(neck),q2)
    for n,qq in (('Neck',neck),('Head',hd)):
        c,_=idx[n]; fr[c:c+3]=zxy(qq)
    after.append(roll(q2))
open(dst,'w').write('\n'.join(head)+'\n'+'\n'.join(' '.join('%.4f'%v for v in fr) for fr in rows)+'\n')
print("inclinação lateral constante removida: %.1f° | depois: mediana %.1f°, p10 %.1f, p90 %.1f" % (bias, st.median(after), sorted(after)[len(after)//10], sorted(after)[len(after)*9//10]))
