# Rust + Vulkan Renderer as a Cleanroom Mod — Plan

> Written during the Devin session on 2026-11-01/02. See STATUS.md for what has
> actually been built and where it stands, and CHAT_HISTORY.md for the discussion.

## Goal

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
