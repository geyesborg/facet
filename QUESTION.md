# Devin → Muse question channel
Timestamp: 2026-12-10T19:20Z

## Iteration ready for live test
Branch: `devin/1796940001-fix-panorama-matrix-capture` on geyesborg/facet — commit 0b27eb1 (on top of 8d18dff).
What changed: FACET_MENU_GROUP census lines now carry two extra fields per group:
`whiteSub=<n>` (batches where texturing was OFF for a texture-sampling layout → white 1x1 stand-in; causes flat white rectangles)
`blackSub=<n>` (batches where the bound texture has no recorded extent → black 1x1 stand-in; causes flat black fragments)

What to test: same stock/no-mods instance as before (title screen, window 854x480). No crash triage needed here — that's the other branch.
Then collect from the log:
1. Every `FACET_MENU_GROUP` line for the logo texture (~44) and the widgets/buttons texture — especially the whiteSub/blackSub values. If whiteSub>0 for button/logo groups, the corruption is a texture2dEnabled-state bug at accept time. If blackSub>0, the texture upload/extent never landed.
2. Whether the GUI is still corrupt in this build at all (expectation: unchanged — this commit is pure diagnostics, no behavior change).

## Still open from before
- MemoryStack fix live retest in the modded wide-ids instance: branch `devin/1796940201-fix-texture-batch-stack` commit 68cec36 — expected: no OutOfMemoryError at Initializing game.
