"""Turn the hand-drawn seam masks into part regions per orthographic view, plus projection helpers."""
import json, numpy as np, cv2, os
D = os.path.dirname(os.path.abspath(__file__))
V = json.load(open(f'{D}/views.json'))
W, H = 2400, 1400
def proj(view, P):
    """world points (n,3) -> pixel (n,2) in that view"""
    v = V[view]; oh = v['oh']; hw = oh * W / H; P = np.atleast_2d(P)
    if v['el'] >= 89: a, b = -(P[:, 0] - v['tx']), P[:, 2] - v['tz']
    elif v['az'] == 90: a, b = -(P[:, 2] - v['tz']), P[:, 1] - v['ty']
    elif v['az'] == 180: a, b = -(P[:, 0] - v['tx']), P[:, 1] - v['ty']
    u, w = a / hw, b / oh
    return np.c_[(u + 1) / 2 * W, (1 - w) / 2 * H]
def unproj(view, px):
    v = V[view]; oh = v['oh']; hw = oh * W / H; px = np.atleast_2d(px).astype(float)
    a = (px[:, 0] / W * 2 - 1) * hw; b = (1 - px[:, 1] / H * 2) * oh
    if v['el'] >= 89: return dict(x=v['tx'] - a, z=v['tz'] + b)
    if v['az'] == 90: return dict(z=v['tz'] - a, y=v['ty'] + b)
    if v['az'] == 180: return dict(x=v['tx'] - a, y=v['ty'] + b)
MASK = os.environ.get('SEAMMASK', 'mask')
DIL = 45 if MASK == 'mask' else 5
def mask(view): return cv2.imread(f'{D}/{MASK}_{view}.png', 0) > 0
def region(view, seeds, extra_lines=(), dil=None):
    """flood-fill from seed world points with the ink (+ extra closing lines in world coords) as walls;
    returns a boolean pixel map where the ink itself is split down its middle between inside and outside."""
    dil = DIL if dil is None else dil
    ink = mask(view).astype(np.uint8)
    for line in extra_lines:
        pts = proj(view, np.array(line)).astype(np.int32)
        cv2.polylines(ink, [pts], False, 1, thickness=30)
    wall = cv2.dilate(ink, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * dil + 1, 2 * dil + 1)))
    free = (wall == 0).astype(np.uint8)
    fill = np.zeros((H + 2, W + 2), np.uint8); inside = np.zeros((H, W), bool)
    for s in seeds:
        px = proj(view, np.array([s]))[0].astype(int)
        assert free[px[1], px[0]], f'seed {s} lands on a wall in {view}'
        f = free.copy() * 255
        cv2.floodFill(f, None, (int(px[0]), int(px[1])), 128)
        inside |= f == 128
    outside = (free > 0) & ~inside
    dI = cv2.distanceTransform((~inside).astype(np.uint8), cv2.DIST_L2, 5)
    dO = cv2.distanceTransform((~outside).astype(np.uint8), cv2.DIST_L2, 5)
    return inside | ((wall > 0) & (dI < dO))
def lookup(view, R, P):
    px = proj(view, P); ix = np.clip(px[:, 0].astype(int), 0, W - 1); iy = np.clip(px[:, 1].astype(int), 0, H - 1)
    inb = (px[:, 0] >= 0) & (px[:, 0] < W) & (px[:, 1] >= 0) & (px[:, 1] < H)
    return R[iy, ix] & inb, inb
def boundary_segments(view, R, eps=7):
    """region outline -> simplified polylines in pixel space"""
    cs, _ = cv2.findContours(R.astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    out = []
    for c in cs:
        a = cv2.approxPolyDP(c, eps, True)[:, 0, :]
        out.append(a)
    return out
