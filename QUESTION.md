# TWO iterations ready for live test — 2026-12-10 18:55 CST

## 1. Resize-state fix (the priority — hypothesis fix Matthew asked for)
Branch: `devin/1796941601-fix-startup-resize-state` @ `0f2de27` (based on clean upstream main, single commit, forge-module only)

What it does: every game loop, compares `Display.getWidth()/getHeight()` (the same shim vanilla uses) against `mc.displayWidth/displayHeight`; on divergence applies `mc.resize(w,h)` — the resize-equivalent state init. Theory: at startup the compositor/window-manager hands the window a different size than requested (documented precedent: FTB launch sat at requested 854x480 for 32s while really 626x1018), no resize event ever fires because the loader's tracking starts with the stored size already matching, so scaled resolution/ortho/click mapping/framebuffer stay stale until a manual resize — matching your screenshot evidence exactly.

Test: stock instance, launch windowed, do NOT resize manually. Verdict key:
- menu correct immediately at first appearance → theory confirmed, fix works
- look for `[Facet] FACET_RESIZE_WATCHDOG apply=` lines in the log — if present with `gameBelieved=` differing from `apply=`, the divergence was real
- if the menu is still corrupt AND no WATCHDOG lines appear → sizes never diverge, theory refuted, the corruption is not resize-init state (then the census evidence below matters most)
- also verify clicks work without manual resize, and check Options/Select World sub-screens for the dirt background
- UPDATE: branch is now at `0f2de27` (two commits). A second commit adds a one-time settle re-application at the 60th loop: covers the case where sizes never diverge but the startup resize ran before the backend existed, so the framebuffer adoption landed on nothing. Attribution: `apply=` lines -> divergence leg cured it; only the `settle apply=` line -> the re-adoption cured it.

## 2. Census instrument (still valuable regardless — combine or separate)
Branch: `devin/1796941101-menu-substitution-census` @ `018d0c0`
Prints projDiag/uv/alphaFunc/alphaRef per menu group. If fix #1 doesn't cure it, these lines discriminate the remaining seats. Combine both + stack fix in one build if convenient: all three are orthogonal (forge mixin / vulkan census / vulkan stack fix `devin/1796940201-fix-texture-batch-stack` `68cec36`).

Reminder: no cherry-pick of devin/1796940001 — panorama fix is upstreamed.
