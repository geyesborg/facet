# Rust + Vulkan Renderer as a Cleanroom Mod — Plan

> Written during the Devin session on 2026-11-01/02. See STATUS.md for what has
> actually been built and where it stands, and CHAT_HISTORY.md for the discussion.

## CURRENT DIRECTION — Java-owned wgpu renderer (Matthew, 2026-12-02)

This supersedes the Rust-renderer goal below (kept as history).

**Ownership.** The renderer moves from Rust to Java. Java 25 holds the scene and
records the GPU work through wgpu-native (FFM bindings in `javagpu/`, the
`JavaGpuProbe` window). No custom Rust renderer, feed protocol, replicated scene or
wire tags in the end state. wgpu-native stays: it is the GPU abstraction (like a
driver), knows nothing about Minecraft, and could be swapped for raw Vulkan later.
Rust code of our own stays only where a measurement shows it is significantly
faster (heavy multithreaded or hot compute); default to Java, justify Rust with a
number. Java is nearly as fast, and removing the Rust<->Java sync and FFI/JNI
crossings is the point.

**Native GUI/HUD/text.** Glyph instances expanded in the shader, rect instances,
item quads, batched draws — the design `gui.wgsl` proved, but the data never
leaves Java. Vanilla and mod calls are converted at the funnel and the vanilla
path is cancelled; the mod never knows.

**Two layers.**

```
mod calls vanilla method
  ├─ fits a semantic funnel → native instance, vanilla cancelled   (fast, most content)
  └─ doesn't fit → vanilla runs → Tessellator / immediate mode
                   → which WE implement → native batch anyway      (correct, universal)
```

- *Semantic funnels* (intent-preserving, no GL state needed):
  `FontRenderer.renderString` → glyph instances; `Gui.drawRect`/gradient/textured →
  rect instances; `RenderItem.render*IntoGUI` → item quads; Forge tooltip utils →
  rect + text + item composition. Matrices and colour are the only reads.
- *API implementation* (everything else): Tessellator/BufferBuilder vertex data
  straight into the frame batch; immediate mode accumulated per `glEnd`;
  `GlStateManager` is a state machine we own and define. In the GL-less end state
  these are not a foreign API being snooped on — they are our implementation
  surface, a compatibility runtime (like VulkanMod's GL emulation), not capture.

**Rules.**
- *Cancel only when exact.* Each semantic hook reproduces vanilla precisely,
  including the GL state vanilla leaves behind for the next caller (the
  `GuiMixin` state re-application pattern). Anything that doesn't fit (bidi,
  strikethrough/underline, subclassed FontRenderer, odd state) declines and vanilla
  runs into the API layer. Nothing is ever unrenderable; nothing needs to know
  which mod is installed. Coverage grows by promoting funnels, never by
  mod-specific hacks.
- *No state archaeology.* Reading ~60 GL values per draw into a 908-byte record,
  deduplicating and versioning it, dies. The residual API path reads the in-process
  state machine directly at batch time (in GL-less mode: `GlState`, never the
  dead `GlMirror` fields).
- *Disposition of `GuiCapture`.* Wire machinery (state dedup, mesh retention,
  slots, tags, replay caches) is removed; scope/FBO-boundary knowledge survives as
  documentation; the immediate-mode accumulator becomes a vertex builder feeding a
  batch, not a capture feeding a wire.

**Improve vanilla while porting.** Each ported system should use current Java
(records, sealed types, pattern-matching switches, FFM `MemorySegment`/`Arena`
instead of NIO buffers, virtual threads or structured concurrency for background
work, the Vector API where it measurably helps) and current wgpu (persistent
buffers instead of per-frame re-uploads, instancing, indirect draws, storage
buffers instead of per-draw uniforms, fewer pipeline/bind-group switches). Keep
behavioural parity; take speed and simplicity wins where they are free.

**Order.** 1) text + rects + item icons fully native in Java wgpu, tessellator
floor underneath (done in the probe, 2026-12); 2) terrain: vanilla's Java chunk
compile feeds persistent per-chunk wgpu buffers drawn from vanilla's visible
list (in progress — compare compile speed against the Rust mesher before deciding
where meshing lives); 3) entities, particles, sky/fog/lightmap; 4) retire the Rust
renderer and feed.

## Goal (historical, 2026-11)

Ship a normal Cleanroom 1.12.2 mod (one jar in `mods/`) whose Java layer is a thin
shim, and whose entire render path — window presentation, terrain, entities,
particles, GUI — runs in Rust on Vulkan. Java keeps the game: tick loop, input,
world logic, registries, networking, Forge mod compat.

This is the "hostile takeover" architecture: Minecraft-the-game stays on the JVM,
Minecraft-the-renderer leaves entirely.

## SDL in Rust — yes

Cleanroom 0.7.x windows via **SDL3** (with LWJGL 3.4.3 on top for GL contexts).
SDL works great from Rust:

- The `sdl3` crate provides safe-ish bindings; raw FFI is always available since
  SDL is plain C ABI.
- `SDL_Vulkan_CreateSurface(SDL_Window*, VkInstance, ...)` creates a Vulkan
  surface on an SDL window — the standard Rust+SDL+Vulkan path.

**The wrinkle:** the SDL window is created on the Java side by Cleanroom, and SDL
requires a window to be created with `SDL_WINDOW_VULKAN` to accept a Vulkan
surface — and that flag conflicts with `SDL_WINDOW_OPENGL`. Two ways to solve it:

1. **Small Cleanroom patch** (preferred): create the window with
   `SDL_WINDOW_VULKAN` instead of `SDL_WINDOW_OPENGL` when a flag/property is
   set, and move the GL context elsewhere. Java then never needs GL on the
   visible window.
2. Rust creates its own SDL window and Java keeps a hidden one — ugly; two
   windows fighting over input/focus. Rejected.

**Confirmed in practice (2026-11-02):** attaching a Vulkan swapchain to the
GL-owned window fails with `VK_ERROR_NATIVE_WINDOW_IN_USE_KHR` on NVIDIA. Decision:
option 1, implemented as mixins from the mod itself (no separate Cleanroom build),
so the main window is Vulkan-flagged and the GL context lives on a hidden
"GL host" window.

Input stays Java-side: Cleanroom already forwards SDL events into the LWJGL2
input path, so keyboard/mouse/hand/controller code is untouched. Rust never
pumps SDL events — it only needs the native window handle (HWND, passed over FFI
as a long) to create the surface, and then presents directly.

**Revised (2026-11-01, Matthew):** the window takeover is postponed to M6. Through M2–M5 the
game window stays pure GL/vanilla and the renderer draws into its own debug window (winit, own
thread) for side-by-side comparison. At M6, when vanilla no longer renders through GL, pick the
takeover method (GL/Vulkan interop preferred; hidden GL host; or an upstream Cleanroom hook).
Mod-only — no Cleanroom fork. See STATUS.md.

## Architecture

```
┌────────────────────────────── JVM (Cleanroom 1.12.2) ──────────────────────────────┐
│  Vanilla game logic · Forge mods · SDL3 window + input pump                        │
│  ┌─────────────┐   ┌──────────────┐   ┌───────────────────────────┐                │
│  │ Mod init    │ → │ Mixins: kill │ → │ World-mirror feed:        │                │
│  │ (forge mod) │   │ vanilla      │   │ chunk updates, entities,  │                │
│  │             │   │ render path  │   │ camera, time, GUI state   │                │
│  └─────────────┘   └──────────────┘   └───────────────────────────┘                │
└──────────────────────────────────────────│─────────────────────────────────────────┘
                                   FFI boundary (FFM, Java 25)
                          few fat calls: loadNative, flushUpdates, tick, resize
┌──────────────────────────────────────────│─────────────────────────────────────────┐
│                              Rust (native .dll/.so)                                │
│  ┌───────────┐  ┌────────────┐  ┌───────────┐  ┌──────────┐  ┌───────────────────┐ │
│  │ Window    │  │ World      │  │ Lighting  │  │ Mesher   │  │ Vulkan renderer   │ │
│  │ surface   │  │ mirror     │  │ engine    │  │ + culling│  │ (wgpu or ash)     │ │
│  │ + present │  │ (sections, │  │ (Rust-    │  │          │  │ terrain/entity/   │ │
│  │           │  │ entities)  │  │ side copy)│  │          │  │ particle/GUI pipes│ │
│  └───────────┘  └────────────┘  └───────────┘  └──────────┘  └───────────────────┘ │
└────────────────────────────────────────────────────────────────────────────────────┘
```

## FFI boundary

Cleanroom runs Java 25 → use **FFM (`java.lang.foreign`)**, not classic JNI.
Cheaper calls, no JNI glue boilerplate, `MemorySegment` shared buffers.

Calls (all coarse-grained):

| Call | When | Payload |
|---|---|---|
| `rv_init` | first frame | HWND + HINSTANCE, window size |
| `flushUpdates` | end of tick / before render | queued block/light/entity changes into a shared `MemorySegment` buffer |
| `rv_frame` | per frame | window size now; later camera pos/dir, tick delta, weather, GUI/HUD state |
| `resize` | window events | new dims (currently folded into `rv_frame`) |
| `rv_shutdown` | game exit | — |
| `rv_last_error` | after any failure | copies the last native error text into a Java buffer |

Update queue lives in a shared buffer Java writes and Rust reads — one crossing
per tick regardless of update count. Return path: Rust only ever hands back
stats/errors; geometry never crosses.

## What Java keeps (the shim)

- Forge mod entrypoint, config, keybinds for renderer options.
- Mixins to neuter the vanilla render path: `Minecraft.runGameLoop` render
  section, `EntityRenderer.renderWorld`, `RenderGlobal`, `GuiIngame`,
  `ScreenShotHelper`, `TextureManager` binding (textures ship to Rust as raw
  pixels instead).
- World-mirror feed: hooks on chunk load/unload (send whole sections), block
  state changes, light changes, entity spawn/despawn/pose, weather/time.
  Everything goes on the dirty queue; nothing crosses per-event.
- SDL window creation (with the `SDL_WINDOW_VULKAN` mixin) and event pumping.

## What Rust owns (the renderer)

Everything `RenderGlobal` + `EntityRenderer` + `GuiIngame`/`GuiScreen` used to do:

- **Terrain**: section meshing, frustum + occlusion culling, sorted
  translucency, fog.
- **Entities & block entities**: models, animations, chests/signs/etc. This is
  the biggest single chunk of work — vanilla's entity renderers are ad-hoc and
  numerous.
- **Particles**: emitter list mirror + instanced quads.
- **Sky/weather**: sun/moon/stars, clouds, rain/snow.
- **Hand + first-person items**, held-map rendering.
- **GUI**: HUD (hearts, hunger, hotbar, XP, boss bar, chat, F3 debug), all
  screens (inventory, pause, menus). Reimplement `Gui.drawRect`/`drawTexturedModalRect`/`FontRenderer` as a Vulkan UI layer. Fonts need a rasterizer (`ab_glyph`/`cosmic-text` reading MC's font textures).
- **Lighting**: Rust-side light engine (its own section light data, propagated
  natively — the dirty-queue pattern means cascades never touch Java).
- **Debug** (F3 screen content) — needed for your own iteration early.

### Suggested crate layout

- `bridge` — FFI surface, shared-buffer protocol, FFM-safe API
- `mirror` — world state mirror: sections, block states, entities, light
- `mesh` — mesher + culling
- `light` — light propagation
- `render` — Vulkan pipelines (terrain, entity, particle, gui), present loop
- `ui` — GUI/HUD reimplementation
- `window` — surface + resize handling

Renderer backend: **wgpu** for velocity (safe-ish, Vulkan on every desktop
target, keeps DX12/Metal as escape hatches); drop to `ash` if you need explicit
control later.

## Mod compatibility reality check

> Superseded in practice by the capture path: see `docs/CAPTURE.md` for what is
> captured today, what can go (and stay) native with mods installed, and the capture
> module plan.

- Mods that only add content (blocks, items, worldgen, recipes, gameplay) work
  untouched — they live on the Java side.
- Mods that **render** through vanilla GL will draw nothing or crash: anything
  doing immediate-mode GL, TESRs, or HUD overlays. This is the same compat story
  VulkanMod has: acceptable for a renderer replacement, but it'll be a per-mod
  whitelist/API over time.
- Other renderer mods are *replaced*, not combined.
- Escape hatch if compat matters later: keep a GL context rendering non-world
  content to an FBO and composite it in Vulkan — deferred decision, don't build
  it now. (The hidden GL host window from the M1 fix is the natural place for
  that context.)

## Build & packaging

- `cargo build --release` → `rustvulkan.dll` (cdylib)
- Gradle bundles the native into the jar under `natives/`; Java shim extracts to
  a temp dir and loads via FFM `SymbolLookup.libraryLookup`.
- CI builds for Windows + Linux natives, both in one jar (name-mangled per-OS).
- Dev loop: `gradlew reobfJar`, copy jar into the Prism instance, launch.
  `-Drustvulkan.lib=<path>` points at a freshly built native without repackaging;
  `-Drustvulkan.disable=true` turns the whole mod off.

## Milestones

1. **Skeleton** — mod jar loads native, opens the Rust debug window, renders via
   Vulkan. Proves the whole pipeline end-to-end. (Done; window takeover moved to M6.)
2. **Terrain** — world mirror for sections, mesher, one textured pipeline,
   camera fly-through renders real chunks.
3. **Lighting + culling** — Rust light engine, occlusion culling, translucency.
4. **Entities/block entities** — player, mobs, chests; animation support.
5. **Particles, weather, sky, hand.**
6. **GUI/HUD** — fonts, HUD, screens; then turn off vanilla's GL rendering and take
   over the game window (debug window goes away). (Game is "playable" after this.)
7. **Polish** — config screens, F3 debug, resource/shader-pack story, perf pass.

Sizing: this is a multi-month project at Devin-session scale. M1-M2 alone is a
solid first deliverable that proves the risky parts (SDL takeover, FFI protocol,
mirror sync) before the long tail of content.

## Risks / open questions

- **Mirror drift** — missed update types (explosions, pistons, fluids, modded
  direct chunk writes). Mitigate: dev-mode checksums of Rust vs Java sections,
  full resync on chunk load, additive-only queue with ordering.
- **Entity rendering breadth** — vanilla has ~80 entity renderers + every mod's.
  Budget for it; it's where the schedule lives.
- **Texture/atlas handling** — MC's texture stitching happens Java-side; plan is
  to ship stitched atlas pixels to Rust once per resource reload.
- **SDL window flag** — handled by the window-ownership mixins (in progress).
- **Fullscreen/display-mode quirks** — SDL handles most, but this is classic
  long-tail territory.

## M4 design: entities, tile entities, particles (decided 2026-11-02)

Vanilla and mod entity rendering is Java code (ModelBase boxes, setRotationAngles, armour and
item layers, TESRs, Forge render events). Reimplementing it per model in Rust would not scale to
mods. Instead the Java side keeps running the game's own renderers, and we capture what they emit:

1. **Capture, don't reimplement.** During `RenderWorldLast`/entity passes, a mixin on
   `BufferBuilder`/`Tessellator.draw` (and `GlStateManager` texture binds) records the vertex
   stream the game produces for entities, TESRs and particles into an off-heap frame buffer:
   per draw call the bound texture id, blend/light state and vertices (pos, uv, colour,
   lightmap, normal) in `DefaultVertexFormats` layouts.
2. **One copy per frame.** The frame buffer is handed to Rust through the existing shared memory
   path (seqlock, like the camera), no FFI call per entity. Typical frames are tens of KB.
3. **Textures by GL id.** Java sends each newly seen GL texture once (id, size, pixels via
   `glGetTexImage` at bind time, invalidated on reload); Rust keeps a texture cache keyed by id.
   Entity textures, armour, item atlases and the block atlas all arrive the same way.
4. **Rust draws the stream** with an entity pipeline: the game's model-view per draw (we record
   the modelview matrix at draw time, camera-relative), lightmap from the recorded coords,
   alpha/blend state from the recorded GL state.
5. **Later (M6):** when the GL window is taken over, the Java renderers still run against a
   headless GL context or a stub `BufferBuilder`, so the capture keeps working without a visible
   GL frame.

First step: the capture mixin and a frame dump (`-Drustvulkan.dumpEntities=true`) to confirm the
stream has what Rust needs; then the Rust entity pipeline for POSITION_TEX_COLOR_NORMAL and
ENTITY/PARTICLE formats.

## Moving per-frame entity compute into Rust — todo (2026-11, Matthew/Devin)

Same two-tier shape as Celtium (native semantic passes + a compat layer for mod GL): a semantic
fast path for renderers we can express as data, and the display-list/immediate capture as the
generic fallback for arbitrary mod render code. Ranked by payoff:

1. **Rust-side entity interpolation.** Send prev/current tick positions + `partialTicks`; Rust
   lerps `renderX/Y/Z` and yaw/pitch instead of Java doing it per entity per frame. Removes Java
   math and shrinks feed records. Zero compat risk — interpolation is purely visual.
2. **Rust-side animation for vanilla model families.** Generalize the pig/boat pilots: Java sends
   scalars (`limbSwing`, `limbSwingAmount`, `ageInTicks`, `rotationYawHead`, `swingProgress`,
   `hurtTime`, `deathTime`); Rust evaluates the `ModelQuadruped`/`ModelBiped`/vanilla
   `setRotationAngles` formulas. Eliminates both the Java matrix work and the whole
   capture/replay path for those entities.
3. **Per-part pose capture for modded models.** For `ModelBase` subclasses with arbitrary
   `setRotationAngles`, Java still runs the mod's code but sends part transforms + a model
   reference (extending the tag 26/27 shared-model contract) instead of GL records. Same compat
   coverage, no GL replay, and Rust can batch/skin it.
4. **Rust-side entity lighting.** The world mirror already carries light data for chunk meshing;
   entity brightness could sample it instead of Java calling `getCombinedLight` per entity per
   frame. Also keeps entity lighting consistent with the terrain renderer.
5. **Skinning + instancing.** Exported model topology + part poses lets Rust evaluate part chains
   once per unique pose (or on GPU), and instance entities sharing model+texture — strictly
   better than vanilla's per-entity full state/geometry submission.
6. **Rust-side particle simulation.** Vanilla particle types are parametric (gravity, drag,
   lifetime); Java spawns, Rust simulates. Modded particles stay Java-ticked, Rust-rendered via
   capture.

Boundary rule: Rust may own any computation whose only consumer is the framebuffer. Anything
Java gameplay or mod code reads/writes — ticks, AI, physics, NBT, mounting — stays
Java-authoritative; Rust consumes it, never produces it. Client entity positions are mostly
server-packet data anyway, so a Rust gameplay sim would duplicate the server, not replace it.

Also open: **renderer coexistence toggle** — detect other renderer mods at init
(`Loader.isModLoaded` for Celeritas/Celtium/Sodium-class mods) and disable our capture + debug
window so theirs wins, alongside the existing `-Drustvulkan.disable` property.

## World rendering — remaining Rust migrations (2026-11, Matthew/Devin)

Already native: meshing with vanilla semantics (AO/smooth-lighting corner folds, Forge
light-opacity matrix, biome tints, coordinate-random offsets), animated atlas + `.mcmeta` clock,
frustum + occlusion culling, translucency. Java ships block-state IDs and light nibble arrays.

Still movable, ranked:

1. **Sky/celestial/clouds/weather** — data-only feeds (world time, celestial angle,
   rain/thunder strength, dimension id) drawn by native passes. Nothing gameplay-side reads
   them back.
2. **TESRs as semantic model+pose** — chest lids, banners, beds, shulker boxes, beacon beams
   are animated models: same tag 26/27 contract as entities instead of GL capture. Sign text is
   the exception (arbitrary font quads) — keep a text-draw record.
3. ~~**Block-break overlay + selection box**~~ — both done. Selection box shipped earlier
   (`selection_box.rs`); the crack overlay is `TAG_BLOCK_DAMAGE` (69): `NativeDamage`
   sends `(pos, stage, stateId, packedLight, sideMask)` per damaged block — Java keeps
   the `getActualState`/`shouldSideBeRendered`/`getPackedLightmapCoords` queries since
   the world may live on the world thread — and `block_damage.rs` retextures the
   state's retained quads into `destroy_stage_<n>` via `damage_renders`, a render-side
   mirror of `world.renders` filled on `StateDef`. `GuiCapture.Scope.CRACK` stays as
   the fallback when the semantic path can't run.
4. **Optional: Rust-side light propagation** — today Java computes light and ships nibbles.
   Rust could propagate its own block/sky light from block changes: the one "simulation" safe to
   duplicate because its output is render-only (Java's engine still runs for mob spawns/crops
   regardless). Buys lower light-update latency and less feed traffic, not less Java work.
5. **GPU-side upgrades** — indirect multi-draw, bindless textures, Hi-Z occlusion, worker-thread
   remeshing prioritized by view direction. Perf rather than migration.

**World generation stays Java.** The client never generates terrain — the integrated server (or a
remote one) does, buried in mod hooks (`IWorldGenerator`, `OreGenEvent`, `PopulateChunkEvent`,
biome decorators, structure gen), and its output is gameplay-authoritative. There is nothing
client-side to move. The irreducible Java remainder in world rendering is change *detection*:
block-update hooks and dirty-section marking, since Java owns the world being changed.

## Renderer-mod coexistence (2026-11, Matthew/Devin)

Today vanilla GL owns the game window (authoritative) and Rust/Vulkan mirrors into the debug
window; at M6 Rust/Vulkan becomes the sole renderer and GL is cancelled. There is no GL in Rust —
GL exists only on the Java side.

Perf-mod compat = a `RendererCompat` registry consulted at init next to `-Drustvulkan.disable`:
`Loader.isModLoaded(modid)` → policy, plus a config file for per-mod overrides.

- **Tier 1 — renderer replacements (yield):** OptiFine, Celeritas/Vintagium, Nothirium, Celtium.
  They replace the same injection points; auto-disable our capture + debug window so theirs wins.
  OptiFine is always yield — too invasive to interoperate.
- **Tier 2 — render-behavior mods (coexist):** EntityCulling, particle cullers. They cancel
  Java-side draws; capture just sees fewer records. Harmless but redundant once Rust culls —
  candidates for config-steering later.
- **Tier 3 — non-render perf mods (untouched):** FoamFix, CensoredASM/LoliASM, VanillaFix,
  TexFix, BetterFPS. Memory/ASM/math/model-loading patches below the render layer; keep working
  today and post-M6.

**Adapters:** another renderer can't draw into our Vulkan window — not because of window
ownership (they emit GL into whatever context exists; today they happily render to the vanilla
window alongside our mirror) but because the post-M6 window has no GL context. Options that exist
in theory: a Zink/ANGLE-style GL→Vulkan translation layer under all of LWJGL (makes *them* the
renderer, adds overhead — escape hatch only); intercepting Celeritas's compiled chunk meshes
(importing Java CPU work our Rust mesher already eliminates — nothing to gain); wgpu's GLES3
backend (GLES3 = mobile OpenGL subset, no display lists/immediate mode — irrelevant to running
mod GL). Conclusion: renderer-replacement mods are architecturally either/or; yield, don't adapt.
Upstream compat hooks remain feasible for the Celeritas/Celtium family (same author; Celtium
already ships a `celeritas-mdg-plugin`).

## Tech survey — candidate tools/APIs (2026-11, Matthew/Devin)

GPU-side:

- **Bindless via `descriptor_indexing`** — wgpu exposes non-uniform texture/buffer array
  indexing on Vulkan; one descriptor set for all entity textures collapses the entity pass to a
  few draws. Biggest entity-perf lever.
- **Multi-draw indirect + compute culling** — GPU-driven draw command buffer; compute pass
  culls/compacts. Pairs with the existing vertex arena.
- **Hi-Z occlusion** — mip-chain last frame's depth in compute, test chunk/entity bounds. GPU
  version of Nothirium's CPU occlusion.
- **Push constants** for small per-draw data (`push_constant_ranges` on Vulkan).
- **Mesh shaders** — horizon tech; wgpu doesn't expose them, needs newer GPUs. Note only.

Profiling:

- **Tracy (`tracy-client`)** — native frame profiler with timeline UI; see where the ~2ms goes.
  Lighter: `puffin`, `optick`.
- **JVM flags** — generational ZGC + compact object headers (Java 25): free frame-pacing win;
  ship as recommended flags.

Prior art to mine:

- **Nothirium** (Meldexun, 1.12.2) — closest prior art: VBO caching + CPU occlusion on our exact
  version; RenderLib does entity batching.
- **VulkanMod** — Java-side Vulkan (opposite architecture), but terrain pipeline/mesh-format
  reference.
- **Celtium** — same target, a few months ahead; their `docs/evidence/` paired-run percentile
  methodology is worth adopting over the fps counter.

Smaller pickups:

- `slotmap` — generational handle maps vs. the versioned-handle bookkeeping in `entities.rs`.
- `rayon` — parallel remeshing of dirty sections (verify current state first).
- `fontdue`/`cosmic-text` — future native GUI fonts; MC unicode font is a real TTF.
- **MixinExtras** — `@WrapOperation`/`@ModifyExpressionValue` over `INVOKE`+ordinal injections.
- **FSR1/NIS upscale+sharpen** — nearly free pass in the existing `post.wgsl`.
- **ANGLE** — second GL→Vulkan translator; same escape-hatch caveat as Zink.

Suggested order: Tracy first (informs everything), then bindless + multi-draw indirect on the
entity path, JVM flags as a freebie.

## Resolution scaling (2026-11, Matthew/Devin)

Render resolution ≠ texture resolution: 16×16 texels don't gain detail, but higher render res
buys edge quality (block silhouettes, fences, rails, modded geometry) and tames alpha-test
shimmer (leaves, grass). Texture-side lever is resource packs, which already work at any size.

Nearly free in our architecture: `post.rs`/`post.wgsl` already composites a scene image to the
surface — scale is "allocate the world target at `surface × scale`", GUI stays at native res for
crisp text (`ScaledResolution` already decouples GUI pixels). Zero Java/mod involvement. Three
knobs, all config post-M6: scale < 1.0 + FSR/NIS upscale, scale > 1.0 (SSAA), FXAA in the same
post pass.

## Math/geometry optimizations (2026-11, Matthew/Devin)

The arena/FBO work fixed submission bandwidth; math is a separate axis, second-order behind
draw-call reduction:

1. **GPU-side interpolation + pose eval** — prev/current transforms + `partialTicks` as
   per-entity data, vertex shader lerps; animation scalars + model topology evaluated in shader
   or compute. The skinning/instancing item deletes the CPU matrix chains too: per-tick record
   updates instead of per-frame-per-part evaluation.
2. **Pose memoization** — `setRotationAngles` inputs are tick-driven scalars; idle mobs, item
   frames, armor stands produce identical outputs frame-to-frame. Cache keyed on scalar inputs,
   skip the whole part-hierarchy eval when unchanged. Largest math win in entity crowds.
3. **SoA transposition** — feed records arrive AoS; transpose positions/yaws into SoA working
   sets so interpolation/culling vectorizes. Pair with `glam` SIMD + `target-cpu` release flags.
4. **Hierarchical culling order** — section-level frustum test first; skip all per-entity math
   for entities inside culled 16³ sections (verify current behavior).
5. **Vanilla sin LUT parity** — `MathHelper.sin` is a 65536-entry lookup table, not `sin()`.
   Bit-exact animation needs the same LUT in Rust, not `f32::sin` — otherwise poses diverge a
   hair. Cheap static table; apply when native animation lands.
6. **f64→f32 discipline** — convert world positions to camera-relative f32 before any math, not
   just at the shader: avoids jitter and wasted double math.

Order: #1 is structural (deletes the math), #2 is the free crowd win, #3–4 tuning, #5 parity
gotcha, #6 hygiene.

## GL state stream + Java mirror — done (2026-11-08)

The capture-cost problem is closed: `GlStream` (rewritten call sites → delta ops on
`TAG_GL_STATE`) feeds `GlMirror`, which now answers every hot-path probe — per-draw GL
queries are gone (GUI ~12 ms → 0.06 ms, entity ~7 ms → 0.04 ms per frame; ~360-424 fps vs
~85 idle before). Full design and the recipe/stub follow-on design live in
`docs/PLAN-GL-SHADOW.md`; verification state is in `docs/STATUS.md`.

Correctness note that matters for future semantic work: `glLight(GL_POSITION)` is stored
eye-space — transformed by the modelview at call time. Vanilla enables item lighting under
the GUI's `scale(1,-1,1)` flip; any light recipe must take the transformed vector, not the
raw direction.

What this unlocks (in order):

1. **Semantic hooks per content type** (plan M5) — GUI primitives first, gated on a coverage
   measurement: what share of GUI quads actually flows through `Gui.drawRect`,
   `FontRenderer`, `drawTexturedModalRect` vs raw `Tessellator`. Then the same recipe
   treatment for the entity/item-lighting modes (`RenderHelper`'s three states).
2. **Record shrink** (plan M4) — records drop their state block once the stream is trusted;
   gated on modded-pack evidence (0 unknown ops, 0 drift) plus more vanilla scenes
   (particles, TESRs, held items, portals, glint). Until then dual emission stays on.
3. **Hybrid / GL-less mode** — stop forwarding draws Rust already renders; this is where
   the remaining ~40 % gap to vanilla lives (Java's own GL work + ~28 MiB/s feed traffic).
   Needs the table's thin spots closed (`glTexGen*`, `glClipPlane`, `glColorMaterial`
   variants) and the window-takeover decision.

## Rust-owned window + input (2026-11, Matthew/Devin)

The visible window is the winit window on the Rust render thread — no second
window library, no per-frame/per-event FFI. `CleanroomWindowBridge.install` is
redirected to `RustWindowBridge`, which implements lwjgly's `WindowBridge` SPI
against the shared `InputBlock` (mapped once via `rv_input_block`): SPSC
key/mouse rings in SDL semantics + atomic window state + a Java→Rust command
ring (grab, cursor, text-input, title, size, position, fullscreen, resizable,
icon, vsync). Records carry SDL scancode/button/keycode values so lwjgly's
`org.lwjgl.input.*` adapters translate unchanged — no per-callsite patching,
mods and Forge see ordinary LWJGL2 input.

GL context ops (`adoptContext`/`makeCurrent`/`releaseContext`/
`createSharedContext`) delegate to the Cleanroom SDL window **unmodified** —
Forge's `SplashProgress` context handoff requires a real release/move between
threads (a pinned context dies with `wglMakeCurrent: resource in use`). The SDL
window stays hidden and never presents (`swapBuffers` no-op); it exists only
because WGL contexts are bound to a window and lwjgly sanity-checks
`SDL_GL_GetCurrentWindow`. `fallback.pump()` still drains SDL's event queue —
`Pump` also drives clipboard, gamepad (`InputInternal`), file dialogs, tray,
audio-device and theme events, which are device-global and unaffected by the
window being hidden.

Verified live: title screen, F3 debug, inventory open, window resize (Rust
surface size feeds `Display.getWidth/Height` → `ScaledResolution`), ~450 game
fps at 3840x2054.

## GL-less submission suppression — default on (2026-11, Matthew/Devin)

`rustvulkan-vanilla-off.txt` tokens previously masked+ dropped draws only when
listed. Now the suppress scopes (`hud`, `hand`, `crack`, `particles`, `font`,
`weather`, `selection`, `border`) default ON while `NativeRender.ready()` —
the GL framebuffer is never presented, so executing captured draws on it is
pure waste. File/property entries still work: `name` force-enables, `-name`
opts a default back out, `*` disables all defaults. Default suppression also
requires a live feed + open frame — a dead feed never masks content Rust can't
show. `terrain` (cancels `renderBlockLayer`/`updateChunks`, skips chunk compilation) is a
default since 2026-11-09; tile entities come from `TileEntityLists`, the entity search is bounded. F2 screenshots
lose suppressed elements until a Rust-side readback path exists.

## SDL subsystem ports — queued (2026-11, Matthew/Devin)

SDL stays only for device-global subsystems that don't need the window; each
port keeps the Java API surface unchanged so mod compatibility is unaffected:

| Subsystem | Current path | Rust port | Compat surface |
|---|---|---|---|
| Clipboard | `sdl/Clipboard` via `Sys.getClipboard` | `arboard` crate or direct Win32 in Rust, or Java-side Win32 (no ring round-trip); SDL path works today regardless of window | `org.lwjgl.Sys.getClipboard` unchanged — mixin on Cleanroom's `Clipboard` if Rust-sourced |
| Gamepad | `sdl/input/InputInternal` → `Controllers` | `gilrs` crate feeding a controller block, mixin lwjgly's `Controllers` | `org.lwjgl.input.Controllers` — must keep LWJGL2 semantics (dead zones, event order) |
| Audio | SDL audio (`AudioInternal`) → OpenAL | OpenAL-soft directly (keep `org.lwjgl.openal.AL`) — SDL audio is a mixer, AL is the mod-facing API | `AL` unchanged; paulscode `SoundSystem` is the consumer |
| File dialogs | `sdl/FileDialogs` (async, pumped) | `rfd` crate; request/response slots in `InputBlock` — dialogs are user-paced, not per-frame | Cleanroom-internal callers + any Forge hooks — keep async completion |

Ordering: clipboard is trivial and first; gamepad next (`gilrs` is mature);
audio is last and largest (only needed if/when SDL itself is fully removable).
None of this blocks removing the SDL window — its only remaining reason is the
GL context, which dies with the last Java GL compat path (EntityTextures
readback, GlMirror queries, mod raw-GL fallback).

## Open items from live testing (2026-11, Matthew)

- ~~**Selection box**~~ — done (tag 43): `RenderGlobal.drawSelectionBox` HEAD emits the
  expanded world-space AABB (`getSelectedBoundingBox().grow(0.002)`); `selection_box.rs`
  draws a reserved unit wire-cube (mesh 0x80000021) as a GL_LINES list call through the
  entity pipeline — same blend/depth-test/no-write/fog state and black 0.4 vertex colour
  as vanilla, just 1px instead of `glLineWidth(2)` (wgpu lines are always 1px). Verified
  live: outline pixels align with vanilla's, diff residual is the line-width delta only.
  Draw order matches vanilla (after entities, before translucency). Mods that replace the
  highlight via `DrawBlockHighlightEvent` still bypass the record — same world-pass gap
  as other arbitrary GL.
- ~~**Rain/snow**~~ — semantic tag-44 feed: `EntityCapture.weather` resolves
  per-column class/topY/light and `weather.rs` regenerates the quads natively
  (java.util.Random port for per-column seeds, inverted V mapping, distance-fade
  alpha, snow brightened light). Live-verified: streaks match vanilla density/
  angle/colour. Forge `IRenderHandler` weather renderers fall back to the generic
  immediate scope. Splash particles are still Java-spawned captures; a residual
  parity gap: the rainy-sky darkening (`updateFogColor`/`updateLightmap` terms)
  is only partially reflected in the debug view — sky/fog tuning follow-up.
- ~~**Lightning bolt**~~ — done via generic entity-pass capture (no semantic
  feed): `RenderLightningBolt` issues untextured `POSITION_COLOR`
  GL_TRIANGLE_STRIP draws through `tessellator.draw()` inside the
  `world.weatherEffects` loop of `renderEntities`. The blocker was
  `EntityCapture.capturePass` dropping `binding.texture() <= 0`; texture 0 is a
  legal untextured state and now emits with handle 0 (Rust binds the white
  fallback, lm.z stays 0). The screen flash needs no feed either:
  `world.lastLightningBolt` is already baked into the camera block's
  `getSkyColor` output (sky[1..3]), `fogColorRGB` (fog[0..2]) and
  `lightmapColors` (lightmap[256]). Verified live with skeleton-horse traps —
  `/summon minecraft:lightning_bolt` never reaches the client in 1.12.2
  (`EntityTracker.track` has no bolt branch; only `addWeatherEffect` sends
  `SPacketSpawnGlobalEntity`).
- **Launch unresponsiveness** — verified: not ours. `rv_init` only spawns the native
  render thread (wgpu init happens on `rustvulkan-render`); `NativeRender.load()`/`start()`
  are cheap even though `RustVulkanPlugin.injectData` runs pre-display. The dead window is
  vanilla Forge: mod construction runs on the main thread and the window has no input pump
  until the splash loop. Can't make it interactive — inherent to the load path.
- ~~**Hurt tint brightness**~~ — fixed: unit 2 of vanilla `setBrightness` binds the
  lightmap texture with MODULATE, so vanilla hurt is `mix(tex, red, 0.3) × lightmap`
  (unlit only in the interpolate stage). Our shader forced `lit = 1.0` on overlay draws;
  it now applies `in.lightmap` unconditionally. Verified live on a 1000 HP pig in constant
  cactus contact: debug window (166,104,104) equals game (166,104,104). The stale
  `#[ignore]`d gpu_ overlay fixture encodes this exact math and needs a fixture refresh
  (unrelated vertex-layout drift, renders nothing).

## World thread: asynchronous chunk meshing (2026-11-09, done)

Goal: the render thread never waits for section meshing. Measured before: parallel meshing on
worker threads (render thread waits per batch) cut world-join render-thread work from 9-10 ms
to 1-3.7 ms, but p99 frames during chunk streaming stay 16-24 ms (a batch waits for its slowest
section). Idle-time "mesh ahead" with scoped threads was tried and reverted: workers borrow the
World, so the render thread must still join before the next feed drain - joins got slower
(work up to 9.2 ms, 12 ms frames).

Design: `World` moves to a dedicated `rustvulkan-world` thread (one copy, no extra memory).
- Render -> world (channel): every world-relevant `Update` (whatever `World::apply` consumes),
  plus per-frame `Eye { eye_sections, occlusion query min/max }`.
- World thread loop: block on the channel; apply updates (dirty set, removed list); mesh the
  nearest dirty sections in parallel batches (scoped threads over its own World - it may block);
  between batches drain newly arrived updates (they re-dirty / invalidate in-flight results by
  generation); send results.
- World -> render (channel): `Mesh(pos, Mesh)`, `Removed(pos)`, `Atlas(Arc<Atlas>, env, version)`,
  `Samplers([..;4])`, `OcclusionSafe(bool)` (one frame latency, conservative false until known),
  `Stats(..)`, `Reset`.
- Render thread keeps: GPU meshes, upload budget (uploads stay on the render thread, nearest
  first via the received queue), its own `Assets` (opened on AssetRoots) for asset_image.
- Tests: an inline mode (same interface, processes synchronously on the caller) so the existing
  `app.world` / `app.dirty` feed tests stay deterministic.

Result (world join, same scene): render-thread world-prep mean 1.0-1.5 ms / p99 11.5-16.8 ms
(parallel, render thread waiting) -> mean 0.1-0.3 ms / p99 1.6-2.4 ms (world thread). Render-thread
work during the join 2.6-3.1 -> 1.2-2.4 ms mean. Remaining join stutter is Java-side chunk loading.
Code: `native/src/world_thread.rs`; render side `App::receive_world` / `world_thread` fields in
`renderer.rs`. Inline mode (`world_thread: None`) remains for tests and as a startup fallback.

## Packed terrain vertices (2026-11-09, in progress)

Goal: halve terrain vertex memory/bandwidth (arena ~450 MiB at render distance 31; CPU-side
`world::Vertex` is 28 B: pos f32x3, uv f32x2, color u8x4, light u8x4 (2 bytes used)).
Design: keep `world::Vertex` for meshing/sorting/tests; convert at GPU upload to a 16 B
`GpuVertex`: pos `Uint16x4` = section-local position * 2048 + 8*2048 (exact for 1/16 model
coords, range -8..24 blocks, clamped + logged once outside) with w = block<<8 | sky light;
uv `Unorm16x2` (atlas 0..1); color `Unorm8x4`. Upload sites: `Gpu::upload` (individual +
translucent buffers) and `terrain_batch` arena uploads; vertex layouts in renderer.rs
(pipelines + GPU tests) and terrain_batch.rs; terrain WGSL vertex input decodes them.
Then: swapchain/present wait (~1.2-1.6 ms/frame, latency 1, windowed/DWM) and CPU encode.

## Generic-systems consolidation (2026-11-15, Matthew/Devin)

Goal: give every system the treatment the entity models got — one generic funnel
per concept, specific concise tags/mixins/classes, less code, nothing lost. Java
sends authoritative game state (ids, transforms, materials); Rust owns drawing; a
vanilla draw is cancelled only once its native record exists, and as records
become Java-state-only the cancel can move earlier (eventually at load).

Principles
- One source per fact: matrices come from `GlMirror` (it already mirrors every GL
  matrix op) — no per-system matrix trackers.
- One emission point per system, validated before the cancel.
- A genuinely different capability gets its own small record; two records doing
  the same job get merged.

Phases (in order)
0. Tooling: `dev-run.ps1` must not abort on cargo/gradle stderr.
1. One matrix source: model roots and texture matrices read `GlMirror` relative to
   the scope's entry modelview; drop `JavaModelCapture`'s `CameraTransform`
   tracking and its `GlStateManagerMixin` forwarding hooks. Later `CameraCapture`.
2. Pose = drawn subtree: per scope, parts drawn under one (model, root, material)
   accumulate into one pose, flushed at scope end. Fixes partial renders
   (first-person arm, TESRs drawing a subset) without whole-tree overdraw.
3. Native first-person (replaces the GuiCapture hand scope). Rust ports vanilla
   `ItemRenderer.renderItemInFirstPerson`: arm placement, swing/equip curves,
   eat/drink/bow/block/map transforms, hand projection (hand FOV, bob, hurt
   tilt) and a depth-cleared hand pass after the world. Java sends one small
   per-frame record of game state only - per hand: item model id, equip and
   swing progress, use action and use ticks; plus pitch/yaw, arm lag, primary
   hand, skin texture + slim flag, light, invisibility. Item models carry their
   FIRST_PERSON camera transforms in the existing flat-model definition. Java
   fires Forge's RenderSpecificHandEvent first; a hand a mod cancels or an item
   with a custom renderer (TEISR/builtin) keeps today's path, so nothing is
   lost. Then `renderItemInFirstPerson` is cancelled at HEAD - no GL observation.
4. Capture contexts: one context stack (entities, world-immediate, hand, hud,
   particles, crack, weather, offscreen) replaces the ~58 static flags in
   `GuiCapture`/`EntityCapture`; `recording()`, `frameOpen()`, `active` derive from it.
5. One draw record + one dedup scheme (state def/ref interning) for list calls and
   GUI draws; one Rust draw path.
6. Cleanup: one compile predicate (done: `dropping()`/elide respect both list
   paths). The GL-query fallbacks behind `GlStream.live()` are NOT dead: `live()`
   is false only before the first render tick or off the client thread — i.e.
   Forge's splash/loading thread, a separate GL context the mirror doesn't track.
   They go away when the loading screens become Rust-owned, not before.
7. Resources are Rust-owned and keyed by asset path, living for the session (not
   a world): done for file-backed textures (`EntityTextures.FILES`, Rust
   `TextureCache::retain_files`). Next: item/block model JSON loaded by Rust
   instead of Java exporting baked geometry; Java-assigned handles remain only
   for images that exist only in Java (downloaded skins, maps, dynamic/mod
   textures, FBO targets).

## Removing Java-side GL-state mirroring (2026-11, Matthew/Devin)

Goal: the feed carries content and minimal authoritative game/animation scalars,
not a mirror of mutable GL state. Every path converted to a semantic record
deletes GlMirror/EntityTextures reads permanently. Java stays authoritative
for gameplay, animation decisions, model visibility and fallback decisions;
arbitrary mod ModelBase hierarchies still export from Java since they only
exist as Java objects. Ordered by sync-removal per effort:

1. Rust-owned lightmap — started 2026-11. EntityRenderer.updateLightmap
   computes 256 ARGB texels/frame in Java; the camera block ships them all.
   Replace with ~24 floats of scalars (sun brightness, torch flicker, lightning
   flag, end-dimension flag, night-vision strength, gamma, boss-darkening fade,
   dimension light table[16]); Rust regenerates the 16x16 texture itself.
   EntityTextures.captureUnit on the lightmap unit returns a reserved handle
   instead of reading the GL binding — deletes the per-frame texel compute,
   the 1 KiB shared-memory copy, and the captured-lightmap texture-0 bug class.
2. File-backed entity textures as the default (tag 28 + TextureCache::retain_files
   already exist); GL pixel capture becomes the rare fallback for Java-only
   images (downloaded skins, maps, dynamic/mod textures, FBO targets).
3. Rust-side JSON model baking: Rust loads item/block model JSON + textures
   itself; deletes ItemModels quad conversion, the unconvertible-quad fallback
   class, and most of RenderItem/ItemRenderer Java work.
   **Item models: IMPLEMENTED 2026-11-16** — tag 67 `TAG_MODEL_FILE` +
   `model_bake.rs` (FaceBakery/ItemModelGenerator ports incl. `func_178408_a`
   resnap); `ItemModels` emits the file record for `SimpleBakedModel`s whose
   MRL resolves to a loadable `item/` or `block/` JSON chain, quad export
   otherwise. Block-state models (`TAG_STATE_DEF`) still todo below.

   **Design + bytecode findings (2026-11-16, verified against javap of
   userdev-prepared/source-input.jar):**

   - Wire: new feed tag (next free above 66) `TAG_MODEL_FILE` — implemented as
     `u32 n, n x [i32 tint, u32 mesh], string path`: the record carries only
     the JSON path + the Java-allocated (tint,mesh) pairs; the flat tag-26
     definition follows as usual and Rust pairs them bijectively on mesh ids
     (no model-id coupling). Rust bakes into `pending_lists[mesh]` as
     synthetic `GlList` records (mode 7, stride 32, pos3/uv2/normal3 — same
     element table as `EntityModels.writeMesh`).
   - Java (`ItemModels.register`): reverse-map `IBakedModel -> ModelResourceLocation`
     via `ModelManager.modelRegistry` (needs accessor; registry covers
     override-resolved models too — `ItemOverrideList.apply` returns registry
     entries). Only `#inventory` variants bake Rust-side this slice →
     `assets/<ns>/models/item/<path>.json`; `builtin/entity` parents,
     blockstates variants (`blockModel` falling-block path), missing files and
     anything else → today's quad export stays. Still calls `getQuads` ONCE
     per registration to harvest the unique `tintIndex` set (cheap — no
     vertexData decode, no mesh records) for the per-group ItemColors lookup.
     Pose/emitFlat path unchanged (`Registered` loses its `meshes` for the
     file path).
   - Atlas: no sprite records needed — `entities.atlas_rects` (name -> uv rect)
     already maps every sprite when `TAG_ATLAS_LAYOUT` lands. Sprite PNGs for
     the generated bake + opacity come from `assets/<ns>/textures/<path>.png`
     via `world.asset_bytes`. Bake lazily (atlas layout may not be installed
     when the record applies); bake failure -> model stays unregistered ->
     poses hit the existing unknown-model miss path + a logged error.
   - FaceBakery port (verified semantics):
     * minmax array = [from.x,from.y,from.z,to.x,to.y,to.z]/16.
     * Corner tables (EnumFaceDirection, xIdx/yIdx/zIdx per vertex 0-3):
       DOWN:(f,e,a)(f,e,d)(c,e,d)(c,e,a); UP:(f,b,d)(f,b,a)(c,b,a)(c,b,d);
       NORTH:(c,b,d)(c,e,d)(f,e,d)(f,b,d); SOUTH:(f,b,a)(f,e,a)(c,e,a)(c,b,a);
       WEST:(f,b,d)(f,e,d)(f,e,a)(f,b,a); EAST:(c,b,a)(c,e,a)(c,e,d)(c,b,d)
       (f=minX e=minY d=minZ c=maxX b=maxY a=maxZ).
     * Unrotated elements are canonicalized to AABB corners by face
       (`func_178408_a`) — i.e. emit the corner table directly; UV is looked up
       per vertex index (X0_Y0 rotation = identity; item models never have a
       ModelRotation).
     * `BlockFaceUV`: uv index `j = (i + rotation/90) % 4`; u = j∈{0,1}?uv0:uv2;
       v = j∈{0,3}?uv1:uv3. Missing "uv" -> default = face-projected element
       box (check ModelBlock deserializer for the exact per-face formula).
     * `sprite.getU(u16) = u0 + (u16/16)*(u1-u0)` on the sprite rect.
     * Element rotation: R = rotate(angle*0.017453292, axis unit) about
       `rotation.origin`; scale vec per axis X(0,1,1) Y(1,0,1) Z(1,1,0); if
       rescale: *= (|angle|==22.5 ? 1/cos(22.5°)-1 : 1/cos(45°)-1) then +1;
       else =1. `p' = R*(p-origin)*scale + origin` per vertex. Face normal for
       the quad = recomputed dominant axis from positions (cross(v1-v0,
       v2-v1) normalized, max dot over 6 axes — vanilla quantizes rotated
       normals to the nearest axis).
     * `func_178412_b` shade factors: down .5, up 1.0, N/S .8, E/W .6 — only
       relevant if we port per-vertex shade colors (we don't — normals drive
       shading downstream).
   - ItemModelGenerator port (`builtin/generated` parent):
     * Layers: for each `layerN` (0..4) present in the textures map, emit one
       front quad (SOUTH face of element [0,0,7.5]-[16,16,8.5], uv [0,0,16,16],
       tintIndex=layer index) + one back quad (NORTH face, uv [16,0,0,16]) +
       rim quads. Faces' BlockPartFace cullface=null, shade=true.
     * Spans: pixel opaque = `rgba[y*w+x] >>> 24 != 0`; out-of-bounds =
       transparent. For each pixel and each facing (UP(0,-1),DOWN(0,1),
       LEFT(-1,0),RIGHT(1,0) deltas): neighbor transparent && pixel opaque ->
       extend the span on that facing anchored at row (horizontal spans) or
       column (vertical); `isHorizontal` = UP|DOWN.
     * Rim element per span (facing->EnumFacing: UP->UP,DOWN->DOWN,
       LEFT->EAST,RIGHT->WEST — vanilla's own quirk, quad faces the sprite
       interior): zero-thickness box at the edge, single face.
       UP span (x0..x1+1 at row y): el [x0,y,7.5]-[x1+1,y,8.5],
         uv [x0*16/w, y*16/(h-1), (x1+1)*16/w, y*16/(h-1)].
       DOWN: row y+1 but uv still anchored at y (NOT y+1 — source-verified);
         LEFT/RIGHT v-range is (y1+1)..y0 (far edge first). LEFT (y0..y1+1 at col x):
         el [x,y0,7.5]-[x,y1+1,8.5] wait — recheck case 3/4 vs from/to: LEFT:
         from=(x,16-(y0)s,7.5) to=(x,16-(y1+1)s,8.5), uv const-x*16/(w-1),
         v y0*16/h..(y1+1)*16/h; RIGHT same at x+1. (Y flipped: v-space y is
         texture row; model y = 16 - scaled row.)
   - Model JSON resolution: `assets/<ns>/models/{item,block}/<path>.json`;
     parent chain merge (child `elements` replaces parent wholesale if
     present; `textures` merge child-over-parent; `#ref` texture vars
     resolve through the merged map). `builtin/generated` -> generator;
     `builtin/entity` -> unsupported (Java fallback).
   - Later: same machinery for `TAG_STATE_DEF` (blockstates JSON + variant
     string -> bake; `model` field already exists for fluids) and
     `spriteOpaque` per-quad opacity analysis (Rust decodes the sprite PNG
     directly — StateTable.spriteOpaque ports 1:1).
   - ItemOverrideList stays Java: the registry reverse-map already names the
     override-resolved baked model's own MRL (`bow_pulling_0#inventory` ->
     `models/item/bow_pulling_0.json`), so predicate evaluation never moves.
4. Keep converting captured draw paths to semantic records; each conversion
   removes its mirror reads. GL mirror stays until the GL backend is disabled.

## Extended-state per-cell quads — tag 70 (2026-11-17)

Forge blocks that declare unlisted properties (`IExtendedBlockState`, e.g.
BuildCraft's `pipe_holder` carrying `PROP_TILE`) answer `getQuads` per
position — vanilla's `renderBlock` resolves `getExtendedState(state, world,
pos)` first, so a shared state def can never hold that geometry. BC pipes were
the symptom: the state-table bake produced `ModelPipe`'s `DEFAULT_KEY`
missingno quads (purple cubes) for every pipe in the world.

Fix mirrors `TAG_OVERRIDES`/`TAG_TINTS`: `QUADS_CUSTOM` (flags bit 29) marks
states whose stored object is an `IExtendedBlockState` on the quad-bake path,
`TAG_CELL_QUADS` (70) carries `i32 cx,cy,cz; u32 n; n x {u32 cell, u32
quadCount, quadCount x quad record}` — the same 25-int quad record as
`TAG_STATE_DEF`. Java emits it per cell in all three section paths, on
`TAG_SET_BLOCK` (`sendBlock`), and re-bakes `customQuads` neighbours on block
updates (pipe connections change with their neighbours). Rust keeps
`world.cell_quads` per section+cell — cleared on section resend/unload/reset
like `tints` — and the mesher prefers a cell's record over the shared def
quads, which stay as the fallback for unresolvable positions.

Follow-up (same day): the first cell-quads build drew black pipe frames with
no glass centre. `ModelPipe` splits output by `MinecraftForgeClient
.getRenderLayer()` and `BlockPipeHolder.canRenderInLayer` covers CUTOUT_MIPPED
+ TRANSLUCENT — vanilla's `renderBlock` loops all renderable layers. `bakeQuads`
now iterates `BlockRenderLayer.values()` ∩ `canRenderInLayer` (shared-def and
per-cell bakes alike) and writes the bake layer into quad header byte 3
(ordinal+1; 0 = inherit state layer). `StateQuad.layer` overrides
`state.layer_alpha()` per quad so translucent quads route to
`mesh.translucent` while the frame stays cutout.

## Feed frame coalescing (2026-11-17)

When Java publishes faster than the render thread presents (observed ~960 game
fps vs ~67 presents/s in-world), several whole frames sit in the ring at drain
time. `drain_window` pre-scans the committed window for `TAG_FRAME_END` count;
every frame but the last is *superseded*: its per-frame lane records
(`protocol::coalesce_droppable` — draws, replays, generated meshes) are skipped
before decode, and its `FrameEnd` commit is dropped while still bumping
`entities.sequence`/`published` so the snapshot rate stays honest. Records with
retained effects — `SAME` baselines' full calls/draws/poses, defs, `GL_STATE`,
`GUI_SEGMENT` open/close (tracked via `segment_open`), FBO lane gates — apply in
every frame regardless. A frame straddling drains counts as superseded once a
later `FrameEnd` appears in the window. Skipped volume reports as `coalesced`
in the perf line.

## Fallback-path audit — block-model side (2026-11-17)

Static sweep of every `blockstates/*.json` in the wide-ids instance (BC-all,
HEI, JourneyMap, Fugue, scalar):

- Zero `"loader"` keys and zero OBJ/B3D block models. The only OBJ file in the
  jars is `buildcraftrobotics/models/pluggables/robot_station_base.obj` — a
  pipe pluggable drawn inside the TESR scope, not a blockstate model.
- Only three `"custom"`/`"transform"` blockstates — `fragile_fluid_shard`,
  `blockFuel`, `blockRedPlasma` — all non-MODEL render types that route to the
  `fluid:` sprite path and never reach `fileParts`.
- Everything else is `variants`/`forge_marker` (+ `submodel`/`textures`) —
  covered by `fileParts`/`forgeMarkerParts`.
- `buildcraftcore/blockstates/machine.json` is a *model* JSON (has `parent`/
  `textures`), not a blockstate: `machine` resolves to the missing model, but
  BC machines draw through TESR anyway.

Conclusion: in this instance every block model is either JSON-reproducible
(`TAG_STATE_FILE`), extended-state (`TAG_CELL_QUADS`), or genuinely opaque to
JSON (code-registered `IBakedModel`s → shared `TAG_STATE_DEF` quads). No OBJ/
B3D/custom-loader port is warranted for block models; keep the generic quads
path as the permanent floor for those.

## glLogicOp → blend emulation (2026-11-17, late)

The last uncaptured GL state was the color logic op: `GuiTextField.drawSelectionBox`
(text-select highlight, also anvil/sign rename fields and some mod GUIs) draws an
`OR_REVERSE` quad that captured as a solid blue box. wgpu has no logic ops.

Generic fix — no new wire fields: `glLogicOp` joins `GlStreamTable` (covers every
`GL11` call site, vanilla `GlStateManager.colorLogicOp` and mod code alike) as
mirror-only `OP_LOGIC_OP` (> the `emit` Rust-stream cutoff, so it gets mirror +
display-list replay but never reaches the wire). `GlMirror` keeps the requested
blend factors in `BLEND` alongside `STATE`; while `GL_COLOR_LOGIC_OP` is enabled
with `OR_REVERSE`, `writeBlend` substitutes `ONE_MINUS_DST_COLOR/ZERO` into the
state block, so every record's existing blend words already carry the emulation
(`dst' = src·(1−dst)`: exact inversion for a white source — the common mod
usage — and a darkening invert for vanilla's blue selection quad). `resync`,
attrib push/pop (`MOP_RESYNC`), and the DRIFT diagnostic all read `BLEND`/the
driver's `GL_LOGIC_OP_MODE`, so the mirror stays honest. Rust needed no change:
775 (`GL_ONE_MINUS_DST_COLOR`) already mapped to `BlendFactor::OneMinusDst`.

## Raw-GL FBO + VBO lanes (2026-11-17, late)

The two biggest mod-compat holes were calls that never entered the table at all —
geometry invisible rather than merely unfixed:

- **Raw framebuffer objects**: `EXTFramebufferObject`, `ARBFramebufferObject` and
  `GL30` all redirect into new `GlStream` wrappers (bind/gen/delete/status,
  `glFramebufferTexture1D/2D/3D`, `glFramebufferRenderbuffer`, renderbuffer
  gen/bind/storage, `glGenerateMipmap`, `glBlitFramebuffer`,
  `glIsFramebuffer`/`glIsRenderbuffer`). `GlMirror` tracks draw/read bindings
  plus a colour-attachment texture per FBO; on a draw-target transition
  `GuiCapture.rawFboTarget` reuses the existing `TAG_FBO_BEGIN/END` lane —
  attachment texture name and dims come from `EntityTextures.DIMENSIONS` (the
  one texture-size registry), lane stays shut for textureless/renderbuffer
  colour attachments so the readback floor still covers them. Vanilla
  `Framebuffer` internals are untransformed `net.minecraft` code, so this path
  and `FramebufferMixin` never double-fire. Zero Rust changes: the per-FBO
  colour+depth targets already exist.
- **Vertex-buffer draws**: `GL15`/`ARBVertexBufferObject` buffer calls redirect
  the same way (plus GL30's `glMapBufferRange`/`glFlushMappedBufferRange`).
  `GlMirror.buffers` mirrors each VBO's contents
  (`glBufferData` snapshots, `glBufferSubData` splices, `glMapBuffer`/
  `glMapBufferRange`/`glUnmapBuffer` fold writes back on unmap — including
  range offsets; size-only or >4 MiB uploads mark contents unknown).
  Mirror memory is budgeted: an access-order map evicts the eldest entry
  past 64 MiB, since `OpenGlHelper` is already state-only-transformed and a
  "Use VBOs" run would otherwise snapshot every vanilla terrain section.
  `GlProxy` gains the byte-offset pointer forms (`glVertexPointer`/`TexCoord`/
  `Color`/`NormalPointer (…,J)`) which capture which buffer was bound at
  pointer-set time, and `glDrawElements/glDrawRangeElements` offset+typed-index
  forms — all of which expand through the same `imBegin`/`drawRange` immediate
  lane as client arrays, so VBO mods produce identical dynamic-mesh records.
  Byte/short/int/float/double element decode with GL normalization rules
  (colour and normal arrays normalize, positions/texcoords don't).
- **Vanilla funnel coverage**: `OpenGlHelper` was already state-only, so
  vanilla's own FBO/VBO traffic (routed through it) now mirrors additively —
  `glGenerateMipmap` also invalidates the `EntityTextures` cache, a hole that
  existed before. `ShaderLinkHelper` joins `STATE_ONLY` so every vanilla
  `glUseProgramObjectARB` (entity-outline glow, spectator vision, post
  shaders) keeps `GlMirror.program` honest → captures bail under any bound
  shader rather than silently capturing shader-driven draws. Also added:
  `RenderHelper` (raw `glEnable(GL_LIGHTING)`/`glLight`/`glMaterial` around
  every item render), `TextureUtil` (raw `glBindTexture` on upload/delete),
  `Minecraft` (raw `glViewport` on resize), `LoadingScreenRenderer`,
  `RenderGlobal` (sky/star `glCallList`).

Hardening round (same day): bind-target corrections for `glFramebufferTexture*`/
`glFramebufferRenderbuffer` (READ targets no longer write the draw map);
delete-bound semantics — deleting a bound FBO/VBO/VAO now unbinds it in the
mirror like the driver does, and `GuiCapture.fboDeleted` drops the id→object
registry so GL id reuse can't pick up a stale framebuffer's dims;
`rawFboLaneUpdate` consults a `FB_BY_ID` registry populated by `fboTarget`, so
vanilla binds (which hit both the mixin and the raw path via `OpenGlHelper`)
resolve one consistent lane regardless of ordering; `unmapBuffer` now copies
the *mapped* buffer id captured at map time and rewinds before reading (mods
leave the position at write end — it copied nothing); `glFramebufferTexture2D`
non-2D targets mark attachments unknown; VAO support — `GlProxy` snapshots the
whole client-pointer block per VAO id on bind (mods set pointers once per VAO
at init then just bind+draw — without the snapshot they drew with stale
pointers); per-vertex element reads hoist the VBO `byte[]` out of the loop
(the LinkedHashMap get was inside the innermost loop); `vboIndices` reuses a
scratch array.

Remaining category-C floor by design: raw `GL11` calls that bypass both
`GlTransform` (untransformed classes) and every mixin, custom shader
programs (state is mirrored but `program != 0` draws still take the readback
floor until a GLSL-120→wgpu pipeline exists) — nothing else portable left.
