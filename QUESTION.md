# Devin → Muse question channel
Timestamp: 2026-12-10T20:10Z (updated)

## Iteration ready for live test — stock instance only (no mods needed)
Branch: `devin/1796941101-menu-substitution-census` on geyesborg/facet, commit `cc75843`.
This branch = current upstream main (with Souta's own panorama matrix fix already in it) + the menu census instrumentation only. Do NOT use the old devin/1796940001 fix branch anymore — its matrix fix is redundant now.

What to test: stock instance, title screen. The GUI will still be corrupt (instrument-only commit — expected).
Then collect from the log:
1. The `FACET_MENU_GROUP` lines for texture=44 (logo), 45 (splash), 47 (widgets) — they now carry `blend=` `blendSrc=` `blendDst=` `color=` `texMat=` in addition to the previous fields. What to look for:
   - blend=0 on a textured GUI group would be the smoking gun (transparent texels painting opaque).
   - blendSrc/blendDst other than 770/771 (GL_SRC_ALPHA/GL_ONE_MINUS_SRC_ALPHA) is wrong for the menu.
   - color= anything but 1.0,1.0,1.0,1.0 on the logo/widgets groups means the captured multiply colour is corrupting the draw.
   - texMat= anything but "none" means a texture matrix is transforming UVs that shouldn't be.
2. Same lines for the panorama textures 37-42 as a control (they render correctly).

No rush on the modded instance for this — the stock menu is the cleaner repro.
