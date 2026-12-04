# Capture: what it does today, what can go native, and the capture module plan

> 2026-11-09, Matthew/Devin. Companion to PLAN.md / STATUS.md.
> Updated 2026-11-23 with the removal/performance gate for the fragile capture paths.

## Terms

- **Native:** Rust owns the data and the rendering logic. Java sends world state or
  semantic data (block states, camera, fog, a pig's pose) and Rust decides what to draw.
- **Semantic capture:** Java hooks a vanilla API at the level where it still means
  something (`FontRenderer.renderChar`, `Particle.renderParticle`, a selection-box
  AABB) and sends that meaning, never GL calls. Rust regenerates the geometry.
- **Generic capture:** Java records the draws a renderer actually submits —
  Tessellator buffers, display lists, immediate mode, the GL state they ran under
  (`GlMirror`/`GlStream`), and the textures they sampled — and Rust replays them.
  It works for any code, including mods nobody has seen, at the cost of tracking
  GL state faithfully.

None of these make an FFI call per draw. All per-frame data goes through shared
memory: the camera block, the feed ring (one cursor publish per frame), the input
block, and the loading-screen block. The cost of generic capture is Java CPU time
for serialising and the work of keeping the GL-state mirror correct, not
JNI/FFM crossings. Measured on the dev instance: GUI capture ≈ 1 ms/frame at 142
draws, entity capture ≈ 0.05 ms/frame.

## Current direction and performance gate (2026-11-23)

The long-term renderer is the **native/semantic path**. Generic capture is a
compatibility fallback for arbitrary rendering code, not the architecture we keep
expanding. Byte-level replay caching is not part of that end state.

- **`EntityRepeat` is now dev-disabled by default.** It remains available only as
  a deliberate `entityRepeat=true` experiment while deletion is staged. The 165-mob
  live scene no longer supports enabling it: with semantic pose replacement active,
  the repeat-on leg consumed ~112-155 MiB/s of feed and presented ~512-567 fps,
  while repeat-off consumed ~53-56 MiB/s and presented ~594-610 fps before the
  static-pose optimisation. Continuously interpolated limbs already defeated
  byte-window reuse, so the cache mostly paid its proof/splice complexity for
  little actual reuse.
- **Do not accept a performance regression as the price of stability.** The first
  semantic recovery landed on 2026-11-25: pose bodies use pooled per-node-count
  scratch arrays and pose objects, exact idle arrays take an intrinsified fast path,
  and a new `TAG_MATRIX_MODEL_POSE_REPEAT` (12-byte wire record) replays a cached
  body plus position/root when neither changes. Follow-up compression now avoids
  resending unchanged pose fields: shared-material poses reuse the cached material
  block, shared-parts poses reuse cached node transforms, sparse node-delta poses
  send only changed transform fields, and sparse placement poses send only changed
  position/root words. Pose roots are computed through the inverse/forward camera
  cancellation in double precision before rounding to floats; doing that
  cancellation in float produced enough low-bit noise to turn otherwise static
  poses into positional updates. In the post-delta 165-mob run total consumed feed
  was ~17.5-22.2 MiB/s (versus ~27-33 MiB/s immediately before delta compression),
  with zero corrupt records, zero invalid records and zero missed pose repeats.
  Per two-second stats window, stationary animated pose traffic moved from
  ~43-47k shared-material records costing ~19.6-20.3 MB to ~45k node-delta records
  costing only ~1.9-2.0 MB plus ~3.3-3.6k residual moved shared-material records
  costing ~1.4-1.5 MB. Sparse placement records then averaged ~53.3-53.4 bytes per
  record versus 100 bytes for the full placement form, and total feed per game
  frame fell from ~15.3-16.3 KiB/frame to ~12.9-13.6 KiB/frame in the follow-up
  live comparison. First-person arm/item poses then moved onto the same cache
  instead of minting a full pose with a fresh body id every frame. In the live
  follow-up, `matrixPose` disappeared except for 0-6 records per two-second window
  (0-3 KiB) while the first-person hand state remained one record per frame and
  the hand's pose reused a 12-byte repeat; total consumed feed was ~10.9-12.4
  KiB/game frame at ~1738-1866 game frames/s, with zero corrupt records, zero
  invalid records and zero missed pose repeats. Capture cost stayed low
  (~0.08 ms/frame in model-part hooks and ~0.02-0.03 ms/frame in pose
  serialization/end hooks). High-frequency repeats are now lexically batched in
  stream order as `TAG_MATRIX_MODEL_POSE_REPEAT_BATCH` records: Java defers only
  non-mutating repeat ids and flushes the run before any other record, digest or
  feed commit, so cache-mutating compressed poses can never pass ahead of the
  repeats that depend on their baseline. In the steady 165-mob scene Java logged
  ~1.22-1.35 million logical repeats per five-second window while the wire carried
  ~126-144k batch records costing ~3.1-3.9 MB per two-second window; at the matching
  repeat rate individual 12-byte records would have cost roughly twice as much.
  The isolated saving was ~1.2-1.3 MiB/s (~0.65-0.7 KiB/game frame), total consumed
  feed was roughly ~9-11 KiB/game frame (scene/noise dependent), and the run had
  zero corrupt records, zero invalid records and zero missed pose repeats. Moved
  node+placement changes now use `TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA`: one
  sparse placement mask plus sparse node-edit masks, reusing only the cached
  material. In the live 165-mob follow-up those records averaged roughly ~136-140
  bytes while replacing the ~450-byte-class shared-material node records; active
  movement produced ~4.1-4.5k moved-delta writes per five-second window and zero
  residual shared-material writes. The run again had zero corrupt records, zero
  invalid records and zero missed pose repeats, with capture cost unchanged at
  ~0.08 ms/frame in model-part hooks and ~0.02 ms/frame in end/pose hooks.
  Rust now also caches each reused pose body's immutable per-node local matrices
  (`Transform::matrix`) and reuses them when composing repeated poses. Body overwrites are
  keyed by the exact node-transform `Arc` as well as the wire id, so multiple
  same-id definitions in one frame cannot accidentally reuse the replacement's
  matrices. Reused pose instances are now reference-counted rather than cloned and
  boxed for every repeat, and stable repeats cache their fully composed per-node
  `ListCall`s keyed by exact pose instance, position, root and camera. The fuller
  cache warms only after a camera/key pair repeats, so a continuously moving camera
  does not allocate draw vectors that would never hit. In the live 165-mob
  validation roughly 956k-988k pose emissions per ten seconds hit the draw cache
  versus ~110k-111k eligible misses; mean feed time was ~0.294-0.304 ms with zero
  corrupt/invalid records and zero missed pose repeats. Entity population drift
  still makes absolute fps an imperfect A/B comparison. Java pose matching also
  keys open-pose roots by the modelview mutation version before falling back to a
  sixteen-float comparison.
  The follow-up capture/mirror round removed fixed work rather than changing the
  wire format: signed axis-aligned `GlMirror.rotate` calls skip normalization
  and the generic matrix multiply; animated pose compression derives the sparse
  delta masks during the first mismatch scan and updates Java's cached-body
  mirror while serializing those fields; render-owner scopes, entry matrices,
  inverse bases and root workspaces are pooled; and pose-root composition uses
  an affine-specialized double-precision multiply. The live 165-mob validation
  kept capture at ~0.07 ms/frame in model-part hooks plus ~0.02 ms/frame in
  end/pose hooks, with zero corrupt/invalid records and zero missed pose
  repeats; visual verification covered entities, TESRs, rain, HUD/minimap and
  the first-person hand. This is documented as a no-regression/structural-cost
  improvement, not a precise fps claim, because the scene population drifts and
  CaptureTimer rounds to centiseconds.
  The next native expansion round attacked animated pose composition. Transform
  matrix construction now uses zero/single-axis rotation fast paths and avoids
  unit-scale/full-matrix multiplication work; hierarchy composition uses an
  affine-specialized multiply. Node-delta replacement bodies move the base
  body's local-matrix allocation forward, inherit unchanged node matrices and
  recompute only transform-edited nodes, while a first delta computes the same
  matrices its own draw already required. Regression tests compare the fast
  matrix paths with generic Euler/full-matrix math and verify the inheritance
  behavior. In the live 165-mob validation native windows were ~1834-1879 game
  frames/s with ~0.110-0.111 ms mean entity preparation, ~1.14-1.15 million
  pose draw-cache hits versus ~114k-118k eligible misses per ten seconds, and
  zero corrupt/invalid/missed-repeat records. As before, scene drift makes
  this a correctness/no-regression measurement rather than a precise fps claim.
  A whole-`ModelBase.render` interception is not a universal fast path: in
  1.12.2 the base method itself is empty, while each model subclass implements
  its own part selection, conditional visibility and matrix logic. The observed
  `ModelRenderer` boundary is therefore the conservative generic boundary;
  bypassing a model's whole render body requires proof about that specific
  implementation (or trustworthy bytecode analysis), not merely the fact that
  the class extends `ModelBase`.
  A subsequent entity-preparation experiment with pointer-keyed uniform caching
  and dirty-slot uploads was rejected after live measurement: it regressed to
  ~0.133-0.137 ms mean preparation because animated poses still missed often
  and scattered dirty slots almost always fell back to full uploads. The
  retained preparation work instead uses a lane-parallel indirect-input hash,
  avoids allocating a topology-missing vector on the all-present hot path and
  computes each modelview determinant once. In the final 165-mob validation
  mean entity preparation was ~0.083-0.085 ms versus the preceding
  ~0.110-0.111 ms, with zero corrupt/invalid records and correct visuals.
- **Every migration step is an A/B performance experiment.** Measure the same
  scene before and after with client ms/frame, feed bytes/s, records/s, draw or
  pose counts, present fps and worst-frame time. A semantic replacement ships only
  when it is neutral or faster in the scenes it replaces; if it is slower, the
  generic fallback stays enabled until the regression is explained.
- **Mod compatibility is part of correctness.** A native path is not "done" when
  vanilla works; it must either keep working when mods supply data through the
  same vanilla/Forge funnel, or deliberately fall back without disappearing.
  Silent invisible content is worse than a slow captured draw.
- **The final shape is `capture=auto`, not capture everywhere.** `auto` keeps the
  long-tail fallback for category-C code. `off` may be offered for pure-native
  testing/performance, but only after unsupported content has an explicit policy
  (hidden by user choice, placeholder, or logged-once skip).

## Status and lessons (2026-11-09)

- **Native loading screen:** Rust draws Forge's splash layout from `splash.properties`,
  `ProgressManager` bars, heap use and the `SplashProgress.confirm` prompt. Java
  publishes snapshots into a shared seqlock block (`rv_loading_block`, mapped once),
  with no FFI call per update. "Finished" is a flag in the same block, and the
  first real Java frame also ends it. Forge's splash is stood down through its own
  disabled mode (only the `enabled` read is redirected; the user's config is not
  rewritten). `splash.properties` `enabled=false` still means "no splash", native
  included.
- **Removed:** the Java splash capture (`splashFrame`/`splashFrameEnd`, the
  `drawVanillaScreen` bracket, and the `Display.update` / `SDL_GL_SwapWindow` swap
  wrappers) along with the splash-thread ownership logic. Replaced by one guard:
  only the client thread, recorded at `GuiCapture.attach`, may write capture state.
- **Lesson — no class loading from background threads during launch.** The loading
  thread's first `Class.forName(ProgressManager$ProgressBar)` raced Foundation's
  transformer registration (`ConcurrentModificationException`). The loader then
  marked the class invalid for the rest of the session, and the game crashed when Forge
  first used it. Rule: background threads never load game/Forge classes. The client
  thread hands over references (`LoadingScreen.attachProgress` at
  `SplashProgress.start`), and reflection reads only the classes of objects already
  handed over.
- **Panorama fix:** two bugs. Real draws were being skipped (`dropping()`) during the
  offscreen pass, so the texture copy read nothing — `dropping()` now honours
  offscreen state, and masks follow it via `syncMasks()`. The old swap wrapper had
  recorded the client thread as the "splash thread", so the viewport/FBO hooks
  ignored it.
- **GL mirror drift (`state_block`) fixed:** `suppressEnd` restores the mirror's
  logical masks instead of forcing `true`, and `GlMirror.verify()` runs after the
  HUD suppression scope closes.

- **Native panorama and `Gui` helper rects** landed (see the inventory). Two lessons from
  the rect runs:
  - Runs that use GL's *current colour* must also flush when the tracked colour changes:
    `GlStateManager.color` updates the tracked colour before its GL op, and only glyph
    runs used to flush on it (dark buttons).
  - A first-use texture readback must happen while real GL still holds the draw's
    binding. Flushes fired from a bind op run after the real `glBindTexture`, so a
    readback at flush time read the *next* texture (garbled title logo). Rect runs now
    capture their bindings when they start.

## Next steps (recommended order)

1. **Finish retiring `EntityRepeat`.** It is default-off; `entityRepeat=true` is
   only a temporary opt-in benchmark control. Next delete the cache/splice machinery
   after one final default-off validation matrix, and keep semantic pose compression
   moving: node-delta, sparse-placement, first-person pose-cache compression,
   stream-ordered repeat batching and moved node+placement deltas are implemented
   and validated. Never replace byte-window replay with another whole-feed replay
   mechanism.
2. **Coverage/source attribution** (see "Measuring coverage"): submitted-feed tag
   accounting now splits semantic, generic and other bytes/records and follows
   `GUI_REF` to the record it stands for. The remaining measurement gap is
   keying fallback traffic by source the way `GuiStats` does, so real modpacks
   can rank the exact renderers still needing semantic ports.
3. **Capture-module boundary:** create the planned facade and `off | auto | always`
   policy before removing more shared pieces. Native/semantic systems must work
   when the module is off; generic capture must no longer be an implementation
   dependency of semantic rendering.
4. **Close the remaining vanilla-visible gaps, with fallback correctness first:**
   - `JavaModelCapture` replace mode is already the default. Keep validating the
     fallback matrix and measure the residual generic entity/TESR traffic; do not
     reintroduce byte-window replay as a substitute for semantic coverage.
   - Re-run the first-person hand matrix and fix/confirm the non-producing
     vanilla-fallback path noted in STATUS.md. Covered simple arms/items are
     native; maps, TEISR items, enchant glint, custom player renderers and failed
     model exports must either render correctly through fallback or be explicitly
     category-C.
   - Finish common vanilla TESRs semantically where practical: chests, signs,
     banners, beds, skulls, shulker boxes, enchant-table book and beacon beams.
     Arbitrary mod TESRs stay generic.
   - Finish the GUI gaps that affect ordinary screens: item overlays,
     `GuiTextField` colour-logic-op selection, and any missing `Gui`/`RenderItem`
     helper cases. JourneyMap minimap geometry and HEI nine-slice/sprite
     drawables are the current modded hot spots to measure before investing.
   - Decide the explicit policy for raw VBO/VAO draws, renderbuffer/textureless
     FBOs, render-to-texture chains and custom GLSL. These cannot all become
     native; they need either a reliable generic fallback or a documented
     pure-native limitation.
5. **Performance hardening is part of every port, not a later cleanup:**
   no per-draw GL queries, no duplicated GL work, bounded feed bytes, reused
   geometry/pose/material state, no per-frame readbacks, and near-zero hook cost
   when capture is unused. Use `CaptureTimer` and the perf line before/after.
6. **Validation matrix before changing defaults:** stock Cleanroom and wide-IDs;
   with/without gl46core/Celeritas; vanilla entities/TESRs/items; inventory,
   hotbar, tooltips and text fields; first-person use animations; F3+T resource
   reload; dimension round trip; target modpack GUI/TESR scenes. Compare visuals
   and performance against the capture baseline.
7. **Only then flip the default:** generic capture becomes `auto` fallback. A
   pure-native `off` mode can be exposed once unsupported content has an explicit
   placeholder/log/hidden policy. Complete removal of generic capture is not the
   compatibility goal unless category-C content is intentionally abandoned.
8. **Splash performance: low priority.** It already uses no FFI, runs only while
   loading, and costs a ~30 Hz few-hundred-byte snapshot in Java plus ~20–30 small
   meshes per frame in Rust. The one cheap fix worth doing: skip publishing
   identical snapshots so Rust doesn't rebuild an unchanged frame.

## Inventory — what uses which path today

| Area | Path today | Hooks / classes | Notes |
|---|---|---|---|
| Terrain (blocks, fluids, biome tints, light, AO) | **Native** | `WorldFeed` → `world.rs` mesher | Block models/textures read from the jars by Rust |
| Sky, clouds, sun/moon, lightmap, fog | **Native** | `CameraCapture`, `FogCapture` | |
| Weather (rain/snow) | **Semantic** | `EntityCapture.weather` → `weather.rs` | |
| Selection box | **Semantic** | `RenderGlobalMixin.drawSelectionBox` | |
| Vanilla post effects | **Semantic** (id only) | `EntityRendererMixin.loadShader` → `post.rs` | |
| Text (all `FontRenderer` output) | **Semantic** | `FontRendererMixin` → `TAG_GUI_TEXT` | Glyph list, Rust rebuilds quads |
| Particles (base `renderParticle`) | **Semantic** | `ParticleMixin` | Custom particle renderers fall back to generic |
| Loading screen (Forge splash) | **Native** (verified 2026-11-09) | `LoadingScreen` → shared loading block → `loading.rs` | Forge's splash thread is stood down; `confirm()` prompts are native; no FFI per update |
| `ModelBase` entity models | **Semantic/native by default** | `JavaModelCapture`, `EntityModels.writeMatrixPose`, `ModelRendererMixin` | Model trees are exported once and per-frame poses come from the mod's own animation code. `rustvulkan.javaModels` now defaults to `replace`; `off` and `compare` remain debugging controls. Custom render overrides, failed exports and non-`ModelBase` renderers fall back to generic capture |
| Entity fire, leashes, nameplates | **Mixed** | `TAG_ENTITY_FIRE`, `TAG_LEASH`, `TAG_NAMEPLATE` → `entity_fire.rs`, `entity_leash.rs`, `entity_text.rs` | Fire is native only for entities already using pose replacement; leash/nameplate semantic pieces exist alongside the entity capture/fallback machinery |
| **Entities and tile entities (TESR)** | **Generic by default; mixed in pose-replace mode** | `EntityCapture`, `EntityModels`, `RenderGlobalMixin.renderEntities`, `TessellatorMixin` | Arbitrary TESR/entity GL remains the largest generic consumer. Most vanilla mobs and `ModelBase` content can render semantically once pose replacement is enabled and validated |
| Entity shadows | **Semantic/native** (+ generic fallback) | `NativeShadow` → `TAG_ENTITY_SHADOW` | Fixed vanilla disc algorithm over entity state |
| Glowing-entity outlines | Generic replay | `EntityCapture.outline` | Fixed vanilla algorithm, so it is a category-A candidate rather than a permanent fallback |
| Block-break cracks | **Semantic** (+ generic fallback) | `RenderGlobalMixin.drawBlockDamageTexture` → `NativeDamage` → `TAG_BLOCK_DAMAGE` (69) → `block_damage.rs` | `(pos, stage, stateId, packedLight, sideMask)` per damaged block — Java resolves `getActualState`, `getPackedLightmapCoords` and `shouldSideBeRendered` (the world may live on a Rust thread the render side can't query); Rust retextures the state's quads into `destroy_stage_<n>` with the multiply blend + polygon offset `preRenderDamagedBlocks` uses. Falls back to the `GuiCapture.Scope.CRACK` capture when the native path can't run |
| First-person hand / held item | **Mixed; native path depends on pose-replace mode** | `ItemRendererMixin` → `FirstPersonCapture` → `TAG_FIRST_PERSON` (63) | Covered empty-arm and baked-item cases can be native. Maps, TEISR/built-in-render items, enchant glint, custom player renderers and failed model exports remain fallback cases; the fallback must be live-verified before capture policy changes |
| **GUI screens, HUD, items in slots, tooltips** | **Mixed** | `GuiCapture`, `GuiMixin`, `RenderItemMixin`, `FontRendererMixin`, `TessellatorMixin` | Text, standard helper rects and baked GUI items are semantic/native; raw mod GUI geometry and remaining overlays still use generic capture |
| World-load screen | Generic | `LoadingScreenRendererMixin` | |
| Entity-render byte replay cache | **Fragile optimization** | `EntityRepeat` + `FeedBuffer.splice` | Optional performance layer over the paths above. It has no distinct wire tag; it reinserts the captured byte window directly. Scheduled for removal once pose-path A/B measurements show no regression |
| Main-menu panorama | **Native** (verified 2026-11-09) | `GuiMainMenuMixin` → `TAG_GUI_PANORAMA` (49) → `panorama.rs` | Vanilla `renderSkybox` is cancelled for the exact `GuiMainMenu` class with vanilla panorama paths; Rust renders the 64-pass cube and blur into its own 256² texture and draws the final quad in GUI order. No GL passes, texture copy or readback. Subclasses, swapped faces or `-panorama` fall back to the generic path below |
| Main-menu panorama (fallback) | Generic | `GlStream.glViewport` → offscreen gate, `FramebufferMixin` | Skybox and blur passes run on GL in a 256² corner; the final quad's texture is read back every frame |
| `Gui` helper rects (`drawRect`, `drawGradientRect`, `drawTexturedModalRect` x3, custom-size modal rects) | **Semantic** (verified 2026-11-09) | `GuiMixin` → `TAG_GUI_RECTS` (50) → `gui_rects.rs` | Buttons, text boxes, sliders, settings screens, containers, the HUD and most mod GUIs. The helper is cancelled (no Tessellator work or GL draw) and re-applies the GL state it would leave behind. Runs batch like glyph runs (flush on any state op, colour change or other record) and capture texture bindings when the run starts. `-guirects` restores the Tessellator path. Not yet handled: `GuiTextField`'s selection highlight uses a GL colour logic op |
| Raw GL in mod classes | Generic | `GlTransform` (bytecode rewrite) → `GlProxy` / `GlStream` | Reaches FML and mod code; permanent category-C compatibility path |
| Textures for captured draws | CPU upload capture + file-backed resources, with readbacks only where no CPU/source path exists | `EntityTextures`, `TAG_RESOURCE_TEXTURE` | Remaining readbacks are transitional and must not be added to new paths |

## Can it go native — and stay native when mods are added?

The test for each area: does the mod hand vanilla **data**, or does it run its own
**rendering code**? Data-driven content stays native no matter how many mods add
more of it. Code-driven content can only be native if someone reimplements that
code, either per mod or per library.

### A. Native, and stays native with mods (mods supply data through vanilla systems)

- **Blocks and terrain:** already native. Any mod block with a JSON/baked model is
  just more data. Custom `IBakedModel` quads can be exported as quads too.
- **Items:** baked item models (JSON, layered sprites, enchant glint) are data. That
  covers items in hand, in slots, on the ground and in item frames.
  `TileEntityItemStackRenderer` (TEISR) items are code → category C.
- **Entity models built on `ModelBase`/`ModelRenderer`/`ModelBox`:** most mod mobs
  use this. `EntityModels` already exports these trees once. Each frame sends a pose
  (node transforms after the mod's own `setRotationAngles`), so mod animations keep
  working because the mod's CPU code still computes them. Subclasses that override
  `render` fall back to generic (already enforced).
- **GUI building blocks:** `Gui.drawTexturedModalRect`,
  `drawModalRectWithCustomSizedTexture`, `drawRect`, `drawGradientRect`, the
  9-slice button/widget textures, `FontRenderer`, and
  `RenderItem.renderItemAndEffectIntoGUI`. Most mod GUIs (machines, containers, JEI-style
  overlays) are built from these calls. Hooking them semantically (texture path + rect
  + colour) makes those screens native with no GL-state mirror. Raw Tessellator use
  inside a GUI still needs generic capture.
- **HUD:** vanilla HUD elements and most mod overlays use the same `Gui` helpers and
  fonts.
- **Particles:** the base sprite path is already semantic, and mods using
  `TextureAtlasSprite`-based particles stay native.
- **Shadows, block cracks, fire, leashes, glowing outlines, selection, weather:** fixed
  vanilla algorithms over data. Port them once and they cover every entity/block.
- **Main-menu panorama:** six textures plus a fixed algorithm. Native when the screen
  is vanilla `GuiMainMenu` and the vanilla skybox call runs. A mod replacing or
  cancelling it falls back to generic capture.

### B. Native per *library*, not per mod

Many mods share a model/animation library. One exporter per library covers every
mod using it — same principle as A, for a non-vanilla data format. Candidates
(confirm usage before investing): GeckoLib (1.12 builds), LLibrary/Citadel-style
tabula models, OBJ/B3D models loaded through Forge's model loaders (already baked
quads → A).

### C. Stays generic capture (arbitrary rendering code)

- TESRs, TEISRs and entity renderers with hand-written GL or Tessellator code (magic
  effects, multiblock visuals, beams, custom screens such as computer monitors).
- Mod GUIs drawing raw Tessellator geometry, custom scissor/stencil tricks, or
  render-to-texture.
- Display lists and immediate-mode effects. (Mod-owned framebuffers with 2D
  texture colour attachments ride the `TAG_FBO` GPU lane since Nov 17 —
  renderbuffer/textureless FBOs, and VBO/VAO draws with unmirrorable contents,
  keep the readback floor.)
- Mods using their own GLSL shaders. These are not capturable at all (the shader
  program is GL-specific), so they stay a documented limitation. Policy: draw what can
  be captured, skip the rest, and log once.

C shrinks over time with two optional tools: Fugue-style **per-mod adapters** for
popular mods (small mixins that read the mod's already-computed render values instead
of its GL output), and the **public render API** (below) for mods that opt in.

### D. Not native by design

Renderer replacements (OptiFine, Celeritas/Vintagium, Nothirium, Celtium) and shader
packs: yield per "Renderer-mod coexistence" in PLAN.md.

### Summary

Most of what mods *add* (blocks, items, ModelBase mobs, standard particles, GUIs
built from `Gui` helpers, text) is data flowing through vanilla systems. Once
categories A and B are native, that content stays native automatically, whatever
the modpack. Generic capture remains a long-tail compatibility layer for category C.
It is not the main renderer, so its maintenance cost (GL-state fidelity) stops
growing with the modpack.

## Measuring coverage and migration performance

`rustvulkan-feed-stats` now accounts records exactly as submitted batches leave
`FeedBuffer.flush`: records later rewound into GUI references are not counted,
spliced blobs are counted, and a `GUI_REF` is attributed to the embedded draw-family
tag (`refparticles`, `refguiText`, `refguiDraw`, ...). The stats line reports
semantic-draw, generic-draw and other bytes/records plus that per-tag breakdown.
This is wire coverage, not yet source coverage: the remaining measurement work is
to key fallback traffic by source, the way `GuiStats` already attributes draws to
`gui:GuiButton`, `mc:ParticleManager`, `forge:ForgeHooksClient` and so on. Target:
generic records only from category-C sources.

The first wide-IDs 165-mob measurement showed why this ordering matters. In steady
two-second windows semantic draw traffic was roughly 17-20 MiB/s while generic draw
traffic was only ~1.5 MiB/s; native consumption was ~21-22 MiB/s. The largest
semantic resends were particle snapshots (~7-9 MiB/s), entity shadows (~3.3-3.6
MiB/s), the compressed pose stream (~5 MiB/s), GUI rects (~1.4 MiB/s) and GUI text
(~0.4-0.8 MiB/s). Generic `GUI_DRAW` references were only ~0.27 MiB/s. The next
wire reduction is therefore not another generic-capture optimization: it is moving
particle interpolation/state retention into Rust or sending per-tick diffs, then
applying the same measurement-driven treatment to shadows and other repeated
semantic records.

Coverage alone is not enough: a migration can reduce generic draw count while
increasing Java CPU time. For every native/semantic replacement, record the same
scene before and after with:

- client ms/frame and worst frame over a fixed window
- feed bytes/s and records/s
- native, semantic and generic record counts by source
- entity pose count / GUI draw count as appropriate
- Rust present fps and GPU frame time where available
- capture/render hot functions from `CaptureTimer` or the perf line

The acceptance bar is **neutral or faster end-to-end**, not merely fewer GL calls
or fewer captured records. If a semantic path is slower, either optimise it or
keep that content on the generic fallback until it is. In particular, removing
`EntityRepeat` must be paired with semantic-pose optimisations that recover its
measured entity-scene win; correctness improves immediately, but the user-visible
frame rate must not drop.

## Capture module plan

### Structure

As of 2026-11-23 this module split is still unimplemented: there is no
`com.rustvulkan.capture` package, facade or independent capture mixin config. The
structure below is the required boundary before generic capture can become an
optional fallback rather than shared infrastructure.

- Same jar, own package `com.rustvulkan.capture` (sub-packages `gl`,
  `gui`, `entity`, `splash`), own mixin config (`mixins.rustvulkan.capture.json`),
  own transformer registration, and one facade with an `off | auto | always` policy:
  - `off`: pure-native mode. No bytecode rewrite, no capture mixins applied, no
    mirror. Category-C content is not drawn.
  - `auto` (default): capture only what no native/semantic path covers.
  - `always`: debugging — capture everything, including what native paths cover.
- **Moves in:** `GlTransform`, `GlProxy`, `GlStream`/`GlStreamTable`, `GlMirror`, the
  generic parts of `GuiCapture` and `EntityCapture`, `EntityTextures`,
  `EntityDrawState`, `ShadowCapture`, `VanillaOff`, `CaptureTimer`, `GuiStats`, and
  the capture-only mixins (Tessellator, vertex uploader, `GlStateManager`
  list/immediate/texture hooks, `Framebuffer`, `LoadingScreenRenderer`).
- **Stays outside:** world feed, camera/fog, semantic text/particles/weather/selection,
  entity models and poses, native loading screen, window bridge. These talk to the
  module through a small interface (frame begin/end, "this draw is handled natively,
  skip it").
- A later split into a separate optional jar stays possible because of the package
  and mixin-config boundary.

### Performance rules

1. **No regression when changing architecture:** a stability or compatibility
   migration is accepted only when its replacement path is neutral or faster in
   the same measured scene. This explicitly includes removing `EntityRepeat`: its
   cost must be recovered through semantic pose/model optimisations, not accepted
   as a frame-rate loss.
2. **Near-zero cost when unused:** every hook checks one static boolean first, and
   with policy `off` the transformer leaves classes untouched.
3. **No GL queries on the per-draw path:** use the mirror/authoritative Java state
   while the stream is live. Audit matrix reads, clear-state reads, texture binding
   lookups and first-use texture discovery.
4. **No duplicated rendering work:** once a draw is handled natively/semantically,
   cancel the vanilla geometry construction where it is safe to do so and keep the
   fallback byte capture inert for that draw.
5. **Small records:** keep SAME-record dedupe, pose dedupe, group merging, shared
   state definitions and cached unchanged state blocks. Reuse semantic state; never
   reintroduce whole-feed byte-window replay as a performance mechanism.
6. **Remove transitional readbacks:** per-frame `glGetTexImage` for non-main
   framebuffer blits and first-use texture readbacks are temporary. Prefer
   resource-path loading (`TAG_RESOURCE_TEXTURE`), CPU upload payloads, or the
   `TAG_FBO` GPU lane.
7. **Shrink coverage:** each native/semantic path from category A removes its
   content from generic capture entirely, which is the largest performance lever
   of all.

Every step gets measured with `CaptureTimer`, the perf line and the coverage
counter before and after. Numbers go in STATUS.md with the scene and settings.

### Loading-screen fallback (inside the module)

Forge's splash is native, and Forge's own splash thread is stood down. A loading-screen
replacement mod (Custom Loading Screen, FluxLoading, …) would otherwise be
invisible. The fallback activates automatically when something presents frames
while Forge's splash is stood down. It marks one frame per swap from the presenting
thread, which is the only writer while the client thread is blocked in loading. It
uses the same GUI capture as menus, with no per-mod code.

### Public render API (opt-in for mod authors)

A small optional Java API in this mod — `image(path, rect, uv, argb)`, `rect`,
`text`, `present()` — writing to a shared block. No GL-state syncing: the mod says
*what* to draw, not how GL should draw it. For most loading screens and overlays it
is a few dozen lines on the mod's side, guarded by a "rustvulkan present?" check so
the mod still runs without it. This is the preferred path for active mods. Capture
covers mods that never adopt it.

### Phases

1. **Correctness/performance baseline:** record the current benchmark scenes,
   then remove or permanently dev-disable `EntityRepeat` only together with the
   semantic-pose optimisations needed to keep those scenes neutral or faster.
   Verify with `gradlew check`, the bridge check, Rust tests and a live run.
2. **Coverage counter and capture-module boundary:** add the facade, policy and
   mixin config with no behaviour change; prove semantic/native paths still work
   with capture off in controlled scenes.
3. **Fallback correctness matrix:** first-person hand, item overlays, vanilla
   TESRs, text fields, resource reload, dimension changes and modded GUI hot
   spots. A fallback may be slower, but it may not disappear.
4. **Measured category-A/B follow-ups:** use coverage numbers to choose the next
   semantic port or library exporter. Current likely candidates are common vanilla
   TESRs, glowing outlines, remaining item/overlay cases, JourneyMap/HEI GUI funnels
   if measurement justifies them, and GeckoLib/Citadel-style model exporters if the
   target packs use those libraries.
5. **Loading-screen replacement fallback** inside the module.
6. **Public render API** for active mods that can opt in.
7. **Policy flip:** make `auto` the normal compatibility mode. Expose `off` only
   after unsupported category-C content has an explicit user-visible policy and
   pure-native scenes meet the no-regression bar.

## Open questions

- Which library exporters (category B) matter for the packs people actually run.
- Whether `off` should be offered to end users, or only for testing.
- What to show for uncapturable GLSL content: skip silently vs a visible placeholder.
