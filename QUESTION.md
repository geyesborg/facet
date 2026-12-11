# Iteration + root-cause explanation — 2026-12-10 19:35 CST

## Matthew's question: why do the buttons look like the splash screen?

Leading explanation, strongly supported but not yet proven (the new instrument proves or kills it in one run):

GL texture names in vanilla are small integers recycled constantly — vanilla's own allocation path deletes the old name before allocating, so a delete→reallocate→reuse cycle is normal. The splash phase ends with its textures deleted; the GUI sheets (logo/widgets/font) allocate afterwards and can land on the same numeric ids. The mirror layer keeps Vulkan-side content per GL name, so correctness depends on every delete/reallocate reaching the registry's invalidation seats. The codebase already documents one instance of this exact disease in TextureUtilMixin: panorama PNGs loaded before the backend existed had their announcements dropped while their deletes landed — "the reused name kept the splash logo's white fill and the panorama sampled white". The splash canvas is literally a white fill with dark text/logo fragments — visually identical to what the buttons render now.

Why manual resize cures it is the least certain part: resize doesn't reload textures in vanilla. Best candidates: (a) resize regenerates the framebuffer/descriptor chain, forcing mirror re-resolution that re-reads the correct filed content; (b) the cure is timing-coincidental — by resize time some late re-upload completed. The fold evidence will discriminate.

The one instrument gap that hid this until now: all previous probes sampled at ANNOUNCE time (when the upload arrives) — always correct — while the corruption lives at DRAW time, after the reuse churn. The new census fields close that gap.

## Iteration ready
`devin/1796941901-combined-menu-debug` @ `855eba10` — same combined branch, force-updated content, no cherry-picks.

## What to test
Stock instance, windowed, at the corrupt first-appearance menu (before any manual resize): collect `FACET_MENU_GROUP` lines for the widgets/logo textures.

## Verdict key (decisive)
- `filedFold` != `appliedFold` → ALIASING CONFIRMED: the mirror does not hold what the game uploaded; the fix is in the delete/realloc invalidation chain
- `filedFold` == `appliedFold` and mirrorWH correct (256x256 widgets etc.) → mirror content correct at draw time; the alias must be in the descriptor/image-view binding layer instead — next instrument targets that
- then one manual resize + grab the same lines again: if the folds agree post-resize but disagreed pre-resize, the cure mechanism is (a)-family and the fix seat is whatever resize triggers
