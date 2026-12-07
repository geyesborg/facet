# Modpacks run with Facet

Every pack here was started with Facet on the verification harness (`scripts/gv-leg.sh`, mode `e2e` or `world`)
and reached the world. **Goal for every pack: zero Vulkan validation errors and more FPS than Celeritas 2.5.0-dev.**
A row names the pack version, the mod count, the Facet build, the GPUs and the runs; pack-side substitutions needed
for Cleanroom 0.7 are listed per pack and are never Facet changes. FPS is only given where a paired KPI was run.

**What "verified" means here** (all three, on AMD and Intel): (1) zero Vulkan validation messages; (2) `latest.log`
and `debug.log` read in full with `-Dfacet.debug.logLinesPerTag` raised, every ERROR/exception and every Facet
refusal/failure line classified as Facet or pack; (3) the world picture compared with Celeritas 2.5.0-dev at the
same pose and seed. As of 2026-11-07 every pack that has been through the batch is **verified**; the two rows marked
**partial** (Supersymmetry, E2E-E) still lack the full log review and the same-pose picture, and are not counted as
verified here.

| Modpack | Version | Mods | Cleanroom | Result | Facet build | Runs |
| --- | --- | --- | --- | --- | --- | --- |
| Supersymmetry | 0.2.0.2 | 188 | 0.7.14 (relauncher) | **partial** (validation 0; picture gate calibrated on Celeritas PASSED, `wl1-amd`/`wl1-intel`; full log review pending) — world, validation 0; **FPS above Celeritas at p50/p95 on AMD and Intel**, p99 at parity (KPI pack) | r107 `5ff004c26` | `l27kpi-amd`, `l27kpi-intel` |
| Enigmatica 2: Expert - Extended | 1.87.3 | ≈430 | 0.7.14 (relauncher) | **partial** (validation 0; picture gate PASSED, `fx1`; full log review and same-pose Celeritas picture pending) — world, **validation 0 on AMD and Intel**, also with Xaero raw-FBO identity | r116 `d8cb18595`, r117 `0403f9f0b` | `fx1-e2ee-amd`, `fx1-e2ee-intel`, `xr1-e2ee-xaero-amd` |
| SkyFactory 4 | 4.2.4 | 198 | 0.7.14 (relauncher) | **verified** (validation 0, full log review and same-pose Celeritas picture on AMD and Intel) — world, **validation 0 on both GPUs**; **AMD picture vs Celeritas 2.5.0-dev: 0.68 mean abs diff / 0.03 % of pixels over 24 levels, Intel 0.86 / 0.07 %** (`w-sf4-amd`, `w-sf4-intel` vs `w-sf4-ref`), down from 3.60 / 5.5 % before the atlas-mip fix; the sky gradient, the leaves and the hand match. Log review: no Facet error, exception or refusal — the only Facet-origin lines are the `FACET_VERIFY` summary with `unflushedTargetGroupsDropped=49` (AMD) / `43` (Intel), the known menu-boundary drop (defect 5), and `refusals=0`; pack errors 373 / 12 exceptions against Celeritas 374 / 12 | r126 `1471b300` | `w-sf4-amd`, `w-sf4-intel`, `w-sf4-ref` |
| All the Mods 3 | 6.1.1 | 250 | 0.7.14 (relauncher) | **verified** (validation 0, full log review and same-pose Celeritas picture on AMD and Intel) — world, **validation 0 on both GPUs**; the display-list recording fix (`r125`/`r126`) took `facet/lists` from `unresolved=937` to `unresolved=0` and the Astral Sorcery skybox lists now replay (list 19137 ×660 AMD / ×830 Intel); **AMD picture vs Celeritas 2.5.0-dev: 7.39 mean abs diff / 6.61 % of pixels over 24 levels, Intel 7.45 / 6.61 %** (`r125-atm3-amd`, `r126-atm3-intel` vs `r125-atm3-ref`), down from 12.82 / 9.9 %; the residual is the upper-sky band of defect 10 (fog/clear colour, tracked) plus leaf/lighting noise. Log review: no Facet error or refusal; the 8 `FACET_MODEL_MISSING` lines of the pre-fix jar are gone (`FACET_MODEL_RECORDED_REPLAY` names the list instead), pack errors 888 / 156 exceptions equal the Celeritas arm | r125 `0bd17ed5` (AMD), r126 `1471b300` (Intel) | `r125-atm3-amd`, `r126-atm3-intel`, `r125-atm3-ref` |
| RLCraft | 2.9.3 | 165 | 0.7.14 (relauncher) | **verified** (validation 0, full log review and same-pose Celeritas picture on AMD and Intel) — world, **validation 0 on both GPUs**; **AMD picture vs Celeritas 2.5.0-dev: 7.04 mean abs diff / 6.39 % of pixels over 24 levels, Intel 6.95 / 6.02 %** (`w-rlcraft-amd`, `w-rlcraft-intel` vs `w-rlcraft-ref`), down from 10.69 / 9.3 % and 11.18 / 9.3 %; the residual is particles and leaf/lighting noise. Log review: the AMD leg reproduced defects 3 and 4 — `orderingFlushFailures=4` / `orderingFlushDroppedBatches=2050` and `windowFlushFailures=1` ("a destroyed mesh cannot be drawn", 46 batches retained and retried) — and the root cause of the nested flushes is fixed in `r129`: the double window-flush failure cleared `frameBufferOpen` without unwinding the command state, so the next ordering flush met `recording() && !frameBufferOpen` and dropped every batch it held. **A/B on the same saved world: `r126` `orderingFlushFailures=4` / `orderingFlushDroppedBatches=2050` → `r129` `orderingFlushFailures=0` / `orderingFlushDroppedBatches=0` with the same double failure reproduced twice (`windowFlushFailures=2`, `abandonedRecordings=2`), and the picture 7.04 / 6.39 % → 6.76 / 5.87 %** (`r129-rl-amd`). `unflushedTargetGroupsDropped=1042` (AMD) / `1314` (Intel) is defect 5, `refusedDegenerate=32` (Intel) is zero-area quads; no other Facet error or exception. Pack errors 232 / 53 exceptions against Celeritas 233 / 53. The AMD leg's fixture status is `FAILED_PRESENTED_IMAGE` from defect 6 (the presented counter), not a renderer failure: the picture is present and validation is 0 | r126 `1471b300` (batch), r129 `c219ed9a` (defect 3 fix) | `w-rlcraft-amd`, `w-rlcraft-intel`, `w-rlcraft-ref`, `r129-rl-amd` |
| SevTech: Ages | 3.2.3 | 247 | 0.7.14 (relauncher) | **verified** (validation 0, full log review and same-pose Celeritas picture on AMD and Intel) — world, **validation 0 on both GPUs**; the pack's own pose (`scripts/modpack-reverify.sh`: its spawn column (-212.5, 84, 256.5)) makes the scene valid — terrain, ocean, sky gradient, hand and HUD all present. **AMD picture vs Celeritas 2.5.0-dev: 1.22 mean abs diff / 0.41 % of pixels over 24 levels, Intel 1.22 / 0.40 %** (`w-sevtech-amd`, `w-sevtech-intel` vs `w-sevtech-ref`). Log review: no Facet error, exception or refusal — the only Facet-origin lines are the `FACET_VERIFY` summary with `unflushedTargetGroupsDropped=63` (defect 5) and `refusals=0`; pack errors 502 / 35 exceptions against Celeritas 509 / 35 | r126 `1471b300` | `w-sevtech-amd`, `w-sevtech-intel`, `w-sevtech-ref` |
| Project Ozone 3 | 3.4.11F | 262 | 0.7.14 (relauncher) | **verified** (validation 0, full log review and same-pose Celeritas picture on AMD and Intel) — world, **validation 0 on both GPUs**; **AMD picture vs Celeritas 2.5.0-dev: 5.46 mean abs diff / 1.04 % of pixels over 24 levels, Intel 5.17 / 1.19 %** (`w-po3-amd`, `w-po3-intel` vs `w-po3-ref`); the residual is the pack's own HUD text (a mod's day/biome/dimension overlay, sub-pixel placement) and cloud motion, not geometry — the terrain, leaves, water, sky gradient and hand match. Log review: **no Facet-origin line at all** (not even a refusal counter); pack errors 678 / 215 exceptions against Celeritas 679 / 215 | r126 `1471b300` | `w-po3-amd`, `w-po3-intel`, `w-po3-ref` |
| Nomifactory CEu | 1.7.7 | 149 | 0.7.14 (relauncher, Java 25) | **verified** (validation 0, full log review and same-pose Celeritas picture on AMD and Intel) — world, **validation 0 on both GPUs**; **AMD picture vs Celeritas 2.5.0-dev: 3.28 mean abs diff / 0.06 % of pixels over 24 levels, Intel 3.30 / 0.07 %** (`w-nomi-amd`, `w-nomi-intel` vs `w-nomi-ref`), down from 5.25 / 4.0 %; the upper-sky band of defect 10 is **gone on this pack** (the display-list recording fix `r125`/`r126` restored the sky geometry, so the sky gradient matches Celeritas). Log review: the only Facet-origin lines are the GTCEu bloom program refusals (defect 12, `FACET_REFUSALS_BY_FORMAT {6 no shader program could be prepared for this batch}=21,885`), a known open defect; pack errors 864 / 2,360 exceptions against Celeritas 867 / 2,363. **r14 makes the mod-program path the default**, so those refusals are 0 and the bloom chain draws: the picture numbers above are pre-change and this pack's picture must be re-shot with the r14 stage ([evidence](evidence/mod-program-default-2026-11-07.md)) | r126 `1471b300` | `w-nomi-amd`, `w-nomi-intel`, `w-nomi-ref` |
| Enigmatica 2: Expert | 1.93a | 270 | 0.7.11 | world on both GPUs (2026-11-05; superseded by E2E-E, instance removed 2026-11-06) | 2026-11-05 build | see evidence |

## Smoke slots

The v0.4.0 model-path smoke matrix (#429 section 6a). Each slot is a declared leg shape, not a new run mode: the
same pack leg runs, and `latest.log` must carry one `FACET_SMOKE_SLOT` line per slot (`FacetMod.onInit` emits them).

| Slot id | Shape | What the leg must show |
| --- | --- | --- |
| `base` | the pack as documented | `FACET_SMOKE_SLOT id=base present=true`; validation 0; the `FACET_MODEL_PHASE` lines with `phase=bake ... bakeShare=`; `FACET_BAKE_CENSUS` with `duplicateRate=` |
| `vintagefix-companion` | the same pack plus VintageFix 0.7.x (already present in Nomifactory CEu and Supersymmetry) | `FACET_SMOKE_SLOT id=vintagefix-companion present=true companion=<version>` — **`present=false` does not count as the slot having run** — plus the same model-phase/census lines, and no Facet refusal naming the model path |

Why a companion slot instead of adopting the mechanism: VintageFix's dynamic-resource handling is the position Facet
does **not** take (a lazy/on-demand bake is what ModernFix itself ships disabled for compatibility, and the
first-bake stall is against the min-FPS goal), so the product action is the smoke that proves coexistence, not an
import. The instrumentation the slot reads (`bakeShare=`, `FACET_BAKE_CENSUS`) is also the entry measurement the
conditional `#429` items 6b (parallel bake) and 6c (quad dedup) are gated on: both stay off until a slot leg shows a
bake share at or above 25 % or a duplicate rate at or above 5 % respectively.

## Substitutions per pack

- **Enigmatica 2: Expert - Extended 1.87.3**: Fugue 0.24.4 -> 0.25.5, CodeChickenLib 3.3.8 -> 3.3.10, Trinity without
  its `ICBMEvents` hook (no ICBM in the pack); excluded at leg time: SmoothFont, gnetum, CustomLoadingScreen
  (competing renderers), NothiriumLittleTilesPatch, the pack's older relauncher and FermiumBooter (bundled by
  Cleanroom). Detail: [e2e-cleanroom07-2026-10-26.md](<evidence/e2e-cleanroom07-2026-10-26.md>).

- **SkyFactory 4 4.2.4**: Rongmario's gist - removed FastFurnace, FastWorkbench, FoamFix, JEI, Mercurius,
  Shadowfacts' Forgelin, Surge, Toast Control; Mekanism/Generators -> Mekanism CE 9.12.15; Flux Networks 4.1.1.34;
  CraftTweaker 4.1.20.715; added Fugue 0.25.5, Scalar Legacy, Had Enough Items, Forgelin-Continuous; SmoothFont removed
  (competing font renderer). Legs use `-Dfacet.validation.worldType=default -Dfacet.validation.cameraY=100`: the
  fixture's superflat options crash Topography (it parses generator options as JSON), and the default pose is
  underground in a generated world.

- **All the Mods 3 6.1.1**: Rongmario's gist - removed AI Improvements, Bed Patch, BetterFPS, Diet Hopper, FastWorkbench,
  Fence Jumper, FoamFix, HelpFixer, JEI, LibrarianLib, NotEnoughIDs, Quick Leaf Decay, RandomPatches, Shadowfacts'
  Forgelin, Spark, Toast Control, Unloader; added Fugue 0.25.5, Scalar Legacy, Had Enough Items, Forgelin-Continuous,
  Roughly Enough IDs, LibrarianLib-Continuous 4.22-2.0-3. The pinned MineColonies file is gone from CurseForge, so
  1.12.2-0.11.841 comes from the LDT Team maven. Same leg flags as SkyFactory 4.

- **RLCraft 2.9.3**: Rongmario's gist - removed AttributeFix, Born in a Barn, Block Overlay Fix, BreakBedBegone, Entity Culling
  (Meldexun), FoamFix, Frame Void Patch, HelpFixer, JEI, LibrarianLib, MixinBootstrap, MixinCompatibility, Quark,
  Phosphor, PortalDupeBegone, Shadowfacts' Forgelin, Spark, Surge, Toast Control; added Fugue, Scalar Legacy, Had Enough
  Items, Forgelin-Continuous, LibrarianLib-Continuous, Quark: RotN Edition r1.6-192; updated RenderLib 1.4.5,
  Recurrent Complex 1.4.8.7 and RLTweaker.
  Reasons the versions and two of the swaps are not arbitrary (from the pre-0.3 P0 recipe record, restored
  2026-12-07): **RenderLib 1.4.5** — 1.2.8's `RenderLibClassTransformer` (an `IClassTransformer`, so it runs
  before Mixin) rewrites `RenderGlobal#renderEntities` and destroys the injection point Facet targets
  (`Scanned 0 target(s)`, and `RenderGlobal` is never defined); only 1.4.5's transformer also names the SRG
  form `func_180446_a`. **Forgelin-Continuous is mandatory, not optional** — Cleanroom blacklists the original
  `ForgelinPlugin` in `forge_early.cfg`, so without the replacement `bountiful` and `librarianlib` abort the
  load with `MissingModsException`. **Recurrent Complex 1.4.8.7** — the pack's 1.4.8.4 aborts mod loading with
  a `ClassFormatError` in `ivorius/reccomplex/RecurrentComplex`. **SereneSeasons stays**: an early
  `VerifyError` blamed on it did not reproduce once the recipe was applied — the collision partner was
  RenderLib 1.2.8, not SereneSeasons. And a reporting caveat: **OptiFine is RLCraft's official manual
  addition** (the pack's CurseForge page directs users to add it), so running without it is a Facet-side
  substitution, never the pack's stock configuration. **Bloodmoon 1.5.3 removed**: its transformer loads a fixed local slot in
  `EntityRenderer.updateLightmap` that Cleanroom 0.7.14's patched method does not have (`VerifyError` at init, with
  Celeritas as well; Fugue 0.25.5 has no patch). Same leg flags as SkyFactory 4.

- **SevTech: Ages 3.2.3**: Rongmario's gist - removed BetterFPS, Clumps, FastFurnace, FastWorkbench, FoamFix,
  JustEnoughIDs, JEI, JourneyMapStages, Quick Leaf Decay, RandomPatches, Shadowfacts' Forgelin, Toast Control; added
  Fugue, Scalar Legacy, Had Enough Items, Forgelin-Continuous, Roughly Enough IDs, JourneyMapStages Continuation 2.2.0;
  updated Better Foliage, Bookshelf, CTM, Chisel, CraftTweaker, Ore Stages, Twilight Forest to their newest 1.12.2
  files and JourneyMap to 5.7.1p3 (6.x dropped the class JourneyMapStages Continuation needs). SmoothFont removed
  (Facet refuses a competing font renderer at startup).

- **Project Ozone 3 3.4.11F** (CurseForge 256289 file 4345063): Rongmario's gist - removed AttributeFix, BetterFPS,
  Diet Hopper, FastWorkbench, Fence Jumper, FoamFix, JEI, NotEnoughIDs, Phosphor, Quark, RandomPatches, Shadowfacts'
  Forgelin, Toast Control; added Fugue 0.25.5, Scalar Legacy, Had Enough Items, Forgelin-Continuous, Quark: RotN
  Edition r1.6-192, Roughly Enough IDs. Detail: `.facet-work/modpack-po3/SUBSTITUTIONS.md`.

- **Nomifactory CEu 1.7.7** (GitHub release, CurseForge format): Rongmario's gist - removed Clumps; updated
  CensoredASM to Chibi 5.34 (the same project, renamed), Forgelin-Continuous 2.4.0.0, VintageFix 0.7.2, UniversalTweaks
  1.21.0; added Fugue and Scalar Legacy. The gist's "Java 25 causes issues" did not show: the legs ran on Java 25.

## Platform compatibility table (Cleanroom's own, as verified 2026-10-15)

What the platform itself says, from the Cleanroom end-user guide's compatibility table and the Cleanroom
Modpack Migration Notes — recorded because pack intake re-derives it every time otherwise. This is the
platform's verdict, not Facet's measurement; where Facet has since measured differently, the per-mod rows in
[mod-compatibility.md](<mod-compatibility.md>) win (the Phosphor row is the example: the platform's
replacements were Alfheim/Hesperus, Facet's measured recommendation is now Pulsar).

| Component | Platform's verdict | Platform's replacement |
|---|---|---|
| RandomPatches | "Known to cause crashes with certain mods." | Universal Tweaks |
| FoamFix | "Outdated and prone to cause issues in Cleanroom Environment" | VintageFix |
| Phosphor | Incompatible | Alfheim Lighting Engine / Hesperus |
| Clumps | Outdated | Fixeroo |
| JustEnoughIDs / NotEnoughIDs | Outdated | RoughlyEnoughIDs (REID) |
| BetterFPS | "Outdated and breaks core functionality" | — (remove) |
| Farsight | "caches chunk indefinitely, which might impact RAM usage" | — (remove) |
| AdvancedShader | "Binary patching, incompatible" | — (remove) |
| Raw Input | already included in Cleanroom | — (remove) |

Three notes that belong with the table:

- The same guide **recommends** Celeritas and Nothirium as optimisation mods. The Nothirium exclusion in E2E
  is therefore Facet's own substitution, not a platform requirement, and must be reported as such.
- **RandomPatches, measured (2026-10-15):** its tweak initialisation defined `org.lwjgl.opengl.Display` at
  8.975 s, before the mixin list appeared at 9.837 s, so the GL-less stub never installed and the window got
  a real GL 4.6 context. That timing race — not a renderer defect — was the pack's GL-less failure.
- **Pack contents, measured 2026-10-15** (predicted collisions at the time, not discovered ones): RLCraft
  2.9.3 carries `ChunkAnimator-1.12.2-1.2.1.jar` and no LittleTiles; E2E 1.93a carries
  `LittleTiles_v1.5.87_mc1.12.2.jar` and no ChunkAnimator.

## Pack-wide notes

- **StellarCore: keep the mod, disable only its parallel model loader.** Measured on Cleanroom
  0.6.13-alpha with StellarCore 1.6.0 (not re-verified on Cleanroom 0.7): its `MixinModelManager` injection
  misses the call site inside Cleanroom's patched `ModelManager.onResourceManagerReload` and throws
  `InvalidInjectionException`. StellarCore is not a competing terrain renderer, so the disposition is to
  retain it and switch off the one feature its own config calls experimental: `B:ParallelModelLoader=false`
  in `stellar_core.cfg` — that one item only; its other optimisations and gameplay stay. Apply it by copying
  the shipped config into an isolated profile with `scripts/modpack-compat/e2e_stellar_parallel_config.py`
  (never edit the shipped config in place). The A/B proof on record is only that the mixin config was not
  registered — it is not a world-arrival or picture proof.
- **Immediate-group MemoryStack exhaustion (E2E first world arrival, 2026-10-14).** The first 268-mod E2E
  run that reached a world (306 mod IDs loaded, 40 world frames / 196 ticks) then died with
  `OutOfMemoryError: Out of stack space` in `MemoryStack.nmalloc`: `drawPendingImmediate` shared one outer
  LWJGL `MemoryStack` frame across every queued group, and nothing was released until the whole flush ended.
  The fix is a nested `MemoryStack.stackPush()` per drawn group, with only the reusable 216-byte
  push-constant block left on the outer stack; `scripts/cpu-contract/immediate_group_stack_scope_check.py`
  pins that shape as a standing contract check.

## Adding a pack

1. Stage the pack's mods with `scripts/pack_stage.py` (pins resolved with `scripts/modpack-compat/cf_file_index.py`),
   apply the Cleanroom migration notes from Rongmario's gist, and record the substitutions under
   `.facet-work/modpack-<pack>/SUBSTITUTIONS.md`.
2. Add an `E2E_PACKS` preset in `scripts/gv_leg.py` and run `FACET_E2E_PACK=<pack> scripts/gv-leg.sh <leg> <stage> e2e
   <gpu> 2400` on AMD and Intel.
3. A pack goes in the table once it reaches the world; the result column states the validation count honestly.
4. Older copies of a pack are deleted when a newer one replaces them (only the newest set is kept on disk).
