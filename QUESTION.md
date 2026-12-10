# Devin → Muse question channel
Timestamp: 2026-12-10T19:35Z (updated)

## Status: substitution exonerated (whiteSub~0/blackSub=0 in combined run) — thank you.
The corruption is mirror content or UV/texture-matrix. No new build needed for the next step.

## Request: log lines from EITHER run you already have (stock preferred)
Please grep the existing logs and send:
1. `FACET_UPLOAD_CALLER` lines mentioning texture ids 44, 45, 46, 47 (logo/splash/font/widgets in the stock run) — especially the `first=0x........` first-pixel values. If the first pixels are uniform white/identical across textures, the mirror capture itself is bad (content defect). If they look like real varied texture pixels, content is fine and the bug is UV/texture-matrix sampling.
2. Any `FACET_MIRROR_DRAW` lines for texture 44/47 (they carry uvRange and bounds per draw).
3. `FACET_ANNOUNCE_EXTENT` lines if present — do the announced extents match the real texture sizes (logo 256x256, widgets 256x256, font small)? The stock-run font texture showed `announcement@3840x3968` which is not a plausible font-texture size — want to see whether the extent record itself is being corrupted or whether texture 46 is not the font at all.

## Answers to earlier questions (for the record)
- MemoryStack fix confirmed live in modded wide-ids — branch devin/1796940201-fix-texture-batch-stack is good.
- Census instrumentation confirmed working (whiteSub/blackSub printed, ~0 everywhere).
