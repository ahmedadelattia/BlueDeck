import numpy as np, cv2, pickle
from regions import *
R = {}
# front door: inside the outline drawn on the side view
R['front_door'] = region('front_door', seeds=[(0, 0.80, 0.60)])
# hood, side view: above the hood line; close the line up to the image top at the A-pillar end and forward at the nose
hs = mask('hood_side'); ys, xs = np.nonzero(hs)
right = unproj('hood_side', [[xs.max(), ys[xs.argmax()]]]); left = unproj('hood_side', [[xs.min(), ys[xs.argmin()]]])
zr, yr = float(right['z'][0]), float(right['y'][0]); zl, yl = float(left['z'][0]), float(left['y'][0])
R['hood_side'] = region('hood_side', seeds=[(0, 1.12, 1.95)],
    extra_lines=[[(0, yr, zr), (0, 2.0, zr)], [(0, yl, zl), (0, yl, 3.5)]])
# hood, top view: everything except the windshield pocket enclosed by the drawn rear edge
pocket = region('hood_top', seeds=[(0, 1.0, 1.25)])
R['hood_top'] = ~pocket
# tailgate, rear view: inside the outline; close the open top between the two upper stroke ends
tr = mask('trunk_rear'); ys, xs = np.nonzero(tr)
top_pts = []
for half in (xs < 1200, xs >= 1200):
    i = np.argmin(np.where(half, ys, 10**9)); top_pts.append(unproj('trunk_rear', [[xs[i], ys[i]]]))
(xa, ya), (xb, yb) = [(float(p['x'][0]), float(p['y'][0])) for p in top_pts]
R['trunk_rear'] = region('trunk_rear', seeds=[(0, 1.25, -2.0)],
    extra_lines=[[(xa, ya, -2), (xa, 2.2, -2)], [(xb, yb, -2), (xb, 2.2, -2)], [(xa, 2.2, -2), (xb, 2.2, -2)]])
# tailgate, side view: behind the drawn line; close it up at the roof end and down at the bottom end
ts = mask('trunk_side'); ys, xs = np.nonzero(ts)
top = unproj('trunk_side', [[xs[ys.argmin()], ys.min()]]); bot = unproj('trunk_side', [[xs[ys.argmax()], ys.max()]])
R['trunk_side'] = region('trunk_side', seeds=[(0, 1.3, -2.05)],
    extra_lines=[[(0, float(top['y'][0]), float(top['z'][0])), (0, 2.2, float(top['z'][0]))],
                 [(0, float(bot['y'][0]), float(bot['z'][0])), (0, -0.5, float(bot['z'][0]))]])
from scipy.ndimage import binary_fill_holes, label
def clean(r):
    r = binary_fill_holes(r)
    l, n = label(r); 
    if n > 1:
        sz = np.bincount(l.ravel()); sz[0] = 0; r = l == sz.argmax()
    return r
R = {k: clean(v) for k, v in R.items()}
R['hood_top'] = ~clean(~R['hood_top'])
for k in ('hood_top', 'trunk_rear'): R[k] = R[k] | R[k][:, ::-1]
pickle.dump(R, open(('regions' if MASK == 'mask' else MASK + 'regions') + '.pkl', 'wb'))
for k, r in R.items():
    o = cv2.imread(f'{k}.png'); ov = o.copy(); ov[r] = (0.5 * ov[r] + [0, 90, 0]).astype(np.uint8)
    ink = mask(k); ov[ink] = (0, 0, 255)
    cv2.imwrite(f'{MASK}reg_{k}.png', ov)
print({k: int(v.sum()) for k, v in R.items()})
