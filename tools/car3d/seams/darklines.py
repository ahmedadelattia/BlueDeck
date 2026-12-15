import cv2,numpy as np,sys
# dark thin-line response restricted to a band around the user's ink
for v in ['front_door','hood_side','hood_top','trunk_side','trunk_rear']:
    im=cv2.imread(v+'.png'); g=cv2.cvtColor(im,cv2.COLOR_BGR2GRAY).astype(np.float32)
    bh=np.zeros_like(g)
    for k in (7,11,15):
        K=cv2.getStructuringElement(cv2.MORPH_ELLIPSE,(k,k))
        bh=np.maximum(bh,cv2.morphologyEx(g,cv2.MORPH_BLACKHAT,K))
    m=cv2.imread('mask_'+v+'.png',0)>0
    band=cv2.dilate(m.astype(np.uint8),cv2.getStructuringElement(cv2.MORPH_ELLIPSE,(121,121)))>0
    r=np.clip(bh*4,0,255).astype(np.uint8)
    vis=cv2.cvtColor(r,cv2.COLOR_GRAY2BGR); vis[~band]//=4
    vis[m]=(0.5*vis[m]+[0,0,128]).astype(np.uint8)
    cv2.imwrite('dl_'+v+'.png',np.hstack([im,vis])[::2,::2])
