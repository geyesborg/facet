# Mods that do not work with Facet

Known failures and refusals, with the reason. Verified mods are in [verifiedmods.md](verifiedmods.md).

Last updated: 2026-11-27.

## Refused at startup (competing renderers)

Facet replaces Minecraft's renderer. These mods replace the same parts, so the game stops at startup with a message
naming them. Remove them from the instance; Facet provides the corresponding function natively.
(`-Dfacet.allowCompetitors=true` skips the check for diagnosis only.)

| Mod | What it replaces |
| --- | --- |
| Custom Loading Screen | The Forge loading screen |
| SmoothFont | The font renderer's glyph drawing (also a `VerifyError` against Facet's text path) |
| Gnetum | The HUD's drawing (its framebuffer kept the HUD out of the frame) |
| Nothirium | The terrain renderer |
| Naughthirium | Nothing of its own — a mixin patch layer over Nothirium (above) |
| OptiFine | The terrain renderer, the GL/shader pipeline and the font renderer |
| Vintagium | The terrain renderer |
| Relictium | The terrain renderer |
| Phosphor | The light-propagation internals of Chunk — it crashes at startup whenever Facet is present; use Pulsar Lighting Engine instead |
| Celeritas Dynamic Lights | Targets retired Celeritas addon hooks — Facet includes native GPU-shader Dynamic Lights (`-Dfacet.dynamicLights=true`) |
| Celeritas Leaf Culling | Targets retired Celeritas internal hooks — leaf culling is built into Facet natively (`leafCullingMode`, default `SOLID`) |
| Celeritas Extra | Targets retired Celeritas internal GUI/renderer hooks — core optimization features (visible-only animated textures, idle frame cap) are built into Facet natively |
| Actinium | The terrain renderer, the GL/shader pipeline and shader pack support — Facet provides all of these itself and cannot run together with Actinium |
| Demonica | The shader pipeline — Facet interprets shader packs itself now; the Facet + Demonica combination is no longer supported |
| EntityCulling (tr7zw) | Per-entity / block-entity occlusion culling — Facet culls entities and block entities itself (issue #429 section 1), so a second culling verdict would fight Facet's own |
| Entity Culling (meldexun) | Per-entity / block-entity occlusion culling — same seat as the tr7zw build above; Facet's native implementation supersedes it |

## Unsupported

| Mod | Problem | Use instead |
| --- | --- | --- |
| Alfheim | Its client light pass re-marks the same chunk sections for rebuild every tick (~80,000 marks a second in E2E), so distant terrain never settles. Facet logs a warning at startup. | [Pulsar Lighting Engine](https://modrinth.com/mod/pulsar-lighting-engine) |
| Celeritas | Facet is a replacement for it. Install one, not both. | — |
| Shader packs / OptiFine shaders | Not part of Facet yet. Shadows and shader packs are planned as a built-in Facet feature in v0.4.0. | — |

## Known rendering gaps

| Mod | Gap | Status |
| --- | --- | --- |
| Xaero's Minimap (in E2E-E) | Entity icons on the radar are missing. (The player arrow, which the depth mask used to reject, is fixed after 0.1.1-alpha.) | Open |

## Not working because of the platform (not Facet)

These fail on Cleanroom 0.7.11 with or without Facet (checked against the Celeritas reference). They are listed so a
failure is not blamed on the renderer.

| Mod / pack | Problem | Workaround |
| --- | --- | --- |
| RLCraft 2.9.3 | Does not start on Cleanroom (`VerifyError`) even without Facet | — |
| ThaumcraftFix 1.1.11 | `IllegalAccessException` on its package-private `@Config` class | Make the class public (local patch); fixed in Fugue 0.25 |
| Trinity 1.5.h | `NoClassDefFoundError`: Cleanroom 0.7's `EventBus` resolves private ICBM lambdas | Strip the lambdas (local patch); upstream PR CleanroomMC/Cleanroom#720 |
| Botania Tweaks (via Fugue's reflection list) | `NoClassDefFoundError` for `com.cleanroommc.hackery.Reflection` (Cleanroom 0.6 only) | Empty Fugue's "sun.misc.Reflection Patching List"; upstream PR CleanroomMC/Fugue#136 |
| CodeChickenLib 3.3.8 | Calls `ReflectionHackery`, absent in Cleanroom 0.7 | Use 3.3.10 |
| ZenUtils 1.28.6 | Reflects on a Cleanroom 0.6-only Foundation field | Use 1.28.8 |
