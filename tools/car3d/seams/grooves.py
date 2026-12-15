"""Find modelled shut-line grooves (thin faces seen edge-on) near the user's ink, per view."""
import sys, numpy as np, trimesh, cv2, pickle
sys.path.insert(0, __file__.rsplit('/',1)[0])
from regions import proj, mask, V, W, H, D
s = trimesh.load(f'{D}/../sf/scene.gltf', force='scene')
meshes = []
for name, g in s.graph.to_flattened().items():
    gn = g.get('geometry')
    if gn in ('Object_0', 'Object_1'):
        m = s.geometry[gn].copy(); m.apply_transform(s.graph.get(name)[0]); meshes.append((gn, m))
VIEWDIR = {'side': np.array([1.,0,0]), 'top': np.array([0,1.,0]), 'rear': np.array([0,0,1.])}
def kind(v):
    v = V[v]; return 'top' if v['el'] >= 89 else ('side' if v['az'] == 90 else 'rear')
out = {}
for view in V:
    if view == 'rear_door': continue
    ink = mask(view).astype(np.uint8)
    band = cv2.dilate(ink, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (141, 141))) > 0
    vd = VIEWDIR[kind(view)]; pts = []
    for gn, m in meshes:
        n = m.face_normals; c = m.triangles_center
        # side views only see the near (x>0) side; top/rear see both halves
        if kind(view) == 'side': sel = c[:, 0] > 0.3
        elif kind(view) == 'top': sel = c[:, 1] > 0.7
        else: sel = c[:, 2] < -1.2
        edge = np.abs(n @ vd) < 0.25
        # thin: shortest edge-on extent small -> grooves; use triangle area / longest edge
        e = np.linalg.norm(m.triangles - np.roll(m.triangles, 1, axis=1), axis=2)
        thin = (2 * m.area_faces / e.max(1)) < 0.02
        idx = np.where(sel & edge & thin)[0]
        for i in idx:
            T = m.triangles[i]
            # sample along the triangle's longest edge
            for t in np.linspace(0, 1, 6): pts.append((T[0]*(1-t)+T[1]*t + T[2]*0)*1 if False else (T[0]*(1-t)/2+T[1]*(1-t)/2+T[2]*t))
    P = np.array(pts); px = proj(view, P)
    ok = (px[:,0]>=0)&(px[:,0]<W)&(px[:,1]>=0)&(px[:,1]<H)
    P, px = P[ok], px[ok]; inb = band[px[:,1].astype(int), px[:,0].astype(int)]
    out[view] = dict(P=P[inb], px=px[inb])
    im = cv2.imread(f'{D}/{view}.png'); im = (im*0.55+100).astype(np.uint8)
    im[ink>0] = (im[ink>0]*0.5 + [0,0,120]).astype(np.uint8)
    for p in px[~inb].astype(int): cv2.circle(im, tuple(p), 2, (160,160,160), -1)
    for p in px[inb].astype(int): cv2.circle(im, tuple(p), 3, (255,90,0), -1)
    cv2.imwrite(f'{D}/gv_{view}.png', im[::2, ::2]); print(view, len(P), inb.sum())
pickle.dump(out, open(f'{D}/grooves.pkl', 'wb'))
