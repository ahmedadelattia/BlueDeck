import sys, numpy as np, trimesh, fast_simplification as fs
src, out, ratio = sys.argv[1], sys.argv[2], float(sys.argv[3])
scene = trimesh.load(src)
meshes = scene.dump(concatenate=False) if hasattr(scene,'dump') else [scene]
SEAT = {'SmoothLeather_0','SmoothLeather_1','LeatherPerforated','Leather_0','NLineSeatFabric',
        'Black_Fabric','grey_Fabric','Blue_0'}
PLASTIC = {'BlackPlasticInterior_1','BlackPlasticInterior_2','BlackPlasticGlossyInterior','interior_fourth',
           'dash_black_cloth','speaker_panel_dash','ClearCoatPaintStandard_BLACK_1','Material_237','black',
           'Darkgrey_1','BlackPlasticExterior_2','LightGrey_1','LightGrey_2','Carpet','dash_behind_screen','Material_233'}
COL = dict(seat='#aeb0b3', stitch='#8e9196', belt='#3a3b3f', buckle='#a8322c', carpet='#2b2c30',
           trunk='#2f3034', door='#c9cbcd', doorlow='#2f3034', head='#d0d1d2', dash='#2a2b2f',
           chrome='#9a9ca0', seal='#111214', screen='#0b0c0e', glass='#9aa0a8')
# rear seatback position: leather faces furthest back
lz=[]
for m in meshes:
    if m.visual.material.name in SEAT: lz.append(m.triangles_center[:,2].min())
ZT = -1.12   # behind the rear seatback = cargo area
print('trunk z <', round(ZT,3))
def bucket(name, c, n):
    x,y,z = c; ax=abs(x)
    if y > 1.40: return None            # headliner / roof frame: glass roof car
    if ax > 0.72 and -1.5 < z < -0.85 and y > 0.6 and name not in SEAT: return None   # N's rear door aperture trim: our door opening ends further back
    if name in SEAT and (y > 1.30 or (y > 1.18 and n[1] < -0.6)): return None   # headliner fabric
    if name in ('Red_1','Red_2'): return 'buckle'
    if name=='white_thread': return 'stitch'
    if name=='BlackSeatBelt': return 'belt'
    if name.startswith(('Chrome','DullChrome','Mirror')): return 'chrome'
    if name=='DoorSeal_0': return 'seal'
    if name in ('display01a','BlackPlasticGlassLikeInterior'): return 'screen'
    if name in ('Glass_headlights','clearglass'): return None   # our shell has its own glass
    if name=='grey_Fabric' and y > 1.2: return None   # headliner fabric
    if name in SEAT:
        return 'trunk' if (z < -0.9 and n[2] < -0.3 and y < 1.22) else 'seat'
    # plastics / everything else: by position
    if z < ZT: return 'trunk'
    if name=='Carpet' or y < 0.45: return 'carpet'
    if y > 1.40: return None            # headliner: glass roof car, drop it
    if ax > 0.45 and y > 1.12: return 'door'   # pillar trim, light in the gray trim
    if ax > 0.60:                       # door cards and pillar trim
        return 'door' if y > 0.78 else 'doorlow'
    return 'dash'
groups = {}
for m in meshes:
    name = m.visual.material.name or ''
    C, N = m.triangles_center, m.face_normals
    for i,(c,n) in enumerate(zip(C,N)):
        b=bucket(name,c,n)
        if b: groups.setdefault(b, []).append(m.vertices[m.faces[i]])
def lin(h):
    v=np.array([int(h[i:i+2],16)/255 for i in (1,3,5)])
    return np.where(v<=0.04045, v/12.92, ((v+0.055)/1.055)**2.4)
built=[]
for k,tris in groups.items():
    tris=np.array(tris); V=tris.reshape(-1,3); F=np.arange(len(V)).reshape(-1,3)
    mesh=trimesh.Trimesh(V,F,process=True); mesh.merge_vertices()
    rk = {'seat':0.36,'dash':0.12}.get(k, ratio)
    if len(mesh.faces) > 2000:
        v2,f2 = fs.simplify(mesh.vertices.astype(np.float32), mesh.faces.astype(np.int32), target_reduction=1-rk)
        mesh = trimesh.Trimesh(v2,f2,process=True)
    # hard edges above 35deg: stops big flat panels from getting smeared diagonal shading
    mesh = trimesh.graph.smooth_shade(mesh, angle=np.radians(60 if k=='seat' else 35))
    built.append((k,mesh))
# --- bake ambient occlusion into vertex colours (COLOR_0 multiplies baseColor) ---
allm = trimesh.util.concatenate([m for _,m in built])
ray = trimesh.ray.ray_pyembree.RayMeshIntersector(allm)
rng = np.random.default_rng(1); NR=32; MAXD=0.22
u=rng.random((NR,2)); r=np.sqrt(u[:,0]); th=2*np.pi*u[:,1]
H=np.stack([r*np.cos(th), r*np.sin(th), np.sqrt(1-u[:,0])],1)   # cosine-weighted hemisphere
def ao(mesh):
    V=mesh.vertices; N=mesh.vertex_normals; out=np.ones(len(V))
    a=np.where(np.abs(N[:,0:1])<0.9, [[1,0,0]], [[0,1,0]])
    N=np.nan_to_num(N); T=np.cross(N,a); T/=np.maximum(np.linalg.norm(T,axis=1,keepdims=True),1e-9); B=np.cross(N,T)
    for s0 in range(0,len(V),4000):
        sl=slice(s0,s0+4000); n=len(V[sl])
        D=(H[None,:,0:1]*T[sl,None]+H[None,:,1:2]*B[sl,None]+H[None,:,2:3]*N[sl,None]).reshape(-1,3)
        O=np.repeat(V[sl]+N[sl]*0.004, NR, 0)
        loc,ri,_=ray.intersects_location(O,D,multiple_hits=False)
        occ=np.zeros(len(O)); d=np.linalg.norm(loc-O[ri],axis=1)
        occ[ri]=np.clip(1-d/MAXD,0,1)
        out[sl]=(1-occ.reshape(n,NR).mean(1))**1.6
    return out
out_scene = trimesh.Scene(); total=0
for k,mesh in built:
    c=lin(COL[k])
    rough = 0.35 if k in ('chrome','screen') else (0.6 if k=='seat' else 0.8)
    mat=trimesh.visual.material.PBRMaterial(name='n_'+k, baseColorFactor=[*c,1.0],
        metallicFactor=0.6 if k=='chrome' else 0.0, roughnessFactor=rough, doubleSided=True)
    a=ao(mesh)
    col=np.c_[np.repeat((a*255).clip(0,255)[:,None],3,1), np.full(len(a),255)].astype(np.uint8)
    mesh.visual=trimesh.visual.TextureVisuals(material=mat)
    mesh.visual.vertex_attributes['color']=col
    out_scene.add_geometry(mesh, node_name='int_n_'+k, geom_name='int_n_'+k)
    total+=len(mesh.faces); print(k, len(mesh.faces), 'ao mean', round(a.mean(),2))
out_scene.export(out); print('total faces', total)
