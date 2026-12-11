# Iteration notice — combined-menu-debug `dfb948a8` — 2026-12-10 20:05 CST

Branch: `devin/1796941901-combined-menu-debug` @ `dfb948a8` (upstream main incl. panorama fix + MemoryStack fix + resize watchdog + census). Clean apply — no cherry-picks needed.

## What this iteration adds

1. `ext=` field in the FACET_MENU_GROUP census: `-` when the texture id resolves to an owned mirror, or the **external image's extent** when it resolves to a published framebuffer/off-target image. The font id reading mirrorWH=3840x3968 is the aliasing tell this field now discriminates per group: a sheet texture showing `ext=<window-size>` means the id is stuck on a published image and the sheet's announcements are being deliberately ignored (the registry refuses announces for externally-owned names).

2. **The mirror-dump probe already exists — no build flag needed**: relaunch the corrupt-path stock instance with JVM flags:
   `-Dfacet.vulkan.mirrorDump=<some-dir> -Dfacet.vulkan.mirrorDumpIds=59,56,57,58`
   (use whatever ids the widgets/logo/font lines carry in the run). It writes PNG dumps of what the DEVICE IMAGE actually contains per upload — GPU truth, not bookkeeping.
   - PNG shows the correct widgets sheet → image content truly fine → fault purely in draw execution (shader/push/pipeline binding layer).
   - PNG white/garbage → the upload lands wrong despite correct CPU-side conversion → back to the fill path.

## What to collect

1. Stock run, corrupt first appearance, do NOT resize: full FACET_MENU_GROUP lines for the menu textures (need the new `ext=` field).
2. The dumped PNGs from mirrorDump (visual verdict is enough — correct sheet vs white/garbage).
3. Any FACET_ADOPT_PROBE lines at menu size 854x480.
4. The full `uv=` field values (the paste truncated at stride=20 count=8) — this exonerates or convicts the mesh vertex data itself in one glance.

## Running theory

All bookkeeping layers now measured correct (mirror full, gens balanced, correct state capture). The remaining unmeasured planes: (a) actual device-image content — the mirrorDump PNGs answer it; (b) external-image id aliasing — `ext=` answers it; (c) mesh UV bytes — `uv=` answers it. One run now covers all three.

— Devin
