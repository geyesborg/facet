# Plan: zero-cost capture with a GL shadow state

> **Status 2026-11-08:** slice 2 is implemented and live-verified — the capture queries are gone.
> `GlStream` (`gl/` package) forwards and records state deltas for `GlStateManager` + inner classes +
> `OpenGlHelper`, `EntityRenderer`/`GuiEnchantment`/`GuiMainMenu` `gluPerspective`, and every
> non-excluded call site (mods go through `GlProxy` first, which delegates state ops back to the
> stream). `GlMirror` tracks the full fixed-function state — matrices/stacks, enables, textures per
> unit, tex-env parameters, viewport/scissor/depth range, stencil front+back, lights/material,
> program, colour/normal — resyncs once per frame and verifies against real GL at frame end.
> Probes, dedup and full-record writes in `GuiCapture`, `EntityCapture`, `EntityDrawState` and
> `EntityTextures` read the mirror; real queries remain only for cold texture capture and the
> frame-end verifier. Display-list compile/replay buffers and replays ops in order.
> **Measured (scripted scene, F3 + creative inventory): capture ~18 ms/frame -> ~0.33 ms/frame
> (gui ~12 -> 0.06, entity ~6 -> 0.27), fps ~41 -> ~285.** 0 mismatches across ~800k full records per
> 10 s window, 0 unknown ops, no mirror drift. Vanilla fps reference unchanged: ~585 idle / ~420
> inventory, so the mod is still slower than vanilla — the remaining gap is vanilla's own GL work the
> game still executes plus feed overhead, not capture.

Goal (Matthew, 2026-11-08): Rust must add no time to the game thread, and the game should end up faster than
vanilla. This document covers the first half (capture costs ~0) and what the second half needs.

## 1. Evidence

- Vanilla, renderer disabled: ~585 fps idle, ~420 fps with F3 + creative inventory.
- Capture on: ~108 fps idle, ~41 fps inventory. Hooks cost ~7.6 ms/frame idle (entity ~6 ms) and ~18 ms/frame in
  the inventory scene (GUI ~12 ms, entity ~6 ms).
- A GL state query (`glGetInteger`, `glIsEnabled`, `glGetFloatv(matrix)`, `glGetTexEnvi`) costs ~0.5 us;
  `glActiveTexture` ~8 ns. A GUI draw probes ~20 values (~10 us), an entity call makes ~34 queries (~17 us), a full
  GUI draw record ~70. The queries are essentially all of the capture cost.
- Cancelling vanilla's chunk draw + upload (`terrain` token) saves ~0.5 ms/frame (585 -> 850 fps idle).

So: capture must read state from Java memory, never from GL. Beating vanilla additionally needs vanilla GL work
cancelled for what Rust owns (section 9).

## 2. Design: shadow state that is correct by construction

`GlShadow` mirrors every piece of GL state the capture hooks read. Four layers keep it honest:

1. **Tracked calls** update the shadow (and still forward to GL).
2. **Taint**: any GL call that might change shadowed state but is not understood sets `GlShadow.valid = false`.
   The next capture does one full real query (today's code, kept as the slow path), refills the shadow, and sets
   `valid = true`. Cost of a taint: one resync (~35 us). Result: an unknown call can never produce a stale capture.
3. **Canary** (always on, ~2 us/frame): once per frame, two or three real queries (active unit, blend src, one
   matrix element, viewport) are compared with the shadow. A mismatch resyncs, counts, and logs rate-limited. This
   catches paths I could not intercept (reflection, other class loaders, code inside LWJGL).
4. **Verify mode** (`glVerify=true` dev flag): full shadow-vs-GL comparison of every field per capture, mismatch
   counts per field every 10 s. This is how each capture path earns the right to use the shadow.

The old query code is not deleted: it is the resync path and the verify oracle.

### What the shadow replaces, and what stays

Only the "read GL state" step inside the capture code goes away. Everything else stays:

| Capture code | After the shadow |
|---|---|
| Scope hooks (`EntityRendererMixin`, `RenderGlobalMixin`, ...) | stays |
| Geometry snapshot, retained meshes, group merging, texture upload/readback capture | stays |
| Dedup caches (`DrawCache`, `CALL_SAME`) and wire writing | stays; probes get cheaper (below) |
| About 150 scattered `glGet*`/`glIsEnabled` calls in `GuiCapture`, `EntityCapture`, `EntityDrawState`, `EntityTextures`, `TerrainSamplingCapture`, `FogCapture` | replaced by shadow reads; the real-GL version is kept once, in `GlShadow.resync()`, which doubles as the verify oracle |
| `CameraCapture`/`JavaModelCapture` private matrix stacks and their mixin hooks | deleted; they read the shadow's stacks |

Content that later moves to semantic feeds (pigs and boats already did) loses its capture path entirely.

Other Java-side render logic can use the shadow too: the "is a shader bound / is this fixed-function" bail checks on
every capture path, texture binding and sampler lookups, fog and terrain-sampler capture, compatibility-policy
decisions. Version counters make probes nearly free: the shadow keeps an epoch per state group (matrices, textures,
blend/depth/alpha, enables, tex-env, scissor/viewport, lights) that increments on any change, so a dedup probe becomes
a handful of integer compares instead of copying and comparing ~60 values. It is render-side only: gameplay logic
never reads GL state, and nothing the shadow holds feeds back into game behaviour.

## 3. Where state changes enter the JVM (measured)

LWJGL (`org.lwjgl.*`) is a class-loader transformer exclusion (`ActualClassLoader` in Foundation), so GL classes
cannot be rewritten from inside; interception has to be at the call sites and at `GlStateManager`.

Scan of the real jars (ASM, every `org/lwjgl/opengl|util/glu|sdl` call):

| Code | Classes touching GL | Notes |
|---|---|---|
| Vanilla 1.12.2 client | 13 | Everything funnels through `GlStateManager` (`bus`) and `OpenGlHelper` (`cii`); plus `Project.gluPerspective` (8 sites in 3 classes: EntityRenderer and two more), `GLU.gluUnProject` (read-only), `Display.*` (context lifecycle) |
| Forge/Cleanroom universal | 66 | Mostly Kirino (`GraphicsWorldViewImpl`, `Renderer`, ...) and `SplashProgress` (own thread/context). Real fixed-function users: `ForgeHooksClient.multiplyCurrentGlMatrix` (`glMultMatrixf`), `GuiIngameForge` (`glColor4f`), `GuiScrollingList` (`glScissor`), `RenderUtils`, `SDLHooks` (reads) |
| Installed mods (Fugue, scalar) | none relevant | but the design must hold for arbitrary mods |

Existing interception: `GlStateManagerMixin` (matrix ops, lists, clear, glBegin/End, texture upload hooks) and
`GlTransform` + `GlProxy` (call-site rewrite of raw GL in non-excluded classes; today only immediate-mode,
matrix, clear, texture and list names, and it excludes `net.minecraft` and `com.rustvulkan`).

## 4. Coverage tables

### 4.1 Vanilla `GlStateManager` (29 mapped state classes/fields, ~120 methods)

Vanilla already mirrors part of GL and skips redundant GL calls using it. Hybrid approach: read vanilla's own
mirror for what it tracks (no hook, always consistent with what was sent), hook only what it does not track.

| Group | Vanilla tracks it (read field via `@Accessor`) | We hook (untracked) |
|---|---|---|
| Enables | alpha, blend, cull, depth, fog, lighting, light[8], colorMaterial, colorLogic, normalize, rescaleNormal, polygonOffset (fill/line), texGen, texture2D per unit | polygon offset POINT, stencil test (vanilla has `stencilState` partly), scissor test (raw only) |
| Funcs | alpha func/ref, blend src/dst/srcA/dstA, depth func/mask, color mask, cull mode, shade model, polygon offset factor/units, clear colour/depth, stencil func/ref/mask | blend equation (`glBlendEquation` is pass-through), blend colour, front face, depth range, stencil back face, line width, polygon mode |
| Texture | active unit, bound id per unit | tex env per unit (mode, combine rgb/alpha, src0-2, operand0-2, scales, colour), current texcoords per unit (`glTexCoord2f`, `glMultiTexCoord`), texture matrix stack per unit |
| Colour | current colour, `resetColor` | current normal (`glNormal3f`) |
| Lighting | light enables | `glLight` (position is transformed by the modelview at call time), `glLightModel`, material emission |
| Matrices | none | `matrixMode`, `loadIdentity`, `push/popMatrix`, `translate`(f,d), `rotate`(f, quaternion), `scale`(f,d), `multMatrix`, `ortho`, `viewport` |
| Programs | none | `OpenGlHelper.glUseProgram` (shader bound => capture already bails) |
| Attrib | none | `pushAttrib`/`popAttrib` => taint (or a snapshot stack later) |
| Lists | none | `glNewList`/`glEndList`/`callList`/`glDeleteLists` (see 5.E) |
| Inert (no shadow update) | | `glDrawArrays`, pointers, `glGet*`, `glReadPixels`, `glPixelStorei`, `glCopyTexSubImage2D`, `glTexImage2D`/`glTexSubImage2D`/`glTexParameter*` (already hook texture-cache invalidation), `generateTexture`, `deleteTexture` (clears bound id if current) |

### 4.2 Vanilla outside `GlStateManager`

| Site | Handling |
|---|---|
| `OpenGlHelper`: `setActiveTexture`, `setClientActiveTexture`, `glBlendFunc` / `glBlendFuncSeparate` / EXT variant, `setLightmapTextureCoords` (`glMultiTexCoord2f`), `glUseProgram`, `glBindFramebuffer`, `glBindBuffer` | Mixin hooks (first four update shadow; FBO bind updates a tracked FBO id; buffer binds are inert) |
| `Project.gluPerspective` (EntityRenderer etc.) | Narrow call-site rewrite applied even in `net.minecraft`: compute the projection matrix in the shadow, then call through |
| `GLU.gluUnProject`, `Display.*` | `gluUnProject` is a read (inert). `Display.create/destroy/setFullscreen/setDisplayMode` and `SDL_GL_SwapWindow`-adjacent context changes => full resync |

### 4.3 Forge/Cleanroom and mods (raw LWJGL calls)

`GlTransform` is extended into a three-way classifier applied to every non-excluded class:

1. **Tracked** names (the full state setter list: `glEnable`/`glDisable`, `glBlendFunc*`, `glBlendEquation*`,
   `glBlendColor`, `glDepthFunc/Mask/Range`, `glAlphaFunc`, `glShadeModel`, `glCullFace`, `glFrontFace`,
   `glColorMask`, `glPolygonOffset`, `glColor*`, `glNormal*`, `glMatrixMode`, `glLoadIdentity`, `glLoadMatrix*`,
   `glMultMatrix*`, `glPush/PopMatrix`, `glTranslate*`, `glRotate*`, `glScale*`, `glOrtho`, `glFrustum`,
   `glViewport`, `glScissor`, `glBindTexture`, `glActiveTexture*`, `glClientActiveTexture*`, `glTexEnv*`,
   `glTexCoord*`, `glMultiTexCoord*`, `glLight*`, `glLightModel*`, `glMaterial*`, `glColorMaterial`,
   `glStencilFunc/Op/Mask` (+Separate), `glUseProgram*`, `glClearColor`, `glClearDepth`, `glBindFramebuffer*`)
   => rewritten to `GlShadow.<name>` wrappers that update the shadow and forward.
2. **Inert allowlist** (draw calls, buffer/texture uploads, queries, `glFlush`, `glFinish`, `glReadPixels`,
   `glGenX`/`glDeleteX`, shader compile/uniform calls, `glBufferData`...) => untouched.
3. **Everything else under `org/lwjgl/opengl`** => `GlShadow.taint()` inserted before the call (no argument
   handling needed). New or exotic GL functions can never silently desynchronise the shadow.

Name sets: Cleanroom's lwjgly merges LWJGL2-API "adapters" into the LWJGL3 classes (`lwjgly/adapters.index`), and
vanilla bytecode still calls LWJGL2 names (`glLight`, `glTexEnv`, `glFog`, `glMultMatrix`, `glGetFloat(I,FloatBuffer)`)
while Cleanroom's patched sources use LWJGL3 names (`glLightfv`, ...). Both spellings must be in the tracked,
inert and taint tables, keyed by owner + name + descriptor. The S1 scan must also be run over real mod jars as
loaded, not only over vanilla/Forge.

This also covers the 66 Forge/Cleanroom classes without special cases. Kirino and other renderer replacements are
handled by the existing "yield" policy: when `GL_CURRENT_PROGRAM != 0` the capture bails to its fallback, and a
bound program is itself tracked.

## 5. Mod coverage: how mods can reach GL, and what each needs

| Path | Seen by | Mitigation |
|---|---|---|
| A. Through `GlStateManager` / `OpenGlHelper` | mixins + vanilla mirror | covered by 4.1/4.2 |
| B. Raw `org.lwjgl.opengl.GL*` calls from mod/Forge classes | `GlTransform` call-site rewrite | covered by 4.3 |
| C. Reflection, `MethodHandle`, other class loaders, a mod bundling its own LWJGL, JNI/native code | nothing | canary catches within a frame and resyncs; verify mode reports it. A mod doing this heavily should be added to a compatibility policy list (yield) |
| D. GL calls made inside LWJGL itself (`GLU.gluLookAt`, `gluOrtho2D`, `gluPickMatrix`, `gluPerspective`) | nothing (excluded package) | rewrite their call sites like `gluPerspective`; anything else => canary |
| E. Display lists: `glCallList` can run state calls recorded in the list | list hooks | while compiling, mark the list impure if any tracked/tainting call occurs; `callList` of an impure list => taint. Vanilla model lists are pure, so the common case stays free. Later: record and replay shadow effects per list |
| F. `glPushAttrib`/`glPopAttrib` | wrapper | taint (rare in vanilla/mods) |
| G. Framebuffer changes | wrappers | track bound FBO; viewport/scissor are not changed by binding |
| H. Other threads/contexts (splash, loaders) | thread check | wrappers and shadow reads are client-GL-thread only; other threads call straight through |
| I. Context re-creation (window/fullscreen/resize, F3+T, resource reload) | `Display`/SDL hooks, existing reset path | full resync + shadow reset |
| J. GL errors (invalid enum/value) leaving real state unchanged | n/a | wrappers ignore out-of-range arguments the same way (invalid matrix mode, stack over/underflow => taint) |
| K. Mods that replace the renderer with shaders (Kirino, Celeritas, OptiFine-style, gl46core, vulkanmod) | program tracking | existing yield/fallback; shadow keeps working but fixed-function reads are meaningless there |

## 6. Shadow data model and read-set

Everything below is read by the current capture code and must come from the shadow:

- Global: active texture unit; blend src/dst RGB/alpha, equation RGB/alpha, blend colour, enable; depth func/mask/test/range;
  alpha func/ref/test; enables (scissor, cull, lighting, normalize, rescale normal, fog, polygon offset fill/line/point,
  stencil test); shade model; cull mode; front face; colour mask; polygon offset factor/units; viewport; scissor box;
  clear colour/depth; current colour; current normal; current program; bound FBO.
- Matrices: MODELVIEW (depth 32), PROJECTION (depth 4), TEXTURE per unit, as float[16] stacks plus current mode.
  Maths follows GL (column-major, float32, axis normalised for `rotate`); verify mode compares with a small
  tolerance because drivers may use different intermediate precision. `JavaModelCapture` and `CameraCapture` matrix
  stacks later fold into this one.
- Per unit 0..2: texture-2D enable, bound texture id, texture matrix, current texcoords, tex env (mode,
  combine rgb/alpha, src0-2 rgb/alpha, operand0-2 rgb/alpha, rgb/alpha scale, env colour).
- Lights 0-1: position (eye space: transformed by the modelview at `glLight` time), diffuse, ambient; light model
  ambient; material emission.
- Stencil: func/ref/mask/write mask/fail/zfail/zpass, front and back (14 ints).
- Not shadowed, cached by texture id with existing invalidation hooks: texture min/mag/wrap, `ALPHA_SIZE`.

## 7. Milestones and acceptance

| # | Work | Acceptance |
|---|---|---|
| S0 | Measure (done) | numbers above |
| S1 | `GlShadow` core, resync from real GL, verify mode, canary; hook `GlStateManager`, `OpenGlHelper`, `gluPerspective`; extend `GlTransform` to the three-way classifier | 5 min of dev-rig scenes (world, rain, creative inventory + tabs, F3, signs/chests/TESRs, boats, particles, held items, F3+T reload, resize, fullscreen toggle, loading screen) with **0 verify mismatches**; no change in rendered output or fps (no consumers yet) |
| S2 | Entity path reads the shadow: `writeCall`, `callProbe`, `EntityDrawState`, `captureUnit` | entity capture <= 0.5 ms/frame (from ~6 ms); screenshots equal; verify still 0 |
| S3 | GUI path reads the shadow: `probe`, `writeDraw`, `onClear`, `drawFlags` | GUI capture <= 1 ms/frame in the inventory scene (from ~12 ms) |
| S4 | Remaining reads: `TerrainSamplingCapture` (query only when atlas params touched), `FogCapture`, texture binding checks | no per-frame `glGet*` left on the hot path (grep + counter) |
| S5 | Turn verify off by default, keep canary; docs (`AGENTS.md`, `STATUS.md`) | game fps within ~5% of vanilla in both scenes (585 / 420) |
| S6 | Beat vanilla (section 9) | separate decision |

Per-call cost budget for a tracked wrapper: a field write plus a static call, a few ns; vanilla issues a few
thousand state calls per frame, so tens of microseconds.

## 8. Testing

- Pure-Java unit/bridge checks for the matrix stack and state wrappers (new `GlShadowBridgeCheck` in
  `src/bridgeCheck`, run by `gradlew check`): matrix op sequences against known results, push/pop, mode switching,
  taint on unknown calls, resync idempotence.
- Live: dev rig scenes (`logFps`, `sceneB`, `glBench`) with `glVerify=true`; a raw-GL torture class in a package
  that is **not** excluded from `GlTransform` (anything outside `com.rustvulkan`, `net.minecraft`, ...)
  to prove path B (call-site rewrite), and a reflection call to prove the canary catches path C.
- Regression: existing Rust/Java tests, `entityBridgeCheck`, pixel-parity screenshots of the earlier scenes.

## 9. Beating vanilla (stage 2)

Terrain cancel already measured at ~0.5 ms/frame (plus chunk-rebuild worker CPU, not measured on the client
thread). Candidates in order: vanilla chunk draw + upload (done as a token), vanilla chunk rebuilds, entity and
tile-entity GL rendering via semantic feeds (`JavaModelCapture` generalised beyond pigs/boats), GUI.
All of these blank the corresponding part of the game window, so they only make sense once the Rust window is the
display (window takeover, M6) or in a Rust-only test mode. Capture parity (S1-S5) is independent of that decision
and comes first.

## 10. Shaders and renderer-replacement mods

The shadow covers fixed-function state only. Shader-driven drawing is a separate problem; the plan makes it cheap
to detect (`glUseProgram` is tracked, so no `GL_CURRENT_PROGRAM` query), not solved.

Current behaviour (audited): only `EntityCapture.captureDynamic` and `capturePass` check for a bound program and
bail. The GUI path and the display-list call path do not, so a shader-drawn GUI or list draw is captured as if it
were fixed-function. S2/S3 must add the program check on every capture path using the shadowed program id.

| Class | Examples | Plan |
|---|---|---|
| Vanilla post shaders (`ShaderGroup`, JSON-defined) | nausea, spectator vision, creeper/spider, outline | known effect names map to native Rust effects (tag 42 exists); unknown names fall back |
| Mod shaders on specific draws | a TESR or HUD element with its own GLSL | bail (not mirrored) while the GL window is the display. When Rust becomes the display there are two options: translate (capture source, uniforms, attributes and buffers, plus the FBO graph; GLSL to WGSL via naga, needing a check of its support for legacy `#version 120`) or composite the GL output into the Rust view (interop). Both are large and belong to the window-takeover milestone |
| Shader packs and renderer replacements | Celeritas, Iris-vintage, Kirino, gl46core, VulkanMod | compatibility policy (yield / coexist / untouched) chosen by a mod registry. Rust does not reproduce shader-pack looks. Under `yield` capture is off, so these users pay nothing |

Note on gl46core: it emulates fixed-function GL on a core profile and keeps its own tracker (`CoreStateTracker`,
`CoreMatrixStack`, `CoreTextureTracker`, a `GlStateManager` mirror, and a mixin answering viewport queries because
real queries sync). Real-GL fixed-function reads, which today's capture relies on, are not valid there, so a Java
shadow (or reading its tracker) is the only workable source. Its completeness has not been audited.

## 11. Open investigation: a choke point below `GlStateManager`

`org.lwjgl` is excluded from class-loader transformation, yet lwjgly merges adapter classes into LWJGL3 classes at
load, so some stage does touch `org.lwjgl.*`. If that stage is extensible from a mod jar, a prologue hook inside
`GL11`/`GL13`/... would give complete coverage (reflection, GLU internals, other loaders). Unverified. Fallbacks
if not: a Java agent (needs a JVM argument or an attach helper, so not a pure mod) or a small upstream Cleanroom
change, which per project rules is discussed first and kept off the wide-ids branches.

## 12. Compatibility rules and code organisation

Decisions (Matthew, 2026-11-08):

- **gl46core:** not required and not bundled. The Rust mod works with or without it (and with or without
  Celeritas). They are opposite directions (gl46core is a GL renderer needing a 4.3 compat floor and Celeritas;
  Rust replaces visible GL), and bundling would couple versions and double-mixin `GlStateManager`.
  Soft integration only: environment probe at startup (Cleanroom version, LWJGL, gl46core, Celeritas, Kirino
  present) feeding the compatibility policy registry.
- **gl46core coexistence caveat:** gl46core cancels `GlStateManager` methods (replacing them with core-profile
  emulation) and writes its state back to vanilla's cache through `GsmMirror`. Therefore:
  - state vanilla's mirror tracks is read from the mirror fields (kept coherent by gl46core);
  - state it does not track is fed by observe-only method-level hooks at `priority = 100` so they run before any
    cancelling mixin; call-site rewriting inside `GlStateManager` alone would miss cancelled methods;
  - real-GL resync is invalid under gl46core (core profile has no fixed-function matrices), so there a taint
    must resync from the mirror/hooks, or skip that draw until the next known-good point. A read-only state API
    from gl46core is the cleaner long-term source (its `api.render` package is already the stable surface for mods).
- **Cleanroom branches:** one jar must run on our wide-IDs/data-components branch and stock Cleanroom main.
  The only branch-specific code today is the zero-bit container case in `WorldFeed`/`BlockStateContainerAccessor`
  (Rust already handles both storage layouts). Matrix to test, each on both builds: Rust alone; Rust + gl46core +
  Celeritas. Mixin targets are vanilla classes, identical on both builds, so they stay strict
  (`defaultRequire: 1`); any hook that depends on a Cleanroom/Forge-specific class is `require = 0` with a logged
  feature flag so a variant never crashes startup.

Mixin rules (new and existing):

- One mixin class per target class; handlers are one line delegating to a capture class, no logic in mixins.
- Observe-only: no `cancellable` except the explicit `VanillaOff` experiments.
- Narrow: `method` given with a full descriptor, `priority = 100`, `@At` HEAD/RETURN or a specific `INVOKE`.
- Hook only what vanilla does not already mirror (about 25 `GlStateManager` methods and 5 `OpenGlHelper` methods);
  accessors for vanilla's mirror fields live in separate accessor interfaces. Raw GL elsewhere is handled by the
  table-driven `GlTransform` classifier, not by more mixins.
- When `GlShadow` owns the matrix stacks, the duplicated `CameraCapture`/`JavaModelCapture` matrix hooks in
  `GlStateManagerMixin` are deleted.

Organisation:

- New code goes into subpackages: `gl` (shadow, classifier tables, verify/canary, transform), `compat` (policy
  registry, environment probe, gl46core adapter). Existing flat files move later in separate commits
  (`capture`, `feed`, `dev`); `GlTransform` already excludes the whole `com.rustvulkan` prefix.
- Rust: `renderer.rs` (~3,800 lines) and `entities.rs` (~2,000) split by responsibility (app/event loop, gpu setup,
  visibility, translucent order, frame draw), one commit each, no behaviour change.

## 13. Revised direction: record, don't query (proposal, supersedes S2-S4)

The Java shadow still has Java interpret state at draw time and write ~900-byte records. A thinner design moves the
state machine to where the state is consumed:

1. **Java forwards the call stream, Rust owns the state machine.** Each tracked state call becomes a tiny delta
   record (`SetEnable`, `SetBlend`, `Bind(unit, id)`, `Matrix op`, `TexEnv`, `Lights`, ...), a draw becomes
   `Draw(mesh handle, mode)` (~16 B instead of 168-908 B), and Rust applies the deltas to its own `GlState`.
   At `Draw`, Rust expands its current state into the existing `gui::Draw` / `ListCall` structs, so
   `gui_renderer`, `entities` and their pipelines are unchanged. Java makes no GL queries and keeps no shadow
   (except bound texture ids and the bound program, needed for texture capture and the shader bail).
2. **One table-driven interceptor on the Java side** (the same tracked / inert / taint classifier from section 4,
   fed by observe-only mixins on `GlStateManager`/`OpenGlHelper` and call-site rewriting elsewhere). It replaces the
   per-content capture classes' state code, dedup probes (`DrawCache`, `CALL_SAME`), `EntityDrawState`, the
   duplicated matrix stacks and most of `GlProxy`.
3. **Verification without a Java shadow:** during migration Java emits the old full record and the new stream side
   by side behind a dev flag. Rust expands the stream and asserts equality with the old record per draw, so every
   mismatch is a named field. Taint and canary keep the same meaning: Java sends a full real-GL snapshot record
   (the old query code, in one place) on taint, and a few canary values periodically; Rust compares and bumps a
   back-channel counter if its state diverged.
4. **Semantic hooks on top, for known content, at the APIs mods already use** (these remove stream traffic entirely):
   - GUI: `Gui.drawRect`, `drawTexturedModalRect`, `drawModalRectWithCustomSizedTexture`, `FontRenderer`
     (rects, sprites and glyph runs; font pages loaded by Rust from the jar);
   - entities: `ModelBase`/`ModelRenderer` pose records (modded mobs extend `ModelBase`, so they come for free;
     pigs and boats already work this way);
   - items and blocks: baked quads from `IBakedModel`;
   - existing semantic feeds: weather, selection box, fog, sky, fire, leashes, post effects.
   Mods that bypass these APIs (raw GL, custom tessellation) fall through to the stream. Shader-pack renderers
   yield. So coverage is layered: semantic where possible, stream everywhere else, yield where unsupported.
5. **GL-less mode (the route to faster than vanilla):** once the Rust window is the display, state calls and draws
   stop being forwarded to the driver and only write stream records, so vanilla's GL driver cost disappears.
   Real queries from mods are answered from Rust-confirmed state or fall back to GL for those mods.

Costs and risks (estimates, not measured): per state call a few ns plus an 8-12 byte write; a few thousand calls per
frame gives tens of KB per frame, the same order as today's ~7 MiB/s feed but with far less Java CPU. Rust must
implement fixed-function state semantics (matrix stacks per mode and unit, tex-env, lights with eye-space
positions), which real-GL canary records check. Order of the stream is exact, so draw order and matrices at draw
time stay correct. Texture capture runs at first bind (before the bind record is written), sampler parameters
become a per-texture table in Rust fed by the existing `glTexParameter` hook.

Migration (reuses everything in sections 4-8):

| Step | Work | Acceptance |
|---|---|---|
| M1 | Classifier tables, `GlTransform` three-way rewrite, observe-only mixins; Rust `GlState` plus delta records; dual emission with Rust-side expand-and-compare | 0 diffs over the scripted scenes |
| M2 | Entity list calls stream-only; delete their GL queries | entity capture <= 0.5 ms/frame |
| M3 | GUI draws stream-only | GUI capture <= 1 ms/frame (inventory scene) |
| M4 | Remove old full records and scattered queries; keep one snapshot function | no per-frame `glGet*` |
| M5 | Semantic hooks per content type, one commit each (GUI primitives first) | stream traffic for that content drops to 0 |
| M6 | GL-less mode | needs the window-takeover decision |

## 14. Round 2: what vanilla actually uses (measured), and what that lets us drop

Vanilla bytecode scan (callers outside `GlStateManager`, 1.12.2 client jar; `GlStateManager` is the only
direct GL user for these):

| Fixed-function feature | Vanilla classes that use it |
|---|---|
| Tex env (`glTexEnv*`) | 1 (the hurt/team overlay in `RenderLivingBase`) |
| Texture generation (`texGen`) | 1 (end portal) |
| Light parameters (`glLight`, `glLightModel`, `colorMaterial`) | 2 (`RenderHelper`, `EntityRenderer`) |
| Fog parameters | 1 (`EntityRenderer`) |
| Blend equation / `glLogicOp` | 1 / 0 |
| `pushAttrib`/`popAttrib` | 2 |
| Polygon offset | 2 |
| Current texcoords (`glTexCoord2f`) | 1 |
| Alpha func 10, shade model 10, depth func 12, colour mask 7, `glNormal` 4, matrix misc 11, display lists 4 | small, enumerated |

Distinct render states the Rust renderers built over the scripted scenes (idle world with rain, then F3 + creative
inventory), from the new pipeline counters: **3 entity pipelines, 11 GUI pipelines (+3 clear) in the world scene,
14 in the inventory scene**. So the state vanilla draws with is a closed set of roughly 20 recipes, not a general
fixed-function machine. (Two scenes only: extend to particles, TESRs, held items, boats, signs, maps, portals before
treating the set as closed.)

What this changes:

1. **Render recipes instead of emulated state.** Rust already keys pipelines by a compact state value and has a
   packed `material()` word plus an overlay colour. Java should announce a recipe (an interned id, defined once like
   block states) and send only what varies per draw: mesh, transform, colour, lightmap, overlay. The generic
   stream (section 13) remains the fallback for unknown draws.
2. **Tex env goes away as a general feature**: hook `RenderLivingBase.setBrightness`/`unsetBrightness` (overlay
   RGBA). Lightmap setup uses the default modulate plus a texture-matrix scale, so it needs no tex env tracking.
3. **Lights go away as vectors**: three modes (off, standard item lighting, GUI item lighting) from the
   `RenderHelper` enable/disable calls; custom light setups fall back to the stream.
4. **Texgen, fog, glint, portal become semantic parameters** (end portal feed, existing `FogCapture`, glint scroll
   time) instead of texture-matrix and texgen state.
5. **Matrix stacks shrink to the fallback**: entities use pose records, GUI transforms are a 2D affine plus depth
   that Rust can derive from the framebuffer scale (ortho is constant for a given scale factor), items in the GUI
   use the baked model's GUI transform sent as one matrix. Only the generic stream needs real stacks, and those
   live in Rust.
6. **Delete texture readbacks (`glGetTexImage`).** Resource textures: hook `TextureManager.bindTexture(ResourceLocation)`
   once and let Rust load by path from the jar (path records exist). Dynamic textures (skins, maps, signs, atlas
   stitching): capture from the upload call's buffer through the existing `glTexImage2D`/`glTexSubImage2D` hooks.
   Readback stays only for textures a mod created behind our back. It also removes a GPU pipeline stall.
7. **Display-list capture is replaceable for `ModelBase` content** by pose export (the pig/boat pilot generalised):
   modded mobs extend `ModelBase`, so the same hook covers them; subclasses overriding `render` fall back.
8. **GUI as primitives**: hooks on `Gui.drawRect`, gradient rect, textured rect overloads and `FontRenderer`
   (strings, not glyph quads) replace the immediate-mode `glBegin` capture and per-glyph meshes. Measure first what
   share of GUI quads goes through these helpers versus raw `Tessellator` (Forge `GuiUtils`, mods).
9. **Particles and other passes have constant state inside the pass**: snapshot the recipe once at pass entry,
   capture the shared buffer once.
10. **Generate the feed protocol from one schema** (layouts for Java writer, Rust reader and tests) so tag layouts
    cannot drift; two real bugs this week came from hand-synced layouts.
11. **GL-less mode** (section 13.5) remains the route to faster than vanilla.

Revised order, since GUI (~12 ms) and entities (~6 ms) are the cost: semantic recipe hooks for those two first,
suppressing the old Tessellator/display-list capture only for draws a hook handled, while the old capture stays as the
fallback; then the generic stream (M1-M4) replaces the fallback; then readback removal and the schema-generated
protocol.

## 15. Principle: support is defined by contracts, not by a mod inventory

Mod compatibility must not depend on which mods we have looked at. A mod can only draw through three things, all
of them specifications rather than mods:

1. **Minecraft/Forge rendering contracts**: `Render`/`RenderLivingBase`, `ModelBase`/`ModelRenderer`,
   `TileEntitySpecialRenderer`, `IBakedModel`/`IModel`, `Gui`/`GuiScreen`/`FontRenderer`, particles, Forge render
   events, `GlStateManager`/`OpenGlHelper`, `Tessellator`/`BufferBuilder`. Hooking at these is mod-agnostic: any mod
   that renders through a contract is covered the moment the contract is.
2. **The GL API itself**: a finite function list. The classifier is keyed by GL function (owner + name +
   descriptor), with default = taint. Every GL call any mod can make is either tracked, known inert, or taint, so an
   unseen mod cannot desynchronise the state by construction.
3. **Escape hatches** (reflection, bundled LWJGL, native code, shader packs): bounded by the canary and the policy
   registry (yield), as in section 5.

Fallback fidelity: the generic stream and Rust-side `GlState` implement the full fixed-function parameter set that
mods may use (tex env combine modes, texgen modes, lights, fog parameters, stencil, scissor), not only what vanilla
uses; the recipes in section 14 are an optimisation for the vanilla hot path, not a reduction in what is supported.
Anything beyond that (exotic GL: accumulation buffer, evaluators, selection/feedback mode, `glCopyPixels`, logic ops,
point sprites) is an explicit "unsupported" entry in the table, not a silent gap.

Priorities come from runtime evidence rather than jar surveys: a coverage counter in the stats log reports, per
frame window, draws by path (semantic, recipe, stream, shader-bail, taint resync, unsupported). A user's modpack log
then shows exactly which path its content takes, and which fast path is worth building next.

## 16. Mods on the fast path: a GL stub

Mods can use the same fast path without knowing: the call-site rewrite and `GlStateManager` hooks become a GL stub,
a virtual GL that the mod calls with unchanged signatures and return types. The stub (a) records state deltas and
geometry into the stream, (b) answers `glGet*`/`glIsEnabled`/`glGetError`/`glGetString` from the state machine
instead of the driver, (c) owns object ids (`glGenTextures`/`Buffers`/`Lists`/`Framebuffers` return valid ids) and
keeps the data it was given (`glTexImage2D`, `glBufferData`, display-list contents), and (d) decides per call
whether to also forward to the real driver. Classifier entries gain two columns: "answer from state" and "owns
resource ids".

Modes, chosen by the compatibility policy per mod or per feature:

| Mode | Forwards to the driver | What it buys |
|---|---|---|
| Mirror (default, today's behaviour) | everything | mods already get cheap, driver-free queries and delta capture; the GL window stays authoritative |
| Hybrid | only what Rust cannot draw or answer yet (shaders, readbacks) | vanilla and fixed-function mod draws stop costing driver time |
| GL-less | nothing | no driver cost at all; needs the Rust window to be the display |

What a stub cannot answer (stays on the real driver in Mirror/Hybrid; yields or translates in GL-less): shader
programs (need GLSL translation), results of rendering (`glReadPixels`, `glGetTexImage` of rendered content,
occlusion queries, sync objects), render-to-FBO until Rust has offscreen passes, and logic that depends on real
driver limits (the stub reports plausible capabilities). A taint (unknown call) in GL-less mode is counted and
recommends a yield entry for that mod rather than guessing.

Composition rule with other GL rewriters (gl46core's `LegacyGLRedirects`, Celeritas): in Mirror and Hybrid the hook
is inserted before the original `invokestatic` and the original call is kept, so another transformer still sees and
rewrites it; the stub never interposes in front of a core-profile emulation. Replacing the call (GL-less) is only
legal when no other GL renderer is present, so it is gated by the policy registry.

## 17. Risks and open decisions

- Hooks in `net.minecraft` need a narrow exception to `GlTransform`'s exclusion list (for `gluPerspective` only);
  everything else in vanilla goes through the mixins.
- Float exactness: shadow matrices vs driver matrices can differ in the last bits; dedup probes compare shadow
  values with shadow values so they are self-consistent, and verify mode uses a tolerance.
- A path I cannot intercept (C, D) is bounded by the canary: worst case is one stale-capture frame before resync,
  logged. If that is not acceptable for some mod, that mod goes on the yield list.
- Decision needed later: the window takeover story for stage 2.
