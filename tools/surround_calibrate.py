import numpy as np,sys,json
from PIL import Image
from scipy.ndimage import gaussian_filter,map_coordinates
from scipy.optimize import least_squares
A='/tmp/claude-0/s/833598746763/scratchpad/art360/'
PPM,TW,TH,TCX,TCY=68,632,720,315,352
def g(p):return np.asarray(Image.open(p).convert('L'),dtype=np.float64)
sets={s:{k:g(f'{A}{s}/{k}.jpg') for k in ['top','front','rear','left','right']} for s in ['garage','lot']}
import os
T=os.environ.get('TRANS','')
for s in sets:
    im=sets[s]['right']
    if 'v' in T:im=im[::-1]
    if 'h' in T:im=im[:,::-1]
    sets[s]['right']=im
init={'front':[0,0.62,2.30,0,22,0,262,480,356,0],'rear':[0,0.95,-2.35,180,28,0,262,480,356,0],
'left':[0.98,1.0,0.55,90,38,0,262,480,356,0],'right':[-0.88,1.05,0.58,-92,56,12,275,524,338,-0.04]}
import os
if os.path.exists('start.json'):
    for k,v in json.load(open('start.json')).items():init[k]=v
D=np.pi/180
def basis(yaw,pitch,roll):
    y,p,r=yaw*D,pitch*D,roll*D
    fw=np.array([np.sin(y)*np.cos(p),-np.sin(p),np.cos(y)*np.cos(p)])
    rt=np.array([-np.cos(y),0,np.sin(y)]);up=np.cross(rt,fw);up/=np.linalg.norm(up)
    rt2=rt*np.cos(r)+up*np.sin(r);up2=-rt*np.sin(r)+up*np.cos(r);return fw,rt2,up2
def project(P,q):
    cp=q[:3];fw,rt,up=basis(q[3],q[4],q[5]);d=P-cp;d/=np.linalg.norm(d,axis=1)[:,None]
    th=np.arccos(np.clip(d@fw,-1,1));ph=np.arctan2(d@up,d@rt);r=q[6]*(th+q[9]*th**3)
    return q[7]+np.cos(ph)*r,q[8]-np.sin(ph)*r,th
# floor points
xs=np.arange(-4.4,4.41,0.08);zs=np.arange(-5.0,5.01,0.08);X,Z=np.meshgrid(xs,zs);X=X.ravel();Z=Z.ravel()
inside=~((np.abs(X)<1.15)&(np.abs(Z)<2.6))&(np.hypot(X/4.2,Z/4.9)<1)
def sector(cam):
    if os.environ.get('SW') and cam=='right':cam='left'
    ax,az=np.abs(X),np.abs(Z);m=0.35
    if cam=='front':return (Z-2.3)>(ax-0.95)+m
    if cam=='rear':return (-Z-2.3)>(ax-0.95)+m
    if cam=='left':return (X>0.95)&((X-0.95)>(az-2.3)+m)
    return (X<-0.95)&((-X-0.95)>(az-2.3)+m)
U=TCX-X*PPM;V=TCY-Z*PPM
def run(cam,sigmas=(10,5,2.5)):
    sel=inside&sector(cam)&(U>0)&(U<TW-1)&(V>0)&(V<TH-1);P=np.stack([X[sel],np.zeros(sel.sum()),Z[sel]],1);u=U[sel];v=V[sel]
    q0=np.array(init[cam],float);scale=np.array([.15,.15,.15,6,6,4,25,25,25,.05])
    cur=q0.copy()
    for sg in sigmas:
        tops={s:gaussian_filter(sets[s]['top'],sg*0.5) for s in sets};cams={s:gaussian_filter(sets[s][cam],sg) for s in sets}
        def res(q):
            px,py,th=project(P,q);out=[]
            for s in sets:
                t=map_coordinates(tops[s],[v,u],order=1);c=map_coordinates(cams[s],[py,px],order=1,mode='nearest')
                ok=(th<1.55)&(((px-q[7])/440)**2+((py-q[8])/330)**2<1)&(t>10)&(c>4)
                if ok.sum()<200:out.append(np.full(len(t),3.0));continue
                a=(t-t[ok].mean())/(t[ok].std()+1e-6);b=(c-c[ok].mean())/(c[ok].std()+1e-6)
                out.append(np.where(ok,a-b,0)*np.sqrt(len(t)/ok.sum()))
            out.append(0.3*(q-q0)/scale*0.1)
            return np.concatenate(out)
        lo=q0-scale*3;hi=q0+scale*3;lo[9]=-.3;hi[9]=.3;lo[4]=max(lo[4],-5);hi[4]=min(hi[4],85)
        r=least_squares(res,cur,bounds=(lo,hi),x_scale=scale,max_nfev=60);cur=r.x
        print(cam,'sigma',sg,'cost',r.cost,flush=True)
    return cur,res(q0)[:-10].std(),res(cur)[:-10].std()
out={}
for cam in sys.argv[1:] or ['front','rear','left','right']:
    q,a,b=run(cam);out[cam]=list(map(float,q));print(cam,np.round(q,3),'rms before',round(a,3),'after',round(b,3),flush=True)
json.dump(out,open(T+'cal_out_'+('_'.join(sys.argv[1:]) or 'all')+'.json','w'))
