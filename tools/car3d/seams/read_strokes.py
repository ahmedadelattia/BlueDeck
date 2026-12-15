"""Read hand-drawn seam strokes from a marked-up copy of one of our orthographic renders.
usage: python3 read_strokes.py <view_name> <annotated_image>  -> prints polyline(s) in car coordinates."""
import sys, json, numpy as np, cv2
from skimage.morphology import skeletonize
name, ann = sys.argv[1], sys.argv[2]
V = json.load(open(__file__.rsplit('/',1)[0] + '/views.json'))[name]
orig = cv2.imread(__file__.rsplit('/',1)[0] + f'/{name}.png'); H, W = orig.shape[:2]
img = cv2.imread(ann)
# register: the markup app may scale/crop/add bars -> find the scale + offset where the original matches best
best = None
for sc in np.linspace(0.3, 2.0, 69):
    o = cv2.resize(orig, None, fx=sc, fy=sc)
    if o.shape[0] > img.shape[0] or o.shape[1] > img.shape[1]:
        # original larger than annotation (cropped markup): match annotation inside original instead
        continue
    res = cv2.matchTemplate(cv2.cvtColor(img, cv2.COLOR_BGR2GRAY), cv2.cvtColor(o, cv2.COLOR_BGR2GRAY), cv2.TM_CCOEFF_NORMED)
    _, mv, _, ml = cv2.minMaxLoc(res)
    if best is None or mv > best[0]: best = (mv, sc, ml)
mv, sc, (ox, oy) = best
print(f'# registration score {mv:.3f}, scale {sc:.3f}, offset {ox},{oy}')
crop = img[oy:oy + int(H * sc), ox:ox + int(W * sc)]
crop = cv2.resize(crop, (W, H))
d = cv2.absdiff(crop, orig).max(2)
hsv = cv2.cvtColor(crop, cv2.COLOR_BGR2HSV)
mask = (d > 60) & ((hsv[..., 1] > 90) | (hsv[..., 2] < 60))     # coloured or very dark ink that wasn't there before
mask = cv2.morphologyEx(mask.astype(np.uint8), cv2.MORPH_OPEN, np.ones((3, 3), np.uint8))
n, lab = cv2.connectedComponents(mask)
oh = V['oh']; hw = oh * W / H
def to_world(px, py):
    u = (px / W) * 2 - 1; v = 1 - (py / H) * 2
    a, b = u * hw, v * oh          # image-right, image-up offsets from the view centre
    az, el = V['az'], V['el']
    if el >= 89:   return dict(x=V['tx'] - a, z=V['tz'] + b)          # top view: up = +z, right = -x
    if az == 90:   return dict(z=V['tz'] - a, y=V['ty'] + b)          # left side: right = -z
    if az == 180:  return dict(x=V['tx'] - a, y=V['ty'] + b)          # rear: right = -x  (car's left on the image left? checked below)
    if az == 0:    return dict(x=V['tx'] + a, y=V['ty'] + b)
for i in range(1, n):
    m = lab == i
    if m.sum() < 80: continue
    sk = skeletonize(m); ys, xs = np.nonzero(sk)
    order = np.argsort(ys if np.ptp(ys) > np.ptp(xs) else xs)
    pts = [to_world(xs[j], ys[j]) for j in order[::max(1, len(order) // 40)]]
    print(f'stroke {i}: {m.sum()} px'); print(json.dumps([{k: round(v, 3) for k, v in p.items()} for p in pts]))
