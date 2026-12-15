import os
import trimesh, numpy as np
s=trimesh.load('source/scene.gltf',force='scene')
parts=[]
for node in s.graph.nodes_geometry:
    T,gname=s.graph[node]
    m=s.geometry[gname].copy(); m.apply_transform(T)
    parts.append((gname,m))

def clip(V,N,U,F,axis,val):
    nrm=np.eye(3)[axis] if isinstance(axis,int) else np.asarray(axis,float)
    """Split triangles crossing plane x[axis]=val; returns new V,N,U,F (attrs interpolated)."""
    V=list(V);N=list(N);U=list(U);out=[]
    cache={}
    def mid(i,j):
        k=(min(i,j),max(i,j))
        if k in cache: return cache[k]
        a,b=V[i]@nrm-val,V[j]@nrm-val; t=a/(a-b)
        V.append(V[i]+(V[j]-V[i])*t); n=N[i]+(N[j]-N[i])*t; N.append(n/ (np.linalg.norm(n)+1e-9)); U.append(U[i]+(U[j]-U[i])*t)
        cache[k]=len(V)-1; return cache[k]
    for f in F:
        d=[V[i]@nrm-val for i in f]
        side=[1 if x>1e-6 else (-1 if x<-1e-6 else 0) for x in d]
        if not (1 in side and -1 in side): out.append(list(f)); continue
        # rotate so vertex 0 is alone on its side
        for r in range(3):
            a,b,c=[f[(r+k)%3] for k in range(3)]; sa,sb,sc=[side[(r+k)%3] for k in range(3)]
            if sa!=0 and sb!=sa and sc!=sa: break
        if sb==0 or sc==0:
            o=c if sb==0 else b  # one vertex on plane
            if sb==0: m1=mid(a,c); out+= [[a,b,m1],[b,c,m1]]
            else: m1=mid(a,b); out+= [[a,m1,c],[m1,b,c]]
        else:
            m1=mid(a,b); m2=mid(a,c); out+=[[a,m1,m2],[m1,b,c],[m1,c,m2]]
    return np.array(V),np.array(N),np.array(U),np.array(out)

import math
_d=np.array([-0.30,0.32,0]);_n=np.array([0.32,0.30,0]);_n/=np.linalg.norm(_n)
SL=tuple(_n);SLV=float(_n@np.array([0.80,1.20,0]))
SR=(-_n[0],_n[1],0.0)
# door shut lines traced from the body texture + reference photos
ZFR=0.01      # (legacy) nominal seam z; the real seam is the modelled groove below
# front/rear door seam = the model's own grooves: paint groove below the belt, B-pillar trim's centre groove above it
SEAM_FR=[(-0.097,1.62),(-0.0625,1.414),(-0.0495,1.339),(-0.0335,1.243),(-0.0105,1.114),(-0.0105,1.1005),(-0.005,1.061),
         (0.0025,1.0125),(0.0085,0.957),(0.0125,0.888),(0.0155,0.824),(0.0165,0.7705),(0.0185,0.711),(0.0185,0.535),(0.0285,0.424),(0.0315,0.37),(0.0315,0.2)]
def zfr(y):
    if y>=SEAM_FR[0][1]: return SEAM_FR[0][0]
    if y<=SEAM_FR[-1][1]: return SEAM_FR[-1][0]
    for (z0,y0),(z1,y1) in zip(SEAM_FR,SEAM_FR[1:]):
        if y1<=y<=y0: return z0+(z1-z0)*(y-y0)/(y1-y0)
ZRR=-1.17     # rear door rear edge: meets the window frame's C-pillar slant at the belt, behind the handle (handle ends z -1.04)
WC=np.array([-1.309,0.3765]); AR=0.525          # rear wheel centre (z,y) and arch radius incl. gap
_ya=np.linspace(WC[1]+np.sqrt(AR**2-(ZRR-WC[0])**2), 0.42, 7)
ARC=[(WC[0]+np.sqrt(max(AR**2-(y-WC[1])**2,0)), y) for y in _ya]   # polyline around the arch, top -> bottom
ARC[0]=(ZRR,ARC[0][1])
def _zy_plane(a,b):   # plane through two (z,y) points, normal in the z-y plane
    d=np.array([b[0]-a[0],b[1]-a[1]]); n=np.array([0,-d[0],d[1]])  # (x,y,z) normal ⟂ to d=(dz,dy)
    n=n/np.linalg.norm(n); return (tuple(n), float(n@np.array([0,a[1],a[0]])))
ARC_PLANES=[_zy_plane(ARC[i],ARC[i+1]) for i in range(len(ARC)-1)]
WA,WB=(-1.206,1.14),(-0.794,1.506)   # rear edge of the black window frame (C-pillar slant), traced from the texture
WPL=_zy_plane(WA,WB)
def behind_arch(z,y):   # True if (z,y) is on the wheel-arch side of the rear door's lower rear edge
    if y>=ARC[0][1] or y<=ARC[-1][1]: return False
    for (z0,y0),(z1,y1) in zip(ARC,ARC[1:]):
        if y1<=y<=y0: zb=z0+(z1-z0)*(y-y0)/(y1-y0); return z<zb
    return False
# the modelled shut-line groove in the paint (Object_0), window corner -> silver arch; midpoint of its two walls
SEAM=[(-1.209,1.136),(-1.2295,1.103),(-1.2185,1.054),(-1.2015,1.019),(-1.1955,1.0075),(-1.1645,0.94),(-1.1335,0.8735)]
def behind_seam(z,y):
    if y>=SEAM[0][1]: return not ahead_of_window_edge(z,y)
    if y<=SEAM[-1][1]: return z < SEAM[-1][0]
    for (z0,y0),(z1,y1) in zip(SEAM,SEAM[1:]):
        if y1<=y<=y0: return z < z0+(z1-z0)*(y-y0)/(y1-y0)
    return False
def ahead_of_window_edge(z,y): return z > WA[0]+(WB[0]-WA[0])*(y-WA[1])/(WB[1]-WA[1])
PLANES=[(2,ZRR),(2,1.165),*ARC_PLANES,*[(1,float(y)) for _,y in ARC],WPL,(1,0.42),(1,1.17)]
# ---- part outlines from the user's drawn seams, snapped to the model's grooves (seams/snap.py + build_regions.py)
import pickle,sys as _s; _s.path.insert(0,'seams')
import regions as RG
REG=pickle.load(open('seams/snapregions.pkl','rb'))
def inreg(view,P):
    px=RG.proj(view,P); ix=np.clip(px[:,0].astype(int),0,RG.W-1); iy=np.clip(px[:,1].astype(int),0,RG.H-1)
    return REG[view][iy,ix]
def _apillar():
    Rf=REG['front_door']; rows=[]
    for py in range(0,RG.H,4):
        xs=np.nonzero(Rf[py])[0]
        if len(xs):
            q=RG.unproj('front_door',np.array([[xs.min(),py]],float)); y=float(q['y'][0])
            if 1.17<=y<=1.40: rows.append((y,float(q['z'][0])))
    r=np.array(rows); b,a=np.polyfit(r[:,0],r[:,1],1); return a,b
AP_A,AP_B=_apillar(); print('A-pillar line z = %.3f + %.3f*y'%(AP_A,AP_B))
# front door leading edge = the model's own shut-line groove (medians of groove points, seams/grooves.pkl)
_G=pickle.load(open('seams/grooves.pkl','rb'))['front_door']['P']
_G=_G[(_G[:,2]>0.95)&(_G[:,2]<1.45)&(_G[:,1]>0.38)&(_G[:,1]<1.08)]
FF=np.array([(y0+0.02,np.median(_G[(_G[:,1]>=y0)&(_G[:,1]<y0+0.04),2])) for y0 in np.arange(0.38,1.06,0.04) if ((_G[:,1]>=y0)&(_G[:,1]<y0+0.04)).sum()>3])
def zff(y):   # groove up to the mirror base, then diagonally to the window frame's front at the belt
    y=np.asarray(y,float); z=np.interp(y,FF[:,0],FF[:,1]); y1=FF[-1,0]; z1=FF[-1,1]
    return np.where(y>y1,z1+(1.0-z1)*(y-y1)/(1.17-y1),z)
FFTOP=None
# bottom seam = lower edge of the black bar under the door garnish (traced from the texture): y = YB0 + YB1*z
YB0,YB1=0.383,-0.032
def ybot(z): return YB0+YB1*z
BOTPL=_zy_plane((1.6,ybot(1.6)),(-1.4,ybot(-1.4)))
VIEWAX={'front_door':(2,1),'hood_side':(2,1),'trunk_side':(2,1),'hood_top':(0,2),'trunk_rear':(0,1)}
def subset(view,c,n):   # where each view's outline may cut (position only, so no triangle at the edge is left whole)
    if view=='front_door': return (np.abs(c[:,0])>0.5)&(c[:,1]>0.4)
    if view=='hood_side':  return (c[:,2]>1.0)&(c[:,1]>0.75)
    if view=='hood_top':   return (c[:,1]>0.8)&(c[:,2]>1.0)
    if view=='trunk_rear': return (c[:,2]<-1.3)&(c[:,1]>0.5)
    if view=='trunk_side': return (c[:,2]<-0.9)&(c[:,1]>0.5)
SEGS=[]
for view in VIEWAX:
    if view=='front_door': continue   # front door edges come from the grooves, not the drawing
    for poly in RG.boundary_segments(view,REG[view],eps=9):
        for a,b in zip(poly,np.roll(poly,-1,0)):
            if all(min(p[0],p[1],RG.W-1-p[0],RG.H-1-p[1])<4 for p in (a,b)): continue   # frame edge
            q=RG.unproj(view,np.array([a,b],float)); i,j=VIEWAX[view]
            k='xyz'; A=np.array([q[k[i]][0],q[k[j]][0]]); B=np.array([q[k[i]][1],q[k[j]][1]])
            if view=='front_door' and max(A[0],B[0])<0.12: continue   # B-pillar edge: handled by the groove seam zfr
            if np.linalg.norm(B-A)<1e-3: continue
            SEGS.append((view,i,j,A,B))
def seg_clip(V,N,U,F,seg):
    view,i,j,A,B=seg; d=B-A; L=np.linalg.norm(d); d/=L
    nrm=np.zeros(3); nrm[i]=-d[1]; nrm[j]=d[0]; val=float(nrm[i]*A[0]+nrm[j]*A[1])
    T=V[F]; t=((T[:,:,i]-A[0])*d[0]+(T[:,:,j]-A[1])*d[1])/L
    sd=T@nrm-val
    c=T.mean(1); fn=np.cross(T[:,1]-T[:,0],T[:,2]-T[:,0]); fn/=np.linalg.norm(fn,axis=1,keepdims=True)+1e-12
    m=(t.min(1)<1.01)&(t.max(1)>-0.01)&(sd.min(1)<-1e-6)&(sd.max(1)>1e-6)&subset(view,c,fn)
    if not m.any(): return V,N,U,F
    V2,N2,U2,F2=clip(V,N,U,F[m],nrm,val)
    return V2,N2,U2,np.r_[F[~m],F2]
def region(c,n):
    x,y,z=c
    side='L' if x>0 else 'R'
    if abs(x)>0.5 and abs(n[0])>0.3:
        if 0.42<y<1.17:
            if ZRR<z<zfr(y) and not behind_arch(z,y): return 'door_R'+side
        if 1.17<y<1.62:
            if z<zfr(y) and ahead_of_window_edge(z,y): return 'win_R'+side
    return 'body'

out={}
for gname,m in parts:
    V=np.array(m.vertices);F=np.array(m.faces)
    N=np.array(m.vertex_normals); U=np.array(m.visual.uv) if getattr(m.visual,'uv',None) is not None else np.zeros((len(V),2))
    wheel=gname in ('Object_4','Object_5','Object_6','Object_7','Object_8','Object_9','Object_10','Object_11')
    if not wheel:
        arch_pl={id(p) for p in ARC_PLANES}
        for pl in PLANES:
            ax,val=pl
            # the painted shell (Object_0) already ends exactly at the silver arch trim: don't slice it with the arch approximation
            if gname=='Object_0' and (pl in ARC_PLANES or (ax==2 and val==ZRR) or (ax==1 and any(abs(val-y)<1e-9 for _,y in ARC))): continue
            V,N,U,F=clip(V,N,U,F,ax,val)
        for sg in SEGS: V,N,U,F=seg_clip(V,N,U,F,sg)
        V,N,U,F=clip(V,N,U,F,*BOTPL)
        V,N,U,F=clip(V,N,U,F,*_zy_plane((float(FF[-1,1]),float(FF[-1,0])),(1.0,1.17)))
    cent=V[F].mean(1); fn=np.cross(V[F][:,1]-V[F][:,0],V[F][:,2]-V[F][:,0]); fn/=np.linalg.norm(fn,axis=1,keepdims=True)+1e-12
    labels=np.array(['wheel' if wheel else region(c,n) for c,n in zip(cent,fn)],dtype='<U32')
    if not wheel:
        zf=np.array([zfr(c[1]) for c in cent]); side=np.where(cent[:,0]>0,'L','R')
        outw=fn[:,0]*np.sign(cent[:,0])
        # below the belt the skin faces out; above it the glass and frame lean in (tumblehome), so only require outward-ish
        fd=(np.abs(cent[:,0])>0.5)&(cent[:,1]>0.42)&(cent[:,2]>zf)&inreg('front_door',cent)&np.where(cent[:,1]<1.17,np.abs(fn[:,0])>0.3,outw>0.05)
        # below the belt: between the B-pillar groove and the leading-edge groove; above the groove's top (mirror base)
        # the black sail trim rides with the door up to where the paint starts
        zlim=zff(cent[:,1]) if gname=='Object_0' else np.where(cent[:,1]>FF[-1,0],1.165,zff(cent[:,1]))   # black trim ahead of the mirror rides with the door, paint doesn't
        yb=ybot(cent[:,2])
        lo=(np.abs(cent[:,0])>0.5)&(np.abs(fn[:,0])>0.3)&(cent[:,1]>yb)&(cent[:,1]<1.17)&(cent[:,2]>zf)&(cent[:,2]<zlim)
        labels[np.char.startswith(labels,'door_F')]='body'
        labels[lo]=np.char.add('door_F',side[lo])
        # above the belt the door frame is the black trim only; the grey (painted) roof rail / A-pillar stays on the body
        up=fd&(cent[:,1]>=1.17)
        labels[up]='body'
        if gname=='Object_1':   # glass + black frame: everything trim-coloured behind the A-pillar line up to the grey paint
            up=(np.abs(cent[:,0])>0.45)&(cent[:,1]>=1.17)&(outw>0.3)&(cent[:,2]>zf)&(cent[:,2]<np.where(cent[:,1]<1.24,1.165,1.30))&(cent[:,1]<1.62)
            labels[up]=np.char.add('win_F',side[up])
        # bottom seam: the black lower garnish stays on the body, the door ends where the grey paint ends
        # rear door: garnish and black bar down to the same line (between the B-pillar groove and the arch)
        if gname=='Object_1':
            timg=np.asarray(m.visual.material.baseColorTexture.convert('RGB')).astype(float)/255; th,tw,_=timg.shape
            fu=U[F].mean(1); tcol=timg[((1-np.clip(fu[:,1]%1,0,1))*(th-1)).astype(int),(np.clip(fu[:,0]%1,0,1)*(tw-1)).astype(int)].mean(1)
            silver=tcol>0.38    # the wheel-arch cladding / sill is silver-grey; door garnish and bar are dark
            rb=(np.abs(cent[:,0])>0.5)&(np.abs(fn[:,0])>0.3)&(cent[:,1]>yb)&(cent[:,1]<0.75)&(cent[:,2]<zf)&(cent[:,2]>ZRR-0.2)&~np.array([behind_arch(c[2],c[1]) for c in cent])&~silver
            labels[rb]=np.char.add('door_R',side[rb])
            labels[np.char.startswith(labels,'door_R')&silver&(cent[:,1]<0.9)&~np.char.endswith(labels,'_handle')]='body'
        labels[np.char.startswith(labels,'door_')&(cent[:,1]<yb)]='body'
        hd=(cent[:,1]>0.85)&(cent[:,2]>1.1)&inreg('hood_top',cent)&inreg('hood_side',cent)
        if gname=='Object_1': hd&=np.abs(cent[:,0])<0.6   # trim: only the badge area rides with the hood, not the arch cladding
        labels[hd&(labels=='body')]='hood'
        sf=np.abs(fn[:,0])>0.6     # side-facing panels wrap past the rear outline: judge them by the side drawing alone
        tg=(cent[:,2]<-0.9)&(cent[:,1]>0.72)&inreg('trunk_side',cent)&(sf|inreg('trunk_rear',cent))
        labels[tg&(labels=='body')]='tailgate'
    if gname=='Object_0':   # paint up to the silver arch trim rides with the rear door (inner wheel-well paint stays)
        r=np.hypot(cent[:,2]-WC[0],cent[:,1]-WC[1])
        labels[np.char.startswith(labels,'door_R')]='body'
        pd=(np.abs(cent[:,0])>0.5)&(np.abs(fn[:,0])>0.3)&(cent[:,1]>0.42)&(cent[:,1]<1.17)&(cent[:,2]<np.array([zfr(c[1]) for c in cent]))&(r>0.49)&~np.array([behind_seam(c[2],c[1]) for c in cent])
        labels[pd]=np.where(cent[pd,0]>0,'door_RL','door_RR')
        # painted strip of the rear door frame, ahead of the C-pillar slant
        pw=(np.abs(cent[:,0])>0.5)&(np.abs(fn[:,0])>0.3)&(cent[:,1]>=1.17)&(cent[:,1]<1.45)&(cent[:,2]<np.array([zfr(c[1]) for c in cent]))&np.array([ahead_of_window_edge(c[2],c[1]) for c in cent])
        labels[pw]=np.where(cent[pw,0]>0,'door_RL','door_RR')
    if gname!='Object_1': labels[np.char.startswith(labels,'win_')]='body'
    # tiny strays (lights/trim slivers) left on a moving part go back to whichever has most area nearby: keep simple, send slivers under 1cm^2 to body
    area=np.linalg.norm(np.cross(V[F][:,1]-V[F][:,0],V[F][:,2]-V[F][:,0]),axis=1)/2
    # mirrors ride on the front doors
    if not wheel:
        emax=np.max(np.linalg.norm(V[F]-np.roll(V[F],1,axis=1),axis=2),axis=1)
        mir=(np.abs(cent[:,0])>0.8)&(cent[:,1]>1.05)&(cent[:,1]<1.25)&(cent[:,2]>0.75)&(cent[:,2]<1.06)&(emax<0.12)
        labels[mir]=np.where(cent[mir,0]>0,'door_FL','door_FR')
    if gname=='Object_3': labels[:]='light_head'
    if gname=='Object_1':
        HB={'F':(0.0,0.35,0.88,1.02),'R':(-1.08,-0.70,0.93,1.07)}
        for fr,(z0,z1,y0,y1) in HB.items():
            h=(np.abs(cent[:,0])>0.8)&(cent[:,2]>z0)&(cent[:,2]<z1)&(cent[:,1]>y0)&(cent[:,1]<y1)
            labels[h]=np.char.add(np.char.add('door_'+fr,np.where(cent[h,0]>0,'L','R')),'_handle')
    if gname=='Object_1':
        img=np.asarray(m.visual.material.baseColorTexture.convert('RGB')).astype(float)/255;Hh,Ww,_=img.shape
        fu=U[F].mean(1);col=img[((1-np.clip(fu[:,1]%1,0,1))*(Hh-1)).astype(int),(np.clip(fu[:,0]%1,0,1)*(Ww-1)).astype(int)]
        tl=(cent[:,2]<-1.8)&(fn[:,2]<-0.4)&(cent[:,1]>0.935)&(cent[:,1]<1.02)&(np.abs(cent[:,0])<0.80)
        labels[tl]='tailgate_light'
    inward=((cent-np.array([0,0.8,0.25]))*fn).sum(1)<0
    mov=np.char.startswith(labels,'door_')|(labels=='hood')|(labels=='tailgate')
    labels=np.where(mov&inward,np.char.add(labels,'_in'),labels)
    for lab in np.unique(labels):
        sel=F[labels==lab]
        used=np.unique(sel); remap=-np.ones(len(V),int); remap[used]=np.arange(len(used))
        mesh=trimesh.Trimesh(V[used],remap[sel],vertex_normals=N[used],process=False,
             visual=trimesh.visual.TextureVisuals(uv=U[used],material=m.visual.material))
        name=f'{lab}__{gname}'
        out[name]=mesh
paint=[v for k,v in out.items() if k.endswith('__Object_0')][0].visual.material
HD=0.018   # handle body depth (hidden inside the door until it swings out)
import cv2
def handle_split(hm):
    """Find the black outline in the decal's texture; return (outline polygon in 3D, plane frame)."""
    T=hm.vertices[hm.faces]; n=hm.face_normals.mean(0); n/=np.linalg.norm(n)
    u=np.cross([0,1,0],n); u/=np.linalg.norm(u); v=np.cross(n,u); o=hm.vertices.mean(0)
    q=np.stack([(T-o)@u,(T-o)@v],-1)                       # (f,3,2)
    R=0.0004; lo=q.reshape(-1,2).min(0); hi=q.reshape(-1,2).max(0)
    gx=np.arange(lo[0],hi[0],R); gy=np.arange(lo[1],hi[1],R); G=np.stack(np.meshgrid(gx,gy),-1).reshape(-1,2)
    img=np.asarray(hm.visual.material.baseColorTexture.convert('RGB')).astype(float)/255; th,tw,_=img.shape
    UVf=hm.visual.uv[hm.faces]; col=np.full(len(G),-1.0)
    for f in range(len(q)):
        a_,b_,c_=q[f]; M=np.array([b_-a_,c_-a_]).T
        if abs(np.linalg.det(M))<1e-12: continue
        w=np.linalg.solve(M,(G-a_).T).T; l0=1-w.sum(1); ins=(w[:,0]>=-1e-6)&(w[:,1]>=-1e-6)&(l0>=-1e-6)
        uv=l0[ins,None]*UVf[f,0]+w[ins,0:1]*UVf[f,1]+w[ins,1:2]*UVf[f,2]
        col[ins]=img[((1-uv[:,1]%1)*(th-1)).astype(int),((uv[:,0]%1)*(tw-1)).astype(int)].mean(1)
    col=col.reshape(len(gy),len(gx)); dark=(col>=0)&(col<0.5)
    free=((col>=0)&~dark).astype(np.uint8); nl,lab=cv2.connectedComponents(free)
    best=None
    for k in range(1,nl):
        mk=lab==k
        if mk[0,:].any() or mk[-1,:].any() or mk[:,0].any() or mk[:,-1].any(): continue
        if best is None or mk.sum()>best.sum(): best=mk
    dI=cv2.distanceTransform((~best).astype(np.uint8),cv2.DIST_L2,5)
    ring=dark&(dI<40); th_=float(np.median(dI[ring]))     # median distance across the outline = half its width (grid px)
    inner=cv2.dilate(best.astype(np.uint8),cv2.getStructuringElement(cv2.MORPH_ELLIPSE,(int(2*th_+1)|1,int(2*th_+1)|1)))
    cs,_=cv2.findContours(inner,cv2.RETR_EXTERNAL,cv2.CHAIN_APPROX_NONE)
    poly=cv2.convexHull(max(cs,key=cv2.contourArea))[:,0,:].astype(float)
    poly=cv2.approxPolyDP(poly.astype(np.float32),1.0,True)[:,0,:]
    P2=np.c_[gx[0]+poly[:,0]*R, gy[0]+poly[:,1]*R]
    top=((T.reshape(-1,3)-o)@n).max()
    P3=o+P2[:,0:1]*u+P2[:,1:2]*v+n*top
    print('  outline: %d pts, %.1f x %.1f cm, line ~%.1f mm'%(len(P3),np.ptp(P2[:,0])*100,np.ptp(P2[:,1])*100,th_*2*R*1000))
    return P3,n
for k in [k for k in out if k.endswith('_handle__Object_1')]:
    hm=out[k]; P3,n=handle_split(hm)
    V,N,U,F=np.array(hm.vertices),np.array(hm.vertex_normals),np.array(hm.visual.uv),np.array(hm.faces)
    c0=P3.mean(0); m_=len(P3)
    for i in range(m_):                                   # clip the decal along each outline edge
        e=P3[(i+1)%m_]-P3[i]; pn=np.cross(e,n); pn/=np.linalg.norm(pn)
        if pn@(c0-P3[i])<0: pn=-pn
        V,N,U,F=clip(V,N,U,F,pn,float(pn@P3[i]))
    cent=V[F].mean(1); inside=np.ones(len(F),bool)
    for i in range(m_):
        e=P3[(i+1)%m_]-P3[i]; pn=np.cross(e,n); pn/=np.linalg.norm(pn)
        if pn@(c0-P3[i])<0: pn=-pn
        inside&=(cent-P3[i])@pn>-1e-6
    def sub(sel):
        f=F[sel]; used=np.unique(f); rm=-np.ones(len(V),int); rm[used]=np.arange(len(used))
        return trimesh.Trimesh(V[used],rm[f],vertex_normals=N[used],process=False,visual=trimesh.visual.TextureVisuals(uv=U[used],material=hm.visual.material))
    base=k.replace('_handle__Object_1','')
    out[k]=sub(inside)                                   # the moving handle: exactly inside the outline
    out[base+'_hring__Object_1']=sub(~inside)            # outline + surround stay on the door
    uvc=U[F[inside]].mean((0,1))                          # handle's own texture colour for its sides
    hmesh=out[k]
    loc,ri,ti=hmesh.ray.intersects_location(P3+n*0.01,np.tile(-n,(m_,1)),multiple_hits=False)
    Ps=P3.copy(); Ps[ri]=loc                              # outline ring snapped onto the (slightly curved) decal surface
    a_=Ps-n*0.0002; b_=Ps-n*HD; Vw=np.r_[a_,b_]
    Fw=np.array([[i,(i+1)%m_,m_+(i+1)%m_] for i in range(m_)]+[[i,m_+(i+1)%m_,m_+i] for i in range(m_)])
    # open the door paint behind the handle and put a real black recess there (15 mm deep)
    pkey=base+'__Object_0'; pm=out[pkey]
    V2,N2,U2,F2=np.array(pm.vertices),np.array(pm.vertex_normals),np.array(pm.visual.uv),np.array(pm.faces)
    planes=[]
    for i in range(m_):
        e=Ps[(i+1)%m_]-Ps[i]; pn=np.cross(e,n); pn/=np.linalg.norm(pn)
        if pn@(c0-Ps[i])<0: pn=-pn
        planes.append((pn,float(pn@Ps[i])))
    near=lambda VV,FF:np.abs((VV[FF].mean(1)-c0)@n)<0.01
    for pn,pv in planes:
        sel=near(V2,F2)
        if sel.any():
            Va,Na,Ua,Fa=clip(V2,N2,U2,F2[sel],pn,pv); V2,N2,U2=Va,Na,Ua; F2=np.r_[F2[~sel],Fa]
    cc=V2[F2].mean(1); ins=near(V2,F2)
    for pn,pv in planes: ins&=cc@pn>pv-1e-6
    def subp(FF):
        used=np.unique(FF); rm=-np.ones(len(V2),int); rm[used]=np.arange(len(used))
        return trimesh.Trimesh(V2[used],rm[FF],vertex_normals=N2[used],process=False,visual=trimesh.visual.TextureVisuals(uv=U2[used],material=pm.visual.material))
    out[pkey]=subp(F2[~ins])
    out[base+'_handleskin__Object_0']=subp(F2[ins])      # the handle body IS the paint inside the outline (the decal is see-through there)
    puv=U2[F2[ins]].mean((0,1))
    print('  handle paint: %d faces'%ins.sum())
    top=Ps-n*0.0003; bot=Ps-n*0.015; Vp=np.r_[top,bot,[c0-n*0.015]]
    Fp=[[i,(i+1)%m_,m_+(i+1)%m_] for i in range(m_)]+[[i,m_+(i+1)%m_,m_+i] for i in range(m_)]+[[m_+i,m_+(i+1)%m_,2*m_] for i in range(m_)]
    out[base+'_handlewall__Object_0']=trimesh.Trimesh(Vw,Fw,process=False,visual=trimesh.visual.TextureVisuals(uv=np.tile(puv,(len(Vw),1)),material=paint))
    out[base+'_pocket__Object_0']=trimesh.Trimesh(Vp,Fp,process=False,visual=trimesh.visual.TextureVisuals(uv=np.zeros((len(Vp),2)),material=paint))
# thin slivers / hidden flanges left on the body along a moving part's seam float in the air once it opens:
# hand each one to the part it borders (closed look unchanged, open look clean)
from scipy.spatial import cKDTree
GROUPS={'tailgate':('tailgate',)}
for d_ in ('FL','FR','RL','RR'): GROUPS['door_'+d_]=('door_'+d_,'win_'+d_)
def _grp(g):
    ms=[v for k,v in out.items() if k.startswith(GROUPS[g]) and not any(t in k for t in ('_handle','_pocket','_hring','light'))]
    M=trimesh.util.concatenate(ms);P,_=trimesh.sample.sample_surface_even(M,150000);return M,cKDTree(np.r_[P,M.vertices])
GT={g:_grp(g) for g in GROUPS}
moved={}
for k in [k for k in out if k.startswith('body__')]:
    m=out[k];C=m.triangles_center;T=m.triangles
    e=np.linalg.norm(T[:,[1,2,0]]-T,axis=2);asp=e.max(1)**2/(2*m.area_faces+1e-12)
    D=np.stack([GT[g][1].query(C)[0] for g in GROUPS],1);near=D.argmin(1);dmin=D.min(1)
    take=(dmin<float(os.environ.get('DD','0.025')))&(asp>float(os.environ.get('DA','8')))
    tg=list(GROUPS).index('tailgate');tgM=GT['tailgate'][0]
    box=(C[:,2]<-1.06)&(C[:,1]>1.40)&(np.abs(C[:,0])<0.66);take|=box;near[box]=tg
    if os.environ.get('NOCLEAN'):take[:]=False
    for gi,g in enumerate(GROUPS):
        sel=take&(near==gi)
        if not sel.any():continue
        F=m.faces[sel];used=np.unique(F);rm=-np.ones(len(m.vertices),int);rm[used]=np.arange(len(used))
        piece=trimesh.Trimesh(m.vertices[used],rm[F],vertex_normals=m.vertex_normals[used],process=False,visual=trimesh.visual.TextureVisuals(uv=m.visual.uv[used],material=m.visual.material))
        dst=g+'__'+k.split('__')[1]
        out[dst]=trimesh.util.concatenate([out[dst],piece]) if dst in out else piece
        moved[dst]=moved.get(dst,0)+int(sel.sum())
    F=m.faces[~take];used=np.unique(F);rm=-np.ones(len(m.vertices),int);rm[used]=np.arange(len(used))
    out[k]=trimesh.Trimesh(m.vertices[used],rm[F],vertex_normals=m.vertex_normals[used],process=False,visual=trimesh.visual.TextureVisuals(uv=m.visual.uv[used],material=m.visual.material))
print('  seam pieces handed to parts:',moved)
import interior,sys
for trim in ('gray','green','black'):
    sc=trimesh.Scene()
    for k,v in out.items(): sc.add_geometry(v,node_name=k,geom_name=k)
    for k,v in interior.build(trim).items(): sc.add_geometry(v,node_name=k,geom_name=k)
    sc.export(f'cut_{trim}.glb')
from collections import Counter
print(Counter({k.split('__')[0]:len(v.faces) for k,v in out.items()}))
c=Counter()
for k,v in out.items(): c[k.split('__')[0]]+=len(v.faces)
print(dict(c))
for p in ('hood','tailgate'):
    Vs=np.vstack([v.vertices for k,v in out.items() if k.split('__')[0].startswith(p) and 'light' not in k])
    print(p,'z range %.3f..%.3f  y range %.3f..%.3f'%(Vs[:,2].min(),Vs[:,2].max(),Vs[:,1].min(),Vs[:,1].max()))
    if p=='hood': e=Vs[Vs[:,2]<Vs[:,2].min()+0.03]; print(' hood rear edge y %.3f z %.3f'%(e[:,1].max(),Vs[:,2].min()))
    else: e=Vs[Vs[:,1]>Vs[:,1].max()-0.03]; print(' tailgate top y %.3f z %.3f'%(Vs[:,1].max(),e[:,2].max()))
