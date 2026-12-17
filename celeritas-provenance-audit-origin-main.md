# Celeritas provenance audit — `origin/main`

- Repo: `~/workspace/facet`
- Ref audited: `origin/main` = `d5862ebd6a1afea9b62379487b685055e7e98252`
  (tip at audit time: `Merge pull request #1573 …`)
- Audit time (UTC): 2026-12-12T10:10:52Z
- PRs in scope: #1540 merge `74c033dbe…` (`perf/celeritas-shadow-occl-pass-promote`),
  #1554 merge `a850b812a…` (`perf/celeritas-wave2-lossless`) — both ancestors of `origin/main`.
- Method (all reads against the `origin/main` tree object, **not** the dirty working tree):
  - Paths: `git grep -l <Name> origin/main -- '*.java'`, resolved to the declaring file (`<Name>.java`).
  - Mentions: `git grep -n -i celeritas origin/main -- <file>` per target file (case-insensitive
    check, so a lowercase-only mention would also have been caught), and
    `git grep -n 'Celeritas' origin/main -- '*.java'` for the whole-tree census.
- Note on scope: the whole-tree census is the case-sensitive string `Celeritas`, as asked.
  Lowercase `celeritas$…` identifiers are therefore out of the census; see §4 caveat.

## 1. The seven named files

| # | Name | (a) Full path on `origin/main` | (b) Comment mentioning "Celeritas"? | (c) Classification |
|---|---|---|---|---|
| 1 | SectionVisibilityGraph | `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/SectionVisibilityGraph.java` | **Yes** — line 553 (Javadoc on `computeShadowVisibility`): > `Receiver-driven, light-monotone shadow visibility search (inspired by Celeritas's` > `ShadowOcclusionCuller}): a section can only cast a visible shadow if it lies on` | **Code provenance (inspiration/derivation).** The method is explicitly said to be inspired by Celeritas's `ShadowOcclusionCuller`. Not a benchmark mention. |
| 2 | FastFrustumClamping | `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/FastFrustumClamping.java` | **Yes** — line 5 (class Javadoc): > `SWAR 6-lane angular aperture frustum clamping for section-graph occlusion BFS` > `(adapted from Celeritas {@code FastFrustumClamping}).` | **Code provenance (direct adaptation).** Header states the class is adapted from Celeritas's class of the same name. This is the clearest provenance statement of the seven. |
| 3 | SectionDesc | `facet-core/src/main/java/org/soutalab/facet/core/geometry/SectionDesc.java` | **No.** Case-insensitive grep for `celeritas` over the file returns zero lines. | Neither. No mention of any kind (cf. PR #1554 merge `a850b812a` touched this file: `SectionDesc.java \| 27 ++++++`). |
| 4 | SectionVisibilityBaker | `forge122/src/main/java/org/soutalab/facet/forge/terrain/SectionVisibilityBaker.java` | **No.** Case-insensitive grep returns zero lines. | Neither. No mention of any kind. |
| 5 | TerrainDrawStage | `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainDrawStage.java` | **No.** Case-insensitive grep returns zero lines. | Neither. No mention of any kind. |
| 6 | EntityShadowBatch | `forge122/src/main/java/org/soutalab/facet/impl/render/entity/EntityShadowBatch.java` | **Yes** — line 23 (class Javadoc): > `Collects the drop shadows of every entity drawn by the world entity loop and draws them` > `in a single batched draw call at the end of the loop (adapted from Celeritas).` | **Code provenance (direct adaptation).** Header states the batching is adapted from Celeritas. Not a benchmark mention. |
| 7 | AtlasSpriteIndex | `forge122/src/main/java/org/soutalab/facet/forge/terrain/AtlasSpriteIndex.java` | **No.** Case-insensitive grep returns zero lines. | Neither. No mention of any kind. |

Summary for §1: 3 of 7 files carry a Celeritas comment, and **all three are code-provenance
statements, none is a benchmark/comparison mention**:

- `FastFrustumClamping.java:5` — "(adapted from Celeritas `FastFrustumClamping`)"
- `EntityShadowBatch.java:23` — "(adapted from Celeritas)"
- `SectionVisibilityGraph.java:553` — "(inspired by Celeritas's `ShadowOcclusionCuller`)"

The other four (`SectionDesc`, `SectionVisibilityBaker`, `TerrainDrawStage`, `AtlasSpriteIndex`)
contain no `celeritas` string in any case.

## 2. Whole-tree census (`*.java`, string `Celeritas`, `origin/main`)

`git grep -n 'Celeritas' origin/main -- '*.java'` → **76 matching lines in 31 files**.
Every file below is classified. Files are grouped by what the mention is *about*;
benchmark/behavioural-reference mentions are excluded from the provenance list (§2.1/§2.2)
but enumerated in §2.3 so the census is complete (31 = 5 + 9 + 17).

### 2.1 Code provenance / derivation — affirmative (5 files)

These state that Facet code was adapted from, inspired by, or deliberately mirrors the
shape/lineage of Celeritas code.

1. **`facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/FastFrustumClamping.java:5`**
   > `(adapted from Celeritas {@code FastFrustumClamping}).`
2. **`forge122/src/main/java/org/soutalab/facet/impl/render/entity/EntityShadowBatch.java:23`**
   > `in a single batched draw call at the end of the loop (adapted from Celeritas).`
3. **`facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/SectionVisibilityGraph.java:553`**
   > `Receiver-driven, light-monotone shadow visibility search (inspired by Celeritas's`
   > continuation (line 554): `ShadowOcclusionCuller}): a section can only cast a visible shadow if it lies on`
4. **`facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FacetBackend.java:6-7`** — shape-mirroring replacement:
   > `Celeritas {@code FacetBackend} SPI one-for-one in shape - same state-setter family, same`
   > `lifecycle - minus the seats that took Celeritas types (the section-manager render entry, the mesh`
5. **`forge122/src/main/java/org/soutalab/facet/forge/mixin/features/textures/TextureAtlasMixin.java:288`**
   > `itself is the Celeritas-lineage mechanism - per-section animated`
   (the gate described is called a Celeritas-lineage mechanism.)

### 2.2 Provenance-boundary mentions — about code origin, asserting *non*-derivation (9 files)

These mentions are about code provenance too, but they assert the opposite: that the code
carries **no** Celeritas code/dependency, or they mark a successor/boundary relative to retired
Celeritas code. Listed separately so they are not mistaken for derivation claims.

1. **`facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/ShaderTransformer.java:3`**
   > `Adapted natively for Facet Vulkan 1.3: GLSM-free, Celeritas-free, DH-free,`
   (in a header whose line 1-2 reads `Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).`)
2. **`facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/TransformPatcher.java:3`**
   > `Adapted natively for Facet Vulkan 1.3 (GLSM-free, Celeritas-free, DH-free).`
   (same `Derived from Iris / Angelica …` header)
3. **`facet-vulkan/src/main/java/org/soutalab/facet/shader/block_rendering/BlockRenderingSettings.java:4`**
   > `Minecraft / Celeritas / GLSM dependencies.` — full sentence (lines 3-4): `uses NamespacedId + TerrainPassKind with zero` / `Minecraft / Celeritas / GLSM dependencies.`
4. **`forge122/src/main/java/org/soutalab/facet/forge/terrain/NativeLeafCulling.java:8`**
   > `mesher carry no Celeritas code).` — full context (lines 7-8): `it is not a call into that implementation (the zero-based scanner and` / `mesher carry no Celeritas code).`
5. **`facet-vulkan/src/test/java/org/soutalab/facet/shader/FacetTerrainTransformerTest.java:88`**
   > `assertFalse(patchedVsh.contains("_celeritas_"), "must contain zero Celeritas symbols");`
6. **`forge122/src/main/java/org/soutalab/facet/forge/mixin/terrain/BlockColorsAccessor.java:16`** — provenance of a *sibling* seat; this file deliberately avoids it:
   > `identically shaped accessor under {@code org.soutalab.facet.forge.mixin} is Celeritas`
   > `code and inside the zero-code removal scope of v0.4.0 condition (6), so no new`
   (lines 16-18: the identically shaped accessor in the sister package "is Celeritas code"; this accessor is Facet's own and wires no dependency to it.)
7. **`forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java:49`** — successor statement, no derivation claim:
   > `The Lane 1 terrain driver (S2-b): facet's own replacement for the retired Celeritas world`
8. **`forge122/src/main/java/org/soutalab/facet/forge/ui/FacetConfig.java:25`** — retired-schema statement:
   > `notification flags, and omits retired Celeritas terrain/raster legacy fields. Writes are`
9. **`forge122/src/test/java/org/soutalab/facet/core/FacetCompetitorsKnownTableContractTest.java:28`** — refers to the zero-code enforcement rule:
   > `* Celeritas zero-code check, which permits that string only inside the table block itself, so`

### 2.3 Not provenance — benchmark / behavioural reference / competitor detection (17 files, excluded)

For completeness, the remaining files whose `Celeritas` mentions are performance comparisons,
observed-behaviour references, F3-overlay references, or competitor/addon detection — **not**
code provenance or derivation. Representative line quoted for each.

- `facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/GlFunctionTable.java:85` —
  `// BH-09: Celeritas' own UI clips with GL11.glScissor directly (VintageDrawContext.enableScissor), so the` (behavioural reference)
- `facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/CommonTransformer.java:36` —
  `// vertex color / modulator, Celeritas and DH terrain to _vert_color).` (shader-patch behaviour reference)
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FacetFramePacing.java:27` —
  `intervals against Celeritas' 8.33 ms)` (timing comparison)
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java` (4 hits: 5522, 7971, 10204, 25797) —
  e.g. `r69prof put it at 85 samples against Celeritas's 31); never an acceptance configuration.` (benchmark/behaviour)
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelReplay.java:1140` —
  `while Celeritas draws a first-person arm Facet does not, and the` (behavioural diff)
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TickTimings.java:12` —
  `Facet reads 1.827 / 2.258 ms against Celeritas's 1.696 / 2.010` (benchmark)
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java` (1421, 1535) —
  `but that list is only built when the Celeritas section of the overlay` (F3 overlay behaviour)
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java:4666` —
  `where Facet measured 1.68x Celeritas). The live count,` (benchmark)
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java:4855` —
  `measured 0.77x the Celeritas reference's brightness` (benchmark/reference)
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/lane2/Lane2ImmediateState.java:205` —
  `against a Celeritas reference answering 1029` (reference value)
- `facet-vulkan/src/test/java/org/soutalab/facet/vulkan/NativeRasterStateOwnershipTest.java:143` —
  `against a Celeritas reference answering {@code 1029} (GL_BACK)` (reference value)
- `forge122/src/main/java/org/soutalab/facet/FacetMod.java:49` —
  `the name it watches was CeleritasLoadingPlugin, which collided with a` (historical class-name collision)
- `forge122/src/main/java/org/soutalab/facet/core/FacetCompetitors.java` (22, 30, 91, 94, 97-98, 101-102, 105-106) —
  competitor/addon refusal table, e.g. `"Celeritas addon hooks that Facet no longer supports.` (detection, not derivation)
- `forge122/src/main/java/org/soutalab/facet/forge/mixin/core/ForgeCloudCellsMixin.java:32` —
  `and Celeritas pays the same for the same mesh.` (cost comparison)
- `forge122/src/main/java/org/soutalab/facet/impl/FacetLightCache.java:56` —
  `the shape an addon like Celeritas Dynamic Lights feeds its own` (addon shape reference)
- `validation/client/src/main/java/org/soutalab/facet/validation/TooltipMotionScreen.java:22` —
  `even though no Celeritas arm can` (reference-arm comparison)
- `validation/client/src/main/java/org/soutalab/facet/validation/ValidationClient.java` (many hits) —
  e.g. `Reference (Celeritas 2.5.0-dev, {@code run-qmref4}, …` and `upstream-Celeritas reference leg` (benchmark/reference-arm harness)

## 3. Bottom line

- Of the seven PR #1540/#1554 files asked about, exactly three mention Celeritas, and all three
  mentions are **code provenance** ("adapted from" ×2, "inspired by" ×1). None is a
  benchmark/comparison mention. The other four files mention Celeritas nowhere (any case).
- Whole-tree (`*.java`, `origin/main`): 76 `Celeritas` lines across 31 files. Only **5 files**
  affirmatively state code provenance/derivation/shape-lineage from Celeritas
  (`FastFrustumClamping`, `EntityShadowBatch`, `SectionVisibilityGraph`, `FacetBackend`,
  `TextureAtlasMixin`). A further 9 files mention Celeritas only to assert the *absence* of
  Celeritas code/dependency or to mark retired-code succession. The remaining 17 files use the
  name solely as a benchmark, behavioural reference, F3-overlay reference, or competitor/addon
  detection string.
- Context (outside the `.java` census scope): the tree also carries
  `scripts/check_celeritas_zero.py`, whose docstring states it is a "Mechanical proof that no
  Celeritas-derived code remains (v0.4.0 plan section 3.3)" — i.e. the repo actively polices
  Celeritas derivation, which makes the five affirmative provenance comments above the notable
  exceptions to that posture.

## 4. Caveat — lowercase `celeritas$…` identifiers (outside the asked census)

The census above used the exact string `Celeritas`. A case-insensitive sweep additionally finds
pervasive lowercase identifiers such as `celeritas$findFromUV`, `celeritas$getQuadTree`,
`celeritas$entityGatherer`, and `celeritas$getLoadedChunks` (e.g. in `TextureAtlasMixin`,
`SpriteExtension`, `TextureMapExtension`, `RenderGlobalAnchorMixin`, `EntityGatherer`,
`ChunkProviderClientAccessor`). These are Celeritas-named API members retained in Facet's own
mixins/interfaces and are **not** counted in the 76-line/31-file census, per the exact-string
scope of the request. They are flagged here only so the census is not read as "no other
Celeritas naming exists in `.java` files."
