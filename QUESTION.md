# Combined iteration ready — 2026-12-10 19:20 CST

## USE THIS SINGLE BRANCH — no cherry-picking needed
`devin/1796941901-combined-menu-debug` @ `893a8d8`

Contents (all orthogonal, applied clean): upstream main (incl. Souta's panorama fix) + MemoryStack fix + resize watchdog (3 commits, incl. the new keyed settles) + census instrument (projDiag/uv/alphaFunc/alphaRef/blend/color/texMat/mirror-pixels).

## What changed since the last live test
The settle re-applications are now keyed to readiness instead of a fixed loop count:
- `settle-loop60` — the leg that returned the dirt background (retained)
- `settle-screenOpen` — fires when the first screen (menu) opens; re-runs the vanilla resize chain when the backend, present chain and screen layout all exist — this is what a manual resize at the menu does, including `currentScreen.onResize` re-laying out the buttons (the click fix)
- `settle-followUp` — 120 loops after screenOpen, covers the backend's lazy init finishing behind loading's end
- divergence `apply=` watchdog unchanged

## What to test (stock instance, windowed, do NOT resize manually)
1. Is the menu correct at first appearance — logo, buttons, clicks?
2. Collect all `FACET_RESIZE_WATCHDOG` lines — which legs fired
3. If still corrupt: which leg was the last to fire before you looked, and does a manual resize still cure it? Then grab `FACET_MENU_GROUP` lines for textures 44/47 (now carrying projDiag/uv/alphaFunc/alphaRef) pre- and post-resize — the diff between those two captures is exactly what manual resize changes, which names the missing re-application.

## Verdict key
- menu correct at first paint, settle-screenOpen in log → done, proceed to cleanup/upstreaming
- menu correct only after settle-followUp → the backend lazy init is the seat, one more targeted iteration
- still corrupt despite all settles → the corruption is NOT in what vanilla resize re-applies; the census diff pre/post-manual-resize names the real seat
