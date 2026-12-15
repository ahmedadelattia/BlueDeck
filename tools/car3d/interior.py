import numpy as np, trimesh
from shapely.geometry import Polygon
from trimesh.visual.material import PBRMaterial
# Material slots; the app swaps colours per trim (black / gray / green).
TRIMS={
 'gray':  dict(seat='#c4c6c9',dash='#2a2b2f',dash_low='#c9cbcd',door='#c9cbcd',carpet='#2b2c30',console='#cfd1d2',accent='#8e9196'),
 'green': dict(seat='#c4c6c9',dash='#2f3a39',dash_low='#3a4644',door='#2f3a39',carpet='#262a2a',console='#cfd1d2',accent='#8e9196'),
 'black': dict(seat='#3e3f43',dash='#1c1d21',dash_low='#26272b',door='#2b2c30',carpet='#202226',console='#45464a',accent='#5a5b60'),
}
def mat(name,hexc,rough=0.8,emis=None):
    lin=lambda v: v/12.92 if v<=0.04045 else ((v+0.055)/1.055)**2.4  # glTF colours are linear
    c=[lin(int(hexc[i:i+2],16)/255) for i in (1,3,5)]+[1]
    return PBRMaterial(name=name,baseColorFactor=c,roughnessFactor=rough,metallicFactor=0.0,emissiveFactor=emis)
def prof(points,width,x0,r=0.03):
    """Extrude a side profile given as (z,y) points across x0..x0+width."""
    p=Polygon(points); p=p.buffer(-r).buffer(r)
    m=trimesh.creation.extrude_polygon(p,width)
    M=np.eye(4); M[:3,:3]=[[0,0,1],[0,1,0],[1,0,0]]; M[0,3]=x0
    m.apply_transform(M); m.invert(); return m
def rbox(ext,center,r=0.02):
    m=trimesh.creation.box(extents=ext); m.apply_translation(center); return m
def build(trim='gray'):
    T=TRIMS[trim]; parts={}
    def add(name,mesh,material):
        mesh.visual=trimesh.visual.TextureVisuals(material=material) if False else trimesh.visual.ColorVisuals()
        mesh.visual=trimesh.visual.texture.TextureVisuals(uv=np.zeros((len(mesh.vertices),2)),material=material)
        parts.setdefault(name,[]).append(mesh)
    seat=mat('Int_Seat',T['seat'],0.7); dash=mat('Int_Dash',T['dash'],0.6); low=mat('Int_DashLow',T['dash_low'],0.7)
    carpet=mat('Int_Carpet',T['carpet'],0.95); cons=mat('Int_Console',T['console'],0.6); acc=mat('Int_Accent',T['accent'],0.4)
    black=mat('Int_Black','#0d0e10',0.35); screen=mat('Int_Screen','#0b1a2a',0.2,emis=[0.10,0.22,0.38])
    for x in (0.12,-0.62):  # driver seat is +x (left in the US)
        add('int_seats',prof([(0.22,0.43),(0.78,0.46),(0.80,0.60),(0.26,0.58)],0.50,x,0.05),seat)
        add('int_seats',prof([(0.12,0.52),(0.30,0.55),(0.20,1.24),(0.02,1.22)],0.50,x,0.08),seat)
    add('int_seats',prof([(-0.98,0.42),(-0.45,0.44),(-0.44,0.58),(-0.95,0.56)],1.30,-0.65,0.05),seat)
    add('int_seats',prof([(-1.05,0.50),(-0.90,0.52),(-0.98,1.08),(-1.12,1.06)],1.30,-0.65,0.06),seat)
    for x in (-0.48,0.0,0.48):
        add('int_seats',prof([(-1.13,1.06),(-1.00,1.08),(-1.01,1.22),(-1.12,1.20)],0.26 if x else 0.22,x-(0.13 if x else 0.11),0.04),seat)
    add('int_dash',prof([(1.02,0.96),(1.08,1.04),(1.55,1.10),(1.55,0.86),(1.15,0.86)],1.56,-0.78,0.04),dash)
    add('int_dashlow',prof([(1.10,0.66),(1.15,0.88),(1.55,0.88),(1.55,0.62)],1.56,-0.78,0.03),low)
    # floating dual-screen bar (driver cluster + centre screen)
    bar=rbox((0.92,0.13,0.025),(0.16,1.12,1.06)); bar.apply_transform(trimesh.transformations.rotation_matrix(np.radians(-12),[1,0,0],[0.16,1.12,1.06]))
    add('int_screen_bezel',bar,black)
    for cx in (0.40,-0.06):
        s=rbox((0.40,0.10,0.004),(cx,1.12,1.047)); s.apply_transform(trimesh.transformations.rotation_matrix(np.radians(-12),[1,0,0],[0.16,1.12,1.06]))
        add('int_screens',s,screen)
    # two-spoke wheel
    wc=np.array([0.37,1.0,0.86]); R=trimesh.transformations.rotation_matrix(np.radians(-22),[1,0,0],wc)
    rim=trimesh.creation.torus(major_radius=0.17,minor_radius=0.017,major_sections=48,minor_sections=12); rim.apply_translation(wc); rim.apply_transform(R)
    hub=trimesh.creation.cylinder(radius=0.055,height=0.04); hub.apply_translation(wc); hub.apply_transform(R)
    sp=rbox((0.30,0.03,0.015),wc+[0,-0.02,0]); sp.apply_transform(R)
    col=trimesh.creation.cylinder(radius=0.03,height=0.25); col.apply_transform(trimesh.transformations.rotation_matrix(np.radians(90-22),[1,0,0])); col.apply_translation(wc+[0,0.03,0.13])
    for m in (rim,hub,sp,col): add('int_wheel',m,black)
    add('int_console',prof([(0.10,0.42),(0.75,0.44),(0.82,0.66),(0.15,0.70)],0.26,-0.13,0.04),cons)
    add('int_armrest',prof([(0.08,0.70),(0.42,0.71),(0.42,0.75),(0.10,0.75)],0.24,-0.12,0.015),acc)
    add('int_floor',rbox((1.56,0.04,2.25),(0,0.40,0.07)),carpet)
    add('int_floor',rbox((1.45,0.04,0.80),(0,0.62,-1.42)),carpet)
    return {k:trimesh.util.concatenate(v) for k,v in parts.items()}
