"""Snap the user's ink centreline onto modelled grooves where one runs within R px; keep the ink elsewhere.
Writes snap_<view>.png (thin connected line) and sn_<view>.png (debug overlay)."""
import numpy as np, cv2, pickle
from skimage.morphology import skeletonize
from scipy.spatial import cKDTree
from regions import mask, W, H, D
G = pickle.load(open(f'{D}/grooves.pkl', 'rb'))
R, SIG = 70, 45          # snap radius (px, ~1.8-3.5 cm by view), smoothing of the offset field along the stroke
P = {'hood_side': None, 'hood_top': (90, 150), 'trunk_rear': (70, 110), 'front_door': (70, 45), 'trunk_side': (70, 45)}
for view, g in G.items():
    ink = mask(view); sk = skeletonize(ink)
    if P[view] is None: g = dict(px=np.zeros((0, 2)))
    else: R, SIG = P[view]
    if view in ('hood_top', 'trunk_rear'): g = dict(px=np.r_[g['px'], np.c_[W - g['px'][:, 0], g['px'][:, 1]]])
    ys, xs = np.nonzero(sk); S = np.c_[xs, ys].astype(float)
    gp = g['px']
    off = np.zeros_like(S); has = np.zeros(len(S))
    if len(gp):
        d, i = cKDTree(gp).query(S, distance_upper_bound=R)
        ok = np.isfinite(d); off[ok] = gp[i[ok]] - S[ok]; has[ok] = 1
    # smooth offsets along the stroke (gaussian over nearby skeleton pixels); missing-groove pixels pull toward 0
    t = cKDTree(S); sm = np.zeros_like(S); cov = np.zeros(len(S))
    for k, nb in enumerate(t.query_ball_point(S, 2.5 * SIG)):
        w = np.exp(-np.sum((S[nb] - S[k]) ** 2, 1) / (2 * SIG ** 2))
        sm[k] = (w[:, None] * off[nb]).sum(0) / w.sum(); cov[k] = (w * has[nb]).sum() / w.sum()
    # only trust the snap where most of the neighbourhood found a groove
    sm = sm / np.maximum(cov, 1e-6)[:, None] * np.clip((cov - 0.3) / 0.3, 0, 1)[:, None]
    Q = S + sm
    out = np.zeros((H, W), np.uint8); idx = {(int(x), int(y)): k for k, (x, y) in enumerate(S)}
    for k, (x, y) in enumerate(S.astype(int)):
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                j = idx.get((x + dx, y + dy))
                if j is not None and j > k:
                    cv2.line(out, tuple(np.round(Q[k]).astype(int)), tuple(np.round(Q[j]).astype(int)), 255, 3)
    # extend each stroke end 90 px along its own direction so gaps the fat ink used to seal stay sealed
    nbc = cv2.filter2D(sk.astype(np.uint8), -1, np.ones((3, 3), np.float32)) * sk
    for k in np.where(nbc[S[:, 1].astype(int), S[:, 0].astype(int)] == 2)[0]:
        near = t.query_ball_point(S[k], 30); dvec = Q[k] - Q[near].mean(0)
        if np.linalg.norm(dvec) < 1e-3: continue
        e = Q[k] + 90 * dvec / np.linalg.norm(dvec)
        cv2.line(out, tuple(np.round(Q[k]).astype(int)), tuple(np.round(e).astype(int)), 255, 3)
    cv2.imwrite(f'{D}/snap_{view}.png', out)
    im = cv2.imread(f'{D}/{view}.png'); im = (im * 0.55 + 100).astype(np.uint8)
    im[ink] = (im[ink] * 0.6 + [0, 0, 100]).astype(np.uint8)
    for p in gp.astype(int): cv2.circle(im, tuple(p), 2, (255, 120, 0), -1)
    im[cv2.dilate(out, np.ones((3, 3), np.uint8)) > 0] = (0, 140, 0)
    cv2.imwrite(f'{D}/sn_{view}.png', im[::2, ::2])
    print(view, 'skeleton px', len(S), 'snapped frac %.2f' % (np.linalg.norm(sm, axis=1) > 3).mean())
