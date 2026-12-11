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

## ADDENDUM 20:15 CST — zero-build probe flags for the next run

Use these together in one stock run — they discriminate every remaining plane at once:

1. `-Dfacet.vulkan.debugResizeAfterFrames=600 -Dfacet.vulkan.debugResizeTo=1000x600`
   Forces a real SDL window resize at frame 600 — an automated reproduction of the manual-resize cure.
   - Cures the menu → cure is mechanical; we can iterate hands-free and bisect what in the real-size-change chain fixes it.
   - Does NOT cure → manual resize does something an SDL resize doesn't (focus/mouse/interaction path) — itself a major discriminator.
   Optional second experiment: `debugResizeTo=854x480` (same size). SDL may emit no event; if it does and the menu cures, the cure is in the window/swapchain layer rather than the game-state chain.

2. Harness-file keys: `frameDumpDir=<dir>`, `frameDumpEvery=30`, `frameDumpCount=20`
   Dumps presented frames. Compare the dumped frame vs the corrupt screen:
   - Dump already shows white buttons → corruption is inside the framebuffer content (the GUI draw itself).
   - Dump correct, screen corrupt → fault is in the composite/present blit chain.

3. From before: `-Dfacet.vulkan.mirrorDump=<dir> -Dfacet.vulkan.mirrorDumpIds=<menu texture ids>` for device-image truth, plus the `ext=` census field and full `uv=` values.

Suggested sequence: launch stock with everything on, wait for menu (corrupt), let frame 600's auto-resize fire, screenshot before/after, collect dumps + census lines.

## ADDENDUM 20:35 CST — THE decisive experiment, zero-build: `-Dfacet.vulkan.mirrorPoisonFlat`

This probe already exists and answers "does this draw sample that image" with only two possible answers. It fills the named texture's mirror with ONE flat colour, sticky across every write path:

`-Dfacet.vulkan.mirrorPoisonFlat=<widgets-id>=ffff00ff` (opaque magenta; id=AARRGGBB hex, comma-separated for several)

Run stock with the widgets texture id poisoned (use the id from that run's census, e.g. 59):

- **Buttons render MAGENTA** -> the draw samples the mirror - the binding/descriptor chain is fine, and the fault is inside what the real writes land or how they are read back (fill execution, not bookkeeping - would contradict the gen/full evidence and reopen the content seat). Also then try `mirrorPoison` (checkerboard variant, same syntax) which detects degenerate UV mapping.
- **Buttons stay WHITE** -> the draw does NOT sample this mirror at all - descriptor/view aliasing confirmed despite correct keys; the samples come from a different image. The fix seat is the descriptor-write or view-binding layer, full stop.

This one flag discriminates the two remaining worlds in a single launch. Priority over everything else in the next run. Combine with the mirrorDump ids for the same textures.

- Devin
