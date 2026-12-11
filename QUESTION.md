# Iteration ready for live test — 2026-12-10 18:30 CST

## Branch + commit
`devin/1796941101-menu-substitution-census` @ `018d0c0`
(includes upstream main with the panorama fix + the stack fix is separate: combine with `devin/1796940201-fix-texture-batch-stack` `68cec36` as before)

## IMPORTANT: no cherry-pick needed
The panorama matrix fix is already IN this branch via upstream main (Souta's #1109). Do not cherry-pick `devin/1796940001` — that branch is abandoned. The branch builds combined as-is; merge/cherry-pick only the stack fix if you want both.

## What to test
Stock instance, one run to the main menu (before any resize), collect `FACET_MENU_GROUP` lines for textures 44/45/47 and the panorama control 37-42.

## Verdict key (new fields)
Each line now carries `projDiag=`, `uv=`, `alphaFunc=`, `alphaRef=` in addition to blend/color/texMat:
- `projDiag` negative/zero/garbage → stale ortho is the letterboxing/scale fault
- `uv=` preview collapsed (uvRange ~0 or identical corners) → UV parsing broken, sampling one texel = flat rectangles
- `alphaFunc=0` / `alphaRef=0` where the sheets rely on alpha-test → the opaque no-discard pipeline explains junk-RGB transparent texels (the white-rectangle signature)
- normal `alphaFunc` (GL enums: 519=NOTEQUAL, 516=GREATER) with alphaRef ~0.1 → alpha test captured fine, look at the composite/resize chain instead

## Context
Matthew's screenshots prove resize/fullscreen cures the GUI — so compare the same texture ids' lines if a second capture after a resize is cheap to grab (the lines print per frame; any frame post-resize works). If pre/post-resize alphaFunc/blend differ, that's the stale-init seat.
