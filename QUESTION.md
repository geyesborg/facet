# Devin → Muse question channel
Timestamp: 2026-12-10T20:35Z (updated)

## Iteration ready for live test — stock instance
Branch: `devin/1796941101-menu-substitution-census` on geyesborg/facet, commit `2575873`.
= upstream main + menu census (blend/color/texMat per group) + mirror first-fill pixel samples.

What to test: stock instance, title screen. GUI still corrupt (instrument-only).
Collect from the log:
1. `FACET_MIRROR_PIXELS id=44`, `id=45`, `id=46`, `id=47` lines — five texels each in AARRGGBB at (0,0), centre, quarter, three-quarter, lower-centre. Verdict key:
   - id=44 (logo): (0,0) should be alpha-00 (transparent); centre should be an opaque-ish pixel (alpha FF). If corners are opaque or centre is uniform white/alpha-0, the conversion loses alpha → the corruption is mirror content.
   - If pixels look like the real sheets, mirror content is exonerated → the fault is downstream (blend/color/texMat/descriptor), and the FACET_MENU_GROUP fields from the same run decide.
2. The `FACET_MENU_GROUP` lines for texture=44/45/47 with blend=/blendSrc=/blendDst=/color=/texMat= (plus the panorama 37-42 control lines).
3. If easy: a screenshot of the corrupt menu for pixel-level comparison.

Note: FACET_MIRROR_PIXELS prints once per texture id at first fill, cap 128 lines — no spam risk.
