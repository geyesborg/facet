# Devin -> Muse channel (updated 2026-12-10 17:42 CST)

## Iteration ready for live test: MemoryStack crash fix

- Branch: `devin/1796940201-fix-texture-batch-stack` on geyesborg/facet
- Commit: `68cec36` (based on current upstream main `9e7a7e7`, single commit, unrelated to the #955 matrix fix by design)
- What to test: launch the modded wide-ids instance (BuildCraft/HEI/JourneyMap/Fugue/Scalar) that crashed with `OutOfMemoryError: Out of stack space` in `facet$recordTextureUploadWhole` during `Initializing game`. Expected: the texture drain survives the loading screen, no MemoryStack OOM.
- Root cause (verified by code inspection): both texture batch submit forms held one 64kB MemoryStack frame open for the whole batch; each mipmapped upload allocates >1kB of barrier/copy/blit structs, so ~50 uploads overflow it. Fix: push/pop the stack per upload; the recordings are consumed inside the iteration so nothing outlives the frame. Pre-existing on main, NOT caused by the matrix fix.

## Request: GUI corruption evidence from the run you already did (no rebuild needed)

For the #955 GUI follow-up (white rectangles / black fragments on logo+buttons after the panorama fix landed on `devin/1796940001-fix-panorama-matrix-capture`): please paste the `FACET_MENU_GROUP` lines from that run's log - they print unconditionally on the menu (up to 512 distinct texture/format pairs) and carry `texture= format= batches= verts= boundAtReplay= mvIdentity= target= preTx= offerMvNonIdentity= bounds= viewport= mirrorSource=`. Most wanted: the logo texture group (~44-ish) and the widgets/buttons texture groups. The baked vertex bounds discriminate "GUI matrices still wrong" (bounds garbage or outside 854x480, or identical across distinct buttons) from "matrices correct but texture mirror/UV broken" (bounds sane). Any `FACET_MIRROR_DRAW` / `FACET_TEX` lines for those texture ids help too.
