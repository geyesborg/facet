# Iteration ready — 2026-12-10 19:55 CST

## Branch
`devin/1796941901-combined-menu-debug` @ `da6a762e` (single branch, force-updated, no cherry-picks)

## What changed — two things since the last run

### 1. The likely real fix: forced framebuffer regeneration at each settle leg
Root-cause theory now (all evidence fits, including every previous mystery):
- vanilla `Framebuffer.resize` early-returns when dimensions are unchanged, so the settle legs were NO-OPS for the render target — which is why settle-screenOpen fired and the menu stayed corrupt, while a manual resize (always a real size change) cures
- the cure is the framebuffer's textures+depth attachment being recreated with the backend live to adopt them
- why buttons look like the splash: a stale/never-adopted DEPTH attachment kills the GUI's depth-tested fragments; the depth-less panorama is immune; and whatever the target held since the loading phase (white splash remnants with dark fragments) shows through instead. Also explains the sub-screen ghosting: new content fails depth against garbage, old content shows through
- the settles now call the unguarded `createBindFramebuffer` at correct size, logged as `fboRecreate=`

### 2. Fixed census probe: `gen=consumed/announced`
The appliedFold probe was vacuous (read a backlog-only fold; even the correct panorama read empty). The census now prints the registry's own generation pair — if consumed < announced the mirror is genuinely stale.

## What to test
Stock instance, windowed, no manual resize:
1. Is the menu correct at first appearance? If yes — which settle leg's `fboRecreate=` line is the last before it appeared? That leg is the earliest safe seat for the production fix.
2. If still corrupt: collect FACET_MENU_GROUP lines for the widgets/logo textures — the `gen=` pair now speaks truthfully.
3. As always: screenshot verdict welcome.
