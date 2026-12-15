# 3D car pipeline

Builds `app/src/main/assets/car3d/car.glb`, the interactive Ioniq 5 used on Home, Status and Controls.

## Sources
- `source/`: "Hyundai Ioniq 5 lowpoly" by andikapratamaw on Sketchfab, CC BY 4.0. See `source/license.txt`.
- The detailed cabin, `app/src/main/assets/car3d/n_gray.glb`, comes from the Ioniq 5 N model by geyges on Sketchfab.
  It is under the Sketchfab Standard licence, which allows it inside a built app but not redistribution.
  The app falls back to the base model's simpler cabin if the file is missing.

## Steps
1. Run `python3 cut.py` in this folder. It writes `cut_gray.glb` (also `cut_green.glb` and `cut_black.glb`).
   - It cuts the doors, windows, tailgate, hood and flush handles from the traced seams in `seams/`.
   - It hands seam slivers to the bordering part, so open doors leave no ghosts.
   - Env knobs: `DD` is the distance in metres (default 0.025), `DA` is the aspect ratio (default 8), and `NOCLEAN=1` turns sliver hand-off off.
2. Copy `cut_gray.glb` to `app/src/main/assets/car3d/car.glb`.
3. Optional cabin: run `python3 interior.py <N model gltf> n_gray.glb <decimate ratio>`, then `recolor.py`. Copy the result to the assets folder.

## Checks (Playwright, Chromium with swiftshader)
- Serve this folder with `python3 -m http.server 8765 --bind 127.0.0.1` and put the three.js package under `node_modules/`.
- `checks/shot.js` renders `view.html`.
- `checks/embed_test.js`, `checks/app_test.js` and `checks/port_test.js` drive the page through its `window.car` API.
- `app_test.js` serves the packaged assets under the app's appassets URL and blocks every other host, so it proves the app's copy works offline.

The page itself is `app/src/main/assets/car3d/index.html`. The charge port is built in its JavaScript (`// charge port`) because the model has none.
- The check scripts expect the working layout used here: the page copied to `demo/index.html`, with the models one level up. Adjust the paths in `goto(...)` to suit yours.
