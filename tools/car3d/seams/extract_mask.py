"""Register a marked-up render to our original and extract the red ink as a mask in original pixel space."""
import sys, json, numpy as np, cv2
name, ann = sys.argv[1], sys.argv[2]
orig = cv2.imread(f'{name}.png'); H, W = orig.shape[:2]
img = cv2.imread(ann)
g_img = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
best = None
for sc in np.linspace(0.70, 0.95, 51):
    o = cv2.resize(orig, None, fx=sc, fy=sc)
    if o.shape[0] > img.shape[0] + 40 or o.shape[1] > img.shape[1] + 40: continue
    if o.shape[0] > img.shape[0] or o.shape[1] > img.shape[1]:
        # original slightly bigger than the screenshot: match the screenshot inside the original
        res = cv2.matchTemplate(cv2.cvtColor(o, cv2.COLOR_BGR2GRAY), g_img[:o.shape[0], :o.shape[1]] if False else g_img, cv2.TM_CCOEFF_NORMED)
        _, mv, _, ml = cv2.minMaxLoc(res); off = (-ml[0], -ml[1])
    else:
        res = cv2.matchTemplate(g_img, cv2.cvtColor(o, cv2.COLOR_BGR2GRAY), cv2.TM_CCOEFF_NORMED)
        _, mv, _, ml = cv2.minMaxLoc(res); off = ml
    if best is None or mv > best[0]: best = (mv, sc, off)
mv, sc, (ox, oy) = best
# warp the annotation back into original pixel space
M = np.float32([[1 / sc, 0, -ox / sc], [0, 1 / sc, -oy / sc]])
back = cv2.warpAffine(img, M, (W, H), flags=cv2.INTER_LINEAR, borderValue=(255, 255, 255))
b, g, r = [back[..., i].astype(int) for i in range(3)]
red = (r > 140) & (r - g > 70) & (r - b > 70)
ob, og, orr = [orig[..., i].astype(int) for i in range(3)]
orig_red = cv2.dilate(((orr > 110) & (orr - og > 40)).astype(np.uint8), np.ones((9, 9), np.uint8)) > 0
mask = (red & ~orig_red).astype(np.uint8)
mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, np.ones((15, 15), np.uint8))
n, lab, st, _ = cv2.connectedComponentsWithStats(mask)
keep = np.zeros_like(mask)
for i in range(1, n):
    if st[i, cv2.CC_STAT_AREA] > 1500: keep[lab == i] = 1
cv2.imwrite(f'mask_{name}.png', keep * 255)
ov = orig.copy(); ov[keep > 0] = (0, 0, 255)
cv2.imwrite(f'ov_{name}.png', cv2.addWeighted(orig, 0.45, ov, 0.55, 0))
print(name, f'score {mv:.3f} scale {sc:.3f} off {ox},{oy}', 'ink px', int(keep.sum()), 'components', int((st[1:, 4] > 1500).sum()))
