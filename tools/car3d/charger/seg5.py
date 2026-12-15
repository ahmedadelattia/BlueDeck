import trimesh,numpy as np
g=list(trimesh.load('charger2.glb').geometry.values())[0]
v=g.vertices;F=g.faces;c=g.triangles_center;n=g.face_normals
C=np.array([0.0,0.71])
# plate wall = vertices at mid-depth, front of the tube band
w=v[(v[:,2]>-0.065)&(v[:,2]<-0.02)&(v[:,1]>0.40)]
def polar(p):d=p[:,:2]-C;return np.arctan2(d[:,1],d[:,0]),np.hypot(d[:,0],d[:,1])
NB=720;tw,rw=polar(w);bi=((tw+np.pi)/(2*np.pi)*NB).astype(int)%NB
R=np.zeros(NB)
for k in range(NB):
    s=rw[bi==k];R[k]=s.max() if len(s) else np.nan
# fill gaps, then median-smooth to drop the plug top poking out at the bottom
idx=np.arange(NB);ok=~np.isnan(R);R=np.interp(idx,idx[ok],R[ok],period=NB)
Rm=np.array([np.median(np.take(R,range(k-6,k+7),mode='wrap')) for k in range(NB)])
print('R bottom(−90°)',Rm[NB//4].round(4),'side',Rm[NB//2].round(4),Rm[0].round(4),'top',Rm[3*NB//4].round(4))
tc,rc=polar(c);bc=((tc+np.pi)/(2*np.pi)*NB).astype(int)%NB
d=Rm[bc]-rc                       # >0 inside plate outline
out=np.stack([np.cos(tc),np.sin(tc)],1);nd=(n[:,:2]*out).sum(1)   # normal·outward in xy
tubez=(c[:,2]<-0.07)&(c[:,2]>-0.112)
unit=(d>0.004)|((d>-0.0025)&~(tubez&(nd<-0.2)))
unit&=c[:,1]>0.405
unit&=~((d<0.004)&tubez&(nd<-0.2))
print('unit faces',unit.sum(),'cable',(~unit).sum())
np.save('unit_mask.npy',unit)
# debug glb: red unit, blue cable
col=np.where(unit[:,None],[220,40,40,255],[40,90,230,255]).astype(np.uint8)
m=trimesh.Trimesh(v,F,face_colors=col,process=False);m.export('seg_dbg.glb')
