# Agent guide: rustvulkan

Cleanroom 1.12.2 mod (Java 25, FFM) + Rust/wgpu Vulkan renderer (`native/`). Read
`docs/STATUS.md` first (current state, gotchas), `docs/PLAN.md` for milestones.

- Shell: the default bash is WSL; use PowerShell for Windows tooling (gradle, cargo, Prism).
- Build + deploy + launch + print logs: `.\dev-run.ps1` (`-NoLaunch`, `-WaitSeconds N`,
  `-Instance wide-ids|stock`). One jar must run on both our wide-IDs/data-components
  Cleanroom branch (default test build) and stock Cleanroom main (`-Instance stock`)
  (Matthew, 2026-11-08; this supersedes the 2026-11-02 "stock is not a target" note).
- Agent shells (WSL-spawned PowerShell) don't inherit the Windows user PATH, so `cargo` is
  missing and `buildNative` fails: use `.\dev-run-agent.ps1` instead (same arguments), which
  prepends the machine+user PATH before delegating to dev-run.ps1.
  The mod must also work with and without gl46core/Celeritas, and require neither.
- Prism runs one copy of an instance at a time; `-l` is silently ignored while it's open.
- Prism's "Low free memory" dialog also blocks `-l` launches with no timeout (console opens, no
  JVM); `dev-run.ps1` answers it via UI Automation. Instance `JvmArgs` is a Qt string list:
  quote the whole value (`JvmArgs="-XX:StartFlightRecording=duration=150s,settings=profile,filename=C:/..."`)
  or Prism splits it on commas. In JFR the client thread is named `main` under Prism.
- `rustvulkan-dev.properties` `timedCommands=900:/forge setdimension @p -1;1700:/forge setdimension @p 0`
  scripts dimension round trips (ticks counted after `commands`); remove it after a test.
- Rust tests / lint: `cd native; cargo test --release; cargo clippy --release --all-targets`.
- Java checks: `.\gradlew.bat check` includes the standalone `entityBridgeCheck` JavaExec
  harness in `src/bridgeCheck/java` (not a JUnit test source set).
- Explicit GPU regressions: `cd native; cargo test --release gpu_ -- --ignored --test-threads=1`.
  They require a Vulkan adapter: 2049 draws with independent samplers/blending, plus pixel
  readback verifying hurt-overlay lighting order, unchanged alpha, cutouts, and recovery.
  Run these serially: parallel runs have intermittently failed Vulkan adapter discovery
  before draw submission, while both tests pass when run serially.
- Cross-language model regression: run Gradle `entityBridgeCheck`, then
  `cd native; cargo test --release java_model_and_pose_fixture -- --ignored`.
  Java writes `build/bridge-check/entity-model.bin`; Rust decodes it, publishes the frame,
  and compares the exported vertices/UVs/normals with the original pig pilot's test fixture.
- Screenshots of the running game + debug window: `powershell.exe -File tools\screenshot.ps1`
  (Windows PowerShell 5.1), output in `%TEMP%\rv-game.png` / `rv-debug.png`.
- When Matthew says "continue" or asks to work through remaining gaps, keep working past context-limit warnings; do not stop early to summarize — auto-summarization preserves the work and state.
- Game stderr is only in the Prism console (dev-run prints it); native logs in
  `<instance>\minecraft\logs\rustvulkan.log`.
- Use the latest stable toolchain, edition and crate versions (Matthew's preference); no betas.
- Cross-language contracts — change both sides together: block packing bits (`WorldFeed.java` ↔
  `world.rs`), feed record format/tags (`FeedBuffer.java` ↔ `protocol.rs`), camera struct layout
  (`NativeRender.CAMERA_LAYOUT` ↔ `camera.rs`), feed block layout (`NativeRender.FEED_LAYOUT`
  ↔ `feed.rs` `FeedBlock`).
- The camera block carries 24 lightmap scalars, not texels: `WorldFeed.lightmapParams` packs
  `[0]` sun brightness, `[1]` torchFlickerX, `[2]` lightning flag, `[3]` the-End flag, `[4]`
  night-vision strength, `[5]` gamma, `[6]` boss-darkening fade, `[7]` reserved, `[8..24]` the
  provider's light-brightness table; `lightmap::colors` is a direct port of `updateLightmap`'s
  cell math. `EntityTextures.LIGHTMAP_TEXTURE_ID` (i32::MAX, matching `lightmap::TEXTURE_ID`)
  is a reserved handle Java stages reference to bind that texture — no GL capture involved.
- Keep FFI crossings coarse: shared memory for per-frame state, batched records for events.
- Never load game/Forge classes from a background thread during launch (e.g. the
  `rustvulkan-loading` thread started at `injectData`): it races Foundation's transformer
  registration, and the class is then marked invalid for the whole session (crash on first use).
  The client thread hands references over instead (`LoadingScreen.attachProgress`).
- Capture inventory, native-coverage analysis and the capture-module plan live in
  `docs/CAPTURE.md`.
- Keep renderer-specific Cleanroom source patches off the wide-IDs/data-components branches.
  If one becomes necessary, discuss it first and isolate it in its own branch/worktree.
  Generic wide-IDs fixes should remain separately scoped. The 2026-11-03 audit found both
  `cleanroom-wide-ids` (`pr/data-components`) and `cleanroom-wide-ids-0.7.14`
  (`pr/data-components-0.7.14`) clean. The latter has the Nov 2 upstream merge eb77b965;
  it is an integration build, not a renderer-specific Cleanroom fork.
- CURRENT DIRECTION (Matthew, 2026-12-02; supersedes the two bullets below, which are
  historical): move rendering back into Java (the Java wgpu probe, `JavaGpuProbe` /
  `javagpu/`) to remove Rust<->Java syncing and FFI/JNI crossings; Java is nearly as fast
  as Rust. Keep something in Rust only when it is measurably and significantly faster
  (multithreaded work, hot compute) or is a native library anyway (wgpu-native, the GL
  stub). Default to Java; justify Rust with a measurement. Full design (semantic
  funnels + API-implementation floor, cancel only when exact, no state archaeology,
  improve vanilla with current Java/wgpu while porting) in docs/PLAN.md "CURRENT
  DIRECTION".
- Hardware/driver adaptivity (Matthew, 2026-12-02): every optional GPU technique must be a
  GpuCapabilities.Feature with a fallback; on only when the adapter supports it, no
  DriverRule blocks it, and the user has not set -Drustvulkan.gpu.off=<feature>. Request the
  adapter's real limits; never assume WebGPU defaults. See STATUS.md "GPU capability layer".
- (Historical) Matthew's end goal was to move as much rendering as practical into Rust/Vulkan,
  then disable the Java/OpenGL rendering backend. GL-state queries and texture readbacks are
  transitional debugging tools, not the desired permanent architecture.
- (Historical, 2026-11-30) Architectural priority: minimize FFI/JNI crossings and OpenGL
  dependence; move every rendering responsibility Rust/Vulkan can own into Rust; implement
  through generic vanilla/Forge funnels so vanilla and modded features keep working. Prefer
  retained semantic state plus diffs over repeated capture. Java remains authoritative for
  game/mod behavior — do not duplicate arbitrary mod logic in Rust.
- Logging must be bounded (Matthew, 2026-11-15, after a per-frame error grew
  `rustvulkan.log` to 5.8 GB overnight). Assume the game is left open for days, and
  that it is being played, not just tested:
  - Nothing may log per frame, per draw or per record. Log on a state change, once
    per occurrence ("first N then stop"), or as a periodic summary with a count.
  - Repeating errors go through `set_error` (Rust), which logs a repeated message at
    most once per 5 s with a repeat count. New Java warnings in hot paths need the
    same treatment (a logged-once flag or a time gate).
  - Diagnostics are off by default and switched on by a dev property or debug token;
    temporary probes carry a small log budget and are removed once the question is
    answered. Never leave a probe or stats switch on in the instance after a test.
- GL-less mode (default; the `gl` debug word or `-Drustvulkan.gl=true` opts out): LWJGL binds `native/src/gl_stub.rs` instead of a
  driver, so no GL context exists (see STATUS.md "GL-less mode"). Never elide calls from
  the stub — it must see every call to answer queries and to keep `GlMirror.resync()`
  correct. New Java code should read GL state from `GlMirror` while the stream is live,
  not from `glGet*`. Stub answers that differ from a real driver: only level-0 pixels are
  stored, so `glGetTexImage` at level > 0 is a silent no-op, `glGetTexLevelParameter*`
  answers `max(dim>>level,1)` at every level (never 0 past the chain), and
  `TEXTURE_MAX_LEVEL` returns the GL default 1000 unless the app set it — mip-chain
  probing must bound by the computed chain length, not the reported values.
- The Rust window is created hidden at `injectData` and shown by `CMD_SHOW` from
  `RustWindowBridge.install` (game-window creation) on the game window's own client rect,
  so on Cleanroom 0.8.0 it appears under the always-on-top Kirino pre-splash exactly like
  Cleanroom's own window. Shown anyway after 30 s if the command never comes.
- Keep `conventions.javaMajor = 25` in `gradle.properties`: the stock instance runs Java 25,
  and a Java 26 target (class version 70) makes the coremod fail to load there
  (`UnsupportedClassVersionError`); 25 bytecode runs on the wide-ids/0.8.0 Java 26 JVMs.
- Agent exec gotcha: `$name` and backticks are expanded even inside quoted heredocs, so
  shell/python edits silently mangle Java identifiers like `rustvulkan$foo` (it may still
  compile). Use the edit tool for any text containing `$` or backticks.
- When an agent runs `dev-run.ps1` through a captured shell, a freshly spawned Gradle
  daemon inherits the output pipe and the call never returns even though the jar was
  deployed — check `deploying ...` in a log file and move on.
- The Cleanroom 0.8.0 pre-splash test instance (`1.12.2 Cleanroom-0.8.0 presplash`) needs
  Java 26 pinned in `instance.cfg`; Prism rewrites the config if edited while it runs.
- The Rust window/surface must survive the window being minimised, hidden, occluded,
  resized to zero, the display sleeping and the computer being locked — for hours.
  No per-frame swapchain rebuilds: skip presenting while there is nothing to present
  to, back off retries, rebuild once when the window returns, and report device loss
  once (see `Gpu::acquire` in `renderer.rs`). Java keeps running the game regardless;
  rendering must resume by itself when the window is back.
- Patches must be generic: hook vanilla/Forge entry points every mod goes through
  (RenderItem, FontRenderer, GuiUtils, ModelRenderer, ...). No mixins targeting a
  specific mod unless that mod can't work without one (Matthew, 2026-11-15).
- Systems follow the generic-entity pattern: one funnel per concept, specific concise
  tags/mixins/classes, Java sends authoritative game state, Rust draws, and a vanilla
  draw is cancelled only after its native record exists. See PLAN.md "Generic-systems
  consolidation".
- The debug window mirrors the game's framebuffer size (read from `draw.framebuffer` in
  the GUI records, `game_framebuffer` in `renderer.rs`) so captured GUI and world compare
  1:1. Once the GL window is gone, invert this: publish the Rust surface size back to Java
  (camera block or an FFI export) and have `ScaledResolution`/viewport math use it, so the
  Rust window's size drives GUI layout while Java keeps screen state and callbacks.

- Entity model capture: `TexturedQuad.draw` submits once per face, so a single
  `ModelRenderer` display list contains multiple draws (and possibly multiple boxes).
  Retain every draw; Rust combines them into one mesh per list. Java retains list
  definitions across world resets and resends them on first use; recompilation and
  `GlStateManager.glDeleteLists` invalidate the corresponding definition.
- Forge calls `RenderGlobal.renderEntities` for both render passes. Keep capture active
  across those passes, finish it at render-tick END, and flush the completed frame then.
  Capture is armed at render-tick START, not client-tick END, so poses update each render frame.
  Wire tags 20/21 are list reset (`u32 id`) and frame end (no payload); geometry changes
  and calls become visible together at frame end. `FeedBuffer.begin` sizes include the tag
  and are enforced exactly: records are framed `u32 tag, u32 len, u8 payload[len]` (v2 —
  `begin` derives the length word from the declared size), so `begin`/`flush` throw
  if the previous record wrote anything but its declared size. Anything that writes feed
  records (e.g. `EntityTextures.captureBound`) must run outside an open record — a nested
  record interleaves into the open record's payload and desynchronizes the decoder.
- Entity geometry and textures are smoke-tested on wide IDs, including F3+T reload.
  `EntityTextures.java` captures the default texture unit's base-level RGBA on first use,
  preserving the active unit, pixel-pack settings, and pack-buffer binding. The
  `GlStateManager` upload/parameter/delete hooks invalidate the cache; raw mod GL calls
  bypassing those hooks are not tracked.
- Entity texture wire tags: 22 = `u32 id,width,height,samplerFlags`; 23 =
  `u32 id,byteOffset,byteCount; u8 rgba[byteCount]`; 24 = `u32 id` deletion.
  Transfers use <=1 MiB chunks within the 2 MiB feed; textures are bounded to 4096x4096.
  `entity_textures.rs` assembles updates and publishes complete images at frame end.
  Flags: bit 0 linear minification, bit 1 linear magnification, bits 2-3 wrap S,
  bits 4-5 wrap T (0 repeat, 1 clamp-to-edge, 2 mirrored repeat).
  Tag 22's flags are now sent as zero; actual sampler selection is per draw. Texture
  handles are immutable versions, not GL names. Sampler changes invalidate only sampler
  metadata; obsolete pixel versions are deleted only after no draw in the new frame uses them.
- Tag 19 is now 168 bytes including tag: list, texture, modelview[16], color[4], lightmap[2],
  sampler, stateFlags, depthFunc, blendFactors[4], blendEquations[2], alphaFunc, alphaRef,
  blendColor[4], polygonOffsetFactor, polygonOffsetUnits. Enum fields are u32 GL constants; remaining draw values are f32.
  Texture 0 is a legal untextured draw (e.g. `RenderLightningBolt`'s disabled
  texture stage): Rust binds the white fallback and leaves the textured flag
  (`lm.z`) 0 — do not reject `binding.texture() <= 0` in capture paths.
  State bits: cull=1, depth-test=2, depth-write=4, blend=8, lighting=16, alpha-test=32,
  CW-front=64, cull-front=128, cull-both=256, polygon-offset-fill=16384, polygon-offset-line=32768, polygon-offset-point=65536
  (all three share the captured factor/units and apply glPolygonOffset's formula via
  fragment depth output). Keep Java and native packaged together.
- Tag 40 (`TAG_LIST_CALL_SAME`, 8 bytes: `u32 list`) replays the last full call record for
  that mesh — emitted when the per-wire probe (modelview, colour, brightness, binding,
  active unit, texture matrix, scissor, stencil) matches. Tag 41 (`TAG_LIST_CALL_TEX`,
  332 bytes) is the tag-19 record + `tex_matrix[16]` (GL_TEXTURE matrix — enchant glint/end
  portal) + `scissor_enabled u32` + `scissor[4] i32` + `stencil_enabled u32` +
  `stencil[14] u32` (front/back func/ref/mask/write_mask/fail/zfail/zpass) +
  `overlay_enabled u32` + `overlay[4] f32` (unit-1 env INTERPOLATE colour — written
  unconditionally; the decoder must consume all four floats even when the flag is 0),
  emitted when the texture matrix is non-identity or GL_SCISSOR_TEST or GL_STENCIL_TEST is on. The
  entity-pass scissor/texture-matrix/stencil bails are gone; only shader programs still
  fall back. `ListCall` carries `tex_matrix` (Mat4, identity for tag 19), `scissor`
  (Option) and `stencil` (Option); stencil calls get their own pipeline variant keyed on
  the 14-int block, with `set_stencil_reference` per call. The depth buffer is
  `Depth24PlusStencil8` (Depth32FloatStencil8 is feature-gated and produced invalid views).
  Per-call entity `DrawUniform`s (240 B each) live in a read-only STORAGE array indexed by
  `@builtin(instance_index)` — draws pass `slot..slot+1` as the instance range and group 0
  binds once per frame, replacing the old per-draw dynamic-offset uniform. Each `DrawUniform`
  sends `modelview`+`tex_mat` (not `clip`+`eye`) and the shader
  composes `env.projection * env.rebase * modelview` plus the normal inverse-transpose itself.
  `FrameKey` carries `projection` and `rebase` separately (`prepare_frame` writes the rebase
  into the environment, even on reuse); normals and lights stay in the captured eye space.
  Never pass `projection * rebase` as `FrameKey.projection`: the rebase would be dropped.
  The environment starts as identity projection/rebase with fog off; GPU tests with a
  non-identity projection must call `set_fog` like `renderer.rs` does.
- Packed terrain UVs (`uv * 32768` in u16) cover only 0..2; terrain GPU tests must keep UVs
  inside that range (the sampling test uses a 16x16 atlas with UV 0..1).
- 2026-11-09 720p A/B on the packed format (ABAB, 30 s legs): `batchterrain` vs direct
  encode ~0.67 vs ~0.90 ms, CPU work ~1.74 vs ~1.93 ms, ~490 vs ~466 requests/s, GPU pass
  equal. latency1 vs latency2 showed no difference beyond drift. Default remains direct.
- `profileencode` debug token: adds an "encode split ms" section (sky, opaque, entities,
  overlay, translucent, gui, post) to the perf line — CPU time per pass section plus the
  post-pass/finish region. wgpu defers native command encoding to pass end/`encoder.finish()`:
  `gpu_timing::tests::gpu_encoder_finish_cost_breakdown` (ignored bench test, --nocapture)
  shows per-draw state calls (bind group, vertex/index buffers) cost ~4x a bare draw call —
  on this adapter finish() for ~700 state-heavy draws ≈ 0.11-0.16 ms and 3000 ≈ 0.54 ms.
  Remaining encode savings come from fewer per-draw calls (translucent/entity batching),
  not from cheaper recording.
- Instance-indexed entity uniforms (2026-11-09): entity record time ~0.046 -> ~0.027 ms
  live; removed ~400 per-frame dynamic-offset bind groups.
- `entity_state.rs` maps captured state to cached pipelines, reverse-depth comparisons,
  inverse-transpose normal matrices, and device-aligned growable uniform storage.
  The old silent 1024-call truncation is gone; oversized device allocations report an error.
- Generic model replacement: `JavaModelCapture.Mode` off|compare|replace via
  `-Drustvulkan.javaModels=` or `<minecraft>/rustvulkan-java-models.txt` (file overrides the
  JVM property); replace is the default when neither exists. A scope opens at
  `RenderManager.renderEntity` and around each `TileEntitySpecialRenderer.render`
  dispatch (`TileEntityRendererDispatcherMixin` — the scope owner is then the tile entity,
  keyed by packed block position, and `world.getCombinedLight(pos, 0)` supplies its
  lightmap). Inside a scope, observed `ModelRenderer` draws join pose emissions on their
  owner model (`ModelRenderer.baseModel` — most models override `render`, so the leaf
  funnel, not a `ModelBase.render` bracket, is the universal one), so the model's own draw
  selection decides visibility.
  `CameraTransform` accumulates the GL matrix ops across the render call, giving each
  drawn part's local root; draws group by (root matrix, material) into poses, so
  repeated part draws with different bound textures (banner pattern layers) keep
  their order. Textures come from `EntityTextures.capture()`'s bound-texture handle,
  not renderer APIs. Any `ModelBase`/`ModelRenderer` user qualifies — living bodies,
  armour layers, boats, minecarts, signs, chests, banners, skulls, beds, shulker
  boxes, books and modded models; fast TESRs, block-model and raw-quad
  renderers keep the captured fallback. Baked models ride the same tag-26/
  tag-32 wire: `ItemModels` exports `IBakedModel` quads once per (model, state)
  pair (pos/uv/normal decoded from `BakedQuad.vertexData`, one flat node per
  tint group). `RenderItemMixin` poses item draws inside entity scopes with the
  per-stack `ItemColors.colorMultiplier` colour — dropped items, held items and
  item-frame contents qualify; `BlockRendererDispatcherMixin` poses
  `renderBlockBrightness` — primed TNT, minecart contents and enderman-held
  blocks — folding the brightness arg into the material. Item glint keeps the
  captured path (its animated texture matrix has no pose field), GUI items use
  a different overload, and `RenderFallingBlock`'s AO-lit `BlockModelRenderer`
  world path stays captured since per-vertex AO has no pose field either.
- Entity pose wire: tag 32 (`TAG_MATRIX_MODEL_POSE`) carries the arbitrary affine root
  `float[16]` (enforced `m03==m13==m23==0, m33==1` by `valid_root_matrix`), replacing the
  old tag-27 TRS root and the entity-specific tag-25 pig pilot, both now deleted.
  `Instance::append_draws_with_root` composes `camera.view * T(pos-eye) * local_root`;
  per-part Transform visibility hides descendants. The deleted tag 30 native leash mesh is
  covered by vanilla `RenderLivingBase.renderLeash` list capture instead.
- "SAME" record families must be desync-proof by one of two designs: (a) content-addressed
  ids — the record carries an id Java stamped the content with, Rust's table is a pure
  content store, misses are counted drops that resends heal (tag 64); or (b) unconditional
  store + matched lifetimes — every candidate record is stored regardless of renderability
  (`pending_gui_same`, `pending_call_same`), both sides only clear together on Reset, and
  any mid-session bound triggers a coordinated flush (`CallOwner MAX`). Never let Rust
  evict or gate what a SAME can reference while Java's mirror still holds it — that
  asymmetric-lifetime bug (evicted pose bodies keyed by counted ordinals) is what made
  held items vanish permanently after fast hotbar scrolling.
- Immediate draws, full GL render-state parity (texture combiners, texture matrices, etc.),
  native shadows, arbitrary mod resources/animations, and texture mipmaps remain follow-ups.
  Legacy clamp/border modes currently use clamp-to-edge. The normal fallback still queries GL.
- Shared retained models: `EntityModels.java` exports standard ModelRenderer/ModelBox CPU
  quads once, in model units scaled by 1/16; no Tessellator or GL execution is needed.
  Explicit root lists preserve the caller's draw selection. Custom render-method subclasses,
  cycles, >4096 parts, >65536 quads or >128 hierarchy depth are rejected to the old path.
  `ModelBoxAccessor` / `TexturedQuadAccessor` expose the original quad data and normal sign.
  Model geometry is immutable until world/resource reset; in-place model mutations are not
  tracked. Model handles are not reused on reset, preventing stale Java bindings matching
  a new model. `EntityModels.matrixPose` sends the current node transforms after the hook
  calls `setRotationAngles` (vanilla `ModelBase.render` would normally do that inside the
  cancelled call); `writeMatrixPose` is the testable emit.
- Shared model wire contract (little-endian, counts bounded before allocation):
  - Transform: translation/rotation/scale f32[3] each, visible u32 (0/1), 40 bytes.
    Rotations are radians, composed T * Rz * Ry * Rx * S. Hidden parents hide descendants.
  - Tag 26: model id, part count, then `(mesh id, parent index, bind Transform)` per part.
    Parent 0xffffffff means root; all other parents must precede their child. Mesh 0 is an
    empty transform node. Geometry uses existing tags 17/20. Duplicate model ids are rejected.
  - Tag 32: model/entity ids, body id u32, world position f64[3], affine root matrix
    f32[16], material, part count, and current local Transforms. Material is
    texture/sampler u32, color f32[4], lightmap f32[2], then the same 64-byte draw state
    as tag 19 (polygon offset factor/units zero — poses don't use it), then overlay
    RGBA f32[4]. Overlay RGB is the tint and A is the blend amount, all 0..1.
    - Tag 64 (`TAG_MATRIX_MODEL_POSE_SAME`, 96 B): `u32 body` + position + root. Java
      stamps each distinct pose body with a fresh monotonic id; Rust stores bodies by
      id (`pose_bodies`) and a SAME replays that content at the new position — a miss
      is a counted drop, never a wrong body. Bodies idle for 1024 frames are evicted;
      Java resends the full pose for any key quiet for 512 frames, so evictions
      repopulate. Ids are never reused within a session.
  - Tag 28: texture handle, UTF-8 resource path such as
    `assets/minecraft/textures/entity/pig/pig.png`; resolved through Rust's asset loader.
    Traversal/absolute paths are rejected.
  - Tag 67 (`TAG_MODEL_FILE`): `u32 n, n x [i32 tint, u32 mesh], string path` — an item
    model JSON asset path (`assets/<ns>/models/...json`) plus the `(tintIndex, mesh)`
    pairs Java allocated. Rust walks the `parent` chain, resolves `#` texture refs,
    and bakes the meshes itself (`model_bake.rs`: vanilla `FaceBakery` for element
    models + Forge `ItemLayerModel` for `builtin/generated` — under Forge the
    generated path produces `BakedItemModel`, NOT vanilla `ItemModelGenerator`
    quads) into `pending_lists`; the flat tag-26 definition follows as usual and
    pairs bijectively on mesh ids. Java sends it for models that unwrap
    (`BakedModelWrapper`/`PerspectiveMapWrapper`) to exact-class `SimpleBakedModel`
    or `BakedItemModel` with an `#inventory` MRL whose `models/item/<path>.json`
    chain validates (`ItemModels.walkChain`); code-built models (BakedDynBucket),
    `builtin/entity`, subclasses, and block-state models keep the tag-17/20 quad
    export. Face UVs map through the tag-57 atlas sprite rects; bakes defer until
    a layout exists. Java still emits the per-tint poses — tint indices are
    harvested from the real `IBakedModel` quads, never re-derived; >64 tint
    groups and degenerate/oversized outputs fall back to the quad path.
  - Tag 68 (`TAG_STATE_FILE`): `TAG_STATE_DEF` header (`u32 id, flags, mapColor,
    tint, string model`) then `u32 n, n x [u32 xDeg, u32 yDeg, u32 uvlock,
    string path, u32 ntex, ntex x (string key, string value)]` — a block
    state whose geometry Rust bakes from the blockstate/model JSONs
    (`model_bake::bake_state`: `ModelRotation` position
    rotation about the centre, `rotateFace`/`rotateVertex`, the `UV_ROTATIONS`
    uvlock table, element rotation+rescale, per-element shade, detected
    normals, rotated cullface buckets, sprite-pixel opacity). The `ntex`
    pairs are a Forge V1 variant `textures` overlay (`IModel.retexture`):
    resolved per-key over the model chain's merged texture map, `#`-ref
    values included. The renderer
    converts it into the identical `StateDef` the quad path produces —
    Java still owns actual-state resolution, variant-key lookup, multipart
    `when` predicate evaluation (`!` negates the whole `|` disjunction,
    alternatives resolve via `property.parseValue`; OR/AND only as sole keys),
    and the rand-0 weighted pick (first entry with weight>0). Java emits it
    only when the resolved baked model unwraps to a class the JSON implies —
    the exact class or a subclass that neither overrides `getQuads` nor
    changes the total quad count vs the JSON face count
    (`ItemModels.overridesGetQuads`/`chainFaceCount`) — and the blockstate
    file resolves cleanly: vanilla `variants`/`multipart`, or Forge
    `forge_marker: 1` (condensed property buckets merged alphabetically with
    earlier-set fields winning, fully-specified keys overriding+inheriting,
    `defaults` last, `textures` maps merged per key; bucket values that are
    weighted arrays can't merge field-wise -> quad path; V1 model/submodel
    refs resolve through Forge's `getBlockLocation` -> `block/` prefix;
    `submodel` expands into extra wire parts — a primitive declaration
    converts its whole variant into a named submodel, object form merges
    named variant lists per name with explicit entries overriding earlier
    simple declarations, each non-null entry bakes its first variant
    (permutations share the base weight so index-0-per-name wins) with
    inherited x/y/uvlock and base-filled texture maps, nested submodels
    reject like Forge — producing a `MultiModel$Baked`-shaped base+parts
    list; the class gate matches that private final class by name, while
    multi-candidate/multi-permutation files gate as `WeightedBakedModel`)
    provided variants carry only reproducible fields (model/x/y/uvlock/
    weight/textures/submodel/smooth_lighting/gui3d — no loader/custom/
    transform/altPaths/dependencies), and
    `ItemModels.walkChain` validates each model — every model file in the
    chain must also be free of Forge `loader`/`custom`/`customData` keys
    (they bake geometry the elements list doesn't describe). Parse-level
    multipart failures poison the whole file like vanilla's loader does —
    empty/non-object `when`, unknown properties, unparseable `|`
    alternatives, non-array `OR`/`AND`, and non-object combinator elements
    all reject; a legal empty `apply: []` contributes zero parts. Everything else keeps
    `TAG_STATE_DEF` quad export — that path already renders through Rust;
    Java only runs `getQuads`, which for code-built models is mod code and
    cannot move. Non-`#inventory` item MRLs (`mod:block_x#facing=east`)
    resolve through the same blockstate file — `StateTable.blockstateItemFile`
    — restricted to single unrotated texture-free variants since the item
    bake (`bake()`) has neither rotation nor overlay support.
  Models, mesh updates and poses publish at frame end; model and legacy draws retain their
  original ordering. All `ModelBase` renderers — living bodies, armour layers, boats,
  minecarts, ender crystals, evoker fangs, modded models — ride the same tag-32 pose;
  there is no per-entity wire format.
- Hurt/death overlay is Java-emitted material overlay `[1.0, 0.0, 0.0, 0.3]`; the death roll
  rides inside the accumulated `CameraTransform` root. Overlays blend after directional
  shading and before the lightmap; texture alpha and alpha testing are unchanged. This does
  not add GL texture-combiner capture to the legacy path; tag-19 overlay stays zero.
- The shared CPU-model exporter was live-tested on wide IDs in compare/replace modes and
  after F3+T (model 1 retired, model 2 exported). Screenshots are in ignored
  `build/tmp/shared-model-{compare,replace,reload}`. The native-pig control file was removed
  afterward, restoring off. Do not infer full mod compatibility from this vanilla pig test.
- Hurt tint and death roll were live-tested in both compare and replace modes using two
  temporary tagged, no-loot pigs and targeted instant-damage effects. Existing animals were
  not damaged; `/testfor` confirmed no tagged test pigs remained afterward. Captures are in
  ignored `build/tmp/living-{hurt,death}-{compare,replace}`. Native mode was restored to off.
- Entity fire is an independent tag 29 (56 bytes): entity u32, world position f64[3],
  width/height/bottom offset/billboard yaw/lightmap XY f32[6]. The offset is current
  `posY - boundingBox.minY`; yaw comes from RenderManager.playerViewY, not body rotation.
  Shapes are finite, dimensions positive and <=1024, offset magnitude <=1024, <=128 layers.
  Fire disappears by omission in the next completed frame. Java/Rust checks enforce bounds.
- `entity_fire.rs` composes vanilla's tapered, alternating/flipped sprite layers from four
  shared quads. They remain upright during death, have no directional lighting or hurt
  overlay, and use alpha testing/culling/depth writes, not blending. Burning bodies receive
  vanilla's fullbright lightmap coordinates too.
- Entity fire directly samples the existing GPU block atlas, reusing its `.mcmeta` animation
  uploads/clock and sampler. It does not copy atlas pixels into the entity texture cache.
  Texture handle 0x80000000 and mesh handles 0x80000010..0x80000013 are native-reserved.
  Atlas reload rebinds that view and regenerates sprite UVs; tests exercise both live atlas
  updates and replacement bindings via Vulkan pixel readback with an empty entity cache.
  Fire is emitted by `JavaModelCapture` only for replaced, burning entities — vanilla fire
  runs outside `doRender` in `doRenderShadowAndFire`, which `RenderMixin` cancels for
  replaced entities, so exactly one fire record per burning replaced entity reaches Rust.
- Native fire was live-tested on wide IDs in compare/replace modes, through F3+T and
  extinguishing. Screenshots are in ignored `build/tmp/fire-{compare,replace,reload,extinguished}`.
  The temporary tagged, invulnerable, no-loot pig was removed and `/testfor` confirmed none
  remained. No fire/lava blocks were placed. The native-pig control file was removed afterward.
- Fire visuals do not apply or suppress damage: server-side Entity.onEntityUpdate still calls
  `attackEntityFrom(ON_FIRE, 1)` every 20 burning ticks. Invulnerability was only NBT on the
  temporary visual-test pig, not a mod setting or a change to normal entities.
- Entity vertices accept unsigned-byte RGBA and float colours; an explicit per-vertex flag
  distinguishes colour arrays (which override GL current colour) from uncoloured geometry.
  Unlit draws allow finite singular transforms, needed for horizontal/vertical leash curves,
  without attempting an undefined inverse normal matrix. Lit draws retain inverse-transpose.
  Arbitrary legacy GL shade-model changes are still not captured.
- Riding poses need no special handling: vanilla's `setRotationAngles` zeros leg swing for
  ridden mobs before the hook snapshots the parts, so mounted/dismounted poses arrive correct
  through the generic path. Passenger position/heading still resolve Java-side;
  no Cleanroom source patches were needed.
- `tools/game-cmd.ps1` now checks foreground focus before opening chat, typing commands and
  pressing Enter. Windows may reject SetForegroundWindow; focus the Cleanroom game manually
  and leave controls idle during captures. Do not rely on its old unconditional "sent" output.
  A JVM's MainWindowTitle can be the Rust debug view rather than Cleanroom.
- Camera publication observes the CPU `GlStateManager` transforms inside vanilla
  `EntityRenderer.setupCameraTransform` through `CameraCapture` / `CameraTransform`.
  It retains F5 offsets, vanilla collision distance, roll/bobbing and camera effects without
  GL matrix readbacks or replaying Forge camera/FOV events. World render origins use
  interpolated lastTickPos (not prevPos); add the inverse view's local offset in double precision.
  Raw GL matrix changes bypassing GlStateManager and custom projection/stereo paths are not
  guaranteed compatible. Do not infer arbitrary camera-mod support from vanilla F5 tests.
- Shared camera ABI is 1320 bytes: view basis f32[16] at 1168, local camera offset f32[3]
  at 1232, final u32 padding. Tag 18 is now 104 bytes including tag: frame id, yaw/pitch,
  eye f64[3], then view basis f32[16]. Terrain, native models/fire, sky and capture
  rebasing use the same resolved view basis. Deploy the Java and native changes together.
  `CameraBridgeCheck` writes `build/bridge-check/camera-frames.bin`; the existing ignored
  `java_model_and_pose_fixture` Rust check validates first/rear/front and shortened distances.
- Draw-state bits 9..12 disable R/G/B/A writes, respectively; existing default flags still
  enable all channels. Preserve depth writes independently. Boat `noWater` multipass geometry
  must write depth without visible colour; ignoring colour masks makes its interior look filled.
  The Vulkan readback test checks masked channels, depth-only occlusion and depth-write disabling.
- F5 standing views, collision-limited views, boat and minecart front/rear riding views, and
  F3+T were checked against vanilla on wide IDs. Captures are in ignored `build/tmp/camera-*`.
  Temporary tagged vehicles were removed and verified absent, position/hotbar/first-person view
  restored, native mode left off. Vehicles still use capture, not native vehicle controllers.
- Screenshot/comparison helpers set per-monitor DPI awareness before querying window sizes.
  Without this, 150% Windows scaling produced 569x320 crops of 854x480 framebuffers, hiding
  feet and the lower scene. Older comparison percentages were for those cropped images.
- Generic model-render capture: `-Drustvulkan.javaModels=off|compare|replace` or the single
  mode word in `<minecraft>/rustvulkan-java-models.txt`; replace is the default when neither
  exists. A capture scope arms at `RenderManager.renderEntity` HEAD, around each
  `TileEntitySpecialRenderer.render` dispatch (tile owner, `getCombinedLight(pos, 0)`
  lightmap), plus a `@Redirect` inside `RenderManager.renderMultipass` (extra passes run
  outside renderEntity). Inside a scope, drawn parts — whether reached through a model's
  `render`, `IMultipassModel` passes, TESR `renderAll`/`renderSign`-style methods, models
  that override `render` (quadrupeds, bipeds, players, boats, crystals — the common case)
  or modded renderers calling `part.render` directly — join an emission on
  `ModelRenderer.baseModel`. Each drawn `ModelRenderer` contributes its transform,
  scope matrix and captured material — the model's own draw selection decides part
  visibility, never an assumed box list. Children render inside their parent's body,
  so a cancelled parent claims its subtree under the same root and material. At
  emission end (or scope end for implicit emissions), draws group by (root matrix,
  material) — one tag-32 pose per distinct GL context, first-seen order preserved so
  layered redraws like banner patterns keep their sequence. Material is the captured
  GL state verbatim:
  `EntityTextures.capture()`'s bound-texture handle (armour layers, wood variants,
  dynamic mod textures), the tag-19 draw-state block (a water-mask pass ships its
  colour-mask-off bits), current colour and the lightmap-unit env INTERPOLATE carrying
  hurt/team overlays. Java still runs `setRotationAngles`, Forge events and the render
  traversal; only the GL submission is replaced. Unsupported models, isChild repose
  groups, invisible/glowing entities, debug hitboxes and outline passes retain fallback.
- `BoatBridgeCheck` exports the real ModelBoat, emits body and water-mask matrix poses, and
  writes independent Java reference matrices to `build/bridge-check/native-boat*.bin`; the
  ignored Rust Java-model fixture verifies part matrices, the colour-masked pass, frame
  publication and cleanup. Bridge-only `net.minecraft.client.renderer.GLAllocation` stubs
  ModelBoat's unused patch-list allocation so its real CPU constructor can run without GL.
  This test class must never enter the production jar.
- Native boats were live-tested on wide IDs: all six textures, comparison/replacement, damage
  wobble, rowing with a player passenger, rear/front F5 views, F3+T and a floating boat in existing
  water. Captures are in ignored `build/tmp/boat-*`. The six tagged boats were removed and the
  selector verified empty; native mode was confirmed OFF before removing the temporary control
  file. Player position, first-person view, HUD and selected hotbar slot were restored.
  Native shadows, splash particles and tile-entity models (signs, chests, banners, skulls,
  beds, shulker boxes, enchant-table books — they call custom draw methods, not ModelBase.render)
  remain follow-ups.
- Renderer performance diagnostics live in `native/src/performance.rs`. The title now shows
  `game fps` (completed entity frames/s, i.e. Java render frames), `presents/s` (Rust
  submission throughput, which exceeds game fps while redundant redraws are not gated),
  approximate presentation-interval p99 and skipped attempts. Count a frame only after queue submission and the presentation request, including
  legitimate zero-mesh frames. Timeout/occluded/outdated/lost/validation acquisition results
  are separate skips, never FPS. This is submission throughput, not completed GPU work or
  monitor scanout. A regression first reproduced the old report() increment without any present.
- Title metrics update after >=1 second. Performance logs aggregate every such window over
  >=10 seconds (no intervening samples dropped), independently of world-feed logging. They
  include surface size/configured present mode, mean/p99~/max presentation intervals and CPU
  wall durations for feed, world preparation, drawing/submission and surface acquisition.
  Acquisition is included in draw-submit time; do not add it twice. Sampled GPU draw-pass
  elapsed time was subsequently added (see below); total GPU busy time, presentation/scanout
  latency and Java capture/preparation time are still not measured.
- Timing distributions use fixed 1025-bin logarithmic histograms, recording every sample
  without per-frame allocation or sample truncation. Mean/max are exact at stored nanosecond
  precision; p99~ is a bucket upper bound with at most ~6.25% overestimation, capped at the
  observed maximum. Presentation gaps survive reporting boundaries so stalls remain visible.
  These are p99 frame intervals, not an asserted "1% low FPS" calculation.
- Feed coverage diagnostics (`rustvulkan-feed-stats.txt` token, never left behind) account
  records at `FeedBuffer.flush`, not at initial staging: rewound GUI draws are excluded,
  spliced blobs are included, and `GUI_REF` is attributed to its embedded tag as
  `refguiText`/`refparticles`/`refguiDraw`/.... Use the semantic/generic/other split before
  choosing optimization work. The first 165-mob measurement showed generic draw traffic only
  ~1.5 MiB/s versus semantic resends dominated by particles (~7-9 MiB/s), shadows
  (~3.3-3.6 MiB/s) and poses (~5 MiB/s); prefer retained/diffed semantic state over more
  generic-capture tuning.
- The feed transport is a shared-memory SPSC ring (`feed.rs` `FeedBlock`, mapped once via
  `rv_feed_block`), not a per-batch queue. Java copies staged records into `data` whole,
  emits a `TAG_PAD` header when a record would straddle the ring end, and publishes `write`
  with release ordering; the render thread drains `[read, write)` and publishes `read` back.
  Wire v2 frames every record as `u32 tag, u32 len, u8 payload[len]`, so a bad record can't
  desynchronize the stream: framing failures are counted in `corrupt` (Java's corrupt-watch
  triggers a full resend, same path as a world reset), per-record decode rejects in
  `invalid` (Java clears its dedup caches so state-bearing records re-emit on next use),
  and unknown tags are skipped by their declared length for forward compatibility. The ABI
  is versioned (`rv_abi_version` plus an `abi` field published at `rv_init`); a stale dll
  refuses to load. A ring-full submit (reader a whole 8 MiB behind) drops the batch and
  recovers via the full resend rather than blocking the client tick. Logs report consumed
  feed MiB/s, records/s, corrupt/invalid counts and receipt-to-decode delay.
- Entity snapshot freshness advances only at a completed FrameEnd. Its timestamp is the native
  receipt time of that end record's batch, not Java's capture time; the reported age excludes
  pre-submission Java work and is not end-to-end input latency. Publication sequences survive
  world resets while validity/timestamps clear. Fresh/reused/missing counts describe entity
  snapshots used by submitted images, not whether every pixel/camera value changed.
- Performance changes passed 106 Rust unit tests, both serial Vulkan tests, the Java/Rust
  fixture, Gradle check and Clippy with warnings denied. They were subsequently deployed and
  live-verified: three steady 10-second windows at 1280x720/AutoNoVsync showed ~1606-1631
  presentation requests/s, zero acquisition skips, ~252-269 completed entity snapshots/s,
  ~4.65-4.95 MiB/s consumed feed and ~0.002 ms mean feed work per render attempt. This is a
  single development scene with both renderers active, not a representative modpack benchmark.
  Local package generation uses
  `cargo build --release` followed by `gradlew reobfJar`, not dev-run (which deploys).
- `JavaModelCapture` covers standard `ModelBase`/`ModelRenderer` render calls and defaults
  to `replace`; `off`/`compare` remain available through `-Drustvulkan.javaModels=` or
  `<minecraft>/rustvulkan-java-models.txt`. Model roots are derived from `boxList` minus
  every renderer's `childModels` (8 parts for ModelCow including horns). Custom render-method
  overrides, in-place geometry mutations and non-ModelBase renderers are not generally
  detected/supported and keep fallback.
- The model subclass's render method runs fully Java-side (including its posing/animation
  logic); only each `ModelRenderer.render` draw is cancelled in replace mode — cancelled
  parents mark their `childModels` subtree drawn so children keep their pose slots.
  Comparison suppresses legacy capture only for the emitted parts; replacement cancels the
  part GL submissions and the entity's vanilla fire via `RenderMixin`, not RenderManager
  traversal or the Forge event path. Vanilla 1.12.2 `ModelBase.render` itself is empty, so
  the leaf `ModelRenderer` boundary is the universal conservative boundary; do not design a
  whole-`ModelBase.render` fast path around that method.
  Unsupported nested living-render calls are not selected; scoped matrix observation
  retains balanced outer transforms, and frame/reset cleanup releases capture
  suppression and scope state.
- Generic poses support a finite affine 4x4 local root observed from CPU-side
  GlStateManager calls. Subtracting the render-relative translation before observation and
  publishing RenderManager origin + render arguments as f64 avoids double translation and
  preserves large-world precision. Java continues to calculate per-part animation. An
  eight-part cow body pose is one 536-byte batched record, not geometry or per-part FFI calls.
- Wire tag 32 (`TAG_MATRIX_MODEL_POSE`) is the single pose record (tags 25/27/30 deleted):
  tag/model/entity, position[3] f64, column-major root[16] f32, material, part count,
  40-byte part transforms. Total 216 + 40*parts bytes. Both sides reject nonfinite
  or non-affine roots; the dedicated boat format (tag 31) is deleted — boats emit two
  poses instead: opaque body parts plus a colour-mask-off water-mask part.
- `JavaPoseBridgeCheck` exports real ModelCow geometry and two Java-generated animated poses
  plus independent reference matrices. The ignored Rust `java_model_and_pose_fixture` check
  verifies all twelve part matrices at large world coordinates, lighting, frame publication
  and removal. Pure protocol tests cover every truncation and invalid matrix/part-count fields.
- The Java-pose pilot passed 107 Rust unit tests, both serial Vulkan tests, Java/cross-language
  checks and Clippy with warnings denied. Live checks passed comparison, changed heading/head
  pitch, replacement, calf fallback, F3+T and camera views. Front F5 put the camera inside the
  nearby test cow: comparison confirmed matching close-up geometry rather than a camera bug;
  in replacement mode only Vulkan can see that cow, so the windows intentionally differ.
  Captures are in ignored `build/tmp/java-pose-*.png`. Both tagged cows were removed with empty
  loot tables and the selector verified empty; native mode was confirmed OFF before removing
  the temporary control file. First-person view and the HUD were restored. No blocks or
  existing animals were intentionally changed; Cleanroom worktrees remained clean.
- Pig-colour follow-up: standard entity lighting incorrectly kept both RenderHelper light
  directions fixed in eye space. Vanilla sets them under the world camera modelview. The shared
  shader now uses directions transformed by the completed entity snapshot's `FrameCamera.view`,
  not the newer rebase camera or an entity's own transform. This corrects captured and native
  entities without new GL queries, feed fields or texture/tint adjustments. Yaw near 180 hid
  the bug because it swaps the symmetric light pair; include other camera headings in comparisons.
- `entity_state::standard_lights` and a Vulkan pixel regression cover camera changes. Before the
  fix, rotating the test camera changed expected RGB 10/10/61 to 13/13/76. Camera rotation plus
  hurt overlay is also tested. Entity lightmap UVs are uniform per draw, so the shader now samples
  the lightmap at vertex stage with explicit LOD zero and a flat varying instead of per fragment.
- Live pig comparison at yaw 85.1 / pitch 4: a 150x60 body crop at client rectangle
  (320,180) had mean absolute RGB differences 29.17/16.86/16.34 before, 0.70/0.53/0.43 after.
  Captured rendering, native-pig comparison (one native pig logged), and F3+T produced matching
  corrected colours. Images are ignored `build/tmp/pig-light-*.png`. Vanilla inventory/pause
  screens darken their background; Rust does not yet draw this GUI dimming, so close them
  before judging colour. Run comparison helpers with Windows PowerShell 5.1 (`powershell.exe`),
  not dot-sourced in PowerShell 7: their System.Drawing Add-Type references are .NET Framework.
- `gpu_timing.rs` requests optional TIMESTAMP_QUERY support and samples one draw pass per 16
  successful frame acquisitions. Four bounded resolve/readback slots avoid waits or unbounded
  pending work; nonblocking polling collects results and failed readback disables sampling.
  Logs report completed sample count and GPU elapsed mean/p99~/max. These are sampled pass
  timestamps, not all-frame GPU percentiles, total device busy time, copy/presentation cost,
  scanout or end-to-end latency; other GPU contexts can preempt the measured pass.
- Opaque terrain sections are submitted near-to-far to reduce overdraw; translucent ordering
  is unchanged. The opaque-order vector is reused. Runtime whitespace-separated debug tokens
  in `rustvulkan-debug.txt` or RUSTVULKAN_DEBUG: `unsorted` disables this optimization for A/B;
  `mailbox` requests Mailbox if supported, unless RUSTVULKAN_VSYNC requests vsync. These two
  switches poll once a second; presentation reconfiguration happens before acquiring an image.
  Default remains AutoNoVsync with the existing maximum frame latency 2; no render scaling.
- RTX 4080 live profiling in this scene, both renderers active: 1280x720 ~1488-1541 submissions/s,
  GPU pass ~0.176 ms, acquisition ~0.02 ms. Maximized 3840x2054 ~734-755/s, GPU pass ~0.31 ms,
  acquisition ~0.63-0.66 ms. True borderless 3840x2160 ~737-744/s did not remove the wait.
  Unsorted maximized A/B: ~714-718/s, GPU ~0.377-0.379 ms; sorted ~753-755/s, ~0.312 ms.
  Windowed sorted/unsorted were approximately equal (~1490/s). Mailbox max/fullscreen also
  remained ~724-741/s and did not help. Acquisition wait can reflect GPU/driver/compositor
  backpressure; these measurements do not prove which part is responsible or that the GPU is
  idle. 1700/s at fullscreen has NOT been achieved. Preserve these limits when reporting results.
- Latest checks: 110 unit tests, three serial Vulkan tests, Java/Rust fixture, Gradle check and
  strict Clippy passed. Packaged DLL and wide-IDs deployed jar hashes verified. Latest captures/
  performance logs are in ignored `build/tmp`; no Cleanroom source changes or commits.
  The startup command list was temporarily disabled and then restored byte-for-byte, native-pig
  mode confirmed OFF, temporary runtime controls removed, HUD/inventory and windowed comparison
  view restored. Only player heading was set for comparison; no blocks or animals were changed.

## Terrain arena and review-first performance work

- Matthew prefers reviewing the full relevant code path before making changes, then grouping
  justified fixes into one build/check pass. Avoid repeated speculative edit/restart/benchmark
  cycles. Further live restarts were deferred in favor of a code audit.
- `native/src/terrain_batch.rs` provides a shared opaque vertex arena and canonical quad index
  buffer, coalescing free ranges, in-place replacement resize, and optional ordered indirect
  draws. Vertex capacity is bounded by device limits and 256 MiB; shared index capacity follows
  the largest section, rounded upward and bounded by the vertex limit. Metadata is separately
  bounded to 65,536 draws. Dedicated overflow meshes, translucent buffers and transient old
  buffers during growth are outside that arena reservation. Logs distinguish live vertices,
  total reservation, shared indices, holes, largest logical fit (including unallocated tail),
  capacity/fragmentation failures, copied bytes, trims and cumulative upload/reuse/growth counts.
- Resource contract: uploads, lease reuse and rendering stay on the render thread. Previous
  frames must already be submitted before their ranges are reused. Opaque vertex uploads and
  growth copies now share an ordered transfer encoder: write-old -> copy -> write-new. Submit
  that command buffer before the draw command buffer in the same queue submission. Do NOT mix
  Queue::write_buffer writes to those vertex buffers into this sequence: queue writes execute
  before explicit command buffers. wgpu retains submitted resources until safe to destroy;
  staging reuse waits for successful remapping, never an arbitrary frame-count delay.
- The first SSBO-offset prototype was live-tested, not a fullscreen win: 1280x720 direct
  ~1755-1773 vs indirect ~1907-1921 submissions/s; 3840x2054 direct ~770-773 vs indirect
  ~754-756. Opaque API calls fell 869 -> 1 and CPU encoding ~0.29 -> ~0.16 ms, but fullscreen
  present-call time and frame-time spikes increased. Do not present those numbers as results
  of the later consolidated revision.
- The consolidated revision defaults to direct arena drawing. `batchterrain` opts into
  indirect draws; `directterrain` overrides it. Section offsets now use an instance vertex
  attribute, not shader storage lookup. Consecutive direct arena draws share buffer bindings.
  Visibility/order is cached by eye, view-projection, view distance and ordering mode; every
  GPU mesh upload/removal invalidates it. Commands, offsets, globals and lightmaps upload only
  when changed. Only CPU visibility work moved ahead of acquisition, not per-draw queue writes.
- wgpu 30's release defaults include `VALIDATION_INDIRECT_CALL`: indexed indirect draws get
  extra GPU validation/remapping work before the draw pass. Preserve validation. Draw-pass
  timestamps are not total GPU frame time. Vulkan `get_current_texture` includes a submission
  fence wait before `vkAcquireNextImageKHR`, so the acquire timer is not pure compositor wait.
  CPU preparation/encoding/queue-submit/present distributions are nested inside draw-submit,
  not additional costs to add to it. Presentation mode and frame latency remain unchanged.
- Consolidated verification: 126 unit tests, four serial Vulkan tests, Java/Rust fixture,
  Gradle check and strict Clippy passed. The shared-index revision is now packaged and deployed
  to wide-IDs after an approved normal client restart; packaged and loaded DLL hashes and
  deployed jar hash verified. Stock was not touched. Startup commands were disabled during
  launch and properties restored byte-for-byte afterward. HUD and Rust window restored.
  The temporary runtime override was archived to `build/tmp/arena-live-previous-control.txt`;
  the running build now uses its direct-drawing default without a control file.
  Logs/captures/check output are under ignored `build/tmp/terrain-*` and `build/tmp/batch-*`.
- Entity preparation still rebuilds per native frame. Any future reuse must account for the
  completed snapshot identity, projection/rebase, lighting view and resource invalidation;
  never suppress Java/mod callbacks as a cache shortcut.
- Follow-up arena implementation: `Mesh::opaque` is `Vec<[Vertex; 4]>`; both emitters now
  construct quads explicitly. No per-section opaque CPU index arrays are built. The shared
  index prefix preserves `[base, base+1, base+2, base, base+2, base+3]` and is generated/uploaded
  only when its capacity grows. Dedicated fallback buffers generate their own indices.
  Camera-sorted translucent vertices/indices retain their previous path. Per-section index
  payload used to be 24 bytes per 112 bytes of vertices (about 18% of geometry payload).
  Vertex spans shrink or extend into an adjacent hole/tail in place; blocked resize relocates.
  Draw counts use the resized span, not old capacity. Growth copies only the surviving prefix
  before the newly written tail allocation, not its obsolete contents or unused reserved tail;
  vertex and instance bindings likewise stop at their used extent.
- `ArenaReclaim` now arms only on explicit UnloadWorld, cancels on Reset/AssetRoots/Section,
  and attempts empty-arena reclamation after two seconds. Reset alone must never reclaim:
  F3+T flushes Reset before asset collection and can delay the subsequent AssetRoots record.
  This grace period is a capacity-retention policy, NOT GPU lifetime protection. `trim`
  refuses live leases, flushes queued writes without waiting, replaces buffers with small
  initial allocations, clears prepared data, and invalidates renderer caches. wgpu keeps
  earlier submissions' buffers alive. The GPU regression compares independent per-mesh
  buffers with shared direct/indirect drawing across ten queued phases, including fallback
  interleaving, growth, relocation, adjacent-hole/tail resize, shrink, trim, reuse and partial
  metadata uploads at nonzero offsets.
- Still deferred: separating arena support from optional indirect feature requirements,
  and more complex free-list indexing/compaction. Bounded opaque staging is now implemented below.
  `Queue::write_buffer` allocates staging memory per call on native wgpu 30; StagingBelt
  can amortize uploads during remeshing, but requires bounded in-flight staging and ordered
  upload/copy submission. Merely replacing it with write_buffer_with does not remove the
  allocation. Prefer removing redundant index uploads before adding staging machinery.
  Current free-list lookup and Vec insertion/removal are linear; use the new fragmentation
  counters before selecting a more complex allocator or compactor.
  Automated output: `build/tmp/terrain-shared-indices-checks.log`.
- Shared-index live check (Nov 4, 2026): 3144 meshes, 248.8 MiB live vertices, 256.2 MiB total
  arena reservation including 0.19 MiB shared indices, no allocation fallbacks. Two settled
  ten-second windows per mode: 1280x720 direct 2281-2309 vs indirect 2339-2352 submissions/s;
  3840x2054 maximized direct 931-938 vs indirect 926-927. Approximate interval p99 at maximized
  size was 3.015 ms direct vs 3.277 ms indirect. Keep indirect opt-in. Direct GPU draw-pass
  time was ~0.154 ms windowed/~0.293 ms maximized; acquire ~0.04/~0.64 ms. These are limited
  scene samples with both renderers running, not an isolated attribution of gains to indices.
  Rust before/after capture: 99.5% within tolerance 8; direct/indirect captures 99.5-99.7%.
  Captures include animation/time differences and are not a framebuffer-exact proof of vanilla
  parity. Independent-buffer GPU tests provide deterministic geometry coverage.
  Results/captures/logs are in ignored `build/tmp/arena-*`, including `arena-live-results.csv`.
- F3+T recovered and settled around 2306 submissions/s with no validation errors/fallbacks,
  but the grace policy DID trim once during reload: vertex growths rose 10 -> 20 and copied
  bytes ~446 -> 892 MiB. This was a reload-time performance issue, not observed rendering
  corruption. The following source revision addresses it; the running jar still predates it.

## Reload lifecycle and batching follow-up (not deployed)

- Feed tag 33 is UnloadWorld, with no payload (four bytes including tag). Java
  `FeedBuffer.resetWorld(boolean unloaded)` and Rust `protocol.rs` agree. WorldFeed uses true
  only for the current world's unload event; world load and resource reload still send tag 5.
  Both tags clear world/entity mirrors, but only 33 arms capacity reclamation. Do not increase
  timeouts to infer unload from an empty mirror or missing asset roots. New-world reset/data
  cancels a pending unload reclaim, including across separate feed batches.
- The delayed-roots regression failed before the fix, then passed. Java emits
  `build/bridge-check/world-resets.bin`; the existing ignored Rust Java model/pose fixture test
  also verifies these actual Java-generated tags. Java and native must be packaged together.
- DrawData caches contiguous pooled-run endpoints when visibility/geometry data is prepared.
  Unchanged indirect frames no longer hash-lookup every visible mesh to rediscover those runs.
  Fallback boundaries and opaque order are preserved.
- Command/offset change detection returns the first-to-last changed span independently.
  Upload only that span; shrinking an unchanged prefix requires no write. Appended entries
  must upload even when equal to zero/default values, since old GPU tail data may remain.
  Replaced metadata buffers always receive the full active prefix. Diagnostics count bytes
  as well as upload calls. GPU tests verify 20-byte command and 16-byte offset updates at
  nonzero offsets, with earlier frames still queued and stale geometry retained behind a
  blocker so incorrect old draw counts would be visible.
- CPU-counted `multi_draw_indexed_indirect` needs INDIRECT_EXECUTION and our offset path needs
  INDIRECT_FIRST_INSTANCE; it does NOT need MULTI_DRAW_INDIRECT_COUNT. Removed that unnecessary
  requirement. Verified wgpu-hal 30 Vulkan enables core multiDrawIndirect from physical support
  independently of the count extension; it can emulate unsupported/oversized multi-draws.
  Logs therefore describe indirect drawing availability, not guaranteed native single-call
  execution. The Vulkan regression explicitly requests no GPU-count feature.
- Verification: 131 unit tests, four serial Vulkan tests, strict Clippy, Gradle check and
  Java/Rust fixtures passed. Unit output: `build/tmp/arena-lifecycle-batching-checks.log`.
  No packaging/deployment/restart or new FPS measurements for this revision. Indirect remains
  opt-in; validation, presentation settings, translucent ordering and gameplay callbacks remain
  unchanged. Next candidates remain direct-arena support without indirect features and bounded
  staging reuse during heavy remeshing; don't bypass GPU lifetime/order rules to pursue them.

## Further arena audit (historical findings; implementation below)

- Growth rounds vertex counts to powers of two, then multiplies by the 28-byte stride.
  Near the 256 MiB cap this produces 56 -> 112 -> 224 -> 256 MiB. The last ~14% increase
  requires copying nearly the whole 224 MiB old prefix. Consider byte-rounded capacities or
  snapping to the cap when the next geometric capacity is already close to it. A read-only
  capacity model (four-vertex increments, not a benchmark) estimated cumulative copy upper
  bounds ~448 MiB current, ~256 MiB byte-rounded, ~224 MiB cap-aware (112 -> 256). The existing
  live log's ~446 MiB startup copies is consistent with the current model. Cap-aware growth
  reserves the final capacity earlier; byte rounding has a different intermediate-memory
  trade-off. Keep byte/quad alignment and device bounds correct.
- Growth also copies old data that a tail replacement will completely overwrite. The old
  high-water mark is captured before Allocation::reserve; a tail-growing replacement then
  copies its old vertices and uploads the entire new mesh over them. Under current allocator
  invariants, growth puts the updated span at the new tail, so only the surviving prefix
  before that span needs preservation. Prove/assert that invariant and extend queued-frame
  tests before changing copy bounds. This is separate from the already-fixed unused-capacity
  copy issue.
- Skipped-frame upload risk: App::frame animates/uploads/remeshes/resorts before Gpu::draw
  acquires a surface image. Timeout/Occluded returns before the render submission. In a stable
  arena with no growth submit, repeated updates plus skipped acquisitions can retain pending
  queue-write staging allocations. This path was confirmed in code, NOT reproduced as a live
  memory-growth incident. Queue::write_buffer copies immediately to new native staging memory
  and transfers begin only at submit; polling alone does not flush them. Design an explicit
  bounded upload/defer/submit policy for skipped frames, preserving CPU feed processing.
- Reusable staging remains worthwhile for heavy remeshing, but StagingBelt has no hard memory
  limit: allocate creates chunks when none are reusable. Pair it with byte/in-flight budgets,
  completion-driven reuse and defined behavior for oversized meshes and unavailable surfaces.
  The current remesh budget is CPU time (6 ms), not transfer bytes. Track geometry-upload bytes
  and pending/in-flight transfer peaks, not only calls and cumulative arena-copy bytes.
  wgpu 30 offers finish_and_recall_on_submit, but its encoder must actually be submitted.
  Staged writes and arena growth copies must preserve write-old -> copy -> write-new order.
- Lower priority: dedicated opaque fallback meshes discard old buffers on remesh and do not
  return to the pool merely because arena space becomes free. Reuse/promotion could help
  overflow-heavy scenes; promotion needs appropriate COPY_SRC usage and a migration budget.
  The measured scene had zero fallbacks and only ~15-18 holes, so it does not justify automatic
  compaction or a sophisticated free-list allocator yet. Direct arena support still depends
  unnecessarily on indirect features; splitting geometry storage from draw metadata is a
  compatibility/architecture improvement, not an established FPS win on the current GPU.
- Recommended grouped work: skipped-frame upload safety/budgets, cap-aware growth and narrower
  preservation copies, then bounded staging reuse. These mainly target loading/remeshing cost
  and memory peaks, not the measured steady-state fullscreen acquisition wait.

## Bounded terrain uploads and growth follow-up (not deployed)

- App drains/applies Java feed records before acquisition. Gpu::acquire preserves pure CPU
  visibility preparation ahead of acquisition, but atlas upload/animation, remeshing, resort
  uploads and per-draw preparation now run only through the successful render_acquired branch.
  Repeated Timeout/Occluded/Lost/Outdated/Validation skips leave dirty sections pending and do
  not accumulate new GPU uploads. Completion polling and explicit teardown still run. This is
  not a redesign of event delivery or a bound on the Java feed queue when no redraws occur.
  Visibility is refreshed after remeshing invalidates it. Timing still attributes acquisition
  and its CPU preparation to draw time; presentation mode and frame latency are unchanged.
- terrain_upload.rs owns a lazy pool of at most sixteen 1 MiB MAP_WRITE/COPY_SRC buffers.
  Suballocation reuses mapped chunks; finish unmaps them and attaches map-on-submit callbacks.
  Only successful completion/remapping makes a chunk reusable. Poll is nonblocking during
  ordinary frames. Mapping/poll failures are reported and disable further staging admission.
  Teardown drops idle chunks and retires pending chunks after their callbacks, without waiting.
- Remeshing has an additional 8 MiB estimated upload budget (28 bytes vertex + 6 bytes indices
  per vertex), in addition to its existing 6 ms CPU budget. Busy staging or exhausted budget
  leaves the old mesh/dirty marker intact. One mesh may exceed the frame budget to avoid
  starvation. An opaque upload larger than the 16 MiB staging pool is admitted only when the
  entire pool is available; it streams bounded pieces, submitting/waiting/remapping as needed.
  This exceptional path can stall; ordinary admitted uploads do not wait for staging.
- The 16 MiB cap is opaque vertex STAGING, not total GPU/process memory. Dedicated/translucent
  buffers, texture uploads, metadata/index queue writes, arena reservation and old arena buffers
  retained by queued work are separate. Growth copies are not charged to the remesh byte budget.
  Diagnostics include staging reserved/pending/inflight bytes and peaks, total uploaded bytes,
  transfer batches/streaming waits, estimated remesh-byte peak and admission deferrals.
- Growth rounds geometrically, then snaps to the limit when the rounded capacity is at least
  75% of that limit. With the current stride/cap this skips 224 MiB and grows 112 -> ~256 MiB.
  It reserves final capacity sooner in exchange for avoiding the extra near-cap copy. The
  preservation prefix is min(previous high-water, replacement start); assert that growth
  extends the allocator tail. No per-growth queue submission is needed for ordinary uploads.
  Submit transfer+draw buffers together; trim explicitly submits pending transfers first.
- Verification: 134 unit tests, five serial Vulkan tests, strict Clippy, Gradle check and
  Java/Rust fixture passed. Unit output: build/tmp/arena-staging-checks.log. The growth-policy
  regression failed under the old policy before the fix. GPU tests cover multiple growths in
  one encoder with preceding writes, narrower tail copies, queued frames, fallback order,
  fixed staging capacity, remapping/reuse, oversized streaming and deferred staging reclamation.
  No build deployment, client restart or new live performance measurement. Indirect stays
  opt-in, validation remains enabled, and Java callbacks/feed formats are unchanged in this group.

## Arena admission and deferred CPU meshes (not deployed)

- Staging backpressure must not block meshes that cannot fit in the arena and therefore use
  dedicated buffers. TerrainBatch::can_upload now takes the quads and optional existing lease.
  When staging has room it returns immediately. Otherwise Ranges::fits predicts allocation
  after in-place resize or release/relocation without mutating ranges, releasing the old lease,
  or cloning the allocator in production. Account for adjacent free ranges, unallocated tail,
  fragmentation and lease ownership. Actual allocation still occurs only during upload.
- The GPU pressure regression failed before the fix. It fills the 16 MiB staging pool and
  checks capacity and fragmentation fallback admission, deferral of fitting replacements,
  preservation of existing leases, and replacement after staging completes. A pure churn test
  compares the predictor against resize/release/allocate on a test-only allocator copy.
- App retains at most one DeferredMesh to avoid repeating tessellation after staging/budget
  deferral. It is keyed by section and capped at 8 MiB of allocated opaque+translucent Vec
  capacity, not merely live lengths. Oversized meshes are not cached. Dirty markers and old GPU
  meshes remain intact until admission; camera changes may replace the cached candidate when
  another section becomes higher priority.
- Invalidate the deferred CPU mesh for every update passed to World::apply, including resets,
  world unload, neighboring geometry/light/tint changes and asset changes. This is deliberately
  conservative, even for unrelated terrain updates. Entity-only updates do not invalidate it.
  No Java/mod callbacks are bypassed. Logs include retained CPU mesh bytes and cumulative hits.
- Verification: 137 unit tests, six serial Vulkan tests, strict Clippy, Gradle check and the
  Java/Rust fixture passed. Unit log: build/tmp/arena-admission-checks.log. Cache tests verify
  allocation reuse, capacity bounds for both layers and feed invalidation. No deployment,
  live benchmark or client restart. Direct remains default; translucent ordering is unchanged.

## Direct-only arena support (not deployed)

- Gpu now creates the shared opaque arena independently of indirect-draw support. Only the
  batched pipeline and indirect preparation/execution depend on the optional capabilities.
  Forcing batchterrain on an unsupported device retains direct drawing instead of unwrapping
  a missing pipeline. Diagnostics distinguish arena availability from batching availability.
- TerrainBatch::new receives the indirect capability decision and checks enabled device
  features. Command/offset buffers are optional and allocated only at first valid prepare.
  Direct-only operation allocates neither; trim drops metadata without recreating it.
  Shared vertices/indices, staging, allocation fallbacks and translucent behavior are unchanged.
- The direct-only GPU regression requests IMMEDIATES but neither INDIRECT_FIRST_INSTANCE nor
  MULTI_DRAW_INDIRECT_COUNT. It runs the ten-phase pixel comparisons against independent buffers,
  covering queued growth/reuse, fallback boundaries and reclamation, and asserts no indirect
  metadata buffers or uploads. This verifies the feature-disabled path, not every physical GPU.
- Verification: 137 unit tests, seven serial Vulkan tests, strict Clippy, Gradle check and
  Java/Rust fixture passed; unit log build/tmp/arena-direct-only-checks.log. Not deployed or
  live-benchmarked. This primarily improves compatibility/resource separation, not proven FPS.

## Translucent preparation cache (not deployed)

- Gpu::resort formerly walked all terrain meshes on every native frame, even for an unchanged
  eye after all translucent sections had settled. TranslucentOrder now skips enumeration for
  an identical eye only after the pending backlog fits within the 15-section processing budget.
  Larger backlogs continue on subsequent frames. New/replaced translucent uploads invalidate it;
  removing sections or uploading opaque-only replacements cannot make remaining sorts stale.
- Every changed eye still checks each section against its own sorted_for position using the
  original strict squared-distance > 1 threshold. Do not replace this with a one-block threshold
  relative to the cache's settled eye: different sections can have different last-sort positions.
  Nearest-section selection, stable tie ordering, per-section back-to-front quad sorting and
  index upload behavior are unchanged. The cache retains only an optional camera position.
- A regression failed on the previous repeated scan; tests cover backlog draining, no iterator
  consumption on cache hits, invalidation and movement thresholds. A 150-frame comparison checks
  exact candidate ordering against uncached full scans through remeshing, insertion and removal.
- Verification: 140 unit tests, seven serial Vulkan tests, strict Clippy, Gradle check and the
  Java/Rust fixture passed. Unit log: build/tmp/terrain-resort-cache-checks.log. No new GPU buffers
  or geometry caches. Dedicated fallback recycling was left unchanged rather than adding lifetime
  and upload-budget complexity without observed fallback pressure. No deployment, restart or FPS
  measurement; direct drawing, presentation settings and Java callbacks remain unchanged.

## Batching floating origin and wider GPU timing (not deployed)

- Batched instance offsets now use a section-sized floating origin:
  batch_origin(eye) = round(eye / 16) * 16, calculated in f64. This is the nearest grid anchor,
  not floor-to-containing-section; local eye components stay within +/-8 blocks. Section origins
  are subtracted in f64 before conversion to f32. The batched vertex shader subtracts local eye.
  Direct/immediate rendering still receives the original camera-relative offsets.
- Terrain Globals is now 96 bytes, including batch_camera vec4. Both the Rust struct and WGSL
  layout changed together; Java camera/feed layouts did not change. In direct mode batch_camera
  stays zero, avoiding new camera-translation-only uniform uploads on that path.
- Visibility::prepare_for still rebuilds visibility for every changed view. Its result now means
  the opaque batch needs rebuilding: mesh invalidation, anchor change, or changed opaque section
  membership/order. It compares exact section IDs, not hashes. Translucent ordering still updates.
  Direct mode skips the extra comparison scratch and keeps marking changed views batch-dirty,
  so switching back to batching cannot reuse stale commands. Geometry upload/removal must still
  invalidate visibility even if the visible IDs are unchanged (allocation/count/fallback changes).
- This avoids command/offset reconstruction during camera-only changes that leave the anchor,
  membership and order unchanged. It is not a persistent per-mesh slot table: reordering,
  origin crossings and mesh changes still require preparation. The batched shader gains one vec3
  subtraction, so this remains a benchmark candidate, not an established fullscreen FPS win.
- Audited installed wgpu-core 30.0.1 command/render.rs: indirect validation is injected into
  '(wgpu internal) Pre Pass'; InnerCommandEncoder::close_and_swap inserts it before the draw pass,
  after preceding encoder commands. gpu_timing now optionally brackets the draw encoder with
  TIMESTAMP_QUERY_INSIDE_ENCODERS in addition to the existing pass timestamps. Native requests
  the optional feature only when advertised; devices without it retain pass-only timing.
- The wider GPU interval covers that pre-pass and rendering, not uploads in separate command
  buffers, implicit queue writes, submission-prefix work or presentation. It is NOT total GPU
  frame time, and subtracting the pass interval does not isolate validation alone. Both metrics
  use the existing four completion-driven readback slots and 1/16 sampling cadence. Validation,
  presentation mode and maximum frame latency are unchanged.
- Verification: 145 unit tests, eight serial Vulkan tests, strict Clippy, Gradle check and the
  Java/Rust fixture passed. Unit log: build/tmp/batch-anchor-timing-checks.log. Stable-view batch
  invalidation regression failed before the fix. Tests cover large/negative coordinates, anchor
  crossings, exact membership/order keys, no batch-comparison storage in direct mode, both GPU
  timing feature modes and report aggregation. Pixel comparisons now cover thirteen queued
  phases: camera-only moves upload zero metadata bytes; rebasing updates offsets without changing
  commands. No deployment, client restart or live comparison; indirect remains opt-in.

## Consolidated batching live check (Nov 5, 2026)

- Packaged and deployed the accumulated arena/cache/timing changes to wide-IDs only. There was
  no running Minecraft client to interrupt. Prism initially paused on a low-RAM warning; Matthew
  explicitly approved proceeding without changing heap settings or closing other applications.
  Startup commands were disabled for launch (confirmed commands={} in latest.log), then the
  original properties were restored byte-for-byte. The old jar/properties/log are preserved as
  build/tmp/batch-anchor-live-before.jar, batch-anchor-live-dev.properties and
  batch-anchor-live-before.log. Stock was not touched.
- Deployed jar SHA256 B4F8D9283DF6ACF7652D34F6919193E49C2F78A12B105D07C6ADF6C4BF5DC0E3.
  Loaded DLL and native/target/release/rustvulkan.dll matched SHA256
  94D7FFC595C366DDF85E8523A7947FA760354A9729C83348DC2D420EB9CD63C5. Both timestamp modes
  were available; AutoNoVsync and maximum frame latency 2 remained unchanged.
- Same-build direct -> batch -> direct comparisons, 12-second settling periods then at least
  two complete native ten-second reports per leg. Windowed static: direct mean 2394.0
  (2360.8-2417.8), batch 2497.9 (2475.3-2523.8) presentation requests/s, +4.34%.
  Maximized 3840x2054 static: direct 839.3 (835.1-846.8), batch 836.8 (831.8-841.7), -0.30%.
  Maximized in-place repeated jumping: direct 907.5 (901.2-910.6), batch 900.4 (895.0-905.7),
  -0.79%. This was NOT exclusive/borderless 3840x2160 or a traversal/loading benchmark.
  Both Java/OpenGL and Rust renderers ran throughout; these are not displayed-frame counts.
- Static maximized CPU encoding fell ~0.207 -> 0.154 ms, while acquire rose ~0.753 -> 0.808 ms.
  GPU draw pass stayed ~0.295-0.296 ms; draw-encoder interval rose ~0.304 -> 0.311 ms.
  The latter difference is not a pure validation measurement. CPU encoding savings did not
  become a maximized throughput gain. Keep direct default; investigate acquisition/fence/
  presentation waits and shared GPU workload before further speculative batching changes.
- Motion probes confirmed varying eye Y, stable rounded X/Z (-51.31, 253.54), heading 73.2/2.4.
  Releasing Space returned eye Y to 66.62. During a sampled motion-batch ten-second interval,
  command/offset upload counters each rose 2307, so real motion still causes substantial
  metadata preparation; do not extrapolate the unchanged-order unit test to all moving frames.
- Memory availability fluctuated (~1.5-6.6 GiB at sample endpoints) with page-in bursts, so
  sub-percent differences are inconclusive. Weather was rainy, unlike earlier clear-weather
  startup-command runs. Do not compare absolute FPS to earlier sessions as isolated regressions
  or improvements. Native logs showed no warnings/errors, surface skips, staging waits/failures
  or allocation fallbacks. Scene: 3144 meshes, 248.8 MiB live/256.2 MiB arena reservation, 3 MiB
  staging reservation, 222.2 MiB growth copies, no trims.
- Direct/batched captures: 98.2% within tolerance 8 at 1280x720 and 97.6% at maximized size;
  inspected maximized diff is concentrated in the changing sky/clouds. These are time-separated
  captures, not pixel-exact vanilla parity. No renderer code edits/rebuilds during live testing.
- Client left running on default direct drawing, Rust window restored to 1280x720, HUD unchanged,
  temporary rustvulkan-debug.txt removed (absent before the test), startup properties hash verified.
  Raw per-leg logs, captures/diffs, final native log and results CSV use the
  build/tmp/batch-anchor-live-* prefix; helper scripts there preserve the sampling procedure.

## GPU residency / encoding review and entity preparation reuse (not deployed)

- The opaque arena uses non-mappable VERTEX/INDEX buffers. Installed wgpu-hal 30.0.1
  vulkan/device.rs selects gpu_allocator::MemoryLocation::GpuOnly for non-mappable buffers.
  This requests GPU-local storage; it is not proof of physical residency under OS paging.
  App::remesh drops successful CPU meshes after GPU upload; only the bounded deferred mesh
  and translucent quad centres remain. The measured world-mirror payload (~14 MiB) and staging
  (3 MiB reserved in the last live run) are not total native RAM. Increasing the arena cap
  would not reduce these allocations, Java's heap or unrelated applications' RAM usage.
- Current wgpu render bundles are not persistent Vulkan command buffers stored in VRAM:
  wgpu-core 30.0.1 command/bundle.rs::execute loops over ArcRenderCommand and calls raw.draw/
  draw_indexed on replay. They can save front-end validation/recording but do not eliminate
  backend CPU encoding. Do not promise zero CPU encoding from execute_bundles.
- Confirmed wgpu-hal vulkan/swapchain/native.rs::acquire calls wait_for_fence on the selected
  acquisition semaphore's previously used submission before vkAcquireNextImageKHR. The latter
  can also block for an available image. These are separate causes hidden by our acquire timer.
  Do not remove either synchronization requirement, increase queued latency as a disguised
  optimization, or infer which dominates without backend-level profiling.
- EntityRenderer::prepare_frame now reuses prepared draw arrays and GPU uniforms when the
  complete snapshot identity, projection/rebase and captured lighting view are unchanged.
  Mesh/texture invalidation and block-atlas replacement clear the cache. In-place writes to an
  existing atlas/lightmap remain visible through the retained GPU bindings without re-preparing.
  The old prepare path clears the key before rebuilding; no new GPU buffers or snapshot copies
  were introduced. Diagnostics report preparation/reuse counts, cumulative uniform-upload KiB
  and uniform CPU capacity/GPU reservation.
- IMPORTANT: FrameKey.snapshot is Option<u64> from Entities.published, not sequence alone.
  Reset/unload preserves sequence while clearing published/frame/resources. Some(sequence) ->
  None must invalidate prepared draws; the next published frame advances the preserved serial.
  Camera transforms remain part of the key even when snapshot identity is unchanged because
  the shared current camera may advance ahead of the captured entity frame.
- Regression failed before reuse. Verification: 146 unit tests, eight serial Vulkan tests,
  strict Clippy, Gradle check and Java/Rust fixture passed. GPU coverage now includes zero
  repeat uploads, geometry/texture invalidation, lighting/projection changes, growth to 4097
  draws, reset/repopulation, and cached pixel checks through atlas writes/replacements.
  Unit log: build/tmp/entity-resident-preparation-checks.log. No deployment or client changes.
- This removes redundant CPU preparation and RAM-to-GPU transfers, not the entity draw loop,
  all GPU execution, acquisition waits or Java/mod callbacks. No measured FPS/RAM-saving claim.
  Larger next steps: profile fence versus image/presentation waits; evaluate GPU-resident
  section records plus GPU culling/ordered indirect-command generation; then conservative GPU
  occlusion culling if draw work warrants it. Preserve front-to-back opaque ordering, translucent
  ordering, precision and fallbacks. CPU pixel/model copies need an explicit rehydration/device-
  recovery policy before eviction. More VRAM capacity alone is not a performance fix.

## Acquisition split capture (Nov 5, 2026)

- Optional native feature `acquire-profile` plus runtime token `profileacquire` collects only
  wgpu-hal Vulkan Device::wait and vkAcquireNextImageKHR scopes during acquisition. Regular
  builds compile it out. Runtime activation refreshes tracing's interest cache outside timing:
  a regression caught scopes first encountered with tracing off staying disabled otherwise.
  Coverage rejects missing/duplicate/nested/incomplete spans; residual includes other work and
  instrumentation. Do not interpret these as isolated kernel wait times.
- Verified: default 146 unit tests; strict Clippy default and profiling configurations; three
  collector tests plus a real desktop Vulkan surface test (4/4 paired scopes across off/on
  transitions). Diagnostic package built and loaded successfully; no wgpu dependency patches.
- The old game had already shut down at 15:58:35; the temporary test client launched with empty
  startup commands and original properties restored immediately afterward. Diagnostic jar SHA256
  381E40DD5EF781CE4348C796A0A5EB8AE7924E33E569AF5A7A4A62EE49C9EC35; loaded DLL SHA256
  EFAD75FABC90D6BB6CCB5A701200DFF2560D1BE879F8D8AB4044394C3B65F845.
- Thirteen paired ten-second reports, complete scope coverage: window direct 71,124 attempts;
  maximized direct 43,872; maximized batch 17,331; maximized Mailbox/direct 26,154. Pose stayed
  yaw 87.5, pitch 20.4, eye (-49.46,66.60,253.18). Maximized means 3840x2054, not borderless
  3840x2160. Game window was foreground during sampling; pauseOnLostFocus remains true.
- Weighted per-attempt means in ms (rounded native reports are the source):
  window direct total/fence/image/other 0.0453/0.0060/0.0120/0.0273;
  maximized direct 0.7075/0.0062/0.6507/0.0508;
  maximized batch 0.7750/0.0060/0.7070/0.0620;
  maximized Mailbox/direct 0.7210/0.0070/0.6906/0.0233.
  Image acquisition accounts for about 92% of maximized direct acquisition time, NOT 92% of
  total frame time. CPU encoding direct -> batch 0.2142 -> 0.1540 ms; GPU draw-encoder interval
  0.2816 -> 0.2880 ms. The CPU savings mostly become additional image-acquisition waiting.
- Mailbox showed no clear throughput benefit: ~867-875 requests/s versus ~870-889 for the
  direct AutoNoVsync controls. These are diagnostic-build request rates, not displayed FPS or
  a comparison to an ordinary build. Available RAM endpoints ~4.5-6.4 GiB, with a page-in burst
  at the final endpoint; small differences remain noisy. No surface skips/native errors.
- Entity preparation reuse worked live: 87.6% windowed, 65.0-69.2% in the maximized legs.
  Uniform CPU capacity/GPU reservation 28/256 KiB in this scene. No claim of large RAM savings.
- A short device-wide NVML sample after capture returned TX 73828/97167/103125 KB/s and RX
  574169/569531/610839 KB/s, success status for all reads. nvidia-smi snapshot: RTX 4080,
  driver 610.88, PCIe gen4 x16, 4589/16376 MiB device memory used/total. This does not indicate
  PCIe link saturation or VRAM capacity pressure, and is not per-renderer traffic attribution.
- Frozen summary: build/tmp/acquire-profile-summary.json; raw per-leg logs/results CSV,
  memory endpoints, PCIe JSON and final native screenshot/log share acquire-profile- prefix.
  Native snapshot/scene differs from older runs; do not attribute absolute FPS differences.
- dev-run.ps1 now deploys ONLY -Instance, default wide-ids, and accepts -AcquireProfile for
  diagnostic packaging. Stock jar hash unchanged across deployment. Keep direct AutoNoVsync
  default. The next throughput investigation should target image availability/presentation
  behavior (including window/compositor/queue effects), not remove safe fence waits or assume
  more arena VRAM solves it. GPU visibility/indirect generation remains a later CPU-scaling
  step; it has not been implemented or claimed as the solution to this measured wait.

## Presentation-policy follow-up (Nov 5, 2026)

- Added opt-in `borderless`, `latency1`, `latency3` runtime flags. Default remains normal
  window, AutoNoVsync, requested latency 2; latency1 wins if both latency flags are set.
  wgpu-core clamps the request to HAL limits; Vulkan asks for minimum clamped-latency+1
  images and may receive more. Do not label requested values as actual image counts.
  Strict Clippy passed default and acquire-profile configurations. Live transitions
  windowed/maximized/borderless and latency 2->1->3->2 completed without native warnings
  or errors; all captured reports had zero surface skips and complete scope pairing.
- Temporary diagnostic jar SHA256 0F92E3094272C0D106D3D3C04FB65BEF8E7CB655D95A89C6419FEBBC9A49C591;
  loaded DLL D7634885BFC37F5331AFC3E30F4E0B3F94BF0A0A78F79BED8F4D03704238F36D.
  Startup commands suppressed; dev properties restored after autojoin. options.txt was
  backed up and pauseOnLostFocus set false for the WHOLE run, to avoid pausing gameplay
  during foreground changes. Restore options only after normal test-client shutdown.
- Initial direct SetForegroundWindow failed while LibreWolf/Devin owned foreground.
  COM AppActivate reported success without changing focus; UIA SetFocus failed on SDL.
  Scoped AttachThreadInput to the current foreground thread, SetForegroundWindow plus
  BringWindowToTop, then detach worked. Capture script verifies actual foreground HWND
  continuously; no synthetic gameplay keys used. Failed first attempt collected no data.
- Sixteen ten-second reports, 134,755 paired attempts. Pose within this matrix was stable:
  yaw 89.0, pitch 6.9, eye (-49.46,66.61,253.18). This differs from the prior capture; do
  not compare absolute FPS across runs. Source capture script and frozen results are
  build/tmp/presentation-profile-sample.ps1, presentation-profile-results.csv and
  presentation-profile-summary.json; per-leg raw logs and memory JSON share that prefix.
- Per-leg presentation-request rates (counts / rounded reported elapsed time):
  maximized Game foreground default2 initial 843.0, final 830.3;
  maximized Rust foreground default2 initial 848.4, final 844.3;
  borderless Rust foreground default2 841.6 (3840x2160 versus maximized 3840x2054);
  maximized Rust foreground latency1 848.5; latency3 835.7.
  These are diagnostic request rates, not displayed-frame counts or normal-build FPS.
- Initial max Rust default2 total/fence/image/other acquisition ms:
  0.7480/0.0065/0.6935/0.0475. Latency1: 0.7500/0.0175/0.6055/0.1270.
  The shorter image-call scope is offset by the rest of acquisition. Latency3:
  0.7363/0.0060/0.6983/0.0320, but CPU present grew to 0.0903 ms from 0.0630 ms.
  End default2 control: 0.7625/0.0060/0.7110/0.0455, present 0.0605 ms.
  No demonstrated setting win; do not change the default from these small differences.
- Java entity snapshot rates remained ~260-292/s across legs (phase means), rather than
  stopping when Rust was foreground. Available-memory endpoints varied 791-8766 MiB,
  with page-in bursts (up to 82578 pages/s endpoint); small differences are inconclusive.
- Source review found a Windows acquisition fence AFTER vkAcquireNextImageKHR in
  wgpu-hal Vulkan swapchain/native.rs. It is outside the two collected spans, hence
  included in residual. The residual is NOT purely CPU bookkeeping. Keep that fence.
- Confirmed additional GPU timing blind spot: wgpu-core 30.0.1 device/queue.rs 1484-1507
  appends `(wgpu internal) Present` transitions after each command buffer that used a
  surface texture. Our GPU end timestamp is recorded before encoder.finish/queue.submit,
  so this trailing work lies outside the draw-encoder interval. Its COST IS UNMEASURED:
  this is not a confirmed root cause. The separate pending_writes surface-transition
  path at queue.rs 1649-1692 is an upload prelude, not the relevant draw tail.
- Next useful instrumentation: a timestamp/resolve-only command buffer AFTER the draw
  command buffer in the SAME queue.submit, retaining existing pass/encoder metrics, can
  bracket that appended transition without moving it or adding another queue submission.
  It would still exclude OS presentation/display completion; verify the interval and
  scope explicitly before drawing conclusions. No backend synchronization was removed.

## Lower-buffering policy, late view refresh, and GPU tail (Nov 5, 2026)

- Normal requested frame latency is now 1; explicit latency2 restores prior request.
  Token precedence is latency1 > latency2 > latency3; backend clamping/additional
  driver images still apply. Do not claim actual queue/image counts or measured
  input-to-display latency from these hints. latency3 remains opt-in only.
- App::frame still drains early so skipped acquisitions consume Java updates.
  On successful acquisition it drains newly arrived batches AGAIN, reads the coherent
  shared camera, then uses that camera throughout remesh priority, translucent sorting,
  culling, uniforms, and entity rebasing. AcquiredFrame no longer stores pre-wait
  aspect/projection/visibility. Entity poses/capture camera remain atomically published
  at FrameEnd; camera_rebase handles a newer current camera with an older complete pose.
  Late feed duration is attributed to feed, not GPU preparation; no Java/layout changes.
- GpuTiming keeps pass and encoder metrics and adds queries for through-present-transition
  and paired after-encoder tail. With encoder-timestamp support, query4 is in a separate
  timing/resolve-only command buffer submitted AFTER the draw buffer in the SAME submit.
  wgpu appends its Present transition after the draw buffer, so query4 follows it.
  No manually moved barrier or extra queue submission. Readback/resolve follows query4;
  interval includes boundary/query/scheduling effects, not OS/display completion or uploads.
  Pass-only devices keep the original 2-query path. Truncated/reversed samples are rejected.
- Verification: 146 regular tests, 9 explicit Vulkan tests (including real surface
  latency1->2->1 and bounded-slot reuse), strict Clippy default + acquire-profile,
  normal Gradle reobfJar. Existing visibility/rebase/completed-frame/skipped-frame
  regressions remain passing. No new Java verification gate was needed for unchanged Java.
- Tested/deployed NORMAL jar SHA256
  027E6DCF811550F136407B8C8B7B24B5E59A73B9F3A1B6C3C89C710C1A85B1AB;
  loaded DLL 07F690AFFF8F0F05C64A201E93978E57995BFE413997A82988A34277B066F9F8.
  Acquisition tracing compiled:false. Startup commands suppressed; properties restored
  immediately after autojoin. pauseOnLostFocus=false temporarily for capture, restored
  only AFTER normal shutdown. Test PID13796. Stock unchanged34FED7BA09E0470A99370A01BF152D8B866995C9948CBC67E4894FEA55A0A2BB.
- Owner-authored capture and frozen results: build/tmp/late-view-tail-sample.ps1,
  late-view-tail-results.csv, late-view-tail-summary.json, per-leg logs/memory JSON.
  Same physical 3840x2054, Game foreground continuously checked, direct AutoNoVsync.
  Eight ten-second reports, 64,915 attempts, 4,058 paired GPU samples, zero captured
  surface skips, no native warnings/errors. Pose stable within this matrix: yaw87.8,
  pitch7.9, eye(-49.46,66.61,253.18); differs from older captures, so do not compare
  absolute FPS across builds/runs. RAM sampled each second during warm-up/capture:
  6343-8077 MiB available across all phases, avoiding prior sub-1GiB condition.
- Per-phase data (CPU means weighted by attempts; GPU means by actual paired samples):
  default1-a: 16608 attempts/20.02s, 1038 GPU samples, ~829.6 requests/s;
  acquire0.7770ms, encoderGPU0.2960, throughGPU0.2975, tail0.0010, snapshots273.6/s.
  fallback2: 24462 attempts/30.03s, 1529 GPU samples, ~814.6 requests/s;
  acquire0.7949ms, encoderGPU0.2957, throughGPU0.2970, tail0.0010, snapshots281.1/s.
  default1-b: 23845 attempts/30.03s, 1491 GPU samples, ~794.0 requests/s;
  acquire0.8237ms, encoderGPU0.2963, throughGPU0.2977, tail0.0010, snapshots269.9/s.
  Max reported per-window approximate tail p99=0.002ms; absolute max=0.004ms.
  Report rounding explains tiny mismatch between printed encoder+tail and through means.
- Conclusion: the measured wgpu presentation-transition tail is NOT the large missing
  GPU cost in this scene. Do not generalize to all wgpu overhead or claim the driver/
  compositor mechanism is identified. Throughput drift exists even between default1
  controls, so no FPS benefit or numeric input-latency gain is established. The lower
  request follows user priority, and late camera/pose refresh removes an avoidable
  stale-data sampling point. Remaining acquisition wait needs different evidence;
  don't keep increasing buffers or removing safe synchronization to chase its number.

## Backend comparison and pending deeper trace (Nov 5, 2026)

- User asked why acquisition/GPU work costs so much and whether another API is better.
  Added startup-only dx12 debug token; only DX12 requested when present, no silent
  fallback. Normal backend remains Vulkan. Adapter/backend/driver identity is logged.
  Same wgpu30 renderer, shaders, Java logic, queue-depth request1; no sync removed.
- GPU test descriptors in entities/gpu_timing/terrain_batch/terrain_upload now call
  cfg(test) test_backends(), selecting RUSTVULKAN_TEST_BACKEND=dx12 or unset/vulkan;
  invalid values panic. acquire_profile test stays Vulkan-only. All 9 GPU tests passed
  on BOTH backends, strict default Clippy passed, normal reobfJar packaged/deployed.
- Current normal jar (both backends selectable) SHA256
  5CDE85A8311416B67B35347CA1205B0B50ECA05EDDBEE918BEBB574A929C0231;
  loaded DLL651287C4DAE27E5BA2F84D2B77F608DC92174FB0A7DB2DFB0C4AC8DA719EE62F.
  Vulkan driver NVIDIA610.88 and DX12 driver32.0.16.1088 identify the same driver/card.
- Frozen owner-derived results: build/tmp/backend-comparison-results.csv and
  backend-comparison-summary.json; per-leg logs/memory JSON with same prefix;
  full logs backend-vulkan-a-*, backend-dx12-*, backend-vulkan-return-*.
  Sampler late-view-tail-sample.ps1 gained OutputPrefix, Backend, Batched parameters;
  old late-view-tail results/summary untouched. Config/adapter/surface/skips/sample
  pairing are checked, foreground checked every250ms, RAM everysecond. No keyboard
  inputs sent. First attempted Vulkan capture aborted on foreground change; excluded.
- Successful matrix: same physical3840x2054, AutoNoVsync, latency1, pose yaw-1.2
  pitch-4.3 eye(-49.41,66.62,253.23), 863 opaque sections throughout. Different pose
  from older matrices, so don't compare their absolute rates. No captured surface
  skips; final native captures visually consistent in geometry/textures, clouds moved.
- Phase summary (CPU means weighted by attempts; GPU by paired samples; source logs
  are rounded, so quoted means approximate):
  vulkan-a:18459 attempts/20.02s,1154 GPU samples,922.0 requests/s;
  acquire.6730,encodeCPU.2065,encoderGPU.2800,throughGPU.2810,snapshots313.2/s.
  dx12:33865/30.01s,2116 samples,1128.5/s;
  acquire.3430,encodeCPU.2927,encoderGPU.2883,throughGPU.2883,snapshots315.4/s.
  dx12-batch:24194/20.00s,1513 samples,1209.7/s;
  acquire.3355,encodeCPU.2410,encoderGPU.2965,throughGPU.2965,snapshots289.1/s.
  dx12-return:22537/20.01s,1408 samples,1126.3/s;
  acquire.3390,encodeCPU.2975,encoderGPU.2875,throughGPU.2875,snapshots305.9/s.
  vulkan-return:18971/20.02s,1186 samples,947.6/s;
  acquire.6485,encodeCPU.1985,encoderGPU.2790,throughGPU.2800,snapshots329.7/s.
  Opaque API calls863 direct /1 batched. DX12 tail rounds to.000ms, NOT proven zero.
- RAM capture minima:6214,3309,6077,6203,6087MiB respectively. First DX12 phase had
  a transient dip, but its return control reproduced native rate with >6GiB available.
  Direct DX12 roughly19-22% higher native rate than Vulkan controls. Batched DX12
  ~7% more native requests than DX12 direct but lower Java snapshot cadence; no input-
  latency claim. Prefer direct DX12 as the current Windows candidate, not a wholesale
  wgpu rewrite. Defaults deliberately left Vulkan/direct pending further work/user choice.
- Runtime test PIDs16580(Vulkan),30976(DX12),16748(Vulkan return). All close via WM_CLOSE;
  restore original options only after normal exit, dev.properties restored after each
  autojoin, startup commands always suppressed, no spawns. Backups backend-before.*;
  original propertiesC58B214B..., options62E7C6D5..., stock34FED7BA... unchanged.
- Profiling tools discovered: C:/Program Files/NVIDIA Corporation/Nsight Systems
  2026.3.2/target-windows-x64/nsys.exe and FrameView/bin/PresentMon_x64.exe(2.0.12728.0).
  PresentMonService is pre-existing NVIDIA service, don't stop it. Short probes returned
  no CSV; a real-client attempt also yielded no usable data. No diagnosis of why; do not
  claim a PresentMon-measured display mode or queue depth. No probe processes left.
- Nsys profile command using trace=vulkan,opengl, vulkan-gpu-workload=batch,
  opengl-gpu-workload=true, sample=none, cpuctxsw=none aborted BEFORE launching test:
  Failed to register Vulkan extension JSON file. This operation requires registry
  writing permissions. Unelevated shell; NO UAC/elevated run/registry change attempted.
  Prepared owner-authored build/tmp/nsight-vulkan-probe.ps1 takes Nsight/TestExecutable
  paths, sets test backendVulkan, profiles only the tiny real-surface regression,
  refuses output overwrite. Current test executable native/target/release/deps/
  rustvulkan-f98476e838c94891.exe. Script NOT RUN; ask for explicit elevated profiling
  approval, explaining NVIDIA's registry requirement, before running it.
- Remaining: trace whole submission/GPU scheduling, Vulkan presentation path, and
  concurrent Java/OpenGL work; current GPU interval excludes uploads/initial barriers,
  scheduling before its start marker, OS presentation/display. CPU and GPU intervals
  overlap across frames. Same renderer being faster through D3D12 does not isolate a
  driver vs wgpu backend mechanism or prove numeric input-latency improvement.

## Nsight follow-through and final restored state (Nov 5, 2026)

- Profiling approval is already granted; do not ask again. Last user question was
  whether Vulkan should always be faster and whether D3D12 is OpenGL. Answered:
  D3D12 != OpenGL; Vulkan/D3D12 both explicit low-level APIs, no universal speed
  winner; Java still uses OpenGL, wgpu can select Vulkan or D3D12 for Rust.
- Released ONLY owned idle Gradle daemon27600: log proved all104 builds were this
  rustvulkan repo, last completed18:19:49, idle. Other Java/IDE/services untouched.
- Failed wrapper attempts are NOT successful profiling: editing instance.cfg while
  Prism was running didn't apply its cached override; subsequent elevation wrapper
  failed. Prism feeds Java a launch script on stdin; do not use the stale
  nsight-java-wrapper.cmd/nsight-elevated-launch.ps1 for future runs.
- Working launch: elevated nsight-launch-prism.ps1 invokes nsys launch on Prism
  directly with process-tree Detours injection, preserving Prism->Java stdin.
  Session RustVulkanLive was confirmed, and trace data contained target Java APIs.
  Latest launcher script uses Vulkan individual mode, OpenGL GPU timing, WDDM basic
  (additional=false, memory=false, backtraces=false), show-output=false, wait=all.
  Controller nsight-capture-live.ps1 elevates window controls, maxes3840x2054,
  focuses game, warms12s, verifies direct/latency1, requires>=4096MiB prestart, records
  up to8s, aborts below3072MiB/focuschange, always stops/exports in finally.
- Batch probe nsys-surface-permitted: test passed,523 Vulkan API rows,1 GPU workload.
  Individual probe nsys-surface-individual: same test passed,523 APIs,133 workloads.
  Thus use individual mode for coverage; don't claim an identified NVIDIA bug.
- Live a: nsight trace of Java17424/Prism13260, batch mode+additional WDDM. Aborted
  immediately after first memory reading2622MiB; actual capture0.6204408s.1 Vulkan
  GPU workload. NOT a clean benchmark. Artifacts nsys-vulkan-live-a*.
- Live b: Java31672/Prism28284, individual mode+basic WDDM. Again aborted first memory
  check2686MiB; actual capture0.5978239s.3402 Vulkan GPU intervals,534 acquires/presents.
  State Valid:false in metadata. Don't claim paging or identify memory consumer:
  only available RAM was measured. Do not repeat the same memory-heavy setup blindly.
- Owner-authored analyze-nsight-partial.py freezes diagnostic-summary.json, excluding
  first/last20ms but NOT curing memory pressure.500 complete multi-CB groups:
  longest interval median.29303ms, other intervals sum median.002916ms, total GPU
  envelope median.301606ms. CPU-submit-end -> GPU-start median.079056ms, can be
  negative because GPU can start before CPU call returns. Acquisition API median
  .00373ms/p95 1.902258ms in THIS partial trace. No normal pacing conclusion.
- Frozen buffer-count-groups.json:469 groups with5 CBs, other GPU intervals mean
  .005406ms;31 with11 CBs, other intervals mean.146050ms. Additional500 one-CB groups
  were tiny; don't attribute them to application extra submissions without evidence
  (profiler may inject them). Rare11-CB frequency resembles native1/16 timing;
  candidate measurement overhead, not proven native cost. Source gpu_timing.rs104-127
  timestamps BEFORE query resolve/copy, so that work is outside reported through-
  present interval. Next code-first investigation can review this and per-pass
  attribution; need controlled verification before claiming a performance fix.
- Nsight warnings: WPT missing -> merged ETL not created, but SQLite WDDM exists.
  Many no-event diagnostics belong to Java-version/launcher child processes; scope
  diagnostics by actual target globalPid. Under hardware scheduling, native contexts
  had queue packets but no DMA start/stop rows; never call queued packet lifetime
  measured GPU execution time. GlobalId process=(globalTid>>24)&0xffffff.
- Final teardown via elevated nsight-close-live.ps1 final-b exit0: owned game/Prism/
  nsys exited normally; sessions empty. All artifacts and nsight-live-*-final-* logs
  retained. Options62E7C6D5... restored,pauseOnLostFocus:true; propertiesC58B214B...;
  cfg restored from nsight-reload-before.instance.cfg hash774B2FFC... (metadata baseline
  after normal Prism exit), NO wrapper/OverrideCommands. Debug directterrain file
  deleted. Normal unelevated Prism reopened without launching game, PID14060.
  No profiler/game running. Normal jar5CDE85... and stock34FED7BA... unchanged.
- API recommendation remains wgpu+D3D12/direct as Windows candidate based on the
  CLEAN prior backend matrix, not these incomplete traces. Defaults still Vulkan/
  direct/latency1. No numeric input latency claim; no final driver-vs-wgpu-vs-Windows
  attribution. No source/rendering/sync changes made during Nsight follow-through.

## Initial profiling permission/probe (historical; follow-through above supersedes launch plan)

- User explicitly approved elevated profiling in answer to the approval question:
  "you can do the profiling but isnt vulkan supposed to be faster than d3d12?
  d3d12 is opengl right?" Explained D3D12 != OpenGL, both Vulkan/D3D12 are low-level
  APIs, neither universally faster. Do NOT ask for this authorization again.
- Lead ran build/tmp/nsight-vulkan-probe.ps1 through Start-Process -Verb RunAs.
  It succeeded (exit0), and its existing GPU surface test passed. Artifacts:
  nsys-surface-permitted.nsys-rep, -console.txt, .sqlite under build/tmp.
- Export confirmed 523 VULKAN_API rows, 12 acquires/presents, 24 vkQueueSubmit calls,
  but only ONE VULKAN_WORKLOAD row. This tiny 0.40s probe is NOT sufficient GPU
  coverage for conclusions; real capture must run longer and stop while game lives.
  Do not infer extra application submits from it yet; instrumentation may add them.
  Source review found no submit in wgpu-core Queue::present, HAL native present, or
  wgpu backend present wrapper. Normal core inserts Present transition per command
  buffer using a surface (device/queue.rs ~1484) as previously established.
- NVIDIA registered its manifest at HKLM SOFTWARE/Khronos/Vulkan/ImplicitLayers:
  Program Files/NVIDIA Corporation/Nsight Systems 2026.3.2/target-windows-x64/
  vulkan-layers/VkLayer_nsight-sys_windows.json. It is gated by
  ENABLE_VK_LAYER_NV_nsight_sys=1 (disable_environment also exists), so registration
  alone does not enable instrumentation in ordinary launches.
- This was the initial probe state. The follow-through section above records the
  subsequent captures and final restoration. The wrapper plan was superseded:
  instrument Prism's process tree directly and preserve its Java stdin protocol.
  No game/profiler remains running; normal jar5CDE85... is deployed with Vulkan/
  direct/latency1. Profiling authorization persists. Do not print/store launcher
  authentication arguments in tool output.

## Latest user direction: Vulkan-first (Nov 5, after profiling)

- User explicitly wants to stick with Vulkan for portability. Honor this over prior
  D3D12 recommendations: Vulkan remains primary; dx12 stays optional comparison.
  macOS Vulkan requires MoltenVK/Metal translation; wgpu's normal macOS backend is
  Metal. Do not claim current mod already supports Linux/macOS/Android.
- Lead code-only audit: sky.rs288-407 prepares/upload uniforms every native frame,
  even on identical camera/sky inputs; clouds use static geometry already, whereas
  sunrise/void dynamic geometry can be rebuilt. First small optimization candidate
  is prepared-sky reuse with complete inputs/resource invalidation (no implementation
  yet). No claimed FPS/acquisition improvement.
- Next diagnostic candidate: disable GPU timing entirely for a control, and obtain
  low-overhead sky/terrain/entities/clouds/translucency breakdown. Current timer spans
  all of them and excludes its own resolve/copy after timestamp4. Timing cost under
  normal operation is still unproven. Don't add per-frame readback stalls.
- Bigger GPU target: whole-section conservative occlusion; current Visibility only
  does distance/sphere-frustum rejection then ordering. Preserve correctness for
  transparent/partial/modded blocks; no occlusion design/implementation settled yet.
- Submission review: one main queue.submit combines uploads/draw/timing; surface
  reconfigure is conditional. Required Vulkan acquire/semaphore/fence waits must
  remain correct; no proven Vulkan sync bug was found. Earlier Nsight partial data
  remains invalid for steady-state causal attribution.
- Portability code gaps verified: build.gradle106-108 bundles only DLL; lib.rs279-282
  runs renderer on worker; renderer.rs622-628 enables any-thread eventloop only under
  cfg(windows). Java mapLibraryName already selects platform filenames, so don't
  incorrectly say the Java loader itself hardcodes DLL. No cross-platform builds run.
- This turn is review/recommendation + docs only. No native changes, client launch,
  deployment, new performance claims, or tests. User favors code review before more
  expensive live experiments. Latest audit also recorded at end of STATUS.md.

## Prepared-sky cache and nogputiming control (Nov 5)

- SkyRenderer caches `prepare` output behind a full-input PrepareKey (view_proj,
  eye, offset, fog, view_distance, sky[19]); identical input skips CPU
  draw-data preparation and queue writes; draws are still encoded each frame.
  draw_sky/draw_clouds take no Frame and read the
  cached frame; set_textures clears the cache; NaN never hits (PartialEq).
  Pre-change file snapshot kept in build/tmp/sky-cache-before/.
- Startup token `nogputiming` (rustvulkan-debug.txt or RUSTVULKAN_DEBUG):
  gpu_timing::requested_features returns empty when set, so no timestamp
  features are requested and GpuTiming is never created. Startup-only, same
  class as dx12; default path unchanged, sampling still 1/16.
- Tests: prepare_key_covers_every_sky_input (all 19 sky floats + eye/offset/
  fog/view_distance/view_proj invalidate; lightmap does not; NaN safe) and
  ignored gpu_cached_sky_matches_rebuilt_frames (backend-aware; device built
  with timing disabled; 19 phases, cached vs always-rebuilt reference, exact
  128x128 byte compare per phase; each phase submitted before the next
  phase's uniform writes, readbacks deferred to the end).
- Verified: 147 unit tests, new sky GPU regression on Vulkan, existing
  gpu_timestamp_readback regression, strict clippy. Not deployed/benchmarked;
  no performance claims — removes confirmed redundant work only.

## Section occlusion implementation (Nov 5)

- Design frozen in build/tmp/section-occlusion-design.md; pre-change snapshots in
  build/tmp/section-occlusion-before/. New module native/src/occlusion.rs:
  Connectivity (36-bit face-pair matrix via 26-neighbour flood of open cells),
  Metadata (connectivity/trusted/bounded, carried on Mesh::occlusion), and
  Cache (per-section map + monotone BFS from the camera section).
- Traversal: axis-monotone outward (never steps back toward zero per axis),
  all 26 neighbour directions, multi-entry propagation with sent-delta masks;
  CLOSED wall sections are still marked reachable so wall faces draw — only
  deeper sections cull. Diagonal paths conservatively retain some off-axis
  targets (a lone CLOSED section can be corner-hopped); there is no universal
  wall-size rule — an aligned single wall already seals.
- strict fallback: any placed OPAQUE-but-uncertified state (model certificate
  fails, e.g. floating-rotated cubes) sets trusted=false -> global occlusion
  off. Certificates cached per-state in World.occluders, recomputed on
  StateDef/AssetRoots. Cache.set keeps default metadata for drawn sections —
  absent means visible.
- Gates all fail open: noocclusion (1s-poll debug token; feature on by
  default, token absent unless set), unsettled remesh, unsafe camera
  (non-affine/singular/reflected/nonfinite view or projection, boundary
  +/-0.01, opaque voxels in padded near-plane AABB via
  World.occlusion_camera_safe <=4096 cells), oversized query,
  absent/unbounded metadata.
- Coherence fixes in the same change: StateDef remeshes palette
  users+neighbours on real change, Overrides dirties neighbours for boundary
  cells, UnloadChunk dirties survivors, reset clears GPU meshes/occlusion maps
  for sections emptied before reset. DeferredMesh carries Mesh.occlusion like
  geometry.
- Visibility::prepare_culled applies the callback after distance/frustum,
  preserving front-to-back/back-to-front; occlusion query changes invalidate
  the cached view. Report logs state/reason + culled counts, no per-frame log.
- Final verification: 70 focused unit tests, strict all-target Clippy, and
  gpu_section_occlusion_matches_unculled (Vulkan):
  real World::mesh metadata through the real terrain shader — closed wall
  (culled==full bytes), tunnel, reseal, glass corridor, inside-solid and
  near-clip camera fallbacks, around-wall sightline. Not deployed; no
  performance/FPS measurement or claim.
- All seven GPU phases actually render both paths and compare readbacks.
  Near clipping uses an eye in AIR at z=0.02 against the wall FACE at z=0;
  block z=-1 occupies [-1,0], so do not confuse its coordinate with its face.
  Actual partial/oversized model tests inject resolved models at the private
  World test seam; no asset archive is required for that unit coverage.
- Cache traversal uses retained indexed Node/queue scratch, accumulated sent
  masks, and i64 range checks before indexing distant metadata. World coordinates
  use source+(local-radius), avoiding overflowing intermediate sums. Scratch
  length follows the current query, capacity is retained, and reachable contains
  only metadata keys. No per-frame voxel flood or GPU readback is introduced.


## Implemented-review fixes (Nov 5)

- variant_rotation (models.rs): exact integer 90° matrices for blockstate
  variants — trig residue made rotated cubes fail closes_unit_cube and kill
  occlusion globally. Arbitrary/element rotations keep trig and must still
  pass the exact cube certificate. Red->green via real Models::bake (x=0,y=90) + 16-combo sweep
  and a World-level CLOSED/trusted check on minecraft:turns#x=90,y=270.
- sky SLOTS was 10 and silently dropped draws (base needs 11, max 13). Now
  MAX_SKY_DRAWS(7)+MAX_CLOUD_DRAWS(6). Shared cached/reference images could
  never catch this — the new independent slot/draw-count asserts went red at
  SLOTS=10 first. Sky prepare misses also reuse Frame lists + dynamic/uniform
  scratch (pointer-identity asserted around a forced fov miss).
- World::mesh lighting is lazy: light_matrix/flat_lights computed only when a
  quad survives face culling (once per block); fluid/hidden blocks skip it.
- Blocks::Uniform computes occlusion metadata directly (no 4096-cell scan);
  mixed storage stays cell-based so unused palette ids cannot poison trust.
- No performance/FPS claim; strict fallback for uncertified opaque models
  unchanged. Not deployed.
- Verified this batch: 167 unit tests passed, 13 ignored; strict all-target
  Clippy clean; Vulkan sky regression passed all 21 image comparisons with
  independent slot/draw counts, and section occlusion passed all seven image
  comparisons. Sky scratch retains capacity, but small sunrise/void helper
  allocations remain. Restoring omitted draws is a correctness fix and can
  add GPU work in affected scenes.


## Fog + AO parity (Nov 5)

- FogCapture publishes actual GL fog (mode/range/density/RGB/NV coordinate
  policy, including Forge overrides) per pass through shared camera 1248/1280
  (ABI 1320, +u64 surfaceSize). Disabled world fog = mode 0; -1 = unpublished sentinel; bad
  snapshots dropped, never fabricated. fog.wgsl shared by terrain (Globals
  176B), sky (DrawUniform 256B, misc.w = alpha ref), entities (Environment
  group0 binding3: frame projection inverse + fog, pose-cache independent).
  Entity FOG bit 13 is uniform-only; glIsEnabled captured per call.
- AO = feed tag 34 (u32 0/1), sent on first frame + change; World retains it
  across resets, dirties all sections on flip.
- Verified: 170 unit tests, gpu_fog_matches_fixed_function_cases (Vulkan:
  exact quantized EXP/LINEAR/EXP2/radial outputs, FOG-off, rebase, cache
  reuse), sky 21-phase + occlusion 7-phase Vulkan tests, entityBridgeCheck
  fixtures (camera-environment.bin, ambient-occlusion.bin). Formula checks —
  no universal pixel-parity claim. Not deployed; shadows/HUD/digging pending.

- Terrain samplers are per-layer captured GL state (tag 35): `TerrainSamplingCapture` reads the actual atlas params at `renderBlockLayer` for all layers; `Gpu.sync_terrain_samplers` recreates only changed slots (bias lives in `Globals`, 192 B; bindings 2/5/6/7 = layers 0-3). `mips` debug token = explicit full-chain override. Verified on Vulkan; live vanilla parity still unmeasured. Don't claim Java GL reads are headless-tested.

- Shadows reuse the GL_LIST/RESET machinery via `DynamicMesh` on stable handles — vanilla still generates geometry and state in Java; only glDrawArrays is suppressed after a successful capture of a replaced body. `entities.rs` `invalidate` marks dirty (no buffer drop); `update_list` grows/replaces in place. No new protocol tags.

- Texture regions: `EntityTextures.subImage` (called by the `glTexSubImage2D` mixin) sends tag-36 `Region`s for already-shipped, not-yet-used-this-frame BGRA/REV uploads with default unpack state; everything else keeps the full-readback `changed()` path. `TextureCache.region` stages until `commit` (pending definitions win); `Entities::patch_texture` `write_texture`s in place.

- GUI capture (tags 37/38): `GuiCapture` scopes the overlay pass from `setupOverlayRendering` (both `updateCameraAndRender` branches) to render-tick END, so HUD/screens/toasts are covered but world/entity rendering is not. Each `Tessellator.draw` becomes a retained `DynamicMesh` on a stable handle plus a 900-byte `TAG_GUI_DRAW` (fixed-function state verbatim: matrices, colour/normal, two directional lights + summed ambient + emission, 56-byte draw state, three texture stages with env-combine). `GlStateManager.clear` becomes a 64-byte `TAG_GUI_CLEAR` (colour/depth masks only). `GuiCapture.begin` requires `EntityCapture.frameOpen()`, so menu/no-world frames emit nothing. Java still draws everything; native `gui_renderer` consumes `pending_gui` inside the world pass at `gui.draw`. Decode never hard-fails on invalid GUI state — `Draw`/`Clear` `valid()` is checked where consumed so one bad draw cannot drop the batch. Texture stages reuse `EntityTextures.captureUnit`; `EntityDrawState.writeGui` omits the sampler and the FOG bit (GUI validator rejects fog). UV wire encoding is `EnumUsage.ordinal + index*256`, PADDING=6. Current per-unit texcoords are sent as the (0,0,0,1) default — POSITION-only textured draws are a known gap. Compile-checked + 188 unit tests; not yet live-compared.
- Vanilla-off submission suppression: `GuiCapture.suppressStart(token)` opens a live-poll-gated (`rustvulkan-vanilla-off.txt`) scope that masks colour+depth writes; `GuiCapture.dropping()` (= suppress token live AND `compilingList == 0`) then *also skips the real GL submission* — a masked draw is already invisible, so dropping it is pure savings (~230→310+ fps in the F3+inventory scene). All real-draw submission points check it: `WorldVertexBufferUploaderMixin` gates `GlStateManager.glDrawArrays` (OR'd with `ShadowCapture.consumeSuppression`); `GlProxy` counts dropped `glBegin` blocks in `imDropped` and skips vertex/rect/draw forwards while `GuiCapture.imBegin`/`imEnd` still capture for Rust; `GlStream.glCallList(s)` gates the real replay; `glDrawPixels` drops the draw but keeps the Rust upload; `glBitmap` forwards a zero-size bitmap so raster advance survives. List compiles inside a suppressed scope still buffer (calls replay later, possibly unmasked). Attribute spellings (color/texcoord/normal) keep forwarding so post-scope current-attribute state is preserved. Scope lifecycle: every `suppressStart` is paired with `suppressEnd` in the same mixin pair, and `GuiCapture.endFrame` closes the `hud` token at render-tick END — a leaked token drops world draws next frame (the blank-window bug). Draws Rust can't capture still reach the feed's generic paths; the mask only hides them from the game window, same as before submission suppression existed.
- GUI dedup (2026-11): `GuiCapture.emit` coalesces consecutive same-format/same-probe draws into one retained mesh + record (`TAG_GUI_DRAW` is now 908 B). `TAG_GUI_DRAW_SAME` (tag 39, `u32 mesh`, 8 B) means "repeat the last full record for this mesh handle" — emitted on a probe-cache hit. Rust stores every decoded `GuiDraw` keyed by `mesh` and clones it on SAME; **the store must not be camera/validity gated** — a record first written during a camera-less frame (loading/menu, `pending_camera` None) would make every later SAME miss and the draw invisible permanently (the gating is only applied to the *push*, same as a re-sent record). Emit sites write the record at group start (live state — deferred `writeDraw` captured the next draw's state and scrambled screens) and the merged mesh uploads once at flush via `sameGeometry`.

- Raw-GL interception (2026-11): `RustVulkanPlugin` (IFMLLoadingPlugin, `FMLCorePlugin`
  in `gradle.properties` `coremod_plugin_class`) starts the native renderer at launch —
  `injectData` calls `NativeRender.load()`+`start()` so the winit window exists before
  any Java rendering, including Forge's splash. `GlTransform` (IClassTransformer)
  rewrites `invokestatic org/lwjgl/opengl/GL*.*` calls to `GlProxy` in every class
  whose constant pool references `org/lwjgl/opengl/` — except the proxy package,
  LWJGL, `net.minecraft` (already mixin-hooked), and common library prefixes.
  `GlProxy` forwards to real GL and mirrors into `GuiCapture`'s `im*` accumulator:
  immediate mode (all vertex/tex/color/normal scalar variants, `glRect*`, modes 0-9),
  display lists (`glNewList`..`glIsList`; retained vertex runs replay through the
  normal emit path with call-time state; intra-list translate/rotate/scale/
  load/push/pop are baked into stored vertices; nested calls fold into the outer
  list), client vertex arrays (`gl*Pointer` Float/IntBuffer, `glDrawArrays`,
  `glDrawElements` Int/Short/Byte), texture uploads (`glTexImage/SubImage` 2D all
  buffer types + 3D, `glCopyTex*`, `glTexParameteri`, gen/delete -> `EntityTextures
  .changed`), `glClear` -> `onClear`, `Display.update` as the splash frame boundary
  (`GuiCapture.splashFrame/splashFrameEnd` emit a default-camera `TAG_FRAME` on the
  splash thread — `imScope`-gated, `splashOpen` guards unpaired ends). MethodHandle
  `bind()` forwards cover signatures the compile classpath lacks (FloatBuffer
  pointers, GL12 3D tex, `glRectb/s`). `glLineWidth`/`glPointSize` >1px expand to
  screen-space quads in `GuiCapture.expandLines`/`expandPoints` (clip-space
  perpendicular offset + inverse transform). Pass-through by design: every pure
  state call (blend/depth/scissor/texEnv/attrib stacks) is probed live at emit.
  Not captured: `glDrawPixels`/`glBitmap` (raster ops), `glReadPixels`/`glGetTexImage`
  (readbacks), shader programs, short/unsigned vertex variants. On-screen debug
  counters print per splash pass: `splash pass: N mesh uploads, probe H/M`.

- Tag 42 (`TAG_POST_EFFECT`, 8 bytes: `u32 effect`) is emitted per frame before
  `TAG_FRAME_END`; `EntityRenderer.loadShader`/`stopUseShader` mixin hooks map the
  active `shaders/post/*.json` name to an id (0 = none): spider 1, invert/enderman 2,
  creeper/green 3, post-nausea 4, desaturate 5, sobel 6, flip 7, wobble 8, bumpy 9,
  bits 10, ntsc 11, scan_pincushion 12, deconverge 13, blur 14, phosphor 15, notch 16,
  outline 17, blobs 18, art 19, antialias/fxaa 20, color_convolve 21.
  `native/src/post.rs` + `post.wgsl`: when the id is nonzero the terrain/entity/gui
  pass renders into a scene texture and a fullscreen effect pass blits to the
  surface; nausea/phosphor accumulate through a ping-pong texture pair first.
  naga is a dev-dependency for the `post_wgsl_validates` shader test.

- Selection-box tag 43 (52 bytes: `f64 min[3], max[3]`): `RenderGlobal.drawSelectionBox`
  HEAD emits the world-space `getSelectedBoundingBox(pos).grow(0.002)` AABB under the same
  guard vanilla uses (`execute == 0`, BLOCK hit, non-air, inside world border); Forge's
  `onDrawBlockHighlight` runs first so mod-cancelled draws never emit. `selection_box.rs`
  owns a dedicated fat-line pass (own pipeline/shader) drawn after entities, before
  translucency: each cube edge is a quad the vertex stage extrudes ±1 px perpendicular
  to its projected direction (plus 1 px end-caps for solid corner joins), reproducing
  vanilla's `glLineWidth(2)` coverage since wgpu `LineList` is 1 px-only. Black 0.4
  alpha uniform, SRC_ALPHA/ONE_MINUS_SRC_ALPHA, depth test on / write off. The B-side
  vertices' side signs must be swapped (their edge direction is reversed); missing that
  twists each quad into an hourglass. WGSL uniform structs need explicit tail padding —
  vec4+vec2 layouts round to 160 bytes vs Rust's 152. Live-verified: ~2 px dark line at
  vanilla's position/darkness.

- Weather tag 44 (`52 + 4n` bytes: `f32 strength, partial; i32 ticks, radius,
  camX, camY, camZ; f64 entityX, entityZ; i32 n; u32 columns[n]`): the
  `renderRainSnow` INVOKE in `EntityRendererMixin` calls `EntityCapture.weather`,
  which resolves vanilla's per-column inputs Java-side — precipitation class
  (0 none / 1 rain / 2 snow from `canRain`/`getEnableSnow`/`getTemperatureAtHeight`),
  `getPrecipitationHeight` top Y, and combined light at `max(topY, interpolated
  camY)` — packed as `class | topY<<2 | sky<<12 | block<<20` (sky/block are the
  scaled `>>16`/`&0xFF` values). The grid centre is the current-tick
  `floor(posX/Y/Z)`; `entityX/Z` are the un-lerped `posX/Z` (fade origin and
  vertex anchor). A Forge `IRenderHandler` weather renderer falls back to the
  generic `worldImmediateBegin("weather")` scope. `weather.rs` regenerates the
  quads natively: per-column `java.util.Random` port for the drift/scroll seeds,
  inverted V mapping (verts at `y=l2` sample `k2*0.25+d`), distance-fade alpha,
  snow's `(combined*3+0xF000F0)/4` brightened light, batches split on class
  changes like vanilla's `tessellator.draw()` runs. Rain/snow textures upload
  lazily from the asset pipeline; the pass is blend on, depth test on / write
  off, no cull, alpha-test 0.1, drawn after the selection box before
  translucent. Absent record clears precipitation each frame. The generic
  "weather" vanilla-off token masks and drops the GL draw in the game window.

- Glowing-entity outlines (`renderEntityOutlineFramebuffer` mixin hooks):
  `EntityCapture.outline` opens an entity-pass scope for vanilla's glow replay;
  those draws carry the `OUTLINE` flag bit `1 << 17` in the draw-state flags
  (`EntityDrawState.OUTLINE` / `entity_state::OUTLINE`, never in the pipeline
  key). Rust routes them to `frame_outline`; `entities.draw_outline` renders
  silhouettes (white texture + fullbright lightmap uniform, flat team colour)
  into `Post`'s mask texture, and the post pass composites scene + blurred
  mask (`post.wgsl` effect 22, `OUTLINE_COMPOSITE`). The scene redirects into
  the post scene texture whenever the post effect OR outline draws are live.

- 2026-11 transport rework: the unbounded `BATCHES` mutex queue and per-submit copy
  are gone. `feed.rs` `FeedBlock` (8 MiB, `u64 write/read/corrupt/invalid/abi` +
  `u8 data[CAP]`, `repr(C, align(64))`) is mapped once by Java; `NativeRender.submit`
  copies each staged record into the ring whole — a `TAG_PAD` header (`[0][dead-8]`)
  covers `>= 8`-byte tails so records never straddle the end — and bumps `write`
  with release ordering once per flush. The render thread's `Drain` walks the
  committed window and decodes each record independently through
  `protocol::decode_record`; framing errors consume their region and bump `corrupt`,
  decode rejects bump `invalid`, unknown tags are skipped by their declared length
  (`protocol::known_tag`), and `read` publishes back after the pass. `FeedBuffer.begin`
  still takes sizes with the tag included and writes the `u32 len` word itself, so
  every caller kept its signature. `pollRescue` polls the counters once per flush:
  `corrupt` → `WorldFeed.feedRecovery(true)` (world-reset resend), `invalid` →
  `feedRecovery(false)` (clears `sent`/biome/`states`/entity/GUI dedup so records
  re-emit — Rust's `StateDef` overwrites in place so renumbering converges without a
  reset). Reactions coalesce to 1 s so a poison record can't resend-storm; a full
  ring (reader an entire 8 MiB behind) drops the batch into the same full resend
  instead of blocking the tick. `rv_abi_version` is asserted in `NativeRender.load`
  and the block's `abi` field in `start`. `FeedBlock` is `#[repr(C, align(64))]` in
  a `static`; `unsafe impl Sync` is justified by the single producer/single consumer
  cursor discipline — keep that invariant if the transport ever changes. The
  debug window is paced (`Pace` in `renderer.rs`): it redraws only when the ring has
  unread bytes (Java flushes once per finished game frame; the camera is published
  mid-frame so it is not a trigger), and menus/pause hold the last image. The `uncapped` debug flag restores free-running presents for
  throughput benchmarks. `logFps=true` in `rustvulkan-dev.properties` logs the game's
  F3 fps and the client-thread ms/frame spent in GUI and entity capture hooks
  (`CaptureTimer`) every 10 s.

- Semantic font feed (tags 46/47): `FontRendererMixin` hooks `renderChar`
  HEAD/RETURN (`GuiCapture.fontEnter`/`fontExit` depth tracking) and injects at
  the single `GlStateManager.glBegin` inside `renderDefaultChar`/
  `renderUnicodeChar`, calling `GuiCapture.glyph(packed, posX, posY)` with
  `packed = flags<<16 | char` (flag bit 0 = ASCII atlas path, bit 1 = italic).
  `FontRendererAccessor` exposes `charWidth`/`glyphWidth`; `fontMetrics` ships
  them lazily at the first claimed glyph (identity-dedup per renderer) and
  `fontMetricsReloaded` force-marks on `onResourceManagerReload` —
  `readGlyphSizes` fills `glyphWidth` in place, so identity alone misses
  post-reload changes. Tag 47 payload is `i32 charWidth[256], u8
  glyphWidth[65536]` (~66.5 KiB, fine for the sizeless ring). Tag 46 is the
  shared 900-byte GUI draw body (mesh 0) + `u32 n` + `n x [f32 x, f32 y,
  u32 packed]` — 12 B/glyph vs ~200 B of captured quad data. **Text records
  carry `mesh 0`: `Draw::valid` requires a handle, so text gates use
  `valid_body` (the mesh check minus the handle) — gating on `valid` drops
  every text draw.** `Command::Text` carries the semantic glyphs into
  `GuiRenderer::prepare`; `expandable` filters ones the metrics can't draw
  (ASCII flag on a code unit > 255, or a zero unicode bound byte — vanilla
  renders both as `None`), and the survivors pack into `GlyphInstance` (16 B:
  origin, packed char|flags, uniform slot) in a storage buffer. `vs_font` in
  `gui.wgsl` expands one quad per instance using GPU-resident `FontMetrics`
  (char_width words + glyph_width packed 4 B/u32, uploaded once per font
  reload) with vanilla's exact math (ASCII 8×8 cells in the 128 px atlas,
  `charWidth - 0.01` width, unicode 16×16 cells in 256 px pages, sign-extended
  nibble bounds at half width, italic shear +1 top/−1 bottom) — verified
  line-for-line against `gui_text::list`, which stays compiled test-only as
  the regression oracle. The corner map comes from a dedicated 6-index buffer
  `[0,1,2,0,2,3]` (the GUI arena index buffer holds arbitrary per-mesh
  patterns): `vertex_index` values map TL,BL,BR,TL,BR,TR — the GL_QUADS
  perimeter order, **not vanilla's strip order TL,BL,TR,BR — or the two
  generated triangles wind oppositely and half of every glyph back-face
  culls.** Font draws are `Replay::Font` steps in the same indirect replay
  (same-state runs merge via `first_instance` glyph offsets); the font group-0
  layout adds instance + metrics buffers to the draw-uniform array, and the
  fragment/depth/blend path is shared `vs_main`/`fs_main` state.
  Suppression is emission-gated: `glyph()` sets a claim
  only after a record actually lands (`active`, feed attached, metrics
  present); `imBegin` moves the claim onto the quad and `imEnd` drops the
  captured quad only when claimed. Non-vanilla glyph paths (Kirino's instanced
  SDF text, mod fonts) never call the hooked methods, emit no records, and
  keep their generic capture automatically. `glyph()` without metrics returns
  before the claim. Glyph runs flush before any mirror-state op
  (`GuiCapture.onStateOp` in `GlStream.emit`; inside `renderChar` only a real
  bind change flushes — the suppressed quad's own texcoords can't split runs),
  before `imColor`/`imNormal` field updates, and before every feed record
  boundary (`FeedBuffer.begin` → `GuiCapture.interleave`), keeping each
  record's state the state its glyphs were emitted under. Rust keeps
  `font_metrics` across `Update::Reset`/`UnloadWorld` — the FontRenderer
  outlives the world and Java resends only on change. Cleanroom's Kirino/McTTF
  was checked: it loads a `SimpleTextRuntime` but game text still runs the
  vanilla `FontRenderer` chain (`textVanilla` backs only Kirino's own debug
  HUD), so the semantic path covers real text. Live-verified (instanced path):
  F3 overlay, "Building Blocks" tab label, hotbar stack counts and inventory
  at ~230 presents/s, `glyphs 746`, `font 6` pipelines, retained meshes 136
  (~34 fewer — no text-mesh interning), `prepare` ~0.28 ms, `gui` encode
  ~0.010 ms, 0 corrupt/invalid; a 12 B instance write replaces the old ~190 B
  quad regen + ~60 µs/frame mesh hashing. GPU test
  `gpu_font_instances_expand_to_glyph_quads` pixel-checks ASCII and unicode
  expansion plus the metrics filter through the real replay.
- Semantic particle feed (tag 48): `ParticleMixin` hooks `renderParticle`
  HEAD (depth-gated so `ParticleDigging`/`Barrier`-family subclass recursion
  reuses the outer claim) to push `this` onto a `particle` ArrayDeque stack;
  RETURN pops. `ParticleAccessor` exposes pos/prevPos, scale, color, alpha,
  angle/prevAngle, `particleTextureIndexX/Y`, and `particleTexture`; the public
  statics `field_70556_an/ap` (interp camera pos) and `field_190016_K`
  (look-vector rotation axis, refreshed per `renderParticles` call by
  `EntityRenderer`) are read through `Particle`. `GuiCapture.emitImpl`
  claims a batch only inside the `particlesBegin`/`particlesEnd` scope when
  the draw is `GL_QUADS`, `vertexCount % 4 == 0`, and every popped particle's
  fields are finite — then writes one shared 900-byte GUI draw body (mesh 0)
  + camera basis `f32[12]` (interp pos, xz/x/y/yz billboard axes, look
  vector, all already interpolated by vanilla) + `u32 n` + `n × 80 B`
  records `[f64 px,py,pz interp pos | f32 scale, angle lerped | f32 uv0
  min/max s/t | f32 rgba[4] | u32 packed lightmap sky<<20|block<<4]`.
  `gui_particles.rs` regenerates quads with vanilla's exact corner+quaternion
  math (`s = 0.1·scale`, four axis corners, optional rotation about the look
  axis by lerped angle, vertex order TL(u1v1),BL(u1v0),BR(u0v0),TR(u0v1) —
  already perimeter, no winding trap) into a `usage:259` uv1/lightmap layout
  under native handles `0xD000_0000+`; lightmap comes from the batch's
  per-vertex uv1. Claimed batches suppress the captured mesh entirely
  (all-or-nothing — on any invalid field nothing is emitted and the generic
  capture stands). Non-vanilla particle renderers that skip `renderParticle`
  (custom `renderParticle` overrides that don't call `super`, or renderers
  outside the scope) keep generic capture automatically; count mismatches
  (4 verts ≠ 1 particle) also fall back. Subclasses that call
  `super.renderParticle` then draw extra quads break the 1:1 count and fall
  back too. `Particle.lightingMap = false` particles and
  `fxLayer`/`multipleParticleScaleBy` variants stay correct because the
  record carries vanilla's already-computed UVs/lightmap. Live-verified in
  the rain/creative scene: mesh uploads ~7.6 MB/s → ~5 KB/s (the merged
  particle batch differed at byte 0 every frame — first particle position —
  defeating the retained-mesh byte-compare dedup), `uploads ~270/s → ~9/s`,
  feed ~33.5 → ~27 MiB/s, pixel-parity rain/splashes, 0 corrupt/invalid.
- `terrain` is a VanillaOff default (2026-11-09): while Rust presents, `renderBlockLayer` is cancelled
  (after its FogCapture/TerrainSamplingCapture), `updateChunks` cancelled, and `setupTerrain` never
  schedules chunk compiles (`RenderChunk.needsUpdate` redirect). Uncompiled chunks have no visibility
  graph, so `CompiledChunk.isVisible` is forced open and `getRenderChunkOffset` bounds the search to the
  largest loaded entity/tile-entity render range (`TileEntityLists.searchRadius`). Tile entities come
  from `TileEntityLists` (per-section buckets + global renderers via `RenderGlobal.updateTileEntities`).
  Opt out with `-terrain` in `rustvulkan-vanilla-off.txt`. JFR on the running game:
  `jcmd <pid> JFR.start settings=profile duration=20s filename=...` then `jfr print --json`.
- Prepare-phase input keys (Nov 10): entity `build_indirect` and GUI `build_replay` now FNV-hash their
  exact inputs (resolved draw tuples + parallel state vecs + the *drawn* meshes' `base_vertex`/index
  ranges + texture-binding/pipeline versions) and skip the whole command rebuild + indirect-buffer upload
  when identical. Entity slots are sequential draw indices, so a repeated call list skips ~99% of frames
  even while poses animate (entity indirect uploads ~230/s → ~4/s live). GUI uniform slots moved from
  content-hash dedup to the same sequential scheme — dedup's positional slot churn defeated the key and
  cost ~60 µs/frame hashing ~700 B uniforms; sequential slots keep `Prepared` stable whenever the call
  list repeats, at the price of ~130 KB/frame extra uniform upload (~20 µs). Animating GUI text still
  rebuilds (varying glyph counts genuinely change index ranges); same-shape re-uploads skip. Drawn-mesh
  shapes hash inline — undrawn mesh churn and same-range rewrites no longer invalidate. Measured
  `prepare` 0.40 → 0.28 ms at 1280x720/~230 fps; entity encode ~0.005 ms, gui ~0.008 ms.
- GUI draw interning + ptr-keyed uniform cache (Nov 10, later same day): `Entities::intern_draw`
  returns one `Rc<Draw>` per `Draw::fingerprint` (FNV over every wire field, content-verified on hit —
  collisions cost a miss, never a substituted draw), covering `GuiDraw`, `GuiText`, `Particles`,
  `GuiRects` and `GuiPanorama`; `pending_gui_same` still owns the mesh→last-record map for SAME replays.
  `GuiRenderer` then resolves each command in two steps: `frame_slots` (ptr → dense `frame_uniforms`
  index, per frame) dedups repeated `Rc`s to one slot, and `uniform_cache` (ptr → built `GuiUniform` +
  texture pairs, persistent, weak-verified) skips the ~900 B state walk entirely. Dead cache entries are
  swept each frame; resize clears the cache (clip_rect bakes the target). **The intern map must store
  `Weak<Draw>`, not `Rc`** — a strong map fills its 4096 cap in under a second with one-frame glint/
  particle fingerprints and then silently stops interning (measured: hit rate stuck at ~52%, ~81
  "misses"/frame that were really just fresh `Rc`s). With weak entries + dead-fingerprint reclaim on
  overflow, F3+creative inventory hits **~99%**: ~165–183 hits + ~1–2 genuine misses/frame (animating
  enchant-glint matrices — they *must* miss, since each frame's content differs; that's what keeps
  glint animating correctly, and Java only captures the active creative tab, so misses scale with
  visible animation, not GUI size). `prepare` ~0.29 → ~0.25 ms. Earlier positional/owning-slot variants
  were tried first — positions shift as particles/text interleave (~80 hits/frame ceiling) and
  persistent-slot uploads paid ~500 KB/frame (a ~0.10 ms prepare regression, reverted).
- GUI probe must include the three texture matrices (Nov 10, same day): `GuiCapture.probe`
  originally compared modelview/projection/enables/colour/bindings but **not** the `GL_TEXTURE`
  stack, so the enchant-glint animator (unit-0 texture translate/rotate each frame) kept passing
  `probeEquals` and `TAG_GUI_DRAW_SAME` replayed the first captured matrix forever — glint froze
  until an unrelated state change forced one full record. The probe now appends
  `GlMirror.textureMatrix(0..2)` (48 ints; `PROBE`/`groupProbe`/`GLYPH_PROBE`/`RECT_PROBE` grew
  64→128). Runtime histogram (`GuiStats` first-differing-field log) confirmed 100% of probe misses
  are `tm0` — i.e. every full-record miss in the creative menu is glint animation, exactly the
  draws that must re-record.
- `GlMirror` matrix fast paths (Nov 10): `translate`/`scale`/`ortho` previously built a `GEN`
  identity then ran the generic 64-multiply `multTop`. They now do the column-local update in
  place (translate touches only column 3: `top[12+r] += top[r]x + top[4+r]y + top[8+r]z`; scale
  multiplies columns 0–2; ortho combines both, hoisting a0/a4/a8 since column 3 reads the
  overwritten terms). `rotate` uses `multTop3x3`: a rotation rhs has a (0,0,0,1) fourth column,
  so output columns 0–2 are three-term products and column 3 copies through (36 mults vs 64).
  Operand order is preserved so results are bit-identical on finite inputs (Inf/NaN matrices
  could differ through `*0` terms — those are rejected downstream by `Draw::valid` anyway).
- `GlMirror.verify` is strided (every 30 frames): it runs ~55 `glGet*` + 4 `glActiveTexture`
  queries per call and was running every rendered frame; drift is sticky, so sampling keeps the
  diagnostic (JFR: verify went from inside the applyOp/GL cost to zero samples). `resync` stays
  once per client tick — it is the functional drift bound for mod GL calls the transformer
  cannot see, not a diagnostic.
- Client-thread capture profile after the fast paths (F3+creative JFR): `GuiCapture` ~13%
  inclusive (probe/writeDraw/emit machinery — record I/O, not math), `GlStream.emit` ~6.5%,
  `GlMirror.applyOp` ~4% with `multiply` essentially gone; entity capture ~6%. Remaining client
  cost is vanilla `RenderGlobal.renderEntities` (~22%), `BufferBuilder` (~9%), and world/entity
  HashMap lookups — not the capture path.
- Entity traversal / frustum work (Nov 10): `ClippingHelperMixin` replaces vanilla's 48-corner
  `isBoxInFrustum` with the exact p-vertex test (one corner per plane, picked by normal sign;
  identical results — `func_78553_b` @Inject + `ClippingHelperAccessor` on `field_78557_a`;
  `@Overwrite`/`@Shadow` emitted no refmap entries in this build, use @Inject/@Accessor).
  `RenderGlobal.renderEntities` no longer scans every visible section twice: `EntitySectionIndex`
  marks entity/tile-occupied sections in two flat bit grids centred on the view (entity
  `chunkCoordX/Y/Z` == `Chunk.addEntity` semantics, so no false negatives), the mixin redirects
  the entity loop's `renderInfos` field read to a filtered AbstractList (original order, only
  iterated) and `RenderChunk.getCompiledChunk` to `CompiledChunk.DUMMY` for sections holding no
  tile entities. `EntityRenderCache` memoises `RenderManager.getEntityRenderObject` per entity
  (invalidated on map size; `func_78713_a` dropped ~10% → ~0%).
- Grid sizing matters: the bit grid must span `renderDistanceChunks`, not
  `TileEntityLists.searchRadius` — the radius only bounds the tile-entity search, so a 4-chunk
  grid made ~95% of sections take the out-of-grid include path and degenerated the filter into
  a full-list copy (~6.5% `ArrayList.grow` in JFR). The filtered list materialises into a
  scratch `Object[]` on first iteration because the vanilla pass-0/1 loop iterates it twice.
- `GlMirror.texEnvParams` keeps a dense slot table for the fixed pname set
  (sources 0x8580-0x858A, operands 0x8590-0x859A, mode/combine/scales → slots 22-26, bitmask per
  unit); the HashMap only carries exotic pnames. `VanillaOff.enabled` re-syncs tokens/readiness
  every 4096 calls instead of every call (poll is already 1 s-gated). `EntityCapture`'s
  SENT_LISTS/LISTS/WIRE_LISTS are fastutil int-keyed maps (boxed Integer hashing was ~4%).
- `DevAuto` `commands=` must run via `server.addScheduledTask` (server thread): with
  `pauseOnLostFocus:false` the integrated server ticks while the client is unfocused, and
  synchronous `/summon` on the client thread raced `EntityTracker` iteration → CME crash.
  `repeatCommands` already scheduled correctly but silently never ran while paused — that
  option is required for the rig at all.
- Scene-B profile after entity work (F3+creative, ~950 fps, ~40% over pre-entity baseline):
  `renderEntities` ~34% inclusive but now real per-entity capture work (onCallList/emit/
  applyOp/writeCall), `EntitySectionIndex.materialize` ~6% (one O(renderInfos) scan per
  refresh — the floor for exact filtering), `FontRenderer`+`RenderItem` ~25% vanilla GUI
  traversal, `BufferBuilder` ~7% (particles/rain). Tile entities verified rendering
  (enchanting table/chest/sign/bed through TESR + tileCompiled). Next-level cuts need
  semantic capture, not more math.
