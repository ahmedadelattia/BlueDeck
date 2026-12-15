import trimesh,numpy as np,io,sys
from PIL import Image
src=list(trimesh.load('charger2.glb').geometry.values())[0]
unit=np.load('unit_mask.npy')
tex=src.visual.material.baseColorTexture.convert('RGB')
buf=io.BytesIO();tex.save(buf,'JPEG',quality=88);jt=Image.open(io.BytesIO(buf.getvalue()))
def sub(mask):
    f=src.faces[mask];u,inv=np.unique(f,return_inverse=True)
    return src.vertices[u],inv.reshape(-1,3),src.visual.uv[u]
v,f,uv=sub(unit)
mat=trimesh.visual.material.PBRMaterial(baseColorTexture=jt,roughnessFactor=0.45,metallicFactor=0.0)
top0=trimesh.Trimesh(v,f,visual=trimesh.visual.TextureVisuals(uv=uv,material=mat),process=False)
YC=0.408
top=trimesh.intersections.slice_mesh_plane(top0,plane_normal=[0,1,0],plane_origin=[0,YC,0])
top.visual.material=mat
sliv=trimesh.intersections.slice_mesh_plane(top0,plane_normal=[0,-1,0],plane_origin=[0,YC,0])
v2,f2,uv2=sub(~unit)
v2=np.r_[v2,sliv.vertices];f2=np.r_[f2,sliv.faces+len(uv2)];uv2=np.r_[uv2,sliv.visual.uv]
low=trimesh.Trimesh(v2,f2,visual=trimesh.visual.TextureVisuals(uv=uv2,material=mat),process=False)
sc=trimesh.Scene();sc.add_geometry(top,node_name='charger_top',geom_name='charger_top');sc.add_geometry(low,node_name='charger_low',geom_name='charger_low')
out=sys.argv[1];sc.export(out);import os
print(out,os.path.getsize(out)//1024,'KB','top',len(top.faces),'low',len(low.faces))
