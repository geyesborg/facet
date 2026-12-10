# rustvulkan — status as of 2026-11-02

**M1 done, M2 mostly done: the live world renders in Rust/Vulkan with real textures and
block shapes, in a separate debug window.** Rust reads blockstates, models and textures from
the jars itself; Java only names each block state once. 120 fps (vsync), ~2750 section meshes
at render distance 12. See "M2b" below.

## Work queue (Matthew, 2026-12-05, prioritized)

1. **First-person hand and items in hand** — still incomplete/needs proper
   modelling (the hand port exists but Matthew reports it is not done).
   Verify what renders today, then finish the port.
2. **Splash screen during loading** — get the loading splash rendering in
   the Rust/Vulkan window (today the window pumps but shows nothing useful
   during load; see also the uncommitted window-pump experiment in
   LoadingScreen.java/RustWindowBridge.java, which must not be lost).
3. **Stock Cleanroom compatibility check** — verify the one jar runs
   without wide IDs: dev-run.ps1 -Instance stock.
4. **Pre-splash Cleanroom 0.8.0 instance** — verify against the
   1.12.2 Cleanroom-0.8.0 presplash instance (Java 26 pinned in
   instance.cfg; edit only while Prism is fully closed).

## Java terrain + GPU capability layer (2026-12-02, validated live)

Direction: see docs/PLAN.md "CURRENT DIRECTION" (Java-owned renderer).

**Java terrain, first slice** (behind the `javaterrain` vanilla-off token; the dev
instance runs `hud,particles,hand,crack,-terrain,-lightmap,javaterrain`, original in
`rustvulkan-vanilla-off.txt.bak`):
- Vanilla compiles chunks itself in Java. `OpenGlHelper.useVbo()` answers true
  under the token, so each layer lands in a `VertexBuffer`. `VertexBufferMixin`
  (bufferData TAIL) passes BLOCK-format uploads to `JavaTerrain.uploaded`, and the
  bytes go unconverted into `javagpu/TerrainPipeline`'s persistent storage arena
  (28-byte BLOCK vertices pulled by the vertex shader, quads expanded in-shader).
  `-terrain` re-enables vanilla's chunk compile and visibility search; the Rust
  mesher still runs in parallel for the Rust window.
- Draw list: vanilla's own visibility walk. `RenderGlobal.renderBlockLayer` HEAD
  (SOLID) snapshots `GlState` projection·modelview and starts the frame;
  `ChunkRenderContainerMixin` (`initialize` → view position, `addRenderChunk` →
  one draw at chunk pos − view). SOLID/CUTOUT/CUTOUT_MIPPED with alpha test 0.1;
  TRANSLUCENT, fog, sky and mipmaps are not done yet.
- Lightmap: uploaded from vanilla's CPU copy (`EntityRendererAccessor.rvLightmapColors`)
  into a Java-owned texture (`JavaTextures.putPixels`, synthetic key), with no GL
  readback. The atlas is captured once through `JavaTextures` at level 0.
- Arena: one storage buffer starting at 256 MiB, grown by doubling with a GPU
  `copyBufferToBuffer` (offsets stay valid, old buffer released, not destroyed)
  up to the device limit. Only past that limit does a second page appear. Draws
  are grouped by page and issued as one `multiDrawIndirect` per page
  (firstInstance = record index), or direct draws when the GPU lacks it.
  Live: 1100 chunk layers in ~55 MiB, 966 draws/frame, one page, indirect on.
- Gotcha: `TreeMap.remove(key)` can recycle the removed entry node for its
  successor, so read `getKey()`/`getValue()` before removing. That bug
  double-counted free space (freeMiB > arena size).
- Added (2026-12-03, validated live on Vulkan): TRANSLUCENT layer (second pipeline,
  SRC_ALPHA/ONE_MINUS_SRC_ALPHA, depth write on, drawn after opaque in vanilla's
  back-to-front container order; resorts re-upload through bufferData), back-face
  culling (CCW front, same as GL), fixed-function fog in the fragment shader
  (linear/exp/exp2, planar or NV radial, from `FogCapture.snapshot`, read in-process),
  frame clear in vanilla's fog colour (`EntityRendererAccessor` fogColor*), and an
  atlas mip chain rebuilt in Java (`JavaTextures.captureMipmapped`: alpha-weighted 2x2
  box filter, `mipmapLevels + 1` levels, sampler NEAREST/NEAREST_MIPMAP_LINEAR like
  vanilla). The GL-less stub stores only level 0, so vanilla's own chain is unreadable.
- Compile speed (`RenderChunkMixin` times `rebuildChunk` on the worker threads):
  1473 section compiles averaged 1.68 ms each, max 68 ms (first, JIT warm-up).
  The Rust side meshes on the GPU (`gpu_mesh.rs`, compute) and logs no per-section
  time, so there is no direct number to compare yet. GPU compute meshing is equally
  available from Java through wgpu, so the language is not the deciding factor;
  vanilla's mesher is the baseline to beat (faster Java meshers reach well under 1 ms).
- Still to do: sky dome/sun/moon/stars/clouds, entities/hand/particles in the world,
  animated-texture updates (sub-rect instead of whole-atlas re-capture), per-frame
  presentation (the probe presents only on GUI-redraw frames, ~13% of frames ≈ 170/s
  here), and a faster or GPU-side Java mesher.
- JavaMesher v1 (2026-12-03, live-verified `[javamesher] active`, no fallbacks):
  `net.minecraft.client.renderer.chunk.JavaMesher` replaces `RenderChunk.rebuildChunk`
  (HEAD-inject in `RenderChunkMixin`, cancellable) with a byte-equivalent compile:
  per-state facts cached in a `ConcurrentHashMap` (render type, `canRenderInLayer`
  mask, `getDefaultState` INVISIBLE gate, `isOpaqueCube`, `hasTileEntity`), and
  actual/extended state + model resolved once per cell instead of once per
  (cell × layer) inside `renderBlock`. Emission still goes through the public
  `BlockModelRenderer.renderModel` / `BlockFluidRenderer.renderFluid`, so the
  Forge light pipeline (`forgeLightPipelineEnabled=true` → VertexLighter path)
  is inherited unchanged. Private `RenderChunk` members come via the
  `RenderChunkBridge` interface mixin; the dispatcher's `fluidRenderer` via
  `BlockRendererDispatcherAccessor`. Enabled with the `javaterrain` token +
  `-Drustvulkan.fastmesh=false` opt-out; any failure falls back to vanilla.
  Measured compileAvgMs ~1.65 ms ≈ vanilla's 1.4–1.7 ms: the hoisting saves
  little because most blocks render in one layer and the per-quad AO/light
  emission dominates.
- JavaMesher v2 (2026-12-03, live-verified, zero fallbacks after fix): every
  world query inside the compile now goes through `com.rustvulkan.SectionWorld`,
  an `IBlockAccess` wrapper that serves block states, combined light
  (`sky<<20|block<<4` decoded from `getCombinedLight(pos,0)`) and biomes from
  lazily-filled 18³/18² flat arrays around the section; out-of-halo positions
  delegate to the `ChunkCache` untouched. Same emitters → visually identical.
  Gotcha found the hard way: `BufferBuilder.begin()` throws "Already building!"
  if a previous compile died mid-batch, so the fallback path must
  `finishDrawing()` every layer it started before returning false (fixed).
  Also `SectionWorld`'s y-slot math must use the unclipped halo base — a
  clipped-base bug caused an AIOOBE wrapped as "Tesselating block model".
  compileAvgMs ~1.59 ms — still ≈ vanilla: neighbour reads were not the
  bottleneck; the per-quad light/AO emission inside `VertexLighter` is.
- JavaMesher v3 (2026-12-03, live-verified `[javamesher] active`, zero
  fallbacks): when `forgeLightPipelineEnabled` is on, MODEL cells are emitted
  by driving Forge's own `VertexLighterSmoothAo`/`VertexLighterFlat` +
  `VertexBufferConsumer` directly (per-thread `Emit` holder) instead of
  `renderModel` → `renderModelSmooth/Flat` → `render()`. The clone of
  `ForgeBlockModelRenderer.render()` keeps the same quad order (general first,
  then faces) and calls `updateBlockInfo()` lazily once per *cell* instead of
  once per non-empty quad list — byte-identical because `BlockInfo` depends
  only on (world, state, pos). `consumer.setBuffer` must precede
  `lighter.setParent` (the consumer's `renderer` is null until then — the
  first attempt NPE'd inside `setVertexFormat` and every compile fell back).
  LIQUID cells still use `renderFluid`; `forgeLightPipelineEnabled=false`
  falls back to the v1 `renderModel` path. Measured compileAvgMs **0.845 ms**
  over 7054 compiles (vs vanilla ~1.4–1.7, v2 ~1.59) ≈ 1.7–1.9× faster, with
  byte-exact output by construction. Remaining cost is the light math itself;
  the order-of-magnitude win is still the GPU mesher (`mesh_gpu.wgsl` port).
- JavaMesher v4 (2026-12-03, live-verified `[javamesher] active`, zero
  fallbacks): LIQUID cells no longer call `BlockFluidRenderer.renderFluid` —
  `emitFluid` is a byte-exact port of `renderFluid`/`getFluidHeight` with all
  neighbour reads on `SectionWorld`, one pooled scratch `MutableBlockPos`
  instead of ~40 `BlockPos` allocations per cell, fluid heights sampled only
  when a height-using face is visible, and atlas sprites cached statically.
  MODEL cells keep the v3 direct-`VertexLighter` path; `ENTITYBLOCK_ANIMATED`
  emits nothing (same as vanilla) — every `EnumBlockRenderType` is now
  covered in-process, so no vanilla emitter runs per cell. `consumer.setOffset`
  hoisted to once per cell. `JavaTerrain` compile stats gained `compileWinMs`
  (512-compile sliding window) because the cumulative `compileAvgMs` is
  dominated by world-load/JIT outliers early in a session.
- JavaMesher v5 (2026-12-03, live-verified `[javamesher] active`, zero
  fallbacks): the `VertexLighter` pipeline itself is rewritten. For standard
  `DefaultVertexFormats.ITEM` `BakedQuad`s (incl. `BakedQuadRetextured` /
  lazily-packed `UnpackedBakedQuad` — gated on `instanceof BakedQuad`,
  `getFormat() == ITEM`, `vertexData.length == 28`) `fastQuad` decodes the
  packed ints once and writes the 28-byte BLOCK vertex directly, with a
  verbatim port of `BlockInfo` (flat + smooth-AO light matrices into a reused
  per-thread `CellLight`), `calcLightmap`, `getAo`, tint/diffuse/anaglyph and
  the `LightUtil` pack/unpack semantics — verified line-by-line against the
  Forge sources and vecmath-1.5.2 bytecode, so output is bit-identical.
  Per-vertex normals come from the quad's `NORMAL_3B` (signed byte / 127);
  the position cross-product is only the `(-1,-1,-1)` fallback, exactly like
  `processQuad`. ITEM quads have no UV1 element, so the baked-lightmap
  `max()` does not apply. Non-ITEM/custom quads still `pipe()` through the
  real lighter; liquids unchanged. Measured same-world A/B: `compileWinMs`
  1.67–1.78 (fused, ~400k fused quads per load) vs 2.32 (pipe-only,
  `-Drustvulkan.fastmesh.tier=4`), ~25–30% faster. Bounded counters log
  `fusedQuads`/`pipedQuads` every 512 rebuilds.
- JavaMesher v5b (2026-12-03, live-verified, zero fallbacks): CPU-side light
  sampling optimizations. `SectionWorld` gained lazily-computed per-position
  derived light data (`lightPacked`/`lightOpaque`/`lightAo`) — each slot's
  `getPackedLightmapCoords`/`getLightOpacity<15`/`getAmbientOcclusionLightValue`
  is computed once per section instead of once per adjacent cell (~8x reuse),
  allocated only when a smooth-path cell needs it. `CellLight` tables
  flattened from `[3][3][3]`/`[3][2][2][2]` to 1-D (`x*9+y*3+z`,
  `dir*8+ix*4+iy*2+iz`) through `updateLightMatrix`/`calcLightmap`/`getAo`.
  Flat-lighting path unchanged (its centre-state-at-neighbour-pos quirk
  can't share the per-position cache). `compileWinMs` 1.28 this session.
- JavaMesher v5c (2026-12-03, live-verified): tried memoizing
  `calcLightmap`'s clamp/weight math + `getAo` factors per-thread keyed on the
  `(x,y,z)` lighting coord (the math is cell-independent; only the light
  tables differ). Measured `lwHits=57k` vs `lwMisses=1.55M` — a **3.5% hit
  rate**, because fractional baked positions and per-block offsets make the
  coords too diverse. Pure overhead, reverted to direct per-vertex
  `calcLightmap`/`getAo`; all cache fields/counters removed. Post-revert
  `compileWinMs=1.680` on resident=1100 (same view as the experiment), vs
  1.786 with the cache — confirms removal.
- JavaMesher v6 (2026-12-03, live-verified, zero fallbacks): Sodium-style
  fast paths, clean-reimplemented (licence-safe; algorithms only). (1) Lattice
  weight table: the calcLightmap/getAo weight math is a pure function of the
  BLOCK-LOCAL lighting coord, and for grid-aligned quads that coord is an
  exact half-integer in [-1,1] — only 5^3=125 distinct triples — so the
  weights+AO factors are precomputed once at class init into a direct-indexed
  table and replayed in the identical float-op order (bit-exact, zero divides
  per vertex). Non-lattice coords fall back to the verbatim math. Measured
  hit rate 91% of vertices (lattice=1.46M vs generic=137k per world load) —
  which also explains the v5c failure: the coord distribution was fine, the
  hash cache was the bug. (2) `SectionWorld.fillLightVolume`: the 3x3x3
  light-matrix neighbourhood is filled once per cell and read back with
  compile-time strides (x + 18z + 324y), replacing 81 accessor calls/cell
  that each redid bounds+slot+null checks. **Performance verdict: neutral
  within noise** — compileWinMs across three identical-view sessions read
  1.68 (v5b) / 1.87 (lattice) / 2.06 (lattice+volume) while compileAvgMs
  moved the opposite way (1.61/1.53/1.79); session noise is ±15% and exceeds
  the effect size. Eliminating ~26 divides/vertex on 91% of vertices changed
  nothing measurable, which proves the mesher is memory/latency-bound, not
  compute-bound — the divides already overlapped in out-of-order execution.
  The optimizations are kept (bit-exact, strictly less work), but this is
  the definitive end of CPU meshing gains: the remaining cost is memory
  access and scalar dependent math that only a GPU's parallelism/bandwidth
  can attack. Next: the mesh_gpu.wgsl compute mesher.
- GPU mesher production correctness slice (2026-12-04, live-verified):
  `javagpu/GpuMeshTable`, `GpuMeshInput` and `GpuMeshCompute` now run the
  harness-proven WGSL mesh/dense/sort passes on live JavaMesher sections.
  `gpumesher.validate=true` keeps CPU output authoritative and byte-compares
  readback; final live test reached `validate=704/704 mismatches=0 overflows=0`.
  The translucent mismatch root cause was exact camera/section double arithmetic
  for vanilla's sort keys. Opt-in `gpumesher.use=true` can skip CPU quad emission
  and insert GPU layer bytes into BufferBuilder for dispatchable sections, with
  conservative CPU fallback; initial world load completed without fallbacks and
  rendered correctly. This is correctness scaffolding only: synchronous
  single-section readback is ~7-8 ms/compile, far slower than JavaMesher v7.
  Production performance requires batched/asynchronous scheduling and ultimately
  direct GPU-arena output. Details in `docs/GPU_MESHER.md`.
- JavaMesher v7 (2026-12-03, live-verified, zero fallbacks): JFR-profiled
  fixes — the v6 "memory-bound" verdict was right but the memory traffic was
  not where theory put it. `jcmd JFR.start settings=profile` on the running
  game (attach right after world load starts; samples on "Chunk Batcher N"
  threads) showed: (1) Forge's `lighter.updateBlockInfo()` — its own full
  3x3x3 neighbourhood sampling — ran once per cell for the benefit of piped
  quads only, but 99.97% of quads are fused and never touch the lighter; it
  is now computed lazily on the first piped quad of a cell (bit-identical:
  BlockInfo depends only on world/state/pos). This was the dominant compile
  cost all along, invisible to every theory-driven experiment. (2) The
  per-cell `CELL_INFO` ConcurrentHashMap lookup (treeified bins + Cleanroom's
  computeIfAbsent hook, >10% of samples) is now a per-worker-thread
  IdentityHashMap — states are interned singletons, no contention, no hooks.
  Measured same-view: compileWinMs 1.68 -> 1.168, compileAvgMs 1.61 -> 1.071
  (~35% faster, both metrics together, far outside the +/-15% session noise).
  Profiling tooling: `C:\Users\Matthew\AppData\Local\Temp\rvjfr2.ps1` (kills,
  relaunches, attaches early), `jfr print --events jdk.ExecutionSample`.
- JavaMesher v8 (2026-12-03, live-verified, zero fallbacks): per-state
  reflection detection of whether the block class overrides
  `getActualState`/`getExtendedState`; the vanilla defaults just return the
  input state, so for non-overriding blocks (stone/dirt/sand — most of
  terrain) the virtual calls and the extended-state event path are skipped
  outright, bit-identical. compileWinMs 1.168 -> 1.114, compileAvgMs 1.071
  -> 1.047 (small but both metrics down; strict work reduction).
  Research note: Nothirium's changelog confirms convergent design — its
  ChunkCache caches blocks/light/biomes exactly like SectionWorld; its other
  mesher-side item (BufferBuilder mixin) targets the write path which JFR
  shows cold for us (the fused emitter's direct int[] writes already avoid
  the per-element transformer pipeline). Remaining compile cost is now
  distributed: fastQuad vertex math (lattice-replayed), inherent first-read
  delegate chains, doesSideBlockRendering culling semantics, and intrinsic
  per-cell biome blending — no further big fish; CPU mesher is done at
  ~1.6x vanilla with byte-identical output.
- JavaMesher v9 (2026-12-03, live-verified, zero fallbacks, pipedQuads=0):
  100% quad fusion. GPU mesher harness started 2026-12-04 — see
  docs/GPU_MESHER.md "Harness status": the MSC3 meshdump capture and CPU replay
  mesh_replay.rs are byte-exact on 256/256 captured sections across all
  four layers. The WGSL compute replay is now byte-exact for every
  output-producing cell in that capture: coverage 54557/54557, GPU-compacted
  dense layers 0-2 exact in 256/256 sections with 0 overflows, 256515/256515
  per-cell oracle cells and 871236/871236 vertices exact, and 256/256
  translucent layer-3 outputs exact after GPU camera-distance sorting
  (capture max 951 quads versus the 1024-quad harness capacity). It includes fluids, offsets, computed
  biome/colorizer tints (semantic audit 45317/45317 exact), generic standard
  baked-quad formats, and the capture's BuildCraft ModelPipe cells. Remaining
  harness risk is unaudited behaviour outside this test world rather than
  known missing capture coverage.
  generic-format fused decode. Quads failing the strict ITEM gate but using
  standard element types ({FLOAT, UBYTE, USHORT, BYTE, SHORT} for
  position/color/uv0/uv1/normal in any arrangement) now take
  `fastQuadGeneric`: a per-format `QuadPlan` (cached per VertexFormat)
  driving exact `LightUtil.unpack` semantics — bit assembly across int
  boundaries, per-type normalization — with the baked-lightmap max() step
  applied when the input format carries UV index 1 (fed elements report
  dataLength 4 because putBakedQuad passes float[4]). Cross-product normal
  fallback triggers on missing normals OR vertex-0 == (-1,-1,-1), exactly
  like processQuad. Quads whose class overrides pipe() beyond BakedQuad
  must still pipe (unknowable behaviour) — detected per-class by reflection,
  cached globally + one-entry per-thread, and now guarding the ITEM path too
  (a custom-pipe ITEM subclass would previously have been incorrectly
  fused). UINT/INT element types fall back to pipe (nonexistent in
  practice). Result on the test world: pipedQuads 120-180 -> 0, i.e. 100%
  of quads fused; visual output verified identical by screenshot.

**GPU capability layer** (`javagpu/GpuCapabilities`, used by `GpuContext`):
- Adapter selection: one all-backend instance + surface, then `wgpuInstanceEnumerateAdapters`;
  each adapter is kept only if `wgpuSurfaceGetCapabilities` reports formats for this window,
  and the best is picked: Vulkan > DX12 > other, discrete > integrated > software. Every
  candidate is logged with its score. `-Drustvulkan.gpu.backend=vulkan|dx12` restricts it.
  Never probe by creating a surface on a single-backend instance: wgpu-native panics
  (kills the JVM) when that backend can't make one.
- Vulkan was unusable at first because the Win32 surface was created with
  `hinstance = NULL`: DX12 ignores it, but `vkCreateWin32SurfaceKHR` fails, so wgpu
  silently had no Vulkan surface ("Surface is not supported for the specified backend
  vulkan" in wgpu-native's Info log). Fixed by passing `GetModuleHandleW(NULL)` (FFM).
  It now runs on Vulkan: RTX 4080, NVIDIA driver 610.88, 2047 MiB storage binding.
  (The window was already GL-free in GL-less mode; it was not the GL-flag issue.)
- wgpu-native version (checked 2026-12-03): the newest release is v29.0.1.1 (2026-06),
  built on wgpu-core 29.0.1; the Rust side uses the wgpu crate 30.0.2 (2026-11).
  wgpu-native is a separate, smaller project implementing the standard `webgpu.h` C API,
  so each wgpu major's breaking changes must be ported to the C bindings before it
  releases. The wgpu 30 port is open upstream as PR #630 ("Expand wgpu 30 API parity and
  fix native surface ownership"). Options: wait for that release, or build wgpu-native
  ourselves from that branch (cargo, toolchain already here; unreviewed code). Also
  relevant: PR #641 (report submit/acquire errors instead of aborting the process).
- wgpu-native's own log is wired through `wgpuSetLogCallback`: Info during setup,
  Warn afterwards, first 200 lines only.
- The device requests the adapter's real limits (RTX 4080 via DX12: 2047 MiB
  storage binding and buffer) and every supported optional feature the renderer
  can use. Each renderer technique is a `Feature` that is on only if the adapter
  supports it, no `DriverRule` blocks it for that vendor/driver/backend, and the
  user hasn't disabled it with `-Drustvulkan.gpu.off=multi_draw_indirect,...`.
  Dependent features turn off with their dependency. One startup line logs the
  adapter, driver, limits and every decision with its reason.
- Rule for new code: ask `caps.enabled(Feature.X)` and keep a working fallback;
  add a `DriverRule` with evidence instead of disabling a feature for everyone.

## Java-owned wgpu migration probe (2026-11-30)

The first Java-owned GPU proof of concept is behind `javagpu=true` in
`rustvulkan-dev.properties` (or `-Drustvulkan.javagpu=true`). `JavaGpuProbe` wraps
the SDL window bridge, creates a `wgpu-native` instance/HWND surface/device/queue
through Java 25 FFM + jextract bindings, and presents on the SDL game window. The
Rust renderer remains active in its own debug/reference window; the probe does not
yet consume the captured scene.

Validated live on wide IDs: first frame, visible textured indexed checkerboard,
window minimize/restore and a real resize reconfigure with no acquire failures.
Preliminary FFM recording benchmark (4096 indexed draws): bare draw calls about
1.0-1.2 ms, pipeline+draw about 1.7-1.9 ms, encoder finish about 0.19 ms. This is
only proof-of-life timing, not a final renderer benchmark.

Probe/foundation details now exercised:

- pinned `wgpu-native` v29.0.1.1 packaged as `natives/wgpu_native.dll`;
- generated bindings under `build/generated/jextract/com/rustvulkan/wgpu`;
- surface format/capability negotiation and swapchain reconfigure through `GpuContext`;
- scoped `GpuSurfaceFrame` acquisition/presentation ownership: acquired textures
  and views are released on every Java error path, so an exception cannot leave
  an unpresented surface texture alive across reconfigure;
- explicit release of per-frame encoder/pass/command-buffer handles;
- uploaded RGBA texture, sampler, bind-group layout, bind group, pipeline layout;
- indexed vertex/index buffers, alpha blending, and a three-slot vertex ring with
  a small dynamic `queueWriteBuffer` upload each frame.

Important wgpu-native/FFM pitfalls discovered:

- Do not benchmark or record against an acquired surface texture unless it will
  be presented. An unpresented acquired texture keeps the surface's current
  texture alive; a later `wgpuSurfaceConfigure` then panics natively and the JVM
  cannot catch it. Use an offscreen texture for command-recording benchmarks.
- `wgpu-native` validation failures are fatal Rust panics across FFI, not Java
  exceptions. Descriptors and usage flags must be correct before calling.
- Current buffer usage constants are `COPY_DST=0x8`, `INDEX=0x10`,
  `VERTEX=0x20`, `UNIFORM=0x40`, `STORAGE=0x80`, `INDIRECT=0x100`; the low bits
  are map/copy flags. Texture usage constants are `COPY_DST=0x2`,
  `TEXTURE_BINDING=0x4`, `RENDER_ATTACHMENT=0x10`.
- Generated methods/structs are split between `WebGPU.java` and `WebGPU_1.java`;
  Java source can still reference them through `WebGPU` because of inheritance.

### Semantic GUI primitives in the Java renderer (2026-12)

The probe grew the first real vertical slice: game rendering is converted at the
semantic funnels into instance batches the Java-owned renderer draws natively —
no wire records, no draw-state capture.

- `javagpu/TextPipeline`: one glyph per instance, quads expanded in the vertex
  shader from GPU-resident font metrics (port of the proven Rust `vs_font` math).
  Font textures: ascii.png in a standalone 128x128 texture (a 257th array layer
  exceeds the 256-layer device limit — validation errors are fatal native panics),
  unicode pages in a 256-layer array, uploaded lazily on first use like vanilla.
- `javagpu/RectPipeline`: untextured solid/gradient rects, one per instance.
  Gradients pass bottom color in the instance and let the rasterizer interpolate,
  matching fixed-function smooth shading.
- Per-instance 2D affine from the GL modelview (read once per string/rect through
  `GlState.modelview()`): mods position text and GUI through the matrix stack
  (minimap scaling, item overlays), and the shader composes affine then ortho.
  `wgpuRenderPassEncoderDraw`'s firstInstance already includes the offset in
  `instance_index`, so op sub-ranges index correctly.
- Emission-order op stream in `JavaText`: glyph and rect runs interleave the way
  the game emitted them (chat background under its text, strike lines over their
  glyphs); the frame replays sub-range instanced draws in order. Ortho viewport
  is `ScaledResolution` (scaled GUI space), not physical pixels.
- `TextCapture` dual-emits into both backends and now covers ALL vanilla text:
  colors, bold, italic, obfuscated substitution, unicode pages, shadow passes,
  plus strikethrough/underline (per-glyph untextured 1px rects at vanilla's exact
  positions — strike y+3..y+4, underline y+8..y+9 spanning the advance, drawn in
  the formatting color after each glyph) and bidi (ICU4J `ArabicShaping`/`Bidi`
  reorder at renderString entry, verbatim vanilla logic — parity by construction).
  Only `FontRenderer` subclasses still decline.
- `JavaGui` + `GuiMixin`: `Gui.drawRect`/`drawGradientRect` dual-emit into the
  Java batch, and all five textured-rect helpers (`drawTexturedModalRect` x3,
  `drawModalRectWithCustomSizedTexture`, `drawScaledCustomSizeModalRect`).
  Cancellation stays driven by the Rust path during the transition.
- Texture subsystem: `javagpu/JavaTextures` caches GL texture id → wgpu
  texture/view/bind-group. Pixels are read back through
  `EntityTextures.readBoundLevel0` (the stub serves them in GL-less mode) at
  **emission time**, while the drawing texture is still bound — a lazy capture
  at draw time would read whatever texture the game happened to leave bound.
  Queue writes during emission order before the frame's unsubmitted command
  buffer, so same-frame use is correct. Invalidation rides the existing hooks:
  `EntityTextures.changed`/`deleted` call `JavaTextures.invalidate` (sub-image
  strip updates that the Rust path handles regionally do not invalidate yet —
  atlas animations freeze in the Java path; refinement when item quads land).
  `javagpu/TexturedRectPipeline`: one rect per instance (position, normalized
  UVs, modulating color, affine), nearest filtering (vanilla GUI default), the
  modulation read from `GuiCapture.imColorValues()` at emission time. Textured
  runs are op-stream type 2 keyed by GL texture id — a texture switch closes
  the run.
- Item quads: `javagpu/ItemPipeline` draws `RenderItem` baked quads claimed by
  `GuiQuadCapture`/`LightUtilMixin` and converted by `ItemModels.convert`
  (stride-32 pos3/uv2/normal3 floats). One instance per quad carries full 3D
  modelview rows rx/ry/rz (item rotations mix z into x/y) plus the renderQuadColor
  modulation. **Items depth-test**: 3D block items are overlapping rotated faces
  and must composite by depth, not painter order — the render pass has a
  Depth32Float attachment cleared to 1.0, items write+test LEQUAL with
  depth = clamp(0.5 - z_eye*1e-5) (monotonic in eye z is all within-item
  ordering needs; items never overlap other items in practice). Text/rect/
  texrect pipelines get `Wgpu.depthOff` (compare Always, no write) so they stay
  purely painter-ordered in the same pass.

Validated live (wide IDs, in-world): hotbar item count at the correct position,
tellraw chat with `strikethrough/underlined` JSON styles showing correct lines
through/under every glyph in both shadow and main passes, the chat background
rect layered under its text, per-glyph colors, italic shear, CJK unicode glyph,
the hotbar frame (widgets.png, exact 182x22 vanilla rect), hearts and food
icons (icons.png, 16x16) — all textured through the Java path. Items validated
with vanilla give commands: apple/diamond sword crisp and vivid, cobblestone
and grass cubes with correctly depth-composited faces (grass shows green top).
BuildCraft pipe items look sparse/ghostly by comparison — that is their actual
sprite content (thin, mostly-transparent models), not a pipeline defect.
HUD/screen retention redraws only some frames — non-redraw frames emit no game
glyphs, so single screenshots can catch empty frames; burst-shoot to validate.
`from` is a reserved WGSL keyword in current naga — don't use it as a field name.
Same for `pass` (hit in the mesh fragment shader, fatal shader-parse panic at
pipeline creation): treat every English-ish identifier as suspect in WGSL and
prefer domain names (`keep`, `src`, `dst`). The panic surfaces as a native
abort (exitcode -1073740791) with the naga error in the console, not a Java
exception.
Never pass a zeroed struct where wgpu-native expects NULL for "default": zero
means literal zeros, not defaults — a zeroed `WGPUTextureViewDescriptor` has
`mipLevelCount=0` and panics fatally inside `wgpuTextureCreateView`. The same
applies inside struct fields: a zeroed `WGPUStencilFaceState` reads as Undefined
enum values and silently discards ALL fragments in the pipeline — fill stencil
faces with the wgpu-crate defaults (compare Always, ops Keep, `Wgpu.depthOff`).
WGSL runtime-array struct tail padding counts toward the array stride in naga:
a `pad2: vec2` tail made the shader stride 72 where the CPU wrote 64-byte
instances, so instance 0 was correct and everything after read garbage. Keep
tail padding out of runtime-array element structs and verify strides match.

### Probe flashing fix: present only complete redraw frames (2026-12-01)

Two compounding causes, both fixed and validated live:

1. The retained-HUD/screen optimization skips the whole overlay render on
   non-redraw frames, so the probe's op stream is empty — but the probe
   presented anyway, strobing the window between content and clear at the
   redraw cadence.
2. The first-person hand renders every frame in the world phase, outside the
   retained overlay, so retained frames still carried a handful of hand-only
   ops. Presenting those showed the hand floating over clear blue with the
   whole HUD missing — the "fast blue flash" (~1/4 of presents had 1-5 ops
   where full frames have ~58).

Fix: `GuiCapture.guiRedrew` is set when a HUD or screen scope re-records; the
probe consumes it per swap (`consumeGuiRedrew`) and **presents only redraw
frames** — every presented frame is a complete snapshot, the swapchain holds
the last one in between, and non-redraw frames cost zero GPU work. A redraw
with genuinely empty content (F1-hidden HUD) still presents blank, which is
correct. Validated: present histogram went from `0/281/0/920` (0/1-5/6-20/21+
op buckets) to `0/0/0/1141` — every present complete; burst screenshots stable.
`skipped=` counts skipped presents, `missingTex=` counts texture runs skipped
for missing captures (permanent health counter in the 5 s stderr summary).

### Residual mesh floor (in progress, 2026-12-01)

`javagpu/MeshPipeline` is the compatibility floor for GUI tessellator content the
semantic funnels don't claim. `GuiCapture.emitImpl` hook: right after
`snapshotHead` (before the blit/particle claim checks — the Java path has no
blit/particle semantics of its own, and the mesh representation is visually
identical fixed-function math). Claimed item quads never reach it since they
skip the vertex write, so nothing double-emits.

Design: Java canonicalizes every source vertex format into pos3/uv2/color-packed
stride-6-float vertices at emission (`JavaText.mesh`), so the shader is
format-independent. One instance per draw carries the **full composed MVP**
(projection·modelview, GL column-major, composed CPU-side per draw) — mods
reconfigure BOTH matrices for widget content and the floor cannot assume
vanilla's ortho; the earlier rx/ry-rows-plus-viewport-ortho version blew the
minimap up to fullscreen. Quads (mode 7) expand 4→6 in-shader, triangles index
directly, strips/lines skip. Fixed-function color rule replicated: vertex-colored
formats force white modulation; colorless formats modulate by the captured
glColor. Untextured draws (glId 0) sample a lazily-created 1×1 white
(`JavaTextures.viewFor(0)`). Per-draw GL **scissor** and **viewport** replicate
through parallel CPU arrays with wgpu setScissorRect/setViewport per draw
(y-flip conversion: GL is bottom-left, wgpu top-left); a run always resets both
to full surface so they never leak into the other pipelines' interleaved ops.
Mesh draw calls are per-instance (variable vertex counts) — firstInstance
indexes the instance slot.

**Spillover root-caused and fixed (2026-12-01)**: the minimap mod's minimap tile warm-up
draws run inside a **suppressed capture scope** — `suppressing()`/`dropping()`
are true — where the framebuffer is masked and the draws never reach the screen
in the real pipeline. The Rust path elides them at the GL stream; the floor
emitted them anyway as fullscreen quads. Diagnostics eliminated in turn:
custom projections (fixed via full-MVP replication — real bug, minimap-scale
content positioned correctly afterwards), scissor (inactive), viewport (full),
stencil (inactive) — the decisive `meshfloor` log line showed `supp=true
drop=true` on every tile draw. Fix: `javaMeshFloor` bails when `dropping()`.
Result validated live: hotbar/items/hearts/food/crosshair all correct, no
spillover. The thin red vertical line still visible is real game content
(Xaero's waypoint/beacon line) — it renders identically in the Rust reference.

**Minimap depth-mask replication (2026-11, validated)**: the suppression fix
was partially wrong — suppressed content IS the visible widget content
(`dropping()` only governs GL-driver submission, not capture visibility), so
the early-return was reverted. Xaero's circular minimap clip is a depth mask:
it clears depth to 0.0 mid-frame, draws the alpha-tested circular mask
(tex217) with color-writes off + depth-write on + depthFunc ALWAYS, then draws
tiles at the same depth with LEQUAL — tiles pass only inside the circle.
Replication implemented in the probe: (1) mesh pipeline variants keyed on
depthTest/depthWrite/depthFunc/alphaTest state, z remapped GL-ndc→wgpu in the
shader, alpha test in-shader with captured func+ref; (2) `JavaText.depthClear`
op (type 5) emitted from `GuiCapture.onClear`, replayed in-order in the probe
by ending the render pass and restarting it with color LOAD + depth CLEAR at
the captured value (wgpu has no mid-pass clear). Validated live: the circular
minimap now confines perfectly — terrain inside the circle only, entity icons,
ring, red X all correct.

**Black fullscreen - RESOLVED (2026-12-02)**: the black was vanilla's own
vignette (`GuiIngame.renderVignette`: fullscreen POSITION_TEX quad, z=-90,
depth off, texture = vanilla `misc/vignette.png`, byte-identical to the
capture). Vanilla draws it with `tryBlendFuncSeparate(ZERO, ONE_MINUS_SRC_COLOR,
ONE, ZERO)` - multiplicative, so the black centre leaves the frame unchanged.
The mesh floor drew it with SRC_ALPHA/ONE_MINUS_SRC_ALPHA, i.e. a blackout that
also covered the compass letters emitted before it. Root cause: in GL-less
mode the stub is the state tracker and `GlMirror.BLEND` is never updated
(`GlStream` calls `stubOp`, not `GlMirror.applyOp`), so `GuiCapture` read the
default factors forever. Fix: read blend factors from `GlState.state()` words
2-5 like every other state word; `GlMirror.blendFactor` removed. Found by
disabling the minimap mod (quads persisted => vanilla content), then diffing
the vignette's known vanilla blend against the logged `bf=`. Earlier
theories (world-depth interaction, Rust validation drops, multitexture, clip
range) were all wrong; do not revisit. Rule: never read GL state from
`GlMirror` fields in GL-less mode, use `GlState`.
Replicated now: depth func/write/test, alpha test, depth clears, blend
factors, colorMask, unit-1 multitexture. Unreplicated: stencil, blend
equations/constant colour, texture-env modes beyond MODULATE, per-unit
samplers, unit-0 texture matrix. Multitexturing details: unit-1-enabled mesh
draws carry their uv1 element transformed CPU-side by the unit's texture matrix
(canonical vertex is 8 floats), ops batch on the (tex0, tex1) pair, bind groups
key on both ids, the shader multiplies unit 1 in; a disabled unit binds white.
Variant key is a 26-bit word: bits 0-4 depth, 5-20 blend-factor ordinals,
21 blend-off, 22-25 colorMask-off.

**Minimap labels/compass fixed (2026-12-02)**: three more GL-less-mode fidelity
bugs, all found by logging the label draws. (1) The mesh floor took the bound
texture without checking `GL_TEXTURE_2D`; the label pills are drawn with the
target disabled over a stale binding, so they sampled a glyph atlas (noise).
Now `GlState.texture2d(0) ? boundTexture(0) : 0`; unit 1 likewise, and unit-1
textures are captured with unit 1 temporarily active (it used the active
unit's pixels before). `GlMirror.texture2d[1]`/`textureMatrix` were also dead
in stub mode — multitexture was never actually on; now read via `GlState`.
(2) Text/rect/textured-rect helpers (`JavaText.setTransform`) ignored the
projection: JourneyMap sets its own ortho in framebuffer pixels, so glyphs
landed off-screen. The affine now folds the live projection relative to the
GUI ortho (skipped for perspective). (3) Per-texture GL sampler state
(min/mag filter) is captured on first emission and re-queried after
`parameterChanged`; mesh bind groups pick one of up to 64 samplers. Wrap is
pinned to clamp because honouring GL_REPEAT drew tile seams across the
minimap (the reference does not show them; cause not chased). Triangle
strips/fans are also accepted in `JavaText.mesh`. The thin red/blue vertical
line is real world content (also in the reference).

Suppression semantics note: `dropping()` is `suppress && !listCompiling &&
!offscreen()` — draws compiling into a display list or targeting an offscreen
FBO are NOT dropped (they buffer / replicate). The compass-letter text around
the minimap is smaller/dimmer in the probe than the Rust reference —
uninvestigated.

Also note: mesh ops interleave in the op stream as type 4 keyed by GL texture
id; op arrays were widened to 1024 entries because mesh-heavy mod screens emit
~180+ draws/frame.

## Direction: Rust owns the window now (updated 2026-11)

**The earlier "debug window until M6" decision is resolved.** The visible window IS the
winit window on the Rust render thread — `RustWindowBridge` implements lwjgly's
`WindowBridge` SPI (installed by redirecting `CleanroomWindowBridge.install`), backed by
the shared `InputBlock` (SPSC key/mouse rings + atomics + Java→Rust command ring, zero
per-event FFI). The Cleanroom SDL window survives hidden and never presents — it only
owns the compat GL context (Forge's `SplashProgress` handoff needs real `makeCurrent`/
`releaseContext` across threads; WGL contexts require a window and lwjgly validates
`SDL_GL_GetCurrentWindow`, so the pbuffer approach was dead). `fallback.pump()` keeps
SDL's device-global subsystems alive: clipboard, gamepad, file dialogs, audio/theme.

GL-less suppression: the `rustvulkan-vanilla-off` scopes (`hud`, `hand`, `crack`,
`particles`, `font`, `weather`, `selection`, `border`) now default ON while Rust
presents — captured draws are recorded but never executed on GL. `-token` entries opt
back out. `terrain` is default ON too (2026-11-09): vanilla chunk draw, upload and compilation are skipped while Rust presents (fog/sampler capture still runs first in `renderBlockLayer`); in-world 165-215 -> 400-700 game fps in the F3 + creative-inventory scene. Verified live: F3, inventory, resize (Rust size feeds
`Display.getWidth/Height`), ~450 fps at 4K.

Why it worked now (vs. the earlier hidden-GL-host attempt): the window was never
Vulkan-flagged — it stays pure GL; Vulkan lives on the separate winit surface. The
`VK_ERROR_NATIVE_WINDOW_IN_USE_KHR` problem is sidestepped by simply never presenting
GL on any shared window at all.

### Original context (kept for history)

The game's own window was left completely alone (OpenGL, vanilla rendering, splash all
untouched) while the renderer opened a debug winit window for comparison. One HWND can't
hold both a GL context and a Vulkan swapchain (`VK_ERROR_NATIVE_WINDOW_IN_USE_KHR` on
NVIDIA).

## GL-less mode (default since 2026-11-21)

By default (opt out with the `gl` word in `rustvulkan-debug.txt` or `-Drustvulkan.gl=true`)
the game runs with **no GL
context at all**. `MinecraftMixin` redirects `Window.Builder.openGL()` in `Minecraft.init`
to `hidden()` and calls `GlStub.install()`: `GL.destroy()` + `GL.create(provider)` where the
provider resolves every name through `rv_gl_proc_address` (`native/src/gl_stub.rs`), then
`GL.createCapabilities()`. `RustWindowBridge` answers `adoptContext`/`makeCurrent`/
`releaseContext`/`createSharedContext` with the stub's capabilities per thread.

The stub is a small software GL "driver": a shared no-op body for everything the renderer
doesn't need (x86-64 caller-cleanup makes one `return 0` valid for every signature), a
per-thread state machine for queries (enables incl. per-unit texture caps, bindings, matrix
stacks, blend/depth/alpha/cull/polygon/viewport/scissor/fog, pixel store, tex env, lights
with eye-space positions, materials, stencil, current texcoords, push/pop attrib), shared
objects (names, display-list ranges, buffer storage with map/sub-data, level-0 RGBA8
texture pixels so `glGetTexImage` returns uploads, proxy-texture fit answers), and canned
answers (GL 4.6 compatibility profile + an extension list, compiles/links/FBO completeness
succeed, syncs signalled, queries "visible", `glReadPixels` transparent black).

Rules that made it work:
- In GL-less, `GlStream.realGl()` never elides: every call reaches the stub (a near-free
  native no-op), so the stub stays exact and `GlMirror.resync()` reads it like a driver.
  Vanilla enables `GL_TEXTURE_2D` before the stream goes live; without resync the mirror
  never learns it and every texture capture returns "unbound".
- `GlMirror.seed()` reads the stub once at install so the mirror is valid before frame 0.
- `EntityTextures.captureUnitQuery` takes the unit's enable from the mirror when the stream
  is live (elided enables never reach a real driver either).

Verified: 0.8.0 pre-splash instance to the main menu (logo, font, buttons) and wide-ids
into a world (terrain, inventory player model, HEI, hotbar), F3 reports
`Rust Vulkan (GL-less)`. Also verified on stock Cleanroom 0.7.16 (Java 25) in-world.
gl46core 1.0.4 can't be tested: it calls GLFW (Cleanroom 0.6) and crashes on SDL Cleanroom
even in GL mode.
F2 screenshots come from Rust (`ScreenShotHelperMixin` → `rv_screenshot`): the render
thread copies the next presented swapchain image (surface usage gains COPY_SRC where
supported), and a pending request forces one present because the blocked client thread
publishes nothing. Works in GL mode too, where the GL framebuffer lacked everything Rust
draws. Known gaps: mod shaders compile to nothing (already invisible, the GL framebuffer is
never presented), `Display.isCurrent()` is always false (lwjgly checks
`SDL_GL_GetCurrentWindow`).

## Client-thread hotspots (JFR, 2026-11-20)

Profiled with `jcmd <pid> JFR.start duration=30s settings=profile` on the dev scene
(wide-ids, `autoJoin=New World`); aggregate `jfr print --json` by bucket/self frame.
Before → after, GL-less: `EntitySectionIndex` 13.2% → 0.9%, vanilla `renderEntities`
self 15% → out of the top list, `VanillaOff.enabled` 2.9% → gone, FFM session checks in
the feed gone; game fps ~2,280 → 2,600-4,600 GL-less, ~1,090 → ~1,500-1,600 GL.
- `EntitySectionIndex` maps grid cell → `renderInfos` index, rebuilt only when vanilla
  replaces the list (identity/size/first/last + grid origin); each frame entities and tile
  entities mark bit sets and both `renderEntities` loops iterate set bits only. The tile
  loop's redirect is anchored by `@Slice(from = "blockentities")` — ordinal 1 fails because
  the ordinal-0 redirect has already replaced the first GETFIELD.
- `RenderGlobalMixin` reads the `terrain` token once per `setupTerrain` (its redirects run
  per chunk and per face pair).
- `FeedBuffer` stages into `ByteBuffer.allocateDirect` (no memory session) with a
  `MemorySegment.ofBuffer` view for bulk copies; an `Arena` segment's buffer view paid a
  session check per put.
- Vanilla `renderRainSnow` is skipped when the native tag-44 weather went out
  (`EntityCapture.vanillaWeatherRedundant`); custom provider weather keeps the capture.
- Particles: `GuiCapture.particle` claims the base quad *virtually* (start -1) inside the
  particle scope with a quads buffer and a consistent basis, and `ParticleMixin` cancels
  vanilla's vertex build — the semantic `TAG_PARTICLES` record already carries it. Runs
  with virtual claims always go semantic (no vertices exist to capture); an empty batch
  whose claims are all virtual emits before `snapshotHead` (which rejects empty buffers).
  Particle bucket 13.6% → 1.6%.
- `JavaModelCapture.lightFor` caches per owner per recorded frame; `EntityTextures`'
  per-draw `SENT`/`NO_ALPHA`/`FRAME_HANDLES` are fastutil `IntOpenHashSet`s.
- `Gpu` drops its stashed `SurfaceTexture` before its surface (explicit `Drop`): closing
  during a held transition panicked in wgpu ("SwapchainAcquireSemaphore still in use").
- GUI state dedup (`TAG_GUI_STATE_DEF`/`TAG_GUI_REF`): references now carry the per-draw
  part of the state block themselves — bytes 116..244: modelview, colour, normal and the
  two eye-space light positions (`GUI_REF_PER_DRAW` in `protocol.rs`, `PER_DRAW` in
  `GuiCapture`); definitions zero that range before hashing. Keyed into the state, item
  icon positions and every camera move (lights are set under the camera matrix) minted
  new states: the 4096-id table filled and kept resetting. Now ~43 states in-world, ~66
  with the inventory and HEI open.
- `GlMirror.version` (every mutation) and `stateVersion` (all but matrix-stack ops):
  `GuiCapture.reuseState` sends the last reference without building/hashing the block
  when the version, bindings, flags, framebuffer size, colour and normal are unchanged;
  `JavaModelCapture.material` reuses the last pose material on an unchanged
  `stateVersion` (entity list calls already had their probe/SAME path).
- Vanilla's `chunksToUpdate` never drains while Rust meshes terrain (`updateChunks` is
  cancelled); a non-empty queue set `displayListEntitiesDirty` every frame — the full
  visible-chunk search, a queue copy and a set lookup per visible section each frame.
  `RenderGlobalMixin` clears it at `setupTerrain` HEAD and short-circuits the
  "rebuildNear" `Set.contains` while the terrain token is on. Tree-bucket HashMap lookups
  11.3% → 5.6% of the client thread; the rest is vanilla (`EntityDataManager.get`,
  `TileEntityRendererDispatcher.getRenderer`).
- `JavaModelCapture.supported` caches per (entity, model, frame, outermost/debug-box/
  outline/child flags): entity data reads take `EntityDataManager`'s lock each time.
- `GlMirror.applyOp` no longer bumps `stateVersion` for matrix ops (it defeated the
  material cache). A hand-rolled `StateKey` hash was slower than the JIT-vectorised
  `Arrays.hashCode` (7% self) and was reverted.
- GUI state reuse keys on `GlMirror.coldVersion` (transform-free mutations except the
  hot setters) + `matrixVersion` (projection/texture matrices only) + a by-value
  `hotSnapshot` (STATE block, boolean caps, per-unit texture and per-light enables) +
  bindings/flags/target size. GUI draws toggle enables around every item and land back on
  the same state, which a plain version always missed; the reference writes its per-draw
  range (modelview, colour, normal, light positions) fresh, laid out exactly as
  `writeDrawRecord` does. Only on the live stream (off it the block reads GL directly).
  `Arrays.hashCode` stays: it is JIT-vectorised; a hand-rolled mix was slower.
- `TileEntityLists.refresh` (per frame: buckets for every loaded tile entity, a
  renderer lookup each, a bounding-box pass over every entity) only rebuilds when the
  world, either list's size or last element, the camera chunk or the render distance
  changes, plus every 20 frames for in-place changes.
- Redundant `glEnable`/`glDisable`/`glDepthMask` (mirror already holds the value; not
  inside a list compile) still reach the stub but skip the mirror op: no version bump,
  no GUI batch flush (`GlMirror.capIs`/`depthWriteIs`).
- `GuiCapture.probe` writes one marker word for a disabled unit's texture matrix.
- `EntityDataManagerMixin`: entity flag reads (`getEntry`: read lock + boxed-Integer
  lookup, 3.2% of the client thread) answer from a per-entity array by parameter id,
  filled where `setEntry` stores entries (append-only, never replaced); misses take
  vanilla's path. 3.2% → 0.1%.
- GlStream hot path: outside list compiles (and without `rustvulkan.glVerify`)
  `glEnable`/`glDisable`/`glDepthMask`/push/pop/translate/rotate/scale call the mirror
  setter directly after the GUI batch flush (`GlStream.direct`) instead of packing args
  through `emit`/`applyOp`'s switch; the setters bump the right versions themselves.
  `realGl()` reads the plain `GlStub.on` instead of a volatile, and GL-less skips the
  client-array calls (`gl*ClientState`, `gl*Pointer`) the stub ignores anyway. Mirror's
  own code 14.6% → 9%.
- Pose capture now uses the native GL block's matrix mutation versions instead of copying
  and comparing matrix tops on every part: `rootScratch` reuses a scope root while
  `GlState.modelviewVersion()` is unchanged, and owner-material reuse keys the texture
  matrix by `GlState.textureMatrixVersion(unit)` so the common identity/static case skips
  the sixteen-float comparison. `GlMirror` carries conservative fallback versions for
  real-driver/debug mode. In the 165-mob scene model-part capture measured ~0.07 ms/frame
  (was typically ~0.08), with end/pose writes still ~0.02 ms/frame; the native feed stayed
  at 0 corrupt, 0 invalid and 0 missed pose repeats. The remaining per-part cost is the
  required model/tree walk and pose-field writes, not byte replay.
- `EntityTextures.parameterChanged(target, pname, value)` updates the bound texture's
  cached sampler flags in place: vanilla re-sets the atlas filters every frame, and
  dropping the entry re-queried all four parameters on the next draw.
- `EntityRenderCache` stamps entries with a frame number instead of clearing its
  fastutil map every frame (a clear fills the whole table). Entities are dropped on
  `RenderGlobal.onEntityRemoved` and everything on `setWorldAndLoadRenderers`; the sweep
  every 1024 frames / past 4096 entries only backs up removals without the event.
- `EntityTextures.captureUnit` keeps a 64-slot direct-mapped hit cache keyed by
  (GL name, unit) — GUI draws cycle unit 0 through font/widget/item textures. Only real
  table changes reset it (`forgetHits`): `changed` when a captured texture was
  uploaded to, `parameterChanged` when cached flags actually changed, `subImage` after
  its atlas-animation/zero-size early returns; never per `bindTexture`.
- `EntityTextures.resourceBound` (every `bindTexture`) skips the path rebuild when the
  same texture object is already recorded for the GL name (`RESOURCE_OWNERS`, kept in
  step with `deleted` and `scanResourceIndex`).
- `EntityModels.writePose`: the body is built into a scratch array (copied only when a
  new body is stored), `Sent` updates its frame in place on a SAME instead of a new
  record + map put, and ordinals count in a fastutil `Long2IntOpenHashMap`.
- `NativeRender.submit`: when the batch fits before the ring wraps (the usual case) it
  validates the framing in one pass and bulk-copies the batch; the per-record copy
  (records may not straddle the wrap) only runs at the wrap point.
- Retained HUD (biggest single win: ~5.9k → ~12.7k game fps in the dev scene). The
  in-game overlay — vanilla HUD plus every mod's overlay events (JourneyMap's minimap
  alone was ~20% of the client thread to capture) — was re-captured every game frame.
  `EntityRendererMixin` redirects `GuiIngame.renderGameOverlay`: `GuiCapture.hudBegin`
  replays the kept segment (TAG_GUI_SEGMENT id 1, op 2) while the last redraw is younger
  than the retained-screen cap (display refresh, 240 Hz here) and skips the overlay;
  otherwise it records a new segment with its own draw slots (`HUD_SLOTS`). Measured:
  ~235 redraws/s, ~12k replays/s. A redraw emitting a non-retainable record keeps the
  every-frame path. Rust needed no change: segments are keyed by id. `-Drustvulkan.guiHz=0`
  turns screen and HUD retention off.
- `JavaModelCapture.material` reuses one of the owner's last four materials
  (`OWNER_MATERIALS`, value comparison: no allocation or re-validation) — one entity
  draws several layers; entries are dropped on `onEntityRemoved`/world change.
- `EntityTextures.captureUnitQuery` only resets the hit cache when it actually captures
  (it reset on every slow-path call, wiping every texture's entry).
- `GlStream.glFog(int, Float/IntBuffer)` calls LWJGL 3's `glFogfv`/`glFogiv` directly
  (the reflective forward boxed and spread its arguments every frame).
- `EntityModels.writePoseSame` drops its per-pose finite loop: roots are validated where
  captured (`validRoot`). Dev scene ~14.8-15k game fps after this round.
- `JavaModelCapture.partDrawn` handles the owner's REPLACED entry once per scope
  (`Scope.replacedChecked`) instead of an identity-set insert per drawn part (~7%), and
  `EntityModels.Transform.identity()/hidden()` return shared immutable instances (a
  `Pose` filled every node with a fresh `hidden()` per pose per frame).
- `JavaModelCapture.partDrawn` reuses its last texture binding while the default unit's
  bound name + enable and `EntityTextures.epoch()` (bumped by every hit-cache reset, incl.
  frame end) are unchanged. Keying on `stateVersion` missed: display-list replays between
  parts bump it. ~18.1k fps.
- Per-part identity-map lookups: `ModelRendererMixin` implements `NodeIndexed` and caches
  the part's node index for the model id that resolved it (`JavaModelCapture.nodeOf`; model
  ids are never reused, so stale entries can't match), and `EntityModels.binding` keeps a
  one-entry (owner → binding) cache reset on every MODELS change.
- `JavaModelCapture.Pose.parts` is a fixed-size `Arrays.asList` over one pre-filled array
  (only `set` is used) instead of an `ArrayList` grown by `add` per node. ~16.1-16.5k game
  fps after this round.
- `FeedBuffer.putFloats` bulk-copies a float array (raw bits, little-endian) instead of a
  putInt per value; `EntityModels.floats` (pose roots/parts) uses it. ~15.8-17.1k fps.
- `EntityBrightnessMixin`: the base `Entity.getBrightnessForRender` (a world light lookup
  asked by `RenderManager` and the model capture every frame) is cached per (world total
  time, sampled block cell) — the world clock, so entities that stop ticking still refresh
  when light changes; overrides that call super share the cache, constant overrides need
  none. ~16.6-17k fps.
- `JavaModelCapture.Pose.drawn` is a `boolean[]` sized to the model instead of a `BitSet`
  that grew on each new pose's first `set` (`BitSet.expandTo` topped `partDrawn`), and
  `partDrawn` passes the live texture matrix to `material()` (which copies it whenever it
  keeps it) instead of cloning one per pose. Both are below run-to-run fps noise (±1k).
- 40-mob bench (temporary `/summon` of NoAI, `Tags:["rvbench"]`, empty-loot mobs via the
  wide-ids dev commands, removed with `/kill @e[tag=rvbench]` afterwards; dev file restored):
  ~8.5k fps. Exposed two per-entity costs, both fixed (~8.5k → ~8.6-9.1k):
  `EntityModels.resourceTexture` (shadows) built + split-validated the asset path per entity
  per frame — now cached per ResourceLocation; and `RenderLivingBase.applyRotations` asks
  every mob's `getName()` (a translation lookup) + a formatting strip each frame for the
  Dinnerbone check — `RenderLivingBaseNameMixin` answers both from a per-world-tick cache on
  the entity (`TickName`, `EntityTickNameMixin`). Remaining per-mob cost is the pose path
  (`partDrawn` ~16%, pose body/write ~10%).
- Reflection audit: `VertexBufferMixin` read three private fields through
  `java.lang.reflect.Field` on every VBO upload/draw/delete — now a `VertexBufferAccessor`
  (@Accessor works in this build; only @Shadow fields aren't remapped). Remaining
  reflection is one-time (StateTable/ItemModels/WorldFeed override checks, cached per
  class/model/biome) or legacy LWJGL 2 overload forwards (`GlStream.fwd`,
  `GlProxy.forward`) that GL-less skips for client arrays and are otherwise rare.
- `setupTerrain`'s "rebuildNear" loop (a walk of every visible section to schedule
  compiles) reads an empty list while the terrain token is on.
- `EntitySectionIndex` keeps the tile-entity bits across frames; recomputed only when the
  slot grid is rebuilt or the loaded tile list changes (world, size, last element).
- `EntityModels.Transform` checks its nine fields directly instead of allocating an
  array per drawn part to validate them; GL-less also skips `glClientActiveTexture`.
- `JavaModelCapture.partDrawn` computes the part root into a scratch array
  (`rootScratch`/`mulInto`) and copies it only when a new pose keeps it.
- `GuiCapture.particle` compares the shared camera basis field by field instead of
  allocating a 9-float array per particle; `JavaModelCapture.partDrawn` scans open
  poses from the end and stops at the first (= last) match.
- Agent tooling gotcha: the exec tool expands `$name` and backticks even inside quoted
  heredocs — `rustvulkan$terrainOff` became `rustvulkan` (it compiled, consistently).
  Edit text containing `$` or backticks with the edit tool.
- Pose capture restructure (2026-11-22): `JavaModelCapture.Scope` computes its base
  matrix lazily once (inverse was paid per pose attempt before), memoizes an invalid
  base, and reuses one scratch root; `Pose.body` is a flat per-node float array
  (`newBody`/`writeNode`) so a pose no longer builds a List<Transform> per part.
  `CameraTransform` is now a pure static helper (`snapshot(float[16] col-major)`):
  `CameraCapture.finish` reads `GlMirror.modelview()` — the mirror already tracks
  every matrix op — instead of a second camera tracker fed by ten
  `GlStateManagerMixin` forwards (now removed). `GlMirror.stackUnderflow` keeps the
  old rejection: GL clamps pops at depth 0 where the old tracker invalidated, so the
  flag lets `CameraCapture` drop a frame whose stack history is unfaithful (cleared
  per `begin`). Bridge checks now drive `GlMirror` ops directly — they exercise the
  production tracker — and `entityBridgeCheck` + `java_model_and_pose_fixture` pass.
  40-mob scene ~8.6-9.1k → ~12.5-13.9k game fps (≈45%); dev scene ~19.1k. Native log:
  0 corrupt/invalid records, 0 pose repeats missed, ~740k feed records/s.
- `FeedBuffer.putInts` writes an int array in one bounds-checked copy (raw
  little-endian) — used by `putFloats` and the entity texture path.
- Entity whole-render repeat (2026-11-22): `EntityRepeat` caches the exact feed
  bytes a `RenderManager.renderEntity` call emits, fingerprinted on the render
  inputs (pos/prevPos, rotations + head/render offsets, limb-swing fields,
  hurt/death/swing timers, health, equipment incl. glint, leash holder, light,
  burning/invisible/glowing/sneaking/dead/riding flags, `ticksExisted`, and a
  data-watcher dirty flag fed by `EntityDataManagerMixin` on `set`/`setEntryValues`
  — covers modded syncable params the field list can't see). `RenderManagerMixin`
  HEAD is now cancellable: an identical fingerprint splices the cached byte window
  into the feed and skips the whole Java renderer (~8-9 of 13 visible renders in
  the 40-mob dev scene). Safety is proof-based, not assumption: a static entity
  re-renders at least every 250 ms and its bytes are compared — any drift marks it
  `continuous` permanently; collect renders force full pose bodies so windows are
  self-contained (no SAME referents), windows with SAME/MV/GUI-ref records or
  unbalanced FBO lanes are never cached, replay syncs `sentOwner` and drops stale
  `CALL_SAME` probe bases, and `MAX_AGE_FRAMES` stays inside `RESEND_MARGIN/2`.
  Dev-property kill switch `entityRepeat=false`. A/B same scene: ~8.4k → ~9.4k fps
  (~+10%), ~99.5% of eligible renders replayed, 0 retired after warmup, 0 corrupt
  feed records; moving/crowd-pushed mobs stay live via the cheap pos!=prevPos gate.
  `EntityDataManager` watcher hooks are accessor-based (`EntityDataManagerAccessor`)
  — direct `@Shadow` on `entity` did not remap.
- Pose-path retirement of `EntityRepeat` (2026-11-25): the 165-mob live rig showed
  semantic pose replacement was already neutral-to-faster with repeat disabled
  (repeat-on ~512-567 presents/s and ~112-155 MiB/s feed; repeat-off ~594-610
  presents/s and ~53-56 MiB/s — interpolated limbs defeat byte reuse), so
  `EntityRepeat` is now default-off and `entityRepeat=true` is only an explicit
  experiment. Pose capture now pools pose objects and per-node-count body scratch,
  uses an exact-array fast path before epsilon comparison, and emits
  `TAG_MATRIX_MODEL_POSE_REPEAT` (u32 cached pose/body id) when body, position and
  root are unchanged. Any cache-mutating placement baseline remains non-droppable
  because a later repeat reuses the position/root it stores. Follow-up
  pose compression now adds shared-material records (replacement node transforms,
  cached material), shared-parts records (replacement material, cached node
  transforms), sparse node-delta records (per-node masks plus only the changed
  transform fields) and sparse placement records (tag 76: a mask plus only changed
  position/root words). Java mirrors exactly which cache fields each form replaces,
  and compressed cache-mutating records are not treated as droppable visual
  duplicates. Pose-root extraction now performs the inverse/forward camera-matrix
  cancellation in double precision before rounding to floats; the old float
  cancellation produced enough low-bit noise to turn static poses into positional
  updates.
  In the post-delta 165-mob live run total consumed feed was ~17.5-22.2 MiB/s
  (versus ~27-33 MiB/s immediately before node deltas), with zero corrupt records,
  zero invalid records and zero missed pose repeats. Per two-second stats window,
  stationary animated traffic moved from ~43-47k shared-material records costing
  ~19.6-20.3 MB to ~45k node-delta records costing ~1.9-2.0 MB plus ~3.3-3.6k
  residual moved shared-material records costing ~1.4-1.5 MB. In the sparse-placement
  follow-up, posePlace records averaged ~53.3-53.4 bytes versus 100 bytes for the
  previous full placement record, and total feed fell from ~15.3-16.3 KiB/game
  frame to ~12.9-13.6 KiB/game frame; present rate and absolute bandwidth remain
  scene/noise dependent, so those are not treated as the primary comparison.
  CaptureTimer splits model time into per-part hooks (~0.08 ms/frame) and end/pose
  serialization (~0.02-0.03 ms/frame), including its own nanoTime overhead while
  `logFps` is enabled.
  First-person poses no longer bypass that cache: arm/item hands use stable
  entity/model keys instead of minting a full pose and fresh body id every frame.
  In the live follow-up `matrixPose` disappeared except for 0-6 records per
  two-second window (0-3 KiB); first-person hand state remained one record per
  frame while the pose became a 12-byte repeat. Total consumed feed was
  ~10.9-12.4 KiB/game frame at ~1738-1866 game frames/s, with zero corrupt
  records, zero invalid records and zero missed pose repeats; present-rate and
  absolute-bandwidth comparisons remain scene/noise dependent. The first-person
  arm was visually verified in the running game.
  High-frequency repeats are now batched in stream order as
  `TAG_MATRIX_MODEL_POSE_REPEAT_BATCH` records. Java queues only non-mutating
  repeat ids and flushes the run before any other record, digest boundary or feed
  commit, preserving ordering against the cache-mutating compressed pose forms.
  In the steady 165-mob scene Java logged ~1.22-1.35 million logical repeats per
  five-second window while the wire carried ~126-144k batch records costing
  ~3.1-3.9 MB per two-second window; equivalent individual 12-byte records would
  have cost roughly twice as much. The isolated saving was ~1.2-1.3 MiB/s
  (~0.65-0.7 KiB/game frame); total consumed feed was roughly ~9-11 KiB/game
  frame, with zero corrupt records, zero invalid records and zero missed pose
  repeats. Capture cost stayed around ~0.05-0.09 ms/frame in model-part hooks and
  ~0.02 ms/frame in end/pose hooks. World rendering, rain, HUD/minimap and the
  first-person hand were visually verified in the Rust debug view.
  Moved node+placement changes now use `TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA`:
  one sparse placement mask plus sparse node-edit masks, reusing only the cached
  material. In the live 165-mob follow-up these records averaged roughly ~136-140
  bytes while replacing the ~450-byte-class shared-material node records; active
  movement produced ~4.1-4.5k moved-delta writes per five-second window and zero
  residual shared-material writes. Integrity remained clean (zero corrupt,
  invalid and missed-repeat records), capture cost stayed at ~0.08 ms/frame in
  model-part hooks and ~0.02 ms/frame in end/pose hooks, and entities/TESRs,
  rain, HUD/minimap and the first-person hand were visually verified.
  Rust pose expansion now caches immutable per-node local matrices for reused
  pose bodies and composes repeated poses from those matrices instead of
  recomputing transform trigonometry every frame. The cache is populated only
  after a body is actually reused, avoiding allocation for one-off animated
  replacement bodies, and exact node-transform `Arc` identity is checked so a
  same-id body replacement cannot contaminate earlier queued poses. Regression
  coverage includes stream-order batches, overwritten same-frame body ids and
  the Java/native geometry fixture. In the final live 165-mob validation the
  stable windows were ~1836-1862 game frames/s, ~60.1-61.2 MiB/s consumed feed,
  ~0.344-0.368 ms mean feed time, ~0.109-0.112 ms mean entity-prepare time,
  zero corrupt/invalid records and zero missed pose repeats; entity population
  drift makes these a correctness/no-regression check rather than a decisive
  before/after CPU measurement. Entities, TESRs, rain, HUD/minimap and the
  first-person hand were visually correct.
  The follow-up renderer optimization removed per-repeat instance cloning/boxing:
  pose bodies now own shared immutable instances and use copy-on-write only when
  placement changes. Stable pose repeats also cache their fully composed per-node
  `ListCall`s, keyed by exact pose instance, position, root and camera; the cache
  warms only after a key repeats, avoiding allocations while the camera is moving.
  Regression coverage includes stable-cache `Rc` reuse, position invalidation,
  copy-on-write ordering within one frame, overwritten same-frame body ids and the
  Java/native geometry fixture. Java's open-pose root match now uses the modelview
  mutation version before falling back to the sixteen-float comparison. In the
  live 165-mob validation the cache logged ~956k-988k hits versus ~110k-111k
  eligible misses per ten seconds, mean feed time was ~0.294-0.304 ms, entity
  preparation was ~0.112-0.114 ms, capture stayed at ~0.07 ms/frame in model-part
  hooks plus ~0.02 ms/frame in end/pose hooks, and corrupt/invalid/missed-repeat
  counts were all zero. Entities, rain, TESRs, HUD/minimap and the first-person
  hand were visually correct; scene population drift still makes absolute fps a
  noisy comparison.
  The next capture/mirror round removed several pieces of fixed per-entity and
  per-pose work. `GlMirror.rotate` now has exact ±X/±Y/±Z fast paths that skip
  vector normalization, generator-matrix construction and the generic 3x3
  multiply; bridge coverage compares all six signed-axis fast paths with the
  prior generic rotation computation on a non-trivial matrix. Pose compression
  no longer scans node bodies twice for animated poses: exact equality still
  takes the intrinsified idle fast path, but the first mismatch scan now also
  produces the sparse delta masks, and delta serialization updates Java's
  cached-body mirror while writing the wire fields instead of copying them in a
  separate pass. `JavaModelCapture` scopes are pooled instead of allocating a
  scope and cloned entry matrix per render owner; their inverse base arrays are
  reused, and pose-root composition uses an affine-specialized double-precision
  multiply that skips the constant projective row. In the live 165-mob
  validation, steady CaptureTimer windows stayed at ~0.07 ms/frame in
  model-part hooks and ~0.02 ms/frame in end/pose hooks at ~1775-1923 game fps,
  while native ten-second windows logged ~1811-1890 game frames/s,
  ~20.7-21.7 MiB/s consumed feed, ~0.292-0.302 ms mean feed time,
  ~0.113-0.116 ms mean entity preparation, ~796k-852k pose draw-cache hits
  versus ~94k-102k eligible misses, and zero corrupt/invalid/missed-repeat
  records. Entities, TESRs, rain, HUD/minimap and the first-person hand were
  visually correct. As with the prior round, scene drift and the timer's
  centisecond granularity make this primarily a correctness/no-regression
  validation; the win is the removed allocation, matrix and comparison work
  rather than a proven fps delta.
  Rust pose expansion then removed part of the remaining animated-pose cost.
  `Transform::matrix` now uses exact zero/single-axis rotation fast paths (one
  sine/cosine pair instead of three), skips unit-scale multiplies and writes
  translation/rotation/scale directly instead of two full matrix products.
  Pose hierarchy and camera/root composition use an affine-specialized matrix
  multiply that skips the constant projective row. Node-delta replacement
  bodies now move the base body's local-matrix allocation forward when one
  exists: unchanged nodes inherit their matrices, transform-edited nodes are
  recomputed, visibility-only edits do no trigonometry, and the first delta in
  a chain computes exactly the matrices its own draw already needed. Moving the
  allocation avoids retaining one matrix array per historical replacement body;
  a later repeat of the old base can still recompute its cache lazily.
  Regression coverage compares the fast transform and affine multiplication
  with the prior generic math and verifies that edited/unchanged node matrices
  are updated/inherited correctly. In the live 165-mob validation steady
  native windows were ~1834-1879 game frames/s and ~454-460 presents/s, with
  ~20.4-22.7 MiB/s consumed feed, ~0.110-0.111 ms mean entity preparation,
  ~1.14-1.15 million pose draw-cache hits versus ~114k-118k eligible misses
  per ten seconds, and zero corrupt/invalid/missed-repeat records. Java
  capture stayed around ~0.06-0.07 ms/frame in model-part hooks plus
  ~0.02 ms/frame in end/pose hooks. Entities, TESRs, the selection box,
  HUD/minimap and the first-person hand were visually correct. Entity count
  and scene load still drift, so treat this as validation of the removed work
  rather than a precise fps measurement.
  The next entity-preparation round first evaluated a pointer-keyed per-call
  uniform cache with dirty-slot storage writes. It passed its GPU regression
  but regressed live (~0.133-0.137 ms mean preparation versus the preceding
  ~0.110-0.111 ms): animated poses still churned roughly a fifth of the
  lookups, the remaining dirty slots were scattered enough that almost every
  frame fell back to a full storage upload, and the cache/revision/range work
  was pure overhead. That experiment was reverted. The retained preparation
  optimizations instead hash indirect-command inputs through four independent
  FNV lanes before one final ordered fold, scan mesh topologies without
  allocating a missing-work vector on the all-present hot path, and compute
  each call's modelview determinant once for both the lighting and culling
  checks. In the final live 165-mob validation stable ten-second windows were
  ~1715-1781 game frames/s and ~339-360 presents/s with ~57.9-60.2 MiB/s
  consumed feed, zero corrupt/invalid records, and mean entity preparation
  down to ~0.083-0.085 ms from the preceding ~0.110-0.111 ms. The debug view
  was visually correct for entities, TESRs, rain, HUD/minimap and the
  first-person hand.
  Semantic pose replacement is now the default (`rustvulkan.javaModels` falls
  back to `replace` when neither the control file nor property is present;
  `off`/`compare` remain debugging overrides). The default configuration was
  validated with the control file absent: the 165-mob scene still used the
  pose path (zero missed repeats and a large pose draw-cache hit count),
  steady windows were ~1900-1931 game frames/s and ~630-633 presents/s with
  ~0.079-0.080 ms mean entity preparation, and corrupt/invalid records stayed
  at zero. Entities, TESRs, rain, HUD/minimap and the first-person hand were
  visually correct, and the stock instance reached a correct main menu. This
  is a default-path validation, not a performance claim over the prior run:
  the tested scene was already using `replace` through the control file.
  A proposed whole-`ModelBase.render` fast path was investigated and rejected
  as non-generic: vanilla 1.12.2's base method is empty, while every model
  subclass owns its part-selection, conditional-visibility and matrix logic.
  The observed `ModelRenderer` boundary remains the conservative generic
  boundary unless a model implementation can be proven simple.
  Feed coverage accounting is now exact at the submission boundary. With the
  diagnostic enabled, `FeedBuffer.flush` scans the completed batch instead of
  counting records when they are first staged: full GUI draws later rewound
  into references are excluded, spliced replay/world blobs are included, and
  a `GUI_REF` is attributed to the embedded draw-family tag. The stats line
  therefore reports semantic-draw, generic-draw and other bytes/records plus
  nested entries such as `refparticles` and `refguiDraw`. In the wide-IDs
  165-mob scene steady two-second windows showed roughly 17-20 MiB/s semantic
  draw traffic versus only ~1.5 MiB/s generic draw traffic, with total native
  consumption ~21-22 MiB/s and zero corrupt/invalid records. The nested
  breakdown identified the real wire hot spots: particle snapshots ~7-9 MiB/s,
  entity shadows ~3.3-3.6 MiB/s, the compressed pose stream ~5 MiB/s, GUI
  rects ~1.4 MiB/s, GUI text ~0.4-0.8 MiB/s, and generic GUI draws only
  ~0.27 MiB/s. Java capture in the same run stayed around 1956-2017 fps with
  ~0.06-0.07 ms/frame in model-part hooks and ~0.02 ms/frame in end/pose
  hooks. The measurement changes the ordering: the next large feed reduction
  should come from retaining/diffing semantic particle state (ideally moving
  render-frame interpolation into Rust) and then applying the same treatment
  to repeated shadow/pose/GUI state, not from more generic-capture tuning.
Remaining top items: use the new coverage data to reduce repeated semantic
state (particles first, then shadows and other per-render-frame resends),
extend coverage with source attribution, measure and reduce renderer-dispatch
work only where semantic equivalence is provable, and reuse unchanged
composed-subtree matrices or draw data across node-delta replacement bodies;
larger gains need the native stub to become the only GL state tracker.

## What exists

Two Prism instances (RTX 4080, Temurin 25.0.5); `dev-run.ps1` deploys only to the selected instance:

| `-Instance` | Folder | Cleanroom | How it loads |
|---|---|---|---|
| `stock` | `1.12.2 Cleanroom-Rust-Vulkan Mod` | 0.7.14-alpha release | Forge 14.23.5.2864 + CleanroomRelauncher mod (Java 8 launches, relaunches on 25) |
| `wide-ids` (default) | `1.12.2 Rust-Vulkan wide-ids` | local build of `..\cleanroom-wide-ids` | MMC pack (`gradlew publishMmcPackZip`), Cleanroom as the `net.minecraftforge` component, Java 25 directly |

They can't be one instance with a toggle: the MMC Cleanroom component uses the same uids as
Forge (`net.minecraftforge`) and LWJGL (`org.lwjgl`). Saves are deliberately **not** shared —
wide IDs rewrites chunks into its name-based palette format. To update the wide-IDs build: run
`publishMmcPackZip` there, then replace the instance's `patches\` and `libraries\` with the new
zip's (keep `instance.cfg` and `minecraft\`). Currently built from branch
`pr/data-components-0.7.14` in the worktree `..\cleanroom-wide-ids-0.7.14`: `pr/data-components`
(= `pr/wide-ids` + data components) with upstream `origin/main` (0.7.14 + 5) merged in, version
`0.7.15-pr-data-components-0-7-14.26.local`. Merge had no conflicts (a rebase conflicts in the
early commits); `test` 153/153 and `isolatedTest` 171/171 pass. The previous 0.7.9-based pack
is in `PrismLauncher\instance-backups\wide-ids-0.7.9-pr-data-components.21`.

Prism only notices a new instance folder on a rescan of the instances directory; if `-l` says
the ID "resolves to nothing", create and delete an empty folder there.

Toolchain/crates (latest stable as of 2026-11-01): Rust 1.99.1, edition 2024 (newest stable
edition; 2027 isn't in rustc yet); wgpu 30.0.1, winit 0.30.13 (0.31 is still beta), glam 0.34.2,
bytemuck 1.25.2, pollster 1.0.1. Java 25 FFM.

### FFI boundary (minimal crossings)

- **Camera: zero calls.** Rust exposes a 48-byte struct of atomics (`camera.rs`, `rv_camera_block`
  returns its address once). Java writes it every render frame through `VarHandle`s on a
  `StructLayout` using a seqlock (seq odd while writing, release ordering); Rust reads a
  consistent snapshot lock-free. Layout is asserted on both sides.
- **World: zero calls after startup.** `FeedBuffer` (2 MB staging segment) collects
  length-framed records (`u32 tag, u32 len, u8 payload[len]`, format in `protocol.rs`) and
  `NativeRender.submit` copies them straight into the shared `FeedBlock` ring in Rust's
  memory, publishing the `write` cursor once per flush. The render thread drains
  `[read, write)` and publishes `read` back — the SPSC contract needs no locks. A
  `TAG_PAD` record covers ring tails `>= 8` bytes so records never straddle the end.
  The block carries back-channel `corrupt`/`invalid` counters: Java polls them per
  flush and resends — `corrupt` (framing broke) does a world-reset resend, `invalid`
  (record decode rejects) clears dedup caches so dropped records re-emit. Unknown tags
  are skipped by their length for forward compatibility. The ABI is versioned:
  `rv_abi_version` is checked at `NativeRender.load` and the block's `abi` field at
  `rv_init` — a stale dll refuses to run.
- **Sections ship as Minecraft stores them**: palette + the raw `BitArray` longs, read through a
  mixin `@Accessor` on `BlockStateContainer` (`BlockStateContainerAccessor`). Java packs only the
  palette entries (cached per `IBlockState`), not 4096 blocks; a typical section is ~2 KB instead
  of 16 KB. Rust ports `BitArray.getAt` (entries straddle longs in 1.12). Sections on the global
  registry palette (>8 bits) fall back to one packed int per block.
- Remaining exports: `rv_init`, `rv_feed_block`, `rv_feed_block_size`, `rv_abi_version`,
  `rv_last_error`, `rv_shutdown`.

### Java (`src/main/java/com/rustvulkan/`)
- `RustVulkanMod` — client preInit: `NativeRender.load()` (extract DLL, bind exports, map the
  camera block), then registers `WorldFeed` on the Forge bus.
- `NativeRender` — FFM bridge. `start()` runs `rv_init` (spawns render thread + window) on the
  **first client tick**, i.e. after the splash (see gotchas). Maps the `FeedBlock` at `load()`
  after an ABI-version handshake; `submit` publishes staged records into the ring and queues
  recovery into `rescueKind` when the `corrupt`/`invalid` counters advance (polled per flush)
  or a batch is dropped (ring full / bad staging framing). `FeedBuffer.flush` then runs the
  deferred `drainRescue` after submit returns — recovery emits records, so it must never run
  inside `submit` where it would rewrite the staging buffer mid-copy (that re-entrancy
  produced a 4 GB bogus length -> `ready=false` -> the vanilla VBO-upload NPE on chunks built
  without VBO arrays). Any failure stops the feed for the session.
- `FeedBuffer` — the record writer (little-endian, unaligned, tags shared with `protocol.rs`);
  writes `u32 tag, u32 len` headers itself — callers still declare sizes with the tag included.
- `WorldFeed` — `IWorldEventListener` on the client world:
  - `markBlockRangeForRenderUpdate` / `notifyBlockUpdate` → dirty section set (fastutil
    `LongOpenHashSet`; chunk packets trigger the former, same signal vanilla's chunk renderer uses).
  - client tick END: queue dirty sections nearest-first (6 ms budget), then one submit.
  - `ChunkEvent.Unload` → unload record; world load/unload → reset record (discarding anything queued).
  - render tick START: interpolated eye position, yaw/pitch, FOV setting, render distance → shared camera.
  - Block packing (must match `world.rs`): `0` = skip, else `PRESENT(1<<24) | OPAQUE(1<<25)? | 0xRRGGBB`
    (map colour; "air" map colour → glass grey). Skipped: invisible render type, and
    non-full, non-colliding, non-liquid blocks (grass, flowers, torches). Slabs/stairs are full cubes for now.
- `mixin/BlockStateContainerAccessor` — `storage`, `palette`, `bits` (refmap maps them to SRG).

### Rust (`native/src/`)
- `lib.rs` — exports, all wrapped in `catch_unwind`. File logger → `minecraft/logs/rustvulkan.log`,
  panic hook logs there too.
- `camera.rs` — shared camera block + seqlock reader (tests: layout offsets, no torn reads under contention).
- `feed.rs` — shared `FeedBlock` SPSC ring (8 MiB `data`, monotonic `write`/`read` cursors,
  `corrupt`/`invalid` back-channels, `abi`). `Drain` walks the committed window: yields framed
  records, skips `TAG_PAD`/short dead tails, and surfaces framing errors as consumable `Err`s.
  Tests: record order, pad/dead-tail wrap, overrun/sub-header framing errors, Java layout parity.
- `protocol.rs` — per-record decoder (`decode_record` for the ring path, strict `decode` for
  tests/fixtures) + `BitArray` unpacking for both layouts — vanilla 1.12
  (straddling) and 1.16+/Cleanroom wide IDs (padded), told apart by long count — plus uniform
  (zero-bit) sections from wide IDs. Tests: every bit width in both layouts, long counts only
  coincide when layouts are identical, record ordering, malformed input is an error not a panic.
  Verified in game on both instances.
- `world.rs` — mirror (`HashMap<IVec3, Box<[u32; 4096]>>`) + mesher: one quad per visible face,
  faces culled against opaque neighbours (including across section borders) and between identical
  see-through blocks; fixed per-face shading. Unit tests.
- `renderer.rs` — winit event loop with `with_any_thread` (Windows), wgpu Vulkan device. Each frame:
  drain feed → remesh dirty sections nearest-first (6 ms budget) → draw. Camera-relative rendering:
  section-local vertices + per-draw section offset as **immediate data** (`Features::IMMEDIATES`),
  f64 subtraction on the CPU, so no jitter far from spawn. Reverse-Z infinite projection
  (`glam::camera::rh::proj::directx`, wgpu clip space). Frustum (4 side planes) + distance culling.
  Linear fog to sky colour at render distance. Title shows fps / meshes / drawn / pending. Unit tests
  for angle conventions, frustum, projection.

## Build / deploy / run

`dev-run.ps1` does it all: `gradlew reobfJar` (also runs `cargo build --release`), copies + hash-checks
the jar into the instance, launches Prism, waits, prints `[Rust Vulkan]` log lines, `rustvulkan.log`
and the tail of the **Prism console** (read via UI Automation — game stderr only shows up there).
`-NoLaunch` to just build+deploy, `-WaitSeconds N`.

`tools\screenshot.ps1` (run with Windows PowerShell 5.1: `powershell.exe -File tools\screenshot.ps1`)
saves both game windows to `%TEMP%\rv-game.png` / `%TEMP%\rv-debug.png`.

Rust tests: `cd native; cargo test --release`; lint: `cargo clippy --release --all-targets`.

## Gotchas learned the hard way

- **Don't open the debug window during the Forge splash.** Cleanroom shows a "patch mods missing
  (Fugue, Scalar)" confirm prompt on the splash whenever an FML-type mod is present (Fugue and
  Scalar are now installed in the instance, so it no longer appears there); a new window
  stealing focus gets reported as key events, auto-answers the prompt, and Cleanroom's splash thread
  then NPEs (`SplashProgress.warningWarning is null`) → crash. Hence `start()` on first client tick.
- Cleanroom relaunches the game in a child JVM (the `CleanroomRelauncher` process). Look for the
  game process by its windows, not by Prism's command line.
- Cleanroom only discovers mixin configs through the jar manifest (`MixinConfigs`); `reobfJar` doesn't
  inherit `jar { manifest {} }`, so it's applied in `doFirst` (see `build.gradle`).
- Game stderr is not in `latest.log` — check the Prism console (`dev-run.ps1` prints it) or
  `logs/rustvulkan.log`.
- A Rust panic across `extern "C"` kills the JVM; every export is wrapped in `catch_unwind`.
- FFM `SymbolLookup` arena must be `Arena.ofShared()` (calls come from several threads).
- JVM crash dumps (`hs_err_pid*.log`) contain the session token — don't paste them anywhere.
- Mixins on Cleanroom classes need `remap = false`.
- wgpu 30 API notes: `Instance::new(desc)` by value (`InstanceDescriptor::new_without_display_handle()`),
  `get_current_texture()` returns the `CurrentSurfaceTexture` enum, present via `queue.present(frame)`,
  depth state fields are `Option`s, push constants are now "immediates".
- glam 0.34 removed `Mat4::perspective_*` / `look_to_*`; use the `glam::camera` module.

## M2b: textures and real block shapes, owned by Rust (2026-11-02)

Java's per-state work is one definition record (state ids, see `StateTable`): the model
location from the block's state mapper (`ns:path#variant`; `fluid:<still texture>` for fluids;
empty for non-MODEL render types — `ENTITYBLOCK_ANIMATED` blocks such as BuildCraft engines,
chests and signs keep their blockstate variants, but baking them draws a second coplanar model
over the tile renderer's quads; matching `renderBlock`, only MODEL states get a location),
code-only flags, default tint (`BlockColors` with no world), map colour. Tile-less
ENTITYBLOCK_ANIMATED states (piston extensions) are additionally flagged INVISIBLE so the
flat-colour fallback skips them too. Plus the asset roots once per world load. Everything
else is Rust:

- `assets.rs` — reads the roots (zip jars or folders) highest priority first.
- `atlas.rs` — loads every `assets/*/textures/blocks/**.png` (first frame of animated strips),
  shelf-packs a square RGBA8 atlas (vanilla: 478 textures in 512x512, ~20 ms), checker tile for
  missing textures, white tile for flat-colour fallbacks.
- `models.rs` — blockstate (vanilla `variants`, `multipart` with OR/AND/`a|b`, Forge
  `forge_marker` defaults + per-property merge + `submodel` parts — a matching
  `variants.<prop>.<value>` entry with `submodel` contributes an extra rotated part rather
  than merging; BuildCraft frame connections ride on this) → model JSON with `parent` chain
  and `#texture` variables → `FaceBakery`-equivalent baking (vertex order, default UVs, UV
  rotation, element rotation + rescale, x/y variant rotation, rotated cullfaces, directional
  shade).
- `world.rs` — per state: baked model + tint; fluids as a cube of their still texture; anything
  unresolvable falls back to a flat map-colour cube. Quads with a cullface are skipped behind
  opaque neighbours, identical see-through neighbours (glass, leaves) and same-kind liquids.
- Renderer samples the atlas (nearest, no mips); cutout layers discard alpha < 0.5, the solid
  layer ignores texture alpha (vertex colour alpha carries the switch).
- Culling follows vanilla: same-state faces are hidden only for `BlockBreakable` (glass, ice;
  `SELF_CULL` flag), so fancy leaves keep their inner faces; flowers/grass get vanilla's
  per-position offset (`OFFSET_XZ`/`OFFSET_XYZ`, `MathHelper.getCoordinateRandom` ported).
- Focus is the wide-IDs build (`dev-run.ps1` default); stock Cleanroom isn't re-tested for now.

Verified in the stock instance: leaves, logs, birch, flowers and tall grass (cross models),
grass/dirt, water all textured and shaped, 120 fps, no unresolved models in vanilla.

## Baked-quad protocol: Java bakes, Rust meshes (2026-11-14)

The M2b pipeline above was replaced end to end: **Java now sends each state's
`IBakedModel.getQuads` output** and Rust meshes it directly. `StateTable.id`
emits, per state, the unsided `getQuads(state, null)` set plus one sided set per
face (the side doubles as the quad's cull face): each quad is a header
(`side+1 | face+1 << 8 | flags << 16`, ordinals matching `EnumFacing`) and four
`{x,y,z,u,v,rgba}` vertices as raw ints — block-local positions and composed-
atlas UVs exactly as the model produced. Quad flags are `shouldApplyDiffuseLighting`,
"all covered sprite texels opaque" (the occlusion certificate Rust can't compute
without the atlas' pixels), and `tintIndex >= 0`. `model` shrank to `fluid:<still>`
for liquids only; `ENTITYBLOCK_ANIMATED` keeps sending no geometry (its TESR draws).
Fluids additionally carry three atlas-space sprite rects (still/flow/overlay).

Rust (`protocol.rs`, `world.rs`) decodes into `StateInfo { quads: Arc<Vec<StateQuad>> }`,
meshes them with Forge's lighting (`VertexLighterSmoothAo`/`VertexLighterFlat`,
per-face `LightUtil.diffuseLight`), culls sided quads behind hiding neighbours,
and certifies occluders by checking the quads actually close a unit cube. `models.rs`,
the shelf-packed terrain atlas and `Atlas::build` are deleted; terrain samples the
**same composed-layout texture entities use** — `TAG_ATLAS_LAYOUT` sprite rects
stitched from asset PNGs by `atlas::compose_layout`, bound each frame the entity
uploader's version changes (`atlas_bound` key = handle + `upload_version`, so
F3+T re-uploads rebind). The flat-colour cube remains only as a safety net for state
records that arrive without geometry (`fallback_drawn`: full/colliding non-tile
blocks), plus the synthetic unit cube in tests. Custom `IBakedModel`s (OBJ/B3D/
code-built — BuildCraft frames' Forge `submodel` parts included) now render for
free since Java's own baker resolves them.

**Atlas animation is Rust-side now** (2026-11-14): `compose_layout` reads each
sprite's `foo.png.mcmeta` through the asset roots and collects an `SpriteAnim`
schedule (frame order/times, `interpolate`) plus the uncropped strip for every
animated sprite. `TextureCache::animate` ticks them on a 50 ms wall clock (the
client-tick rate), writes the current frame — RGB-lerped and alpha-kept exactly
like vanilla's `interpolateFrame` — into the CPU copy's level 0 and the sprite's
own mip chain, and queues the rect as an ordinary region update; the GPU path
re-uses `patch_texture`'s per-tile mip regen. Java's `EntityTextures.subImage`
skips atlases shipped via the layout record (`LAYOUT_ATLASES`), and a
`TextureMap.updateAnimations` HEAD cancel (`TextureMapMixin`) drops the whole
per-tick sprite lerp + upload loop for those atlases — the GL atlas simply
stays frozen at its stitched frame, which nothing visible samples. Known
drift: the wall clock keeps animating while vanilla's client tick would pause
(menus, in-game pause); a mod painting pixels directly onto the GL atlas is no
longer captured (same caveat the layout path already had).

`EntityTextures` atlas path: `blocksAtlasId()` queries `TextureMap` every call
(F3+T's new GL name is recognised immediately — a stale cache let the rebuilt
atlas take the readback path unmarked, leaving terrain on deleted pixels).
`emitAtlasLayout` is tri-state: `RETRY` (mid-stitch empty table / ring headroom)
defers to the next bind; `FALLBACK` (sprite table unreadable) keeps the old
marker+readback; `NOT_ATLAS` captures plainly so a reused GL name is never
mislabelled as the atlas.

Verified live on the wide-ids instance: `atlas 8: stitched 1477 sprites at
1024x512`, terrain bound at 5 mip levels, ~20 k meshes, chests/ender chest/
enchanting book/rain/GUI all correct, 0 corrupt records.

## Known limitations

- No lighting/AO; translucent blocks drawn as cutout; no mipmaps (distant shimmer).
- Biome tint: Java classifies each state's colour handler once with `TintProbe`: it calls the
  real handler with the real world at a real position and observes Forge's
  `BiomeEvent.GetGrassColor/GetFoliageColor/GetWaterColor` (never changing them); biomes that
  skip the events are caught by matching the result against `BiomeColorHelper` at that spot;
  anything still unexplained that differs from the world-less answer is `TINT_CUSTOM`, whose
  real per-block colours Java sends as tint records (only for those states). It also sends
  each chunk's biome id per column once and each biome's three colours once (at y=64, so swamp
  noise isn't modelled). Rust blends 3x3 columns like `BiomeColorHelper`. Handlers that aren't
  biome-based (redstone power, spruce/birch constants, stems) keep the fixed default tint, which
  for state-dependent ones (redstone, stems) is the no-world value.
- Actual states (`getActualState`: tall flowers, doors, fences, snowy grass) are computed Java-side,
  but only for blocks whose class overrides it, and sent as override records / set-blocks; a
  change refreshes the 6 neighbours. Not refreshed yet: cells on a section border when the
  neighbouring section arrives later (e.g. a fence at a chunk edge connecting into a new chunk).
  Neighbour refreshes are sent even when unchanged (Rust ignores them) — cheap, could be filtered.
- No `uvlock`; `getQuads` randomness is baked at 0 (CTM-style per-position
  variation won't appear — same seam the Rust baker had).
- Fluids render with level heights, flow and overlays; animated sprites tick on
  the Rust side from `.mcmeta` schedules in the composed atlas (see above).
- Initial load is bounded by the 6 ms/tick Java budget (a few seconds at render distance 12).
- Closing the debug window stops the render thread for the rest of the session.

## GL state stream + Java mirror (2026-11-08)

The zero-cost capture redesign (`docs/PLAN-GL-SHADOW.md`) now covers the full fixed-function state.
Java `gl.GlStream` forwards and records state deltas (`TAG_GL_STATE`, tag 45) for `GlStateManager`
(plus inner classes — `$BooleanState` issues every `glEnable`/`glDisable`), `OpenGlHelper`,
`gluPerspective` in `EntityRenderer`/`GuiEnchantment`/`GuiMainMenu`, and all non-excluded call sites
via `GlStreamTable`; mod call sites still hit `GlProxy` first (immediate-mode/list capture), which
delegates state ops back to the stream. `gl.GlMirror` consumes every op (including buffered
display-list ops, replayed in call order) and tracks: matrix stacks per mode and texture unit,
enables, per-unit texture bindings and tex-env parameters, viewport/scissor/depth range,
front+back stencil, lights and material, current program, colour/normal/texcoords. It resyncs from
real GL at render-tick start and verifies at frame end (drift fields logged if any diverge).

All hot capture paths read the mirror instead of querying GL: `GuiCapture` probes, `drawFlags`,
`writeDraw`/`writeStage`, matrices/colour/normal; `EntityCapture` call probes and full records;
`EntityDrawState.writeState` (legacy query fallback kept for when the stream is not live);
`EntityTextures` hot-path unit/enable/binding checks. Real GL queries remain only in cold paths
(first-time texture readback) and the frame-end verifier.

Light semantics fix (same day, after the mirror rollout): `glLight(GL_POSITION)` values are
transformed by the **modelview at call time** — GL stores light positions in eye space. Vanilla
enables standard item lighting under the GUI's `scale(1,-1,1)` flip, so storing the raw direction
left inventory items lit from below (flat/dark blocks). `GlMirror.light` now multiplies
`GL_POSITION` vectors by the current modelview before storing; item-block shading in the debug
view is pixel-identical to vanilla. The frame-end verifier covers light position/diffuse/ambient,
light-model ambient and material emission, comparing floats with a small epsilon: the mirror's
float matrix math lands within a few ULPs of the driver's (observed diffs ~1e-7), which exact
comparison reported as drift despite correct output. Current normal/texcoord are deliberately not
verified — `GL_CURRENT_NORMAL`/`GL_CURRENT_TEXTURE_COORDS` become the last array-draw element, a
semantic no call stream can model; records keep using `GuiCapture.imNormal` for normals.

**Measured** (scripted scene, `logFps=true`): idle fps ~85-91 → ~360-424; F3 + creative inventory
fps ~40 → ~285-325. Capture cost per frame: GUI ~12 ms → 0.06 ms, entity ~7 ms → 0.04-0.26 ms.
Rust-side verification: 0 mismatches across ~700-950k full records per 10 s window, 0 unknown ops,
0 drift warnings. Vanilla without the mod runs ~585 idle / ~420 inventory, so remaining overhead
vs vanilla is the game's own GL work plus feed traffic, not capture.

The `TAG_GL_STATE` delta stream + Rust-side verifier are now **opt-in** (`-Drustvulkan.glVerify=true`,
default off): the Java `GlMirror` still supplies capture, but the ~800K op-words/sec feed records and
the Rust replay/check are skipped in normal runs. `GlStream.reserve` is the single gate — with it off,
no tag-45 records are emitted and Rust's mirror simply stays dormant.

**Suppression-aware state elision.** While a suppressed onscreen scope runs (`dropping()`:
suppress token live, not compiling a list, not offscreen), `GlStream` wrappers still feed the
mirror and the semantic records but skip ~55 draw-only real GL calls — the hidden framebuffer
is masked so executing them is pure waste. `GuiCapture.syncElide` mirrors `dropping()` into
`GlStream.setElide` at every scope/offscreen/compile transition; foreign threads always keep
real GL. Never elided: active-unit selection, texture binding, viewport (still feeds
`GuiCapture.viewport` for offscreen detection), attrib push/pop, display-list compile/call/
delete — everything readbacks or FBO passes depend on. Measured live: entity capture ~177 →
~13 calls/frame, GUI ~267 → ~29 calls/frame.

2026-11-14 follow-up: the draw *submission* points got the same `dropping()` gate —
`WorldVertexBufferUploaderMixin` (already had it), `GlStateManager.callList`
(entity/model display-list replays), `VertexBuffer.drawArrays` (VBO draws like
BuildCraft's `StaticMesh` quarry arm/lasers/frame bars), and `GlStream`'s
`glCallList(s)` replay. `GuiCapture`'s projection/modelview/viewport queries for
line/point expansion now read `GlMirror` stacks while `GlStream.live()`, keeping
the `glGetFloatv` fallback only for foreign threads.

Nothing pushes elided state back to the driver, so after the first elided call the driver is
**permanently stale** for those fields (`GlStream.driverStale`, sticky). Two consequences:
`GlMirror.resync` self-guards and never pulls driver→mirror again (the mirror is the logical
truth capture wants), and `GlMirror.verify` then only compares never-elided fields — active
unit, per-unit bindings, viewport — which is precisely the state readback paths depend on;
the full field check still runs in sessions that never elided. Before this, verify reported
intentional divergence as drift (1.4k+ false fields) and a post-elided-frame resync could
import stale driver values into the mirror.

Related gating (same pass): `capture cost` was already under `logFps`; native `entity probe`
now needs the `entityprobe` debug token in `rustvulkan-debug.txt`, and `gui state dedup` shares
the `stats` token — `entityprobe`/`stats` are opt-in, off by default.

**Ops-stream as production draw format — deferred (deliberate).** The op stream can
reconstruct per-draw state Rust-side (~16-32 B/draw vs 168/332 B records), and the replay
engine already exists as the verifier. But the expensive part is already paid: mirror updates
happen per wrapper call regardless, and tag-40 dedup collapses repeat draws to 8 B. Making
draw correctness depend on perfect op-stream fidelity (one missed op silently corrupts every
later draw) trades a robust self-contained format for feed-bytes only. Its real niche is
post-GL teardown, where "ops" become semantic state-set records — a redesign, not a format
swap.

**Camera-move cull deadband.** `Visibility::prepare_culled` used to re-run the full
~20K-section distance/frustum/occlusion pass (plus opaque and translucent sorts) on *any*
view change — at uncapped Java fps every sub-pixel mouse delta forced a re-cull, which was
the dominant per-frame cost while turning (stationary → cached → ~3000 fps; moving → full
cull per frame → stutter). The cull now skips while the eye moves < 1 block and the
projection drifts < 0.02 matrix-units; when it does run, the frustum planes and distance
limit expand by `2.0 + 0.04 * view.distance` + the eye deadband, covering the window's
worst-case boundary drift — sections entering the true frustum mid-window are already in
the list, so no edge popping. Mesh/occlusion changes still invalidate immediately.
Diagnostic aid: any frame whose wall time exceeds 40 ms logs a `slow frame` line naming the
phase (feed/prepare/draw/acquire), rate-limited to 2 s.

## Next

1. (done) Biome tint.
2. Actual state for connected blocks (Rust-side rules for vanilla fences/panes/walls; Java fallback for mods).
3. Mipmaps with per-tile padding; animated textures (`.mcmeta`).
4. M3: lighting (sky + block light in the mirror), smooth lighting/AO, translucency pass, occlusion culling.

## Parity checks against the game (2026-11-02)

Measured with `tools/compare.ps1` (resizes the debug view to the game's client size, captures both,
reports per-pixel differences) in frozen noon light, using the dev automation in
`rustvulkan-dev.properties` (`autoJoin`, `commands`, optional `probe`/`probeOffset`/`standInWater`).

- Light data, Forge `BlockInfo` light matrices and final vertex output (colour bytes, lightmap
  coordinates) are identical to the game's for grass, water surface, riverbed and underwater walls
  (`-Drustvulkan.probe=true` logs both sides for the block under the player).
- Fixed from these checks: liquids report the brighter of their cell and the cell above
  (`BlockLiquid.getPackedLightmapCoords`), so faces under water are no longer 3 levels too dark;
  the camera uses the game's effective FOV (`getFOVModifier`) and sits 0.05 behind the eye
  (`orientCamera`); the atlas samples its base level by default (with mip sampling on, flat
  surfaces came out ~7% darker than the game; the mip chain is built and the `mips` debug flag in
  `rustvulkan-debug.txt` enables it).
- Sky, sun, moon, stars, clouds: 96% of pixels within 8 levels. Terrain and water: within 1-4 levels
  mean; remaining differences are texel registration at block edges, not colour.

### Optional acquisition profiling

Build a diagnostic jar with `./gradlew.bat reobfJar -PrustvulkanAcquireProfile=true`
(or the native library with `cargo build --release --features acquire-profile`).
The normal build compiles out this collector. A diagnostic build also needs the
`profileacquire` token in the instance's `minecraft/rustvulkan-debug.txt` runtime
flags file. Preserve any existing flags and restore the file after capture.

The collector enables a thread-scoped tracing subscriber only around acquisition.
It measures wgpu-hal's `Device::wait` and `vkAcquireNextImageKHR` scopes separately,
without changing synchronization, validation, presentation mode or frame latency.
Reports give matched/attempted samples and mean/approximate-p99/max CPU wall times
for complete pairs; absent, duplicated, nested or incomplete scopes are not treated
as zero wait. The residual includes other acquisition work and instrumentation.
An availability line distinguishes normal and diagnostic binaries.

Profiling adds overhead. These are diagnostic scope timings, not isolated driver
blocking times or an FPS benchmark comparable to an ordinary build. Warm up before
sampling and check coverage. An adapter/window regression verifies both real Vulkan
scopes across runtime activation changes; it is not a Minecraft bottleneck result.

Additional opt-in runtime controls are `borderless` (the Rust debug window only),
`latency1`, `latency2`, and `latency3`. The normal request is now 1, prioritizing lower
buffering; `latency2` restores the former request. Explicit values take precedence
in ascending order if several tokens are supplied. These are wgpu frame-latency
requests, not measurements of input-to-display latency or guarantees of the actual
image count: the backend clamps them and the Vulkan driver may allocate more images.
Reports include the requested value and borderless state. The earlier throughput
comparison showed no reliable advantage from requesting a larger queue.

After acquiring an image, Rust drains newly arrived feed records and reads a fresh
coherent shared camera. Culling, translucent sorting, uniforms and entity rebasing
use that camera; incomplete entity frames remain unpublished. Early feed draining
still runs on skipped acquisitions. This avoids unnecessarily holding the pre-wait
camera/pose state, without predicting simulation or changing Java callbacks.

GPU timing now also reports a draw-through-present-transition interval and its
paired after-encoder tail. On devices supporting encoder timestamps, a sampled
query/resolve-only command buffer follows the draw buffer in the SAME submission,
so it observes wgpu's appended surface transition. It does not move the barrier or
add a submission. The tail includes command-boundary/scheduling effects; neither
interval measures OS presentation or display completion. Pass-only timing remains
available without encoder timestamps; unavailable intervals report n/a.

A maximized 3840x2054 normal-build capture (Nov 5) collected 4,058 paired GPU
samples over 64,915 attempts. The after-encoder tail averaged about 0.001 ms;
per-window approximate p99 was 0.002 ms and the largest observed sample 0.004 ms.
The wider GPU interval was about 0.297-0.298 ms, while acquisition remained
0.777-0.824 ms across phase means. That particular transition/timing tail is too
small to explain the acquisition wait; other GPU, driver and OS presentation work
is not ruled out. Available RAM stayed above 6 GiB during recorded warm-up/capture.
Requested latency 1 -> 2 -> 1 gave approximately 830 -> 815 -> 794 presentation
requests/s: the return control shows drift, so this is not an FPS win or an
input-to-display latency measurement. Default 1 reflects the lower-buffering
priority, with latency2 available as fallback.

For backend diagnosis, the startup-only debug token `dx12` selects wgpu's DirectX 12
backend instead of Vulkan. Restart the client to change it. Vulkan remains the
normal backend; a failed D3D12 initialization does not silently fall back. Startup
logs identify the actual adapter/backend and driver. The existing GPU regressions
can select D3D12 with `RUSTVULKAN_TEST_BACKEND=dx12`; unset (or vulkan) retains Vulkan.
The acquire-profile scope collector is Vulkan-specific and must not be interpreted
as a DirectX 12 acquisition breakdown.

The same-build Windows backend comparison (Nov 5) used direct AutoNoVsync,
requested latency 1, 3840x2054, the RTX 4080, and a monitored game-foreground state.
Vulkan -> D3D12 -> Vulkan controls used the same captured camera pose and 863
visible opaque sections. These are native presentation requests, not displayed FPS.

| Configuration | Native requests/s | Acquire ms | CPU encode ms | GPU encoder ms |
|---|---:|---:|---:|---:|
| Vulkan direct, first/return | 922 / 948 | 0.673 / 0.649 | 0.207 / 0.199 | 0.280 / 0.279 |
| D3D12 direct, first/return | 1129 / 1126 | 0.343 / 0.339 | 0.293 / 0.298 | 0.288 / 0.288 |
| D3D12 batched | 1210 | 0.336 | 0.241 | 0.297 |

D3D12 direct reduced acquisition time substantially and improved native request
rate by about 19-22% against the Vulkan controls, despite higher CPU encoding cost.
Its first capture briefly reached 3309 MiB available RAM; the direct return capture
reproduced the result with at least 6203 MiB available. Batching saved CPU encoding
but added GPU encoder work. It also coincided with a lower Java snapshot rate:
289/s versus 306-315/s for D3D12 direct (Vulkan controls 313-330/s). Do not call the
batching gain an input-latency improvement or silently make it the default.

This supports using wgpu's D3D12 backend as a Windows performance option before
rewriting for raw Vulkan. It does not isolate whether the remaining difference is
in wgpu's backend, the driver/WSI path, or GPU scheduling alongside Java/OpenGL.
The GPU interval remained about 0.28-0.30 ms and still needs a workload breakdown;
CPU acquisition and GPU intervals overlap across frames and must not be summed.
All nine GPU regressions passed independently on Vulkan and D3D12; strict Clippy
passed. Normal defaults remain Vulkan/direct/latency1, with dx12 opt-in.

Nsight Systems 2026.3.2 initially required registry-write permission to register its
Vulkan layer. The user approved elevated profiling and setup succeeded. NVIDIA's
layer remains registered but requires ENABLE_VK_LAYER_NV_nsight_sys=1, so it is
inactive in ordinary launches. Profile Prism's process tree directly: an elevation
wrapper around Java does not preserve Prism's stdin launch protocol reliably.

Nsight's batch mode recorded only one Vulkan GPU workload in both the small probe
and the first live capture. Individual mode recorded 133 workloads in the passing
surface regression and 3402 in the second live trace. Both live captures nevertheless
aborted on the RAM guard (2622/2686 MiB available), after approximately 0.62/0.60 s.
They are explicitly invalid as steady-state performance samples. Low available RAM
alone does not prove paging, and its source was not isolated. Windows Performance
Toolkit was absent, preventing merged ETL output; SQLite WDDM records were exported.

The second partial trace's interior range contained 500 complete multi-command-buffer
submission groups. The longest GPU buffer interval had median 0.293 ms; the sum of
other buffer intervals had median 0.003 ms. Rare larger groups (31/500) had more extra
GPU work, coinciding in frequency with our 1-in-16 timing samples. This suggests a
controlled check of diagnostic overhead: gpu_timing.rs resolves/copies query data
AFTER its last timestamp, so that work is outside the through-present measurement.
Do not infer its normal cost from this memory-limited, externally instrumented trace.

Acquisition in that partial trace was bursty (API median 0.004 ms, p95 1.902 ms).
This does not establish normal presentation pacing or identify driver/compositor
causality. No per-terrain/entity GPU split or input-to-display latency was obtained.
Keep the earlier normal-build backend comparison separate from these partial traces.
Frozen diagnostic summaries, raw reports, and metadata are under build/tmp/nsys-*.
All test clients/profiler sessions were closed normally, options/properties/launcher
configuration restored, temporary flags removed, and Prism reopened unelevated.
Vulkan/direct/latency1 remains normal; D3D12 remains an opt-in Windows option.

### Vulkan-first direction and next code review (Nov 5)

Matthew prefers Vulkan as the primary renderer for portability. Keep Vulkan/direct/
latency1; retain D3D12 only as an optional comparison backend. The Windows matrix
is evidence about this configuration, not a reason to change the project's backend
priority or a guarantee that Vulkan can match it without further work. macOS uses
Metal natively; Vulkan there requires a translation layer such as MoltenVK.

The code audit found these concrete next targets:
- Sky::prepare (sky.rs288-407) rebuilds draw lists/uniform scratch storage and writes
  uniforms every native frame, even with identical inputs. Dynamic sunrise/void
  geometry is also rebuilt/uploaded when present; cloud cell geometry is already
  static. Cache prepared sky data using all actual inputs (view projection, eye/
  offset, fog, view distance, full sky state) and invalidate on resource recreation.
  This is confirmed redundant work on reused state, not a measured FPS gain.
- GPU timing is enabled automatically on supported devices, samples1/16, and resolves/
  copies results after its final timestamp. A true timing-disabled control and a
  low-overhead workload breakdown should precede causal performance claims. The
  current render-pass timer includes sky, opaque terrain, entities, clouds, and
  translucent terrain; it is not a terrain-only measurement.
- Visibility::prepare_for (renderer.rs448-482) uses distance/frustum culling and
  front-to-back ordering, with no whole-section occlusion rejection in that path.
  Conservative section occlusion is a larger opportunity to reduce GPU work and
  draw encoding. GPU-driven frustum culling alone would move the same decisions
  to the GPU without eliminating geometry hidden behind other terrain.
- Main draw submits uploads/drawing/timing together once. Reconfiguration is gated
  by resize/policy changes or lost/outdated surfaces. Vulkan HAL acquisition waits
  protect semaphore/image reuse; removing them is not a synchronization fix.

Portability remains implementation work: bundleNatives currently packages only
rustvulkan.dll, while the render event loop runs on a worker and enables winit's
any-thread mode only on Windows. Vulkan support alone does not make the current
mod ready for Linux/macOS/Android. These are static findings, not platform test results.
No deployment, live capture, or rendering/synchronization change accompanied this audit.

### Prepared-sky reuse and timing-off control (Nov 5, implementation)

`SkyRenderer::prepare` now caches its produced draws behind a complete input key
(view projection, eye position, offset, fog, view distance, all 19 sky-state
floats). Identical inputs skip CPU draw-data preparation, uniform writes, and
dynamic sunrise/void geometry uploads entirely; draws are still encoded each
frame. `set_textures` invalidates the cache so resource reloads always prepare
again. The startup-only debug token
`nogputiming` requests no timestamp features: no query pools, resolve buffers,
or sampled work are created, and timing availability reports false. GPU timing
remains enabled by default at its existing sampling. These are confirmed
redundant-work removals, not measured performance claims; they were verified by
unit tests and a GPU regression comparing cached vs always-rebuilt frames
byte-for-byte. Not deployed or benchmarked.

### Conservative section occlusion (Nov 5, implementation)

Terrain sections can now be culled by CPU portal connectivity, disabled by the
runtime debug token `noocclusion` (same one-second polling as batching; the
feature is on by default and the token is absent unless set). Each remesh
publishes occlusion metadata alongside the mesh — including for fully hidden
sections that emit no geometry. A section only occludes through its certified
cells: each block must be `OPAQUE | FULL_CUBE` on the solid layer with no
offsets and a baked model containing all six outward unit-cube faces
(`models::closes_unit_cube`) to count as an obstacle; uncertified cells simply
stay open, so partially solid sections can still block some face pairs. The
strict fallback disables occlusion globally while any placed
OPAQUE-but-uncertified state exists (including floating-rotated models), since
the mesher hides faces against opaque neighbours regardless of actual shape.
Open-cell connectivity uses 26-neighbour flooding (corner leakage is
intentional); traversal is axis-monotone from the effective camera section
through up to 26 neighbour directions, bounded to a cube around the view
distance. Reached wall sections always draw; only unreached ones are culled
from both opaque and translucent lists inside `Visibility::prepare_culled`
(ordering preserved).

Safety gates all fail open: `noocclusion`, unsettled remesh work, unsafe camera
(non-affine/singular/reflected/non-finite view or projection, eye within 0.01
of a section boundary, or OPAQUE voxels intersecting the padded near-plane
AABB — covers inside-solid and noclip), oversized queries, and
absent/unbounded metadata. Supporting fixes: `StateDef` remeshes palette
users + neighbours on real changes, `Overrides` dirties neighbours for
boundary cells, `UnloadChunk` dirties surviving neighbours, and reset clears
GPU meshes/occlusion maps even for sections emptied beforehand. Diagnostics
(state/reason + culled counts) appear in the existing periodic report only.
No GPU synchronization, readback, or submission changes; no measured
performance claim, no acquisition/FPS improvement was measured.

`gpu_section_occlusion_matches_unculled` (Vulkan) exercises the real path:
actual `World::mesh` occlusion metadata, the real terrain shader, and the real
`Visibility` lists on two offscreen targets — closed wall (target culled,
culled==full bytes), opened tunnel (target returns), resealed voxel,
translucent glass corridor, inside-solid and near-clipped camera fallbacks,
and an around-the-wall sightline. Plus unit tests covering connectivity,
traversal, certificates, invalidation, and camera safety. Not deployed.

Final validation of section occlusion: 70 focused unit tests across
occlusion/world/renderer and strict all-target Clippy passed. All seven GPU
cases actually render and read back both paths; the near-clip case keeps the
eye in air at z=0.02 while the wall face at z=0 falls inside the 0.05 near plane.
Tests also cover actual partial/oversized resolved models, valid traversals
at integer limits, and visibility ordering/batch membership. Traversal retains
bounded indexed scratch and only stores reached metadata records; it reuses
results within a camera section while topology and safety gates remain unchanged.

### Implemented-review fixes (Nov 5, code review follow-up)

Two latent bugs and three redundant-work items found by code review:

- **Quarter-turn model variants** used trig matrices: float residue made
  ordinary rotated opaque cubes fail `closes_unit_cube`, silently disabling
  occlusion globally. `models::variant_rotation` now builds exact signed-axis
  matrices for integer 90° variants (arbitrary/element rotations still fall
  back to trig and still require an exact cube certificate). Proven red (`x=0,y=90` failed the
  certificate through real `Models::bake`), then green for all 16 combos.
- **Sky uniform capacity** `SLOTS=10` silently dropped draws: the base camera
  needs 5 sky + 6 fancy-cloud draws and below-horizon states need 7 + 6 = 13.
  SLOTS is now `MAX_SKY_DRAWS + MAX_CLOUD_DRAWS` (7+6); the shared
  cached-vs-reference GPU fixture could not see this — independent draw/slot
  count assertions reproduce the failure with ten slots.
- Sky `prepare` misses now reuse capacity in the frame's draw lists and
  retained uniform/dynamic scratch. Small geometry-helper allocations remain.
- `World::mesh` only computes `light_matrix`/`flat_lights` when a quad
  actually survives face culling (once per block); fully hidden blocks and
  the dedicated fluid path no longer prepare unused generic lighting data.
- `Blocks::Uniform` sections compute occlusion metadata directly instead of
  scanning 4096 identical cells; mixed storage stays cell-exact.

No FPS/acquisition measurement or claim; strict unknown-model fallback still
disables occlusion for uncertified opaque models. Not deployed.

Verification of this review batch: 167 unit tests passed (13 opt-in tests
ignored), strict all-target Clippy passed, and both focused Vulkan regressions
passed: 21 sky image comparisons with independent draw-count assertions and
seven section-occlusion image comparisons. The model regression covers all
16 quarter-turn combinations and the real World metadata path. Restoring
previously omitted sky/cloud draws can add GPU work in affected scenes.

### Fog + ambient-occlusion parity (Nov 5, first lighting parity stage)

- **GL fog state is captured at the pass, not synthesized.** `FogCapture`
  (called from `RenderGlobal` mixin HEADs: `renderSky` after `setupFog(-1)`,
  `renderBlockLayer` on `SOLID`) reads actual `GL_FOG_MODE` (LINEAR/EXP/EXP2),
  start/end/density, `GL_FOG_COLOR`, and the `GL_NV_fog_distance` coordinate
  policy (eye-plane absolute vs radial) — including whatever Forge/blindness/
  water overrides installed — and publishes an 8-float snapshot per channel at
  camera offsets 1248/1280 (ABI now 1320, +u64 surfaceSize). Disabled world fog publishes mode 0;
  `-1` is the unpublished sentinel. Unrecognized/nonfinite snapshots are
  dropped rather than fabricated; `resetWorld` resets the sentinel, not
  per-frame. Before publication, terrain falls back to vanilla linear
  `0.75*viewDistance..viewDistance` and sky to `0..viewDistance`.
- `fog.wgsl` (`fog_distance`/`fog_visibility`/`apply_fog`, modes 0–3) is
  shared by terrain (`Globals` 176 B), sky (`DrawUniform` 256 B, `misc.w`
  alpha ref) and entities (frame-level `Environment` UBO at group0 binding 3).
  Sun/moon/stars/sunrise are unfogged like vanilla; clouds use the world fog.
- **Entities** carry a `FOG` state bit (bit 13, uniform-only — never in the
  pipeline key) read from `glIsEnabled(GL_FOG)`. The `Environment` uniform
  holds the frame projection's inverse (validated finite) so fog distance
  recomputes in true eye space even when poses are re-based; `set_fog` writes
  only on change and never invalidates the pose cache.
- **Ambient occlusion** is feed record tag 34 (`u32` 0/1) sent on first frame
  and on change; `World` retains it across resets and dirties all sections
  when it flips. Off = flat lighting.
- Tests: `gpu_fog_matches_fixed_function_cases` (Vulkan, ignored) verifies
  quantized fixed-function outputs ([110,70,120] linear midpoint, [86,62,141]
  EXP/EXP2/radial), entity FOG-off, pose re-basing, and cache reuse through
  the real terrain shader + real `EntityRenderer`. These are formula checks,
  not vanilla screenshot parity — no universal pixel-parity claim yet.
  `CameraBridgeCheck`/`EntityBridgeCheck` generate `camera-environment.bin`
  and `ambient-occlusion.bin` fixtures consumed by ignored native tests.
- Not deployed. GUI items, digging cracks, and entity ground shadows remain
  pending user features.

Verification of the fog/AO stage: `./gradlew.bat entityBridgeCheck` passed
(fixture bins generated), 170 unit tests passed (16 opt-in ignored), strict
all-target Clippy clean, and the ignored Vulkan regressions passed: the
deterministic fog cases (exact quantized LINEAR/EXP/EXP2/radial outputs,
entity FOG-off, pose re-base, and a real fog-only change that reuses the pose
cache), the 21-phase cached-sky comparisons, the seven-phase
section-occlusion comparisons, and both terrain-batch GPU comparisons after
the `Globals` layout change. These are fixed-function formula checks -
distinct from live vanilla pixel parity, which remains unmeasured.

### Terrain sampler parity (Nov 5, follows captured per-layer GL state)

- **`TerrainSamplingCapture`** (HEAD of `renderBlockLayer` for every layer,
  alongside the SOLID fog capture) reads the block atlas's actual
  `GL_TEXTURE_MIN/MAG_FILTER`, `GL_TEXTURE_MIN/MAX_LOD`, `GL_TEXTURE_LOD_BIAS`
  (clamped to the queried `GL_MAX_TEXTURE_LOD_BIAS`), and `GL_TEXTURE_MAX_LEVEL`
  on the default texture unit — the values vanilla's per-layer `setBlurMipmap`
  and animated uploads actually left behind, not a policy inferred from
  `mipmapLevels`. Change-gated; logs once per layer after reset; non-atlas or
  non-zero-base-level states skip with a once-only diagnostic (no custom-atlas
  claim; normalized in-atlas UVs only).
- Feed record tag 35 (36 B: layer 0..3 + seven fields incl.
  `GL_TEXTURE_MAX_ANISOTROPY_EXT` as f32 → `anisotropy_clamp`, mipped layers
  only). `World` holds
  `[Option<SamplerState>;4]`, cleared on reset, never remeshes. `Gpu` keeps 4
  samplers + effective states; `sync_terrain_samplers` recreates only slots
  whose sampler-relevant state changed (bias compared zeroed — it lives in
  `Globals`) or whose available level changed, then rebinds the terrain group.
  No atlas/mesh/visibility invalidation. The `mips` debug token forces the
  full chain on layers 0/1/3 as an explicit override; entity-fire atlas keeps
  its own sampler policy.
- WGSL picks the layer from vertex-alpha codes (0/~0.502/1/~0.251) and uses
  `textureSampleGrad` with derivatives scaled by `2^lod_bias` — computed before
  the layer branch. `Globals` is now 192 B; bindings 2/5/6/7 = layers 0-3.
- Tests: `gpu_terrain_sampling_follows_layer_states` (Vulkan, ignored) uses the
  real shader/layout/helpers: 3-level red/green/blue atlas, per-layer states,
  sampler-only changes, LOD bias (+1/+2 effective LOD), and NEAREST_MIPMAP_LINEAR
  at lod 1.5 (`[15,95,120,255]`). Both `terrain_batch` GPU tests now use the
  shared helpers. Formula/state coverage only — no live-scene parity claim.

Verification: `entityBridgeCheck` passed (emits `terrain-samplers.bin`);
`terrain_samplers_java_fixture_decodes` + the five ignored Vulkan regressions
(new sampling, fog, section-occlusion, both terrain-batch) passed; strict
all-target Clippy clean. Java GL reads are source-reviewed — not exercised by
the headless bridge. Not deployed; no FPS claims.

### Entity ground shadows via captured dynamic geometry (Nov 5)

- **Vanilla shadow generation stays in Java**: `Render.renderShadow`'s size/child/
  distance/brightness/Forge decisions, tessellator, texture bind, blend and
  depthMask all still run. `RenderMixin` scopes the entity
  (`ShadowCapture.begin/end`); the generated `POSITION_TEX_COLOR` BufferBuilder
  is captured by `EntityCapture.captureGeometry`/`captureDynamic` onto stable
  native handles (`DynamicMesh`, RESET+GL_LIST records only on actual geometry
  change). `GL_CURRENT_NORMAL` is appended as a normal3 attribute since the
  shadow format has none. Only the actual `glDrawArrays` in
  `WorldVertexBufferUploader.draw` is suppressed
  (`WorldVertexBufferUploaderMixin`), and only for replaced bodies whose
  capture fully succeeded — every unsupported draw keeps the vanilla fallback.
  preDraw/postDraw/buffer.reset hooks are intact.
- **Native retained lists are now dynamic-capable** (`entities.rs`): `invalidate()`
  marks ids dirty without dropping buffers; `update_list` rewrites in place,
  grows to power-of-two capacity, drops invalid replacements (no stale
  geometry); absent ids retire through the existing retain path. No
  culling/order/cache changes.
- Tests: `ShadowBridgeCheck` (Unsafe-built BufferBuilder, byte-exact +
  normal-append + change/retire/rejection coverage; no GL context), native
  `shadow_geometry_java_fixture_decodes` + ignored Vulkan
  `gpu_dynamic_lists_reuse_buffers_and_retire` (in-place/grow/shrink/
  invalid/retire through the real EntityRenderer). Headless coverage is pure
  helpers; mixin/GL suppression is source-reviewed, not headless-tested.
  Not deployed.

- **Lighting-order fix (same stage)**: the entity shader clamped the lighting
  factor at 1.0 before multiplying vertex colour, then modulated the texture —
  darkening bright faces on coloured models. GL COLOR_MATERIAL instead
  multiplies ambient+diffuse by the vertex colour, clamps that primary RGB
  per-vertex, then lets the texture modulate. `vs_main` now computes an
  unclamped `0.4 + 0.6*max(dot)` and writes `clamp(color*shade)`; the `shade`
  varying is gone. The same run includes the `Material.opaque` FOG-bit fix so
  real native poses carry the actual `glIsEnabled(GL_FOG)` state.

### CPU-origin texture regions for animated entity textures (Nov 5)

- `glTexSubImage2D` RETURN now feeds a region record (tag 36) instead of always
  forcing a full readback on next bind — but only when the texture is already
  shipped this Java frame (SENT+VERSIONS+DIMENSIONS known) AND its versioned
  handle has not been drawn with yet (`FRAME_HANDLES` guard), with the
  supported BGRA+8_8_8_8_REV format targeting plain 8-bit RGBA storage, default
  pixel-transfer state (and a clean ARB_imaging set where present), and bounds
  inside the captured dimensions. Any supported GL_UNPACK layout (row length,
  skips, alignment, swap, byte order) is honoured — only non-default pixel
  transfer/storage falls back to the old `glGetTexImage` path, preserving the
  per-frame versioning semantics. `EntityTextures.regionBytes` converts the
  real unpack layout without touching position/limit.
- Native `TextureCache` stages `Region`s until `commit`, patches the ready
  image row-by-row, and publishes committed regions; the renderer drains them
  to `Entities::patch_texture` — a plain `write_texture` into the existing
  `GpuTexture` (image/view/bind group untouched, pose key unaffected, no
  uniform churn). A pending full definition/deletion wins over staged patches.
- GUI usage not yet implemented; this is the transport + cache layer. No FPS
  claims.

### Lightning bolt + untextured entity-pass draws (Nov 8)

- `RenderLightningBolt` tessellates ~60 small `POSITION_COLOR` `GL_TRIANGLE_STRIP`
  draws per strike (4 passes x 3 branch layers, ~10 verts each) inside
  `renderEntities`' `world.weatherEffects` loop — plain generic capture, no
  semantic feed. The only blocker was `EntityCapture.capturePass` returning on
  `binding.texture() <= 0`: the bolt draws with `GL_TEXTURE_2D` disabled, so
  `EntityTextures.captureUnit` legitimately reports `Binding(0,0)`. The guard is
  removed; texture handle 0 is emitted on the call record, Rust binds the white
  fallback and keeps `lm.z` (the shader's textured flag) at 0 — matching fixed-
  function's disabled unit-0 stage (vertex colour still modulates the lightmap
  through the unit-1 texture matrix env).
- The screen flash needed no wire change: `world.setLastLightningBolt(2)` feeds
  `getSkyColor` (lerp toward `(0.8, 0.8, 1.0)` by `min(bolt - pt, 1) * 0.45`),
  `updateFogColor` inherits through its sky-mix term, and `updateLightmap`
  un-dims sky cells — all three publish per frame through the camera block
  (sky[1..3], fog[0..2], lightmap[256]).
- Test rig: `DevAuto` `repeatCommands` — server-side commands every N ticks
  (scheduled via `addScheduledTask` to stay off the entity list during ticking).
  A skeleton-horse trap (`{SkeletonTrap:1b}`) within 10 blocks fires
  `addWeatherEffect` -> `SPacketSpawnGlobalEntity`, the only vanilla path that
  sends a bolt to the client: `EntityTracker.track` has no `EntityLightningBolt`
  branch, so `/summon minecraft:lightning_bolt` is invisible in 1.12.2.
- Live-verified: bolt column + flash + spawned horsemen render in the debug
  window; `position_color_triangle_strip_decodes` pins the wire format
  (float3 pos + ubyte4 colour, stride 16, mode 5 -> alternating-winding tris).

### Feed desync + writeStage constants (Nov 8, creative-GUI breakage)

- The creative inventory debug view drew items/tooltip but no panel, tabs or
  scrollbar. Root cause was feed corruption, not GUI logic: `TAG_LIST_CALL_TEX`
  (tag 41) writes the overlay block unconditionally on the Java side
  (`envTint u32` + 4 colours, 20 B) while Rust only consumed the colours when
  `envTint != 0`. With the flag off — the common case — 16 bytes stayed unread,
  the next record decoded as `tag 0`, and Rust dropped the whole 2 MB batch
  (~272 malformed batches/run). Dropped batches took texture uploads and full
  GUI/list records with them; Java's `SENT`/`DrawCache` dedup then suppressed
  resends, so affected textures/panels stayed missing permanently.
- Rust now consumes the overlay flag + four colours unconditionally
  (`[0.0;4]` when disabled). Protocol regression tests pin a tag-41 record with
  `envTint=0` followed by another record, and a tag-27 pose roundtrip.
- Latent twin fixed in the same audit: `EntityModels.Material.write` emitted a
  56-byte state (no polygon offset) while Rust's shared `draw_state()` reads 64;
  pose records declared 8 bytes too short. Java now writes polygon-offset
  factor/units and poses are `192 + 40*partCount` (AGENTS wire doc updated).
- `GuiCapture.writeStage` queried three wrong GL constants per unit per draw:
  `GL_SOURCE0/1/2_ALPHA` were the `*_RGB` pnames (real: `0x8588/89/8A`) and
  `GL_RGB_SCALE` was `0x857D` (real: `0x8573`). Every query produced one
  `GL_INVALID_ENUM` — 11k+ `GL ERROR @ Post render` lines/run — and the failed
  gets returned 0, silently zeroing alpha-source/scale env state in the wire
  records. Diagnosed by bracketing `glGetError` probes around frame stages.
- Log spam silenced: `DevAuto.repeatCommands` now runs through a no-op
  `ICommandSender` (`sendCommandFeedback` doesn't gate the `MinecraftServer`
  sender's `sendMessage` -> `logger.info`), `logAdminCommands false` suppresses
  CB echoes, the repeat rig is commented out of `rustvulkan-dev.properties`,
  and the stale repeating CB in chunk (-6,18) was cleared by a small air fill
  (the three 37k-block cleanup fills exceeded the 32768 limit and were removed).
- Verified live: 0 malformed batches, 0 missing textures, 0 same-misses;
  creative inventory, pause menu, HUD, rain + splash particles render
  pixel-parity in the debug window; lightning flash brightens the sky
  identically in both windows (`/summon` bolt is invisible in 1.12.2, flash
  still shows — parity). No red streaks observed in a 10-frame flash burst;
  they were the same corruption class (stale env colour on dropped-state
  draws). ~70% of GUI clear records are skipped by the camera/valid gate —
  clears arriving outside camera-bearing frames; GUI renders correctly.
- `gui_renderer` per-draw drop warnings are now deduped per (mesh, reason) so
  diagnostics can't spam; clear push/skip counts ride the `stats` debug flag.

### Semantic font rendering (Nov 9, first text feed)

Font text is no longer captured as quads: `FontRendererMixin` records each
`renderChar` glyph semantically (12 B/glyph vs ~200 B of vertex data) and Rust
regenerates the geometry from exported `FontRenderer` metrics with vanilla's
exact atlas math. Wire detail lives in AGENTS.md (tags 46/47); the debugging
arc:

- Metrics vanished after world load: `Entities` reset replaced the whole
  struct, wiping `font_metrics` — it is renderer state and now survives
  `Reset`/`UnloadWorld`. Java also re-emits on reload identity-independently
  since `readGlyphSizes` mutates `glyphWidth` in place.
- First semantic pass suppressed the fallback quads unconditionally; records
  plus captured draws would have double-drawn, and any non-vanilla glyph path
  would have gone invisible. Suppression is now emission-gated per quad —
  `imEnd` drops the quad only when `glyph()` actually claimed it, so Kirino's
  instanced path and mod fonts keep generic capture for free.
- Cleanroom's Kirino/McTTF font engine was ruled out as the text path: its
  `SimpleTextRuntime` backs only Kirino's own debug HUD; patched `bip`
  (FontRenderer) keeps the full vanilla `renderString` → `renderChar` →
  `glBegin` chain, which 487k+/s semantic records confirm.
- Wrong glyphs despite correct state: the generated mesh declared GL_QUADS
  but emitted vertices in vanilla's TRIANGLE_STRIP order (TL,BL,TR,BR); the
  (0,1,2)+(0,2,3) triangulation then wound the two triangles oppositely and
  back-face culled half of each glyph. Emission order is now perimeter
  TL,BL,BR,TR.
- Verified on wide IDs: "Building Blocks" tab title, "Gold Ore" tooltip,
  full F3 overlay and stack counts pixel-parity vs the game window;
  `font` capture bucket empty (suppression without double-draw); 0 corrupt/
  invalid/mismatched records; ~250 fps in the scripted scene. New tests pin
  the metrics record, glyph triple decode/rejections, ASCII/unicode/italic
  geometry, winding consistency, and metrics persistence across reset.
- Splash-screen and other out-of-scope text still rides generic capture
  (scope-gated), and unicode-page glyphs take the nibble-bound path —
  same record, different flags.

### Semantic particle rendering (Nov 9, world particle feed)

Particles inside the `particlesBegin`/`particlesEnd` scope are no longer
captured as a merged immediate-mode mesh: `ParticleMixin` stacks the particle
being rendered at each `renderParticle` HEAD (depth-gated for `super.` calls
from `ParticleDigging`/`Barrier`-family subclasses), and a `GL_QUADS` +
`vertexCount % 4 == 0` + all-fields-finite batch emits one tag-48 record —
shared GUI draw body + the pre-interpolated camera basis + 80 B/particle
interp pos/scale/angle/uv/rgba/lightmap. Rust (`gui_particles.rs`) expands
the quads with vanilla's exact corner+quaternion math into the usage-259
lightmap layout under `0xD000_0000+` handles. All-or-nothing suppression:
any invalid field or count mismatch keeps generic capture; particle paths
outside `Particle.renderParticle` fall back automatically.

- The diagnosis inverted: the ~7.6 MB/s `forge:ForgeHooksClient`-shaped
  retained-mesh churn was the merged particle batch — its first vertex is
  the first particle's position, so the byte-compare dedup never hit and the
  ~28 KB mesh re-uploaded every frame. Item icons already deduped fine;
  the `item` bucket is just the overlay stats. Upload classifier (dev-gated
  `GuiStats.upload`) classified ~270 uploads/s, ~28 KB each, diff at byte 0,
  0% repeats — signature-only churn was 0% because the whole mesh moves.
- Result in the rain/creative scene: `mesh 0.0–5 KB/s` (was ~7.6 MB/s),
  `uploads ~9/s` (was ~270/s), feed ~27 MiB/s (was ~33.5), 0 corrupt/invalid;
  rain streaks, splashes and smoke pixel-parity vs the game window. The
  `mc:ParticleManager` capture-stats bucket still counts submitted
  draws/verts (the stats hook runs before the semantic branch) while its
  mesh uploads stop — expected.
- Tests: protocol roundtrip/truncation for tag 48, unrotated quad expansion
  matching vanilla corners, view-plane rotation for angled particles, empty
  batch emits nothing. GUI-side records reuse the existing 900-byte draw
  body so binding/scissor/stencil/overlay state rides unchanged.

GL-less GUI submission suppression: vanilla-off scopes now drop the real
draw instead of only masking its framebuffer write. `GuiCapture.dropping()`
(live suppress token AND not compiling a list) is checked at every real-GL
submission point — `WorldVertexBufferUploaderMixin` gates `glDrawArrays`,
`GlProxy` skips dropped `glBegin` blocks/vertex/rect/raster forwards
(`glBitmap` still forwards zero-size to preserve raster advance),
`GlStream` gates `glCallList`/`glCallLists` replays. Capture calls still
run so Rust sees identical content; attribute spellings keep forwarding to
preserve post-scope GL state; list compiles still buffer.

- Found/fixed a pre-existing lifecycle bug the masking had hidden:
  `GuiCapture.begin()` opened the `hud` suppress scope but `endFrame`
  never called `suppressEnd()`, leaking the token into the next frame's
  world pass. With masking only that was a redundant mask; with dropping
  it blanked the game window (world draws skipped). `endFrame` now closes
  the scope at render-tick END.
- Measured in the F3 + creative-inventory + rain scene: game fps rose
  from ~230-250 (masked submission) to ~310-360 with draws dropped.
  Game window shows world-only as intended; the earlier stray text seen
  once was transient world-space nameplates, not a scope leak — verified
  clean on a second capture.
- `gradlew check` green; no native changes needed.

### Texture-capture deferral under ring pressure + wgpu 30.0.2 (Nov 12)

- Startup joins and save-quits flood the 2 MiB feed ring with chunked FBO
  readbacks (a 3840x2054 texture is ~31.5 MB) while the consumer stalls in
  surface init or acquire/reconfigure. The headroom pacing on
  `queueDirtySections` did not cover this path: `EntityTextures.captureBound`
  ran the `glGetTexImage` readback and emitted ~1 MiB `TAG_ENTITY_TEXTURE_DATA`
  records unconditionally, so mid-texture drops corrupted the stream (orphaned
  regions, `data without a definition`, recovery resend storms).
- `captureBound` now returns `OK`/`FAILED`/`DEFERRED`: headroom below the first
  chunk (or the whole texture when it fits) skips the readback entirely;
  headroom loss mid-emission aborts between records — the wire stream stays
  valid, Rust just holds an incomplete image until a healthy retry. Callers
  keep the reserved handle in `VERSIONS` and leave `SENT` unmarked on
  `DEFERRED`, so the next bind/blit retries (previously `captureUnitQuery`
  marked `SENT` even on failure — a transient drop permanently blanked that
  texture). `refreshBound` already retried each blit, which is what makes
  deferral safe for per-frame FBO captures.
- wgpu bumped 30.0.1 -> 30.0.2: upstream fixes a `SurfaceTexture` id leak when
  surface acquire returns no texture (directly relevant to the held-texture
  transition paths) and a mapped-buffer use-after-free on device loss. No API
  changes; 255 tests pass, deployed.

## VBO capture (2026-11-14, mod-compatibility generic fix)

- Mods drawing via net.minecraft.client.renderer.vertex.VertexBuffer
  (BuildCraft StaticMesh — quarry arm/drill, lasers, landmark frame bars —
  and other unconditional-VBO users) emitted no captured geometry: VBO
  buffer uploads and drawArrays bypass the tessellator/callList hooks, so
  those meshes were drawn only in the hidden GL window.
- VertexBufferMixin + EntityCapture.onVbo{Upload,Draw,Delete}: bufferData
  snapshots the vertex bytes + element map into VBO_DATA keyed by glBufferId;
  drawArrays lazily uploads on first draw through the retained DynamicMesh
  path (tag-17 def on reserved mesh handles), then emits the same dedup'd
  call records as display lists — upload once, draw forever, zero protocol
  or Rust changes. Oversized VBOs (>1 MiB def) stay uncaptured rather than
  risking the ring. deleteGlBuffers retires the handle.
- @Shadow fields cannot be used on this target: the build's refmap does not
  remap mixin field shadows and VertexBuffer's fields are private with no
  getters — the mixin resolves glBufferId/vertexFormat/count via reflection
  (MCP name, SRG fallback). A failed mixin apply during class transform
  surfaced as a hard world-join crash (broken task queue -> NPE in
  getSkyColorBody), so this path deliberately avoids Shadow metadata.
- OpenGlHelperMixin additionally reports useVbo()=false while
  NativeRender.ready(): mods with a useVbo-gated tessellator fallback
  (including StaticMesh itself, whose draw chooses VBO vs tessellator per
  mesh) converge onto the already-captured tessellator path. With the flip
  active, VboRenderList is never created so glCallList has no nested
  VertexBuffer.drawArrays — no double-draw for compiled lists. Vanilla
  VBO-only terrain upload paths are suppressed regardless.
- Remaining gap: mods issuing raw GL15.glBufferData + GL11.glDrawArrays
  without VertexBuffer are still uncaptured; covering them needs pointer-
  state tracking on glBindBuffer/glVertexPointer/... at the GlStream layer.
- Verified live with buildcraft-all-8.0.0 in the wide-ids instance: clean
  join, ~235 presents/s at 1280x720, zero corrupt/invalid/ring-full.
- BuildCraft engine "fuzziness" is the known missing-mipmap follow-up:
  entity/atlas textures capture mip level 0 only, so minified views alias.

- 2026-11-14 follow-up: BuildCraft draws land in Forge''s RenderWorldLastEvent
  (marker lasers, LaserBoxRenderer volume/frame boxes, DetachedRenderer via
  BCLibEventDist) — after renderEntities, outside inEntityPass, so the
  tessellator/VBO draws were dropped as out-of-pass. EntityRendererMixin now
  wraps ForgeHooksClient.dispatchRenderLast with the existing
  worldImmediateBegin("worldlast")/worldImmediateEnd() scope idiom (same as
  selection box/world border/weather): tessellator draws route through the
  GUI emit path (full per-draw state + uv1 lightmap, which the entity vertex
  cannot carry). EntityCapture.worldImmediate arms inside every
  worldImmediate scope; onVboDraw/onCallListImpl accept it via vboScope().
- OpenGlHelperMixin is now scope-limited rather than a hard flip: useVbo()
  returns vboScope() — true inside captured world-space windows, so mods
  with a VBO path (BuildCraft StaticMesh) get the retained-mesh fast path,
  while terrain/sky keep display lists and chunk worker-thread VBO uploads
  never exist at all. The override is latched (`captureLatched`): once the
  native renderer has run, a later ready()=false must not restore the game's
  real VBO setting — vanilla's `uploadChunk` decides VBO vs display list at
  upload time, and RenderChunks built outside the scope have null VBO slots
  (the post-feed-failure NPE in `VertexBufferUploader`).
- onVboDraw applies the same lightmapOverride as the pass path: the entity
  vertex has no uv1 slot, so vertex-0''s per-vertex lightmap becomes the
  call brightness — without it VBO draws sampled the lightmap at (0,0) and
  rendered black.
- Captured entity textures can now carry mipmaps: tag-22 flags bits 6/7
  (mipmapped MIN_FILTER / linear mip interp) are emitted from the real
  GL_TEXTURE_MIN_FILTER at capture; upload_texture generates the chain with
  the atlas stitcher''s gamma-space mip_chain (MIP_LEVELS=4, matching the
  vanilla mipmapLevels default); sampler() maps bit 7 to
  MipmapFilterMode::Linear. Region updates regenerate the chain from the
  retained CPU copy — release_uploaded therefore keeps pixels for mipmapped
  textures. Fixes the BuildCraft engine / atlas-sprite minification fuzz.

- 2026-11-14 (2): the blocks atlas no longer rides the GL readback. Java
  emits `TextureMap.mapUploadedSprites` (tag 57: atlas dims + per-sprite
  name/origin/dims/rotated; ~90 KiB) and Rust composes the identical atlas
  from local PNGs — vanilla's unrotated `uploadTextureMipmap` semantics,
  per-sprite mip chains (no cross-sprite bleed). Fallback to readback on
  resolution/compose failure. Caution: `known_tag`'s range gate must include
  new tags or the drain silently skips them as "newer writer" records —
  that's how tag 57 (and tag 56 world-flags) were dropped despite Java
  emitting them correctly, and the same mistake briefly left FBO tags
  58–60 dead until the bound moved to `TAG_FBO_END`.
- Pending terrain layers now keep drawing their retained arena lease
  (stale-but-valid) while a replacement upload waits on staging —
  `OpaqueMesh::Pending`/`TranslucentDraw::Pending` report `previous` from
  `allocation()` — and `PENDING_FRAMES` (4) degrades a staging-starved
  *visible* section to dedicated buffers instead of holding a terrain hole
  open during streaming bursts.
- GUI SAME-emit probe hits now re-run `EntityTextures.captureUnit`
  (`GuiCapture.retryDeferredTextures`): previously a texture deferred by
  ring congestion never retried — its stale reserved handle bound draws to
  a texture that never installed (JourneyMap minimap handles 18-21).

- 2026-11-15: FBO-bound rendering (JourneyMap's map texture, mod offscreen
  Framebuffers) now replays on the GPU instead of per-frame pixel readback.
  Java emits `TAG_FBO_TEXTURE` (handle + dims, tag 58) when a non-main
  `Framebuffer` with a colour attachment binds, `TAG_FBO_BEGIN`/
  `TAG_FBO_END` (59/60) around the draws while it stays bound, and routes
  the GUI draw/clear records between them into an FBO lane carrying the
  FBO's dims as their framebuffer. Rust allocates an RGBA8 render target +
  depth under that handle (`fbo_targets`/`ensure_fbo_target`), registers
  its view via `EntityRenderer.external`, and replays the lane through a
  per-handle `GuiRenderer` before any surface pass — so a later blit or
  draw sampling `fb.framebufferTexture` resolves the GPU copy; the handle
  IS the render target. `refreshBound`/`captureBound` skip registered
  FBO attachments entirely — no `glGetTexImage` for them ever (the ~31 MB
  per-frame JourneyMap readback is gone). Entity-lane records emitted inside
  a lane are dropped from the surface pass (`surface_entity_pass`); the
  outline FBO is excluded — its draws keep the dedicated outline composite.
  GL execution of FBO-bound draws continues (compat readbacks/foreign
  threads can still see real pixels); the lane only removes the Java-side
  readback + re-upload. Oversized or textureless FBOs keep the readback
  path; a deleted attachment retires handle, target and renderer together.
  Orientation: wgpu clip space is DirectX-style (y up), so surface targets
  store top-left-origin content and `post.wgsl` un-flips v at present — but
  a GL FBO attachment samples bottom-left-origin, and blit UVs assume that.
  Per-handle `GuiRenderer`s get `set_fbo_target()`: draw clip matrices take
  an extra `FBO_FLIP` y negation and `clip_rect`/`scale_rect` results mirror
  vertically, so stored texels match GL's FBO layout (upside-down text +
  sky-only panorama without it).

- 2026-11-15 (consolidation phases 0-2, see PLAN.md "Generic-systems
  consolidation"; live-verified on wide IDs): model roots now come from
  `GlMirror` — each scope stores `T(-pos) * inverse(entry modelview)` and a
  draw's root is that times the current mirrored modelview; texture matrix is
  `GlMirror.textureMatrix(activeUnit)`. `JavaModelCapture`'s per-scope
  `CameraTransform` and the eight `GlStateManagerMixin` forwards into it are
  gone (`CameraCapture` still keeps its own tracker). Poses are now the drawn
  subtree: a drawn root part plus its visible descendants join one `Pose` per
  (model, root matrix, texture), transforms read at draw time, written once at
  scope `end()` (`flush`). Root, material and position are validated when the
  pose opens, so the scope-end write can't fail after a cancel. This replaces
  the whole-tree signature dedup below, which overdrew partial renders (it
  would have drawn the whole body for the first-person arm). A second draw of
  an already-drawn root opens a new instance; a child drawn on its own keeps
  GL. Live: mobs, chests, enchant book, leashes, helmet + chestplate render,
  0 emit rejects. `dev-run.ps1` runs gradle under a local `Continue` error
  preference so cargo's stderr no longer aborts deploy. CleanroomGradle
  0.27.0, conventions 1.7.0; user JAVA_HOME -> jdk-26.0.2.101.

- 2026-11-15 (texture handle lifetime; live-verified): world resets no longer
  restart `EntityTextures.nextHandle` or clear `RESOURCES`. Reused handles let
  caches spanning the reset point at another texture (font handle 7 became the
  parrot skin), and losing the GL-name -> asset-path map forced the font onto
  the deferrable pixel readback, so all GUI text vanished (`glyphs 0`) depending
  on load order. Resources now outlive worlds: handles only increase, and the
  bind/delete hooks keep `RESOURCES` current. Then file-backed textures became
  session resources keyed by asset path: `EntityTextures.FILES` gives one handle
  per path for the session (shared with `EntityModels.resourceTexture`, whose
  duplicate cache is gone); a world reset only clears `FILES_SENT`, so the small
  tag-28 record is re-sent once (covering ring recovery) and Rust's
  `TextureCache` skips a path it already holds — `retain_files` keeps decoded
  asset files across `Reset`/`UnloadWorld`. A GL delete never retires a file
  handle; `TextureManager.onResourceManagerReload` (F3+T, pack change) retires
  all of them via tag 24 and paths get fresh handles. Only exact `SimpleTexture`
  binds count as files — downloaded skins, dynamic/layered textures, maps, mod
  subclasses, FBOs and the atlas keep their existing paths. Live: each asset
  decoded once per session across the menu -> world joins (ascii.png once, was
  three times), glyphs 252. 248 Rust tests (new `world_reset_keeps_only_asset_files`)
  + entityBridgeCheck pass.
  Native first person (phase 3) is wired: `ItemRendererMixin` redirects each
  per-hand call (after Forge's RenderSpecificHandEvent) to `FirstPersonCapture`,
  which sends `TAG_FIRST_PERSON` (63: slot, kind, side, swing, equip, use action,
  use ticks, max use, hand FOV, base modelview) plus the arm/item pose tagged with
  entity id `u32::MAX - slot`; `first_person.rs` ports vanilla's per-hand chains
  and the hand pass draws with its own projection, depth mapped into the nearest
  1% via the viewport. Uncovered hands (maps, TEISR, glint, custom player
  renderers) keep vanilla. Live-verified by Matthew: bare arm, swords and full
  block items (stone, BuildCraft quarry). Two bugs on the way: the atlas sampler
  carried mipmap bits the material validator rejects (first person now uses
  `renderItemModel`'s nearest/no-mip sampler, wrap bits only), and
  `ItemModels.register` read side quads only when given a block state, so block
  items exported empty models (now every side, like `RenderItem.renderModel`).
  Failures now surface: a rejected hand logs once, a hand pose without state or
  model is a Rust error; the entities stats line counts first-person calls.
- 2026-11-15 (consolidation phase 4, part 1): the eleven near-identical GuiCapture
  scope methods (entities/hand/crack/particles/weather/selection/worldlast/border
  begin+end, weatherSemantic) became one `GuiCapture.Scope` enum (token, opens
  the frame, captures, world-immediate) with `open(Scope)`/`close()`; callers in
  EntityCapture, RenderGlobalMixin and EntityRendererMixin use it. The two
  display-list compile counters now feed one predicate: `dropping()`/elide also
  respect `EntityCapture.compiling()`, so a GlStateManager list compiled inside a
  masked scope no longer has its real GL calls elided (it compiled empty).
  Part 2: two mirrored flags removed — `EntityCapture.worldImmediate` (now
  `GuiCapture.worldImmediate()`, read from the open Scope) and `GuiCapture.imScope`
  (now `EntityCapture.inEntityPass()`, which `endFrame` already resets; the old
  copy could stay stale). Live: entities, nameplates, weather, held items, text.
- 2026-11-15 (GUI/text step 1: native text, live-verified): `TextCapture` takes
  over `FontRenderer.renderString` (HEAD, cancellable; `resetStyles` mirrored so
  the shadow->main style carry-over matches vanilla). It lays the string out —
  colour codes, shadow colour/offset, bold double-draw, italic, `§k` random
  substitution, unicode pages — and feeds each glyph straight into
  `GuiCapture.glyph`, so Rust's existing glyph expansion draws it; vanilla's
  per-glyph glBegin/glVertex/bindTexture loop no longer runs. Java keeps the
  layout because `drawString` returns the end x synchronously. Exact
  `FontRenderer` only; bidi text, `§m`/`§n` and anything `GuiCapture.textReady()`
  rejects fall through to the still-captured per-glyph path. No wire or Rust
  change. Live: nameplates, HUD counts, coloured XP, minimap labels; guiText
  records ~58K -> ~35K per 2 s window (runs now break on colour/page, not GL state).
- 2026-11-15 (GUI/text step 2: native GUI items, live-verified): outside the
  entity pass, `RenderItem.renderModel(model, stack)` (inventory slots, hotbar,
  JEI list, vanilla-kept hands) goes to `GuiItemCapture`: it registers the baked
  model once as a flat model (`ItemModels.Registered` now carries each tint
  group's mesh) and emits one `GuiCapture.meshDraw(mesh)` per tint group under
  the current GL state (GUI/camera transform, lighting, atlas) with the tint as
  the draw colour — same TAG_GUI_DRAW / DRAW_SAME records and replay cache as a
  captured call list, so no wire or Rust change (the GUI decoder already takes
  the pos/uv/normal flat-mesh layout). Vanilla's per-frame quad loop and its
  Tessellator capture no longer run for those items; glint, TEISR/builtin
  models and anything `meshDrawReady()` rejects stay on the captured path.
  A HEI-specific `@Pseudo` mixin briefly routed HEI's ItemStackFastRenderer
  (~41k draws/s, ~46 MB/s with the list open) through the same path; removed
  again per Matthew: no mod-specific mixins unless needed for correctness —
  patches should be generic (vanilla/Forge entry points every mod uses). HEI's
  list stays on the captured path (correct, just heavier). Remaining captured
  GUI traffic: particles (~7-11 MB/s), JourneyMap's minimap (`Mc12RenderContext`,
  ~30-44k tiny draws/s), HEI nine-slice backgrounds/sprites, item overlays.
  The dev rig (`rustvulkan-dev.properties`) no longer repeats every 100 ticks
  and no longer forces a diamond sword into the main hand.
  Particles: measured every particle-layer draw as fully semantic already — the
  ~7-11 MB/s "mc:ParticleManager" in `guiStats` was a counting artefact
  (`GuiStats.draw()` ran before the semantic return). It now counts only draws
  that are really captured (`captureGroup`). Particle layers also became
  partial-semantic: each claimed base `renderParticle` records its quad's first
  vertex, so when a layer mixes in particles that render themselves, the claimed
  ones still emit TAG_PARTICLES and only the unclaimed quads (copied to a scratch
  BufferBuilder) take the captured path — previously one custom particle dropped
  the whole layer to capture. So the real remaining captured GUI traffic is
  JourneyMap's minimap (`Mc12RenderContext`) and HEI's nine-slice/sprite drawables.
- 2026-11-15 (tooltip box fix + Forge tooltip rects): with native text, a
  tooltip's background vanished — Forge's `GuiUtils.drawGradientRect` was still
  a Tessellator draw pending in GuiCapture's merge group, and the glyph run
  (which no longer passes vanilla's glBegin path that flushed it) was written
  first. `GuiCapture.glyph` now flushes the pending group before a new run.
  `ForgeGuiUtilsMixin` also sends `GuiUtils.drawGradientRect` (every
  `drawHoveringText` tooltip, vanilla and modded) as the semantic gradient rect,
  like `Gui.drawGradientRect`.
- 2026-11-15 (fps drop was test-world bloat, not code): game fps fell from ~720
  to ~320 over the day and matched presents/s (Rust presents every Java frame
  once Java is the slower side). Cause: the dev rig re-ran its summon commands
  every 100 ticks and on every join, piling up NoAI pigs/zombies/cows (per frame:
  poses 61 -> 97, shadows 46 -> 78, nameplate records 18 -> 48). Reverting the
  compile predicate changed nothing (kept). After one cleanup join (kill
  pig/zombie/cow/leash_knot/item) and removing the rig's summon/kill commands:
  1443 game fps / 686 presents, capture cost 0.18 ms/frame. The rig now only
  sets up blocks/gamerules once per join and never repeats.
- 2026-11-15 (per-mob cost):
  1. `partDrawn` no longer rebuilds the root list, scans it, or builds a
     Material per part: `EntityModels.Binding` (now with per-node `roots` flags)
     is built once at registration and fetched via `EntityModels.binding(model)`;
     the Material is built only when a pose opens.
  2. Pose dedup: Java keeps the body (material + transforms, as ints) last sent
     per (entity, model, n-th pose of that pair this frame); an unchanged body
     goes out as TAG_MATRIX_MODEL_POSE_SAME (64, 100 B: position + root). Float
     fields compare within 1e-4 of what Rust holds (idle chest lids carry ~1e-7
     interpolation noise). Rust caches every full pose under the same key/count
     and replays it at the new position; bodies unused for 1024 frames age out.
     Live: ~41k repeats vs ~3k full per 2 s, 0 misses (~4x less pose traffic).
     FeedBuffer's tag stats arrays grew to 128 (tag 64 was silently uncounted).
  3. Native shadows cache their block scan per entity while position, size and
     alpha are unchanged, refreshing every 20 frames for block/light changes.
  4. Instancing: not added — entity draws already run as multi-draw indirect
     runs (22 runs for the whole entity pass here), and Rust has headroom (~660
     presents/s while Java is the limit). Revisit only if Rust becomes the bottleneck.
  250 Rust tests (new `pose_repeats_replay_the_cached_body_at_a_new_position`) +
  entityBridgeCheck pass; ~1230-1350 game fps in the test scene.
- 2026-11-15 (generic baked-quad GUI path): `LightUtilMixin` claims every
  Forge `LightUtil.renderQuadColor` (the per-quad item write RenderItem and
  mods' own item renderers use — HEI's list included, no mod-specific mixin).
  When a GUI Tessellator draw holds exactly the claimed quads,
  `GuiQuadCapture` draws it as retained meshes (one per colour, registered once
  per quad sequence, keyed by vertex data — dynamic models rebuild quad objects
  every frame, so identity keys re-registered ~46k meshes/2 s and pushed Rust
  prepare to ~7 ms) via `GuiCapture.meshDraw`. Inventory + HEI open: Java
  capture 0.76 -> 0.48 ms/frame, HEI's captured draws gone, ~480 -> ~550 fps,
  Rust prepare 0.2 ms, 495 presents/s. The large `guiDraw` byte count in Java's
  feed-tag stats is an artefact: `begin` counts the full record before
  `dedupState` rewinds it into a GUI_REF; Rust consumed ~17 MiB/s in total and
  the state dedup reported ~73 MiB/s not sent.
- 2026-11-15 (GUI step 1 finished): item overlay solid quads (vanilla's
  private `RenderItem.draw`: durability/cooldown bars) take RECT_SOLID; and a
  generic blit detector (`GuiCapture.blitRects`) turns any POSITION_TEX quad
  draw made only of axis-aligned rectangles with edge-only UVs into
  RECT_TEXTURED records (HEI nine-slice panels/sprites, any mod's hand-rolled
  blits), validated all-or-nothing before emitting. Inventory + HEI open: the
  only captured GUI traffic left is JourneyMap (~8k records/s, ~1 MB/s); capture
  0.48 -> 0.41 ms/frame; ~585 fps / 486 presents.

- 2026-11-16 (signature-dedup pose emit; armour live-verified): the model-pose
  capture dropped its deferred emission machinery. Previously `partDrawn`
  cancelled each `ModelRenderer` draw as it arrived, buffered per-part `Draw`
  entries into two overlapping systems (bracketed `Emission` deque plus
  unbracketed `implicit` map), then emitted the pose later at `emissionEnd`/
  `end()` — a `ModelBaseMixin` bracket that never fired for overridden
  `render` methods (ModelBiped/ModelArmor/ModelPlayer/ModelQuadruped all
  override it). Any failure between cancel and emit yielded "cancelled + no
  pose = invisible". Now `partDrawn` reads the whole posed tree via
  `Transform.snapshot` on the model's FIRST observed part (`setRotationAngles`
  /`setModelAttributes` already posed the fields) and cancels the GL draw only
  after `EntityModels.matrixPose`/`flatPose` confirms the record was written
  (both return `boolean`). `scope.emitted` is `Map<ModelBase, Set<Integer>>`
  keyed on a (visible-set, texture, sampler) signature — a ModelBiped/modelArmor
  renders once per equipment slot under a different `setVisible` subset
  (HEAD={head,headwear}, CHEST={body,arms}, FEET={body,legs}), so each distinct
  draw re-emits while identical repeats only cancel. A failed/unsupported emit
  returns false → the GL body draws (never a cancel without a written pose).
  Removed: `Emission`, `Draw`, `claimed[]`, `markChildren`, `implicit`,
  `emissionBegin`/`emissionEnd`, `ModelBaseMixin` (+mixins.json), (root,material)
  regrouping, all RVDIAG/hand/leash/gui-text probes. Live: mode REPLACE, 15M+
  poses / 0 emit-rejects — third-person diamond helmet+chestplate+leggings+
  boots and held item all render natively. entityBridgeCheck passes. Deployed
  rustvulkan-0.0.1-dev.30.local.dirty.jar. Unused `serde` dep dropped from
  native/Cargo.toml (its stderr warning tripped dev-run's Stop preference).
  KNOWN-OPEN: first-person hand still invisible — renderHand is outside the
  entity scope so the arm + held item fall to the GuiCapture guiDraw path
  (vanilla-off suppresses the GL hand); that path isn't producing output and
  is unrelated to the pose rewrite.

- 2026-11-16: generic living-entity poses replace the cow-only pilot. The
  hook moved from `ModelQuadruped.render` (deleted `ModelQuadrupedMixin`)
  to `RenderLivingBase.renderModel` HEAD/RETURN — by then `setLivingAnimations`
  has run and the scope `CameraTransform` holds the whole doRender GL chain
  relative to the entity origin, so one `matrixPose` replaces the model's
  display-list body draw for every `RenderLivingBase`/`ModelBase` pair.
  Roots derive generically: `boxList` minus every `childModels` member
  (ModelCow yields 8 — the two horn parts the old hardcoded list silently
  dropped; their angles copy from the head in `setRotationAngles`).
  `RenderAccessor.rvGetEntityTexture` covers per-variant textures
  (Render is where the abstract method lives, not RenderLivingBase).
  The hook replicates `model.setRotationAngles` itself — `ModelBase.render`
  calls it internally, so cancelling renderModel without it leaves limbs
  unposed; it is idempotent, so compare mode is unaffected. Hurt/death
  ship `withOverlay(1,0,0,0.3)` matching `living_entities`; fire emits the
  existing `nativeFire` record since `RenderMixin` cancels
  `renderEntityOnFire` for replaced entities (shadows/leashes/names/layers
  keep their own captured paths — none of them need suppression). Gates:
  children (`model.isChild`/`entity.isChild` re-pose via GL inside
  model.render), invisible/glowing (translucent path + outline composite),
  debug bounding box, outline pass, `ticksExisted==0`, and swelling
  creepers (the white flash is a texture-env combine the material record
  cannot carry). Mode: `rustvulkan-java-models.txt` / `-Drustvulkan.javaModels`
  = off|compare|replace; `replace` is now the default and the file/property are
  debugging overrides.
  Bridge check updated (8-part cow + nested child exclusion); the Rust
  fixture now asserts 16 frame calls for the two samples.

- Same pass, log cleanup: `debug_flag` stopped logging every flag lookup;
  atlas diagnostic probes sit behind a new `atlasprobe` token; `terrain
  atlas bound` and uploaded-pixel release lines ride `stats`. The wgpu
  `Equal`-depth `@invariant` warning is fixed by marking the position
  outputs in every production vertex entry (entities, gui, gui_clear,
  panorama, weather, selection_box, post, sky) — correctness-relevant,
  not cosmetic.


- Same pass, wire consolidation: the entity-specific tag-25 native pig
  pilot, the tag-27 TRS pose, and the tag-30 native leash ribbon are all
  deleted — tag 32 (TAG_MATRIX_MODEL_POSE) is the single pose record
  for every RenderLivingBase/ModelBase pair, and leashes ride vanilla
  
enderLeash list capture. 
ative_pig.rs, ntity_leash.rs,
  living_entities.rs, NativePig.java, EntityLeashes.java,
  ModelQuadrupedMixin, and EntityModels.pose/writePose are gone;
  Instance.root/ppend_draws folded into ppend_draws_with_root.
  Riding poses arrive correct through vanilla setRotationAngles (leg
  swing zeroed Java-side before the snapshot). 
ative_boat (tag 31)
  stays — boats aren't RenderLivingBase. All 244 Rust tests +
  ntityBridgeCheck + the Java-pose fixture pass.

- 2026-11-14 (generic ModelBase funnel; tag 31 deleted): the living-mob
  hook moved from RenderLivingBase.renderModel to ModelBase.render inside a
  RenderManager.renderEntity scope (+ RenderBoat.renderMultipass for the
  water-mask pass). Drawn parts are observed at ModelRenderer.render, so a
  model's own draw selection decides pose visibility — boats emit an opaque
  body pose plus a colour-mask-off water-mask pose on the same tag-32
  record; NativeBoat/native_boat.rs/RenderBoatAccessor/RenderLivingBaseMixin
  are gone. Material now ships the captured GL state (bound texture via
  EntityTextures.capture, tag-19 draw-state block, lightmap-env overlay),
  covering armour layers/wood variants/dynamic mod textures for free.
  Armour stands, players, all living mobs, boats, minecarts, ender
  crystals, evoker fangs, wither skulls and modded ModelBase renderers all
  funnel through the single path; tile-entity renderers and non-ModelBase
  renderers keep capture. All 241 Rust tests + entityBridgeCheck + the
  Java-pose fixture (boat section unchanged — same 8 composed matrices)
  pass.

2026-11-11 — Tile entities join the generic model path. Scope owners are now
  Object (Entity | TileEntity): TileEntityRendererDispatcherMixin @Redirects
  the TileEntitySpecialRenderer.render dispatch so every TESR renders inside a
  JavaModelCapture scope keyed by packed block position with the dispatcher's
  own getCombinedLight(pos, 0) lightmap. No TESR-specific hooks: their custom
  renderAll/renderSign-style methods draw part.render leaves that join
  implicit emissions via EntityModels.partOwner — signs, chests, banners,
  skulls, beds, shulker boxes, enchant books, modded ModelBase TESRs and
  item-rendered TEs (TEISR routes through the same dispatcher) all qualify.
  Emissions now record per-part-draw entries (transform + scope matrix +
  per-draw material) and group poses by (root matrix, material) instead of
  one material per emission — banner pattern layers redrawing the slate
  under different bound textures keep every layer and order. Fast TESRs
  (BufferBuilder batch path), block/item-model renders and raw-quad
  renderers (paintings, arrows, items, lightning) stay on capture. Nested
  scopes bail via outermost (skull item inside an armour stand). Compile +
  entityBridgeCheck pass; deployed rustvulkan-0.0.1-dev.30.local.dirty.jar.

2026-11-11 — Items join the generic model path. ItemModels exports
  IBakedModel.getQuads once per baked model instance — BakedQuad vertexData
  (pos/uv/packed-normal ints) decodes into the shared pos3/uv2/normal3
  stride-32 mesh; quads split by getTintIndex into one flat node each, so
  per-stack ItemColors.colorMultiplier colours ride the pose material.
  RenderItemMixin hooks the (model, stack) renderModel overload — the
  world/held path only; GUI items use (model, int, stack) and the enchant
  glint uses (model, int), so both stay captured (glint keeps its animated
  texture matrix). Flat-model writeFlatDefinition/flatPose reuse the
  tag-26/tag-32 wire with no new tags; model ids share EntityModels's
  namespace. Dropped items, mob/player held items, item-frame contents and
  block items qualify; ItemOverrideList variants register as their own
  baked models. entityBridgeCheck + compile pass; deployed
  rustvulkan-0.0.1-dev.30.local.dirty.jar.

2026-11-11 — Block-as-item renders join the flat-model path.
  ItemModels.register keys (IBakedModel, IBlockState) and collects all face
  sides when a state is present (SimpleBakedModel.getQuads only returns
  generalQuads for side=null — block cullface quads live per side). The
  BlockRendererDispatcher.renderBlockBrightness hook covers primed TNT,
  minecart contents and enderman-held blocks; brightness folds into the
  pose material colour and mesh normals carry the directional shading.
  RenderFallingBlock stays captured — it renders through
  BlockModelRenderer.renderModel with real per-vertex AO, which has no
  pose field. Shared flatModelEnd restores compare suppression for both
  hooks. Compile + entityBridgeCheck pass; deployed
  rustvulkan-0.0.1-dev.30.local.dirty.jar.

2026-11-14 — baseModel accessor fixes the overridden-render gap (live-verified).
  Runtime diagnosis found the generic pose path silently idle: ModelBaseMixin's
  inject on ModelBase.render never fired because nearly every model OVERRIDES
  render (ModelQuadruped, ModelBiped, ModelPlayer, ModelBoat, ModelEnderCrystal;
  ModelSign/ModelChest have no render at all). The @Inject only binds the
  declared method, not subclass overrides. Fix: EntityModels.partOwner now
  resolves through ModelRenderer.baseModel (ModelRendererAccessor) instead of a
  registration-populated reverse map, so the ModelRenderer.render leaf is the
  universal funnel — every part draw finds its owner however it was invoked.
  Removed the redundant PART_OWNERS map. Live run on the auto-rig (pigs,
  chests, enchanting table): mode REPLACE, Exported CPU model 1/3/4/5 (6/8/12/39
  parts) + flat model 2, then 1,111,066 pose snapshots with 834,676 GL body
  submissions skipped in ~40 s, zero rejects/leaks/aborts and 0 corrupt/invalid
  feed records. Also: drawprobe=false silenced the per-frame probe spam, and
  the emit/flat/implicit failure paths now log warns once instead of swallowing
  IllegalArgumentExceptions. Deployed rustvulkan-0.0.1-dev.30.local.dirty.jar.

2026-11-14 — nameplates, leashes and enchant glint go native (live-verified).
  Three more Java render paths moved onto the generic wire, all riding the
  existing funnels — no per-entity or per-renderer special cases:
- Enchant glint (texture-matrix material, no new tag). CameraTransform gained a
  second accumulator for GL_TEXTURE mode; identity/translate/scale/rotate/
  multiply/push/pop are tracked there and no longer fail a model scope.
  EntityModels.Material carries tex[16] (Rust Material.tex_matrix) and the pose
  wire grew 64 bytes — tag 32 is now 316 + 40*parts. The pose's generated
  ListCalls copy the material texture matrix instead of always identity, so the
  existing entity tex_mat shader path animates the glint. Vanilla's glint
  renderModel(IBakedModel,int) overload is hooked (RenderItemMixin.glintModel);
  armour glint rides the implicit emission under the same tracked matrix for
  free — LayerArmorBase needs zero code. Material.sameMaterial gains tex
  (Arrays.equals, 4-alloc compare). Bridge + Rust wire tests updated for the
  new layout.
- Nameplates (tag 61, world-space text). RenderMixin hooks the shared
  Render.renderLivingLabel (HEAD/RETURN); the method still runs its distance
  guard, billboard transform and format codes — only the glyph stream and the
  plate are collected. NameplateCapture routes each glyph out of GuiCapture
  (same probe pattern), groups same-material runs (§-segments, unicode pages,
  see-through passes arrive as separate records) and emits u32 entity,
  f64 origin[3] (label anchor + render origin), f32 root[16] (the captured
  billboard+scale scope matrix), material + draw-state, f32 bgHalfWidth and the
  packed glyphs. Rust entity_text.rs expands pen-space quads with the shared
  FontMetrics (same expand() as gui_text — they cannot drift) and synthesizes
  the 25%-black plate from bgHalfWidth; modelview composes view * T(origin-eye)
  * root, the pose convention exactly. GuiCapture.nameplateFontMetrics emits
  pending metrics when the label collects (a font reload mid-label can't leave
  metrics stale). Live: "Test Pig" labelled pig rendered via tag 61, no crash.
  BUGFIX: the record was misdeclared 180+4*glyphs (the payload size) instead of
  184+4*glyphs (tag + payload) — every nameplate over-wrote by 4 and the second
  run's begin threw "incomplete feed record". One-line fix.
- Leashes (tag 62, native catenary). RenderLivingMixin hooks the shared
  RenderLiving.renderLeash; NativeLeash.emit resolves the two attach points and
  the leashed entity's packed brightness with vanilla's own math (holder facing,
  EntityHanging flattening, neck offset, (1.6-height)*0.5), then cancels the
  vanilla BufferBuilder. Rust entity_leash.rs tessellates both 25-segment
  catenary strips (alternating colours, (t*t+t)/2 sag) into an interned mesh —
  the per-frame BufferBuilder round-trip and pass-mesh snapshot are gone. Unit
  test strips_match_render_leash_layout pins the layout.
- Fast TESRs: surveyed — no vanilla TESR overrides renderTileEntityFast (it's a
  Forge API for modded TESRs), and those already accumulate all fast TEs into
  one BufferBuilder → one pass-mesh record/frame, which is what a retained
  path would rebuild. Correctly left on capture.
  entityBridgeCheck + the tag-61/62 unit tests + all Rust tests pass; deployed
  rustvulkan-0.0.1-dev.30.local.dirty.jar (auto-rig: named pig, enchanted
  zombie, leashed cow — zero rejects/corrupt, ~1.2M poses).
- 2026-11-15 (retained screen, live-verified by Matthew: ~550 -> ~1400-1800 fps
  with inventory + HEI open): `ForgeHooksClientMixin` brackets Forge's
  `drawScreen` (draw events + the screen's own code). `GuiCapture.screenBegin`
  lets it run at the display refresh rate (`Display.getDesktopDisplayMode`,
  fallback 60; `-Drustvulkan.guiHz=N`, 0 = every frame); the frames between
  cancel it and send TAG_GUI_SEGMENT (65: `u32 op, u32 id`; op 0 begin, 1 end,
  2 replay). Rust keeps the GUI commands between begin/end per id and on replay
  re-pushes them in stream order, marking their generated meshes used. Java
  replays only when the last recording held nothing but retainable records
  (GUI draw/same/text/rects/clear/state def/ref, list + texture definitions) —
  FBO lanes, the panorama and any world/entity record force per-frame redraws —
  and redraws at once on a different screen, a resize or a reset. The screen has
  its own draw-slot table (`GuiCapture.Slots`), so replay frames neither retire
  its meshes nor let HUD/toast draws reuse its slots; `EntityTextures.keep`
  holds its texture versions alive on replay frames. 251 Rust tests (new
  `gui_segments_replay_kept_commands_in_stream_order`) + entityBridgeCheck pass.
  Also in this build: GuiQuadCapture claims cancel Forge's per-quad vertex write
  (identity fast path, content fallback, write-back when not native), and the
  per-item "texture capture"/"Exported ... model" logs moved to debug level.
  Logging switches turned off in the test instance: `stats`/`logFps`/`guiStats`
  in `rustvulkan-dev.properties`, `rustvulkan-feed-stats.txt` renamed `.off`,
  `rustvulkan-debug.txt` reduced to `batchterrain`.
  Open: debug-window presents/s read 360-425 in this build (was 480-690) while
  game fps rose to 1400-1600 — not diagnosed (suspect: Rust applies every Java
  frame's records, so more Java frames leave less time to present).

### Rust-owned lightmap (Nov 16, mirror removal step 1)

The camera block no longer ships the 256 lightmapColors texels — Java packs 24
scalars (WorldFeed.lightmapParams: sun brightness, torchFlickerX, lightning flag,
the-End flag, night-vision strength, gamma, boss darkening, the provider's
light-brightness table) and native/src/lightmap.rs regenerates the 16x16 texture
with the exact updateLightmap cell math (bytecode-verified). EntityTextures.
captureUnit answers the reserved LIGHTMAP_TEXTURE_ID (i32::MAX) for the lightmap
unit — the mirror/GL-binding path is gone for that unit, including the texture-0
rejection class. Plan for the rest of the mirror removal is in PLAN.md "Removing
Java-side GL-state mirroring".

### File-backed textures: direct-GL-bind coverage (Nov 16, mirror removal step 2)

`RESOURCES` was only populated by the `TextureManager.bindTexture` hook — a mod
that binds a GL name directly (common for custom renderers that cached
`getGlTextureId()`) arrived at capture with no path and paid a full pixel
readback for what was a plain asset file. `EntityTextures.scanResourceIndex`
now walks `TextureManager.mapTextureObjects` (new `TextureManagerAccessor`)
lazily inside `handleFor`: it rebuilds the GL-name -> path index when the map
size changes (and unconditionally after `resourcesReloaded`, which reloads the
same objects in place under fresh GL names). Only exact `SimpleTexture`
class instances with a non-zero GL name are filed — subclasses, dynamic,
layered, downloaded and atlas objects still take the pixel path. Compiled +
entityBridgeCheck pass; deployed.

### Rust-side item model baking (Nov 16, mirror removal step 3 — items)

TAG_STATE_FILE (68): same header as TAG_STATE_DEF (`u32 id, flags, mapColor,
tint, string model`) then `u32 n, n x [u32 xDeg, u32 yDeg, u32 uvlock, string
path, u32 ntex, ntex x (string key, string value)]` + the fluid-sprite
block. `ntex` carries a Forge V1 variant `textures` overlay, resolved
per-key over the model chain's merged texture map. Emitted when the state's
baked model is provably JSON-derived: `StateTable.fileParts` resolves the
block's blockstates/*.json — vanilla `variants`/`multipart`, or
`forge_marker: 1` (alphabetically-merged condensed property buckets,
fully-specified keys overriding while inheriting, `defaults` last,
`textures` merged per key, weighted-array bucket values rejected) — picks
the variant key via the real state mapper, evaluates multipart `when`
selectors against the actual state (`!` negates the whole `|` disjunction,
`parseValue` alternatives, OR/AND sole-key combinators), replicates the
rand-0 weighted pick (first weight>0 entry), rejects variants carrying
fields Rust can't reproduce (`loader`/`custom`/`submodel(s)`/`transform`/
`altPaths`/`dependencies`), validates every model chain through
`ItemModels.walkChain`, and gates on the unwrapped baked class — exact
SimpleBakedModel/WeightedBakedModel/MultipartBakedModel, or a subclass that
neither overrides `getQuads` nor changes the total quad count vs the JSON
face count (`overridesGetQuads` + `chainFaceCount`/`totalQuads`).
Rust `model_bake::bake_state` then ports `ModelRotation` (rotY(-y)*rotX(-x)
about the centre), `rotateFace`/`rotateVertex`, the FaceBakery `UV_ROTATIONS`
uvlock table, element rotation/rescale, per-element shade colours, detected
normals, rotated cullface buckets, the `IModel.retexture` overlay, and the
`spriteOpaque` scan over override/PNG frame-0 pixels — producing the same
`StateDef` the quad path sends. Bakes defer until the atlas layout lands;
per-part results and sprite pixels are cached for the layout's lifetime.
Custom loaders, OBJ/B3D, `forge_marker` != 1, malformed files, unverifiable
subclasses, and non-MODEL render types keep the quad export. In this
instance BuildCraft's 44 blockstates split 26 clean + 9 texture-override +
9 loader-bound (the 9 tex-only files — quarry, machine, distiller,
flood_gate, requester et al. — are the marquee machines now baked natively).

TAG_MODEL_FILE (67): `u32 n, n x [i32 tint, u32 mesh], string path`. For
SimpleBakedModel item models whose modelRegistry MRL resolves to a loadable
`models/item|block/*.json` chain (ItemModels.walkChain pre-check — new
ModelManagerAccessor for the reverse map), Java emits the file record
instead of converting BakedQuad.vertexData: it still calls getQuads once
to harvest the tint set, allocates the same per-tint meshes and the flat
tag-26 definition. model_bake.rs re-bakes the model in Rust — FaceBakery
corner tables + func_178408_a resnap + BlockFaceUV rotation + element
rotation/rescale, and the builtin/generated ItemModelGenerator sheets +
alpha-edge rim spans (per-frame like vanilla). Face UVs map through the
tag-57 atlas sprite rects; layer PNGs decode via atlas::decode_png for the
rims. Bakes defer while the atlas layout is absent and pair with the flat
definition bijectively on mesh ids; pending_model_files/deferred_bakes
clear on reset. Procedural/modded models (builtin/entity parents, missing
JSON, non-SimpleBakedModel) keep the quad export. 6 bake unit tests + 265
total pass; entityBridgeCheck + gradlew check pass; deployed.

### Item-bake audit hardening (Nov 16, second pass)

Post-implementation audit against the decompiled vanilla sources fixed ten
edge/robustness gaps in the tag-67 path: filePathFor no longer caches its
negative result while the atlas layout is pending (a model seen early used to
stick on the quad export forever); locateFile requires the #inventory variant
(the only MRL that maps canonically onto models/item/<path>.json — other
variants can resolve through blockstate files) and dropped the block/ guess
fallback (the quad export is strictly more correct than a wrong file); exact
SimpleBakedModel class match so a subclass injecting quads can't half-bake;
walkChain now follows vanilla func_178298_a (elements from any chain model
leaf->root, not only the terminal) and tolerates non-string parents; the
assembled wire path is validated like valid_asset_path (ResourceLocation
permits .. that would drop the record at decode); >64 tint groups fall back
to the quad path instead of emitting a record Rust must drop; PartRotation
"angle" gets serde's default 0 like JsonUtils.getFloat; Rust bounds elements
<=4096 and total quads <=65536 against hostile PNGs/JSON. Verified correct
while auditing: per-frame span unions, leaf-priority texture merge, literal
unresolved textures -> missingno, atlas-rotated sprite parity (linear UV map
matches vanilla's own sampling). gradlew check + entityBridgeCheck + 265
Rust tests pass.

### BakedItemModel coverage + Forge ItemLayerModel bake (Nov 16, third pass)

Audit found the dominant fallback: under Forge, `hasItemModel` routes every
`builtin/generated` item through `ItemLayerModel` -> `BakedItemModel` (not
SimpleBakedModel) — and `bakeNormal` wraps element models in an anonymous
PerspectiveMapWrapper. Rust's generated path is now a port of
`ItemLayerModel.getQuadsForSprite` (FaceData edge flags unioned across
frames, alpha <= 0.1 threshold, translucent run-mode, bottom-up v, eps
UV offsets, remap'd UP<->DOWN normals, the vMax-stride getIndex quirk),
replacing the vanilla ItemModelGenerator port — Forge semantics are the
authoritative ones at runtime. locateFile unwraps BakedModelWrapper
(BakedGuiItemModel -> inner; new BakedModelWrapperAccessor) and
PerspectiveMapWrapper (new accessor) — accepts exact-class SimpleBakedModel
(element models) and BakedItemModel (generated) only. BakedDynBucket and
other code-built models correctly stay on the quad export. Item layers are
unbounded like Forge (layer0.. until absent). New tests cover the Forge
sheet/rim geometry; 265 Rust tests + gradlew check + bridge check pass;
deployed.

### GPU section meshing — Stage 1 (Nov 16, deployed)

The standard terrain cell path meshes in a WGSL compute shader (`native/src/mesh_gpu.wgsl`,
driven by `gpu_mesh.rs::GpuMesher`): one 256-thread workgroup per section, count pass +
in-workgroup prefix scan keeps CPU cell/quad order, global atomic pools hand out output
ranges, and packed `GpuVertex` results feed the same `OpaqueMesh::Pending` /
`TranslucentDraw::Pending` machinery the CPU mesher feeds — no second render path.

- GPU section store: palette + packed cells + light nibbles per slot, indexed by
  `slot_pos`; capacity is `max_storage_buffer_binding_size`-derived (49,152 slots ≈
  769 MiB on the 4080; below ~6k slots the renderer sends `ToWorld::GpuOff` and the
  world thread stays on the CPU path entirely).
- Eligibility: the 27-section halo must be free of per-cell quads, custom
  lighting and `TINT_CUSTOM`; those sections (plus declined/overflowed ones via
  `ToWorld::Remesh`) keep the existing CPU parallel mesher + content cache.
- Wire traffic drops to the raw section payload (~16 KiB) per dirty section instead of
  baked meshes; `FromWorld::GpuDefs/GpuSection/GpuMesh` ride the world-thread channel,
  `outstanding`/`consumed` accounting is unchanged.
- Staleness: a per-section `mesh_gen` epoch (bumped on every `Mesh`/`GpuMesh` message)
  drops in-flight GPU results superseded by a newer send; `Removed`/`Reset` clear it so
  unloaded sections can't resurrect.
- Golden test `gpu_mesh::tests::gpu_mesh_matches_cpu_mesh` compares packed bytes,
  counts and occlusion against `World::mesh()` over AO/flat-light/cutout/translucent/
  biome-tint/border-cull fixtures — byte-identical on the 4080.
- Kill switch: `-Drustvulkan.debug=nogpumesh`. Live-verified: join renders correctly,
  ~978 game fps, no missing sections.

### GPU section meshing — Stage 2 fluids (Nov 17, deployed)

The fluid cell path moved into the same shader/dispatch: `GpuStateDef` gained two
sprite slots (still+flow), `IS_FLUID`/`IS_LAVA` flag bits, and per-cell `level` +
`fluid_overlay`/`fluid_up`/`fluid_down` quad indirection through `GpuState`; a
`fluid_lookup` buffer carries `Rect` sprite frames and the flow-angle LUT.

- `mesh_gpu.wgsl` ports `World::fluid()` end-to-end: still vs flow sprite pick,
  `rendered_depth` corner heights (still/flowing/falling), up/down quads with
  under-fluid culling, per-side quads with `same_fluid`/`hides` suppression,
  overlay quads against face-opaque neighbours, `LIQUID_LIGHT` boost in the light
  matrix (max of self and above), and fluid tinting.
- `gpu_eligible` relaxed: fluids take the GPU path; per-cell quads, custom
  lighting and `TINT_CUSTOM` still force CPU (a `FENCE`-style overlay fixture
  covers the overlay branch).
- Golden test extended with water/lava fixtures — still, flowing (mid-level),
  falling, overlay-side and border same-fluid hiding — still byte-identical.
- Live-verified: a flowing-water pool + waterfall + lava pocket scene renders
  through the WGSL path; `GPU meshing on: 49152 section slots` in
  `logs/rustvulkan.log`, ~990 fps, zero pending.

Stage 3 (per-cell/custom geometry) remains CPU-side.

## Shared GL state block (stage 4 deployed)

`GlState` is the single read accessor for GL state: the Rust stub publishes a
`#[repr(C)] GlBlock` (packed STATE, enables, matrices + per-stack versions,
bindings, viewport/scissor/stencil, texenv, lights, material) that Java reads
when `GlStub.on`; `GlMirror` answers in real-GL/elide mode. All capture paths
(camera, entity, GUI, model, texture, leash, shadow, terrain sampling, proxy)
read through `GlState`. Cold structures stay Java-side (`fboColor`, VBO byte
copies, `GlProxy` snapshots).

Runtime fixes found by the `glStateVerify` dev-property comparator:

- `pub_attrib` must prime GL-spec defaults (texEnv COMBINE/MODE = MODULATE,
  LIGHT0 diffuse (1,1,1,1), position (0,0,1,0), emission (0,0,0,1)) — the
  mirror's `seed()` gets them through the stub's glGet path.
- List replay must dispatch buffered ops to the stub (`GlStream.stubOp`), and
  `realGl()` must not forward during `GL_COMPILE` — the stub's track advances
  at call time like the mirror's; transform-time values (light position bakes
  the modelview) otherwise bake the compile-time matrix.
- Suppression-scope raw mask calls (`GuiCapture.suppressStart`/`suppressEnd`/
  `syncMasks` `glColorMask`/`glDepthMask`) must be skipped in stub mode: the
  stub is the logical tracker, not a framebuffer — masking it made captured
  records carry writes-off state and leaked the mask through `suppressEnd`'s
  restore read (entities, font, menu buttons went invisible).
- Emit-covered ops must reach the stub at mirror-apply time, not the call
  head: `GuiCapture.onStateOp` flushes pending glyph/rect runs before the op
  lands, and their records read `GlState` mid-flush. With the stub applied
  early, `GlState.boundTexture` returned the *new* binding inside the flush —
  the `MOP_BIND_TEXTURE` split check silently never fired, runs merged across
  texture switches and rasterized with the wrong atlas (garbled font/logo).
  `GlStream.deferred()` (`GlStub.on && live()`) now gates the head call:
  emitting wrappers forward only `realGl() && !deferred()`, `emit` dispatches
  `stubOp` right after `GlMirror.applyOp`, `direct()`-site mirror setters get
  the stub call next to them, and the unconditional wrappers (matrix mode,
  push/pop matrix/attrib, active texture, bind texture, viewport,
  depth-range, perspective, program) gate on `!deferred()`. The driver-side
  underflow guards (`glPopMatrix`/`glPopAttrib`) stay real-GL only — in stub
  mode the stub's own `stack_underflow` is the faithful signal; `glPopAttrib`'s
  `GL_TRANSFORM_BIT` mode re-read runs after `emit` in stub mode so it sees
  the restored mode. `GlProxy`'s `emitTexCoord` spellings gate their forward
  the same way. Non-emit calls (uploads, draws, queries, buffer/FBO binds)
  keep forwarding immediately — nothing defers them and no flush can trigger
  on them.

Stage 2 (deployed): the mirror is no longer fed in stub mode. `emit`/list
`replay` call `stubOp` instead of `GlMirror.applyOp`, `direct()` sites call the
stub beside a `!GlStub.on`-gated mirror setter, `beginFrame`/`pending` skip
`GlMirror.resync`, and redundancy checks read the block through
`GlState.capIs`/`depthWriteIs` (same wire-bit mapping as `GlMirror.capIs`).
Cold Java-owned bookkeeping stays fed: `GlMirror.fboColor` (read by
`GuiCapture`) and `GlMirror.buffers` VBO byte copies (read by `GlProxy` map
emulation). `GuiCapture.rawFboTarget` now reads `GlState.drawFramebuffer()`
(the stub tracks FBO binds into the block) instead of the dormant mirror
field. `EntityCapture.endFrame`'s `GlMirror.verify` is real-GL only, and the
`glStateVerify` block/mirror comparator was removed (the mirror is dormant in
stub mode — nothing valid to compare against). `GlStub.install` no longer
seeds the mirror.

Real-GL/elide mode is unchanged: `GlState` accessors fall back to `GlMirror`
fields when no block is attached, and every mirror feed site still runs when
`GlStub.on` is false.

Stage 3 (deployed): the `TAG_GL_STATE` op-delta stream is removed end to end.
It existed only to feed Rust's `gl_state.rs` verifier, which cross-checked
op-reconstructed state against the full state every draw record already
carries — a Stage-1 migration diagnostic that reported zero mismatches in
production (and had already been gated off behind `-Drustvulkan.glVerify`).
Java-side: `GlStream`'s pending buffer, `reserve`/`snapshot`, `hasPending`/
`pending`/`clearPending` accessors, `OP_SNAPSHOT`, and the `VERIFY` property
are gone; `emit`/`replay` now only flush GUI batches and apply to the tracker.
`FeedBuffer` no longer checks `hasPending` or writes tag-45 records before
each record (a per-record branch on every feed write). Rust-side:
`gl_state.rs`, `Update::GlState`, the tag-45 decode arm, and the renderer's
`gl` mirror field + verify/report calls are gone; tag 45 is retired like
25/27. Display-list buffering and `MOP_*` op codes stay — they feed the stub
via `stubOp` at call time, not a feed stream.

Stage 4 (deployed): object bookkeeping left `GlMirror` for a new `GlObjects`.
`GlMirror` now holds only real-GL draw state (STATE, caps, matrices/stacks,
texenv, lights, stencil, versions, `applyOp`/`resync`/`seed`/`verify`/queries)
— its job ends at "the tracker's real-GL incarnation". `GlObjects` owns the
mode-agnostic Java tables the never-elided resource calls feed in both modes:
`fboColor` (GuiCapture's offscreen lane), `buffers` VBO byte copies +
`boundArray`/`boundElement`/`mapped` fields (GlProxy's pointer-API decode),
and `drawFramebuffer`/`readFramebuffer`. Its mutators call the new
`GlMirror.bumpCold()` so real-GL capture keys still notice object changes; in
stub mode that writes dormant counters the block's versions already cover.
`GlState`'s `seg == null` fallbacks for those fields now read `GlObjects`,
`GlMirror.queryInteger`/`resync`/`seed` read/write `GlObjects`, and all
GlStream FBO/buffer handlers call `GlObjects` — no draw-state path in stub
mode touches anything named mirror.


## Nether join-stream throughput (Nov 22-23, deployed)

The Nether join sat at ~17-20 presents/s for ~25 s: the feed only flushed at
client-tick cadence (~20 Hz) plus Java's client thread saturated (~1.4 game
fps) on vanilla chunk/light work + section encode. Fixes, measured on the
saved Nether join (32 k sections):

- **Zombie dirty marks** — `queueSection` re-added marks whose chunk column
  wasn't loaded, so `dirty` never emptied; the new render-frame pump then
  burned its 2 ms budget plus a full re-sort on a queue that could never
  drain (Java capped at ~217 fps). Marks now park in `waiting`, retry on
  `ChunkEvent.Load` + a 100-tick sweep, and are pruned on chunk unload /
  preserved across `resetMirror` like `dirty`. Java recovered to ~9-16 k
  game fps; settled presents ~65 -> ~98/s.
- **Backlog-gated frame pump** — `queueDirtySections` runs per render frame
  only while `dirty > LOAD_BACKLOG` (256); shallow queues stay at tick
  cadence so the pump costs nothing outside floods.
- **Mid-drain flush** — `feed.flush()` once staged bytes pass `FLUSH_AT`
  (768 KiB) inside the drain loop, so a join flood spreads across presents
  instead of landing as ~1.4 MiB bursts at flush cadence.
- **RLE light records** — `TAG_SECTION_LIGHT` sends `(run,value)` pairs per
  half instead of a fixed 4 KiB; the Nether's all-zero sky half collapses
  to one run. Flood wire volume ~75 -> ~20-24 MiB/s.
- **RLE section longs** — `TAG_PALETTE_SECTION` `u64 longs[m]` gained a
  format word; format 1 is `(u32 len, u64 value)` runs (dense netherrack
  packs to a few repeated longs). Raw format kept when runs don't pay.
- **Deeper transition gate** — while the mesh backlog is >512, the reveal
  bar rises from 10 to 60 nearby meshed-geometry sections, so a deep join
  doesn't reveal a mostly-empty view at stream rate. Same 10 s cap and
  settled/streamed escapes; cave spawns still reveal via the shallow bar
  once the backlog drains.
- **Rust receive-side** — `ready` upload order now partitions the nearest
  512 in O(n) instead of sorting the whole backlog per frame;
  `MAX_OUTSTANDING` 512 -> 2048 keeps the world thread fed; the upload
  byte budget scales with backlog depth; GPU-mesher slot writes stage in
  `put_section` and merge contiguous runs per drain (`flush_slots`)
  instead of one `write_buffer` per section.
- **Probe** — `world feed encode: N ms over M sections` logs every ~10 s
  while sections encode, sizing the Java-side encode share of a flood
  before any off-thread move.

Join flood after: ~20-30 presents/s during the initial load (still bounded
by Java's client thread inside `loadWorld` — vanilla chunk processing +
light propagation dominate there), then the world settles far faster than
before and post-settle Java sits at ~9-16 k fps. The remaining flood
bottleneck is per-section encode + vanilla join work on the client thread;
an off-thread encode split (bulk copies to workers, registry/Forge calls
stay client-side) is scoped but unbuilt pending the probe's measured share.

## Worker-thread section encode (Nov 23, 2026)

Section encoding moved off the client thread for all palette sections
(bits <= 8 — the overwhelming majority). The encode probe showed ~4.5-5.5 s
of client-thread encode per 10 s join-flood window (~44-110 us/section), split
96 % into the flagged-section "body": the palette record plus four tails that
each ran a full 4096-cell scan (overrides, tints, cell quads, light overrides)
while resolving only ~1-2 cells per section. Actual-state resolution was
measured separately: ~0.25 us/call — negligible; Forge/registry work was never
the cost, the scans were.

`WorldFeed.queueSection` now does only the client-pinned part inline — the
light record, the palette loop (state ids + flag arrays; `states.id` still
emits def records in order on the client) — then dispatches a task to a
2-6-thread daemon pool (`rv-section-encode`). The worker frames the palette
record (`encodePalette`, incl. the longs RLE) and runs ONE 4096-cell scan that
collects the flagged cells for all four tails at once. Results land in
`encodedBlobs`; `drainEncoded` (called from `queueDirtySections` and the tick)
splices the blob via `FeedBuffer.splice` and `drainTails` resolves the
flagged cells client-side (actual states, ids, tints, quads, packed light) in
the same order as the old in-place tails.

Ordering/staleness: records stay self-describing so out-of-order section
arrival is fine; defs precede their records; tails follow their section's
palette record because drain resolves them right after splicing. Stale
results are dropped by an `encodeEpoch` (bumped in `resetMirror` and
`feedRecovery`) plus a `sent`-membership check (covers chunk unload). Worker
reads of shared `BitArray`/`longs` can tear one long into a stale mesh — same
bounded outcome a slow client encode always allowed; the next mark fixes it.
A worker exception re-dirties the section instead of dropping it silently
(`failedBlobs`, logged-once).

Measured (wide-ids join flood, ~67 600 section encodes): client encode
**4 686 ms -> 155-163 ms** (~2 us/section incl. dispatch; body bucket 12 ms
of which dispatch ~5 ms). ~48 % of encodes were palette-path (32 174); the
rest were clear/uniform/light-only sections already ~1 us. Feed integrity:
0 corrupt, 0 invalid across the flood. Dead code removed:
`queuePaletteOverrides/Tints/CellQuads`; `queuePaletteLightOverrides` stays
for the `queueDirect` light-change path.


## Bounded scheduled-task drain — joins stay playable (Nov 23, 2026)

The remaining "can't move for 5-10 s" on join was vanilla's
`Minecraft.runGameLoop` scheduled-task drain: it polls the queue until empty
inside `synchronized(scheduledTasks)`, so a chunk-data flood reads hundreds of
chunks in one frame while ticks, input and rendering starve (~2 game fps).
`GuiDownloadTerrain` itself never paused the game (`doesGuiPauseGame` false) —
the freeze was the loop.

`MinecraftMixin` now redirects that loop's `Queue.isEmpty` to a per-pass
time box (6 ms): the first non-empty poll arms a deadline, the pass reports
"empty" once it expires, and leftovers keep their FIFO slots for the next
frame. Packet order is untouched — `SPacketPlayerPosLook` arrives early in the
server's send order so the terrain screen still closes quickly. The
`deadline = -1` sentinel re-arms every pass; getting this wrong once (deadline
left expired) made every future poll report empty and froze the client at the
menu while the server said "joined" — watch for it.

Measured (wide-ids autoJoin, ~104 k section flood): game fps stayed ~86-92
during the heaviest streaming, ~4 fps only inside the initial loadWorld
window, settled ~5 000 fps ~19 s after join — vs ~2 fps for 10-20 s
previously. Encode probe during the flood: 326 ms over 87 264 sections
(~28 862 on the encode workers), 0 corrupt/invalid. Movement stays real-time
the whole load; the transition gate still covers the visuals until nearby
terrain exists.


## Catchup-tick cap during deep backlog (Nov 23, 2026)

The next join-floor layer after the task-drain bound: `runGameLoop` runs
`Math.min(10, timer.elapsedTicks)` catchup ticks per frame. During a flood
every frame is slow, `elapsedTicks` accumulates, and each of the ten ticks can
burn the 25 ms `LOAD_BUDGET` in `queueDirtySections` — up to ~250 ms/frame of
drain work alone, which is what kept the post-drain-bound window at ~90 fps.

`MinecraftMixin` redirects that `Math.min` call site: while
`RustVulkanMod.deepBacklog()` (section backlog > `LOAD_BACKLOG`) the cap is 2
catchup ticks per frame instead of 10 — the sim falls behind wall-clock for a
few seconds instead of the renderer starving. It does not skip ticks; the
timer catches up at the capped rate and normal ticking resumes when the
backlog drains.

Measured (wide-ids autoJoin, ~67 600 section flood): **~1 178 game fps during
the join flood** (vs ~90 fps above, ~2 fps originally), full mirror (~23 141
sections) in ~9 s wall-clock, settled ~5 900 fps. Encode probe during the
flood: 415 ms over 67 584 sections (~6 us each, 23 141 on workers);
`actual-state` is now the largest bucket at 307 ms over ~4.9 M calls
(~62 ns each — Nether terrain flags ~73 cells/section vs ~0.4 in snow
overworld). 0 corrupt, 0 invalid across all windows. 291 Rust tests +
`gradlew check` green.

Launch note: Prism's "Low free memory" QMessageBox silently gates `-l`
launches (the console window opens but the JVM never spawns until the dialog
is answered — it has no timeout). If automated launches hang, check for that
modal; it's dismissed via UI Automation on the `QMessageBox` class window.


## Join/dimension-change pass: Celeritas/Nothirium ideas, done per section (Nov 23, 2026)

Measured with a scripted round trip (`timedCommands` in DevAuto: join →
`/forge setdimension @p -1` → back), JFR on the client thread, and temporary
probes (removed). The save logs out in the Nether, so "join" below is a
Nether join — the earlier ~1 178 fps figure was an overworld join.

Baseline: Nether join at **4-7 Java fps for ~20 s**; Rust issued **~230 000
GPU mesh jobs for 32 174 sections (~7x)**; visible meshes took **~60 s**
(4k -> 8k -> 11k -> 15k -> 24k -> 32k per 10 s window). Java resends were
0 — every section is sent once; the amplification was all Rust-side.

What changed (all verified live, 0 corrupt / 0 invalid):

- **Neighbour-complete meshing** (`world_thread.rs`). Celeritas'
  `ChunkTracker` and Nothirium's `RenderChunk.canCompile` both build a chunk
  only once its 3x3 chunk ring is loaded, and as a result never draw the
  outer ring. Here it's per section: a dirty section waits until all six face
  neighbours have *arrived* (`received` bitmask per column — air/cleared
  sections count, as do positions above/below the world), and parked sections
  are woken explicitly when a neighbour arrives (an air neighbour marks
  nothing in `World::apply`). Unlike the chunk trackers nothing is hidden for
  good: sections within 3 of the eye mesh immediately (reveal unchanged), and
  the rim meshes once it has waited `SETTLE` (1.5 s) *and* section arrivals
  have been quiet for 500 ms (the server paces chunks; a fixed timeout fired
  on sections whose neighbour chunk was merely queued), capped at 8 s. A
  deferred section still ships its GPU slot payload when picked — the
  compute mesher's halo reads need it. Pending counts include parked ones.
- **Content-identical resends skip neighbour remeshes** (`world.rs`). An
  unchanged light record marks nothing; a changed one marks only the
  neighbours across faces whose boundary-layer nibbles changed (vanilla's
  client relight checks notify every write and kept a settled Nether
  re-meshing ~2k sections/s). An identical block resend marks only itself,
  unless it dropped light overrides (those feed neighbours' light matrices).
- **Vanilla `BlockLiquid` is no longer `LIGHT_CUSTOM`** (`StateTable`). JFR:
  **72 % of the client thread** during the Nether join was
  `queueCellLight -> BlockLiquid.getPackedLightmapCoords` — 7 packed-light
  world queries per lava cell, in lava oceans. Rust already ports that exact
  rule (max of the cell and the one above) in `light_matrix`, `fluid_light`
  and `mesh_gpu.wgsl`; the GPU-vs-CPU mesh regression covers liquids without
  the flag. Subclasses that override it again are still caught.
- **O(1) chunk load/unload bookkeeping** (`WorldFeed`). `onChunkLoad`'s
  `waiting.removeIf` and `onChunkUnload`'s scans of `dirty/waiting/sent`
  were ~25 % of the client thread while a join churned chunks; they now
  touch the column's 16 keys directly.
- **Worker-encode race fixed** (`WorldFeed.inFlight`). A block change in a
  section whose worker encode was still in flight emitted a set-block that
  the later blob splice overwrote (and two encodes of one section could
  finish out of order). Dispatches carry a sequence; only the newest blob
  splices, and positions changed meanwhile replay through `sendBlock` right
  after it (from fresh world state, so constant churn can't starve it).
- **Splice pacing**. `drainEncoded` now stops at the same ring headroom as the
  inline drain, flushes at `FLUSH_AT`, and dispatch stops at 2 048 in-flight
  encodes. Without it the now-faster client overflowed the ring (dropped
  batches + a 2 943-chunk recovery resend) on the first post-fix join.
- **`System.gc()` in `loadWorld`** runs only on world exit (56-120 ms
  stop-the-world on every join/dimension change before; kept on exit where it
  reclaims the old world behind the menu).

Result (same save, final build): Nether join **~16 700 Java fps in the first
10 s window, all 32 444 meshes built inside it** (mesh jobs ~1.6x per
section), presents 818 -> 1 276/s as it settles; overworld leg ~4 400 fps
during its flood with ~1.5x jobs; post-stream re-meshing down to a trickle.

Follow-ups completed Nov 23:
- **Client relight deferral** (`WorldRelightMixin`). `World.
  playMoodSoundAndCheckLight` (the client-only call into
  `Chunk.enqueueRelightChecks`, ~14 % of the client thread after a Nether
  join) is cancelled while `deepBacklog()`. The per-chunk 0..4096 cursor just
  resumes after the flood, so correctness is unchanged — `WorldServer`'s own
  relight path is a different call site and is untouched.
- **Java-side light dedup** (`WorldFeed.lightHashes` +
  `queueLightChanges`). `notifyLightSet` re-checks now hash the section's two
  nibble arrays (wyhash-style over the raw `long` view, 0 remapped to 1) and
  skip the emit when the light content is unchanged — vanilla's
  darken-then-restore passes no longer resend. The hash is stored on emit and
  cleared on unload/reset, so a recover or a new section can't poison it.
- **`getActualState` view** (`drainTails`). Neighbour-dependent cells
  resolve against a `ChunkCache` world view (section + one-block border,
  the same window `RenderChunk.rebuildWorldView` builds) so each neighbour
  read is an array index, not a chunk-map lookup. The calls remain
  client-pinned Forge work; the view just makes each one cheap.
- **Entity-texture `0xfc0` reject fixed** (`EntityTextures`). Two root
  causes, both in the GL-less stub: `get_tex_level_parameteriv` answers
  `max(dim>>level,1)` forever instead of 0 past the chain, so the mip probe
  never terminated and encoded 16 levels; and `glGetTexImage` is a no-op for
  level > 0 (the stub only stores level-0 pixels), so even a bounded loop
  would have shipped unwritten regions. The probe loop is now bounded by the
  computed chain length (the decoder's `max_levels` formula), checks exact
  expected dims, sentinel-fills each mip region before readback, and
  truncates the chain at the first level GL didn't write — Rust generates
  any unsent mips via `atlas::mip_chain`. `emitAtlasLayout`'s `MAX_LEVEL`
  read (stub default 1000) got the same computed clamp. Verified live:
  `terrain atlas bound (5 mip levels)`, zero rejects over a scripted
  Nether round trip and a world exit.
- **GPU readback tests pass again.** All 21 `--ignored` GPU tests green;
  the earlier entity/GUI/fog black-pixel failures were fixed by the
  `FrameKey.viewport` propagation (the failures observed mid-session were a
  stale test binary).

Verified Nov 23 (live, scripted OW -> Nether -> OW round trip): Nether leg
~4 128 game fps mid-transition (1 held reveal), 12-13.6 k fps settled;
return leg ~10.3 k fps; 0 corrupt / 0 invalid records in every window;
294 Rust tests + `gradlew check` green.

Not done / next candidates:
- Overworld floods still spend ~1 s per 10 s window in ~17 M
  `getActualState` calls (grass/snowy, plants) — client-pinned Forge calls.


## Entity occlusion culling (Nov 23, deployed)

Entity-style draws rooted in sections the camera can't reach now skip the
whole per-call cost: uniform slot, pipeline/texture ensures, and the GPU
draw. Covers entities, pose parts, TESRs, and the shadow/leash/nameplate
calls — everything whose ListCall modelview is world-anchored. No wire
change: `call_hidden` recovers each call's model-origin section from the
existing `camera.view^-1 * rebase` matrix (the same `camera_rebase` the
frame already sends) times `modelview.w_axis`.

Cull rule (fail-safe in both directions):

- A call is culled only when its origin section is unreachable AND no
  face-neighbour is `visible() && open()` — reachable open space the model
  could straddle into. Drawn occluder walls (CLOSED connectivity) do not
  save it: nothing shows through them, so pocket-adjacent mobs still cull.
- `open()` = OPEN connectivity, unbounded, or no metadata — so an unmeshed
  neighbour always saves the draw (conservative near streaming edges).
- HAND-flagged calls (camera-space modelview) and non-finite origins are
  exempt; an inactive occlusion query culls nothing.
- The prepared-draws reuse key gained `query_fingerprint()` — identical
  frames under a changed traversal no longer replay stale visibility.

The directional (enter->exit face-pair) connectivity means a culled
section CAN sit next to reachable open space — the one-way-door case the
neighbour test exists for. Unit test `entity_occlusion_culls_only_fully_hidden_calls`
covers the sealed pocket, the reachable-open neighbour save, the unmeshed
neighbour save, HAND exemption and the inactive query.

`occlusion_culled` is in the entity diagnostics line (bounded logging).
295 Rust tests green; clippy clean on touched files. Deployed to wide-ids
while the previous build ran — takes effect next launch.

Not covered: calls with no world position (hud-space records) keep
drawing; the cull is per-call, so a TESR batch whose calls all share one
hidden section culls each call individually.

## White-terrain window + block-light strobing (Nov 23, deployed)

Two live issues reported in the Nether:

- **White netherrack during the join window.** Terrain samples a 1x1 white
  placeholder until the blocks atlas binds, and the atlas layout record
  emitted lazily on the first texture bind — after sections had already
  started drawing. The window was always there but invisible while joins
  froze; at thousands of fps it reads as a white flash. Fix:
  `EntityTextures.prewarmAtlas` binds the atlas on the default unit and
  runs the normal `capture()` path from `RustVulkanMod.pumpWorldFeed`
  (inside `loadWorld`'s blocking wait), so the layout is on the wire
  before the flood's first sections. Deferred attempts retry via the
  normal bind path.
- **Block-light strobing → corrected diagnosis (Nov 23, deployed).**
  `torchFlickerX` steps in `updateTorchFlicker` from `updateRenderer` —
  once per client tick (20 Hz), not per render frame as first reported.
  The feed's earlier wall-clock port (~144 steps/s) overshot vanilla by
  ~7x; `p[1]` now reads `torchFlickerX` directly for exact parity.
- **Whole-screen darker/brighter pulses (the remaining flicker).**
  `GuiIngame.renderVignette` eases `prevVignetteBrightness` 1% per
  *render frame* toward `1 - player.getBrightness()` — a ~1.7 s response
  designed for 60 fps. At ~12000 fps it converges instantly, so any
  light-level oscillation at the eye strobes the fullscreen
  edge-darkening overlay (the quad multiplies every pixel). Fix:
  `GuiIngameMixin` redirects the field write to the same exponential
  approach paced 60 steps/s wall-clock. Per-frame-smoothing audit of the
  visible path: `fogColor1` (updateRenderer) and `torchFlickerX` are
  tick-paced already; `updateFovModifierHand` converges in ~5 frames on
  item change only; lightmap cell blends are stateless.

## Whole-screen flash root cause: the feed coalescer's window-local segment shield (Nov 24, deployed)

The vignette/flicker detours above were wrong. Probe trail: `gui commands
collapsed ~104 -> ~49` events (the inventory GUI + dim overlay absent for
single frames), `fbo 0`, zero offscreen suppressions, `frame begin found N
uncommitted gui commands` every frame, `frames begins/ends ~15:1`, then
Java's `frame cycle` counters proving Java emits perfectly balanced
begins/ends — the "missing" Ends were being consumed by the `feed_records`
frame coalescer.

Mechanism: at ~12k game fps vs ~500 drains/s, each drain window holds many
complete frames; all but the last are superseded and their
`protocol::coalesce_droppable(tag)` records skipped. Records inside an open
`GuiSegment` record (the retained screen content, `op0`..`op1`) are meant to
be shielded — but the shield was `let mut segment_open = false`, a
window-local variable. A screen segment spanning a drain boundary lost its
shield: its `TAG_GUI_TEXT`/`TAG_GUI_RECTS`/`TAG_DRAW_SAME` records were
dropped as droppable and `op1` stored a truncated kept set (~15-25 commands
instead of ~55). Replay frames then committed ~49 (HUD only) for one frame —
the flash.

Fix: the droppable check reads `self.entities.gui_segment_start.is_some()`
(the authoritative flag that spans drain windows) instead of the local;
the local variable and its op0/op1 tracking are gone.

Leftover instrumentation (all bounded/stats-line, low noise): Rust —
`gui commands collapsed`, `game framebuffer` flip, `frame begin found N
uncommitted`, `camera-less frame end dropped`, `gui segment replay dropped`,
`frames begins/ends` + `abandoned` in the "gui same" line; Java —
`gui: N draws not emitted (inactive/offscreen/blitMain)`,
`gui: active dropped mid-record`, `frame cycle` counters. Strip when
convenient.

## Nether pending-mesh accumulation (Nov 24, deployed probes + fixes)

"Pending" in the title = `world_pending` (world thread `dirty` + parked
`deferred`) + `ready` (built, awaiting the per-frame upload budget).

Likely inflow: `TAG_SECTION_LIGHT`. Vanilla runs `Chunk.func_76594_o` — an
incremental 4096-cell relight scan — on every arriving non-overworld chunk
(`NetHandlerPlayClient` only calls the reset+scan for
`!(provider instanceof WorldProviderSurface)`), and lava-saturated Nether
terrain produces real light changes continuously. Each `Update::Light` marks
its section plus touched-face neighbours (up to 7 marks/record). The feed
stats line never counted light records, so `+0` lines couldn't rule it out.

Changes:

- **Light marks batch.** `Update::Light` applies normally (`self.light` and
  the fingerprint update immediately — instant block-driven remeshes always
  read current light) but its dirty marks go to a `light_dirty` side queue,
  promoted into `dirty` every `LIGHT_SWEEP` (200 ms). Promote drops marks for
  sections already queued or parked; job dispatch (parked-settle, GpuMesh,
  CPU Mesh sends) drops the mark since the job reads current light anyway.
- **`last_section` refreshes only on first receipt.** The `QUIET` part of
  `settled()` detects "the chunk stream paused"; a resend isn't stream
  progress — previously every resend reset the quiet clock and held parked
  sections at `SETTLE_MAX` (8 s) instead of settling at ~2 s.
- **Face-targeted resend marking.** `Update::Section` now diffs old vs new
  cells and marks only the boundary faces that actually changed (like
  `SetBlock`/`Light` already did): interior-only resends remesh just the
  section instead of all 6 neighbours. Fresh sections and dropped light
  overrides keep the conservative all-faces mark.

Probes (in the feed line): `+N light` counts `Update::Light` records, and
`N pending (N parked)` splits the world-thread queue into open-queue vs
neighbour-parked. If `+light` stays non-zero at standstill in the Nether,
light churn is the inflow; if `parked` dominates while moving, it's rim
deferral instead.

### Round-3 audit fixes (deployed)

Continuation of the same hunt — smaller re-dirty amplifiers found by auditing
every `dirty.insert` caller for change-blind resends:

- **`ChunkBiomes` / `ColumnColors` compare-before-insert.** Both used to
  unconditionally `dirty_column_neighborhood` (up to ~72 section marks per
  record). Identical resends now skip the mark entirely — mirrors the
  identical-light early return.
- **`Tints`, `CellQuads`, `LightOverrides` gate the mark on per-cell
  changes.** All three extend-then-marked; identical resends forced remeshes.
  The entry maps are diffed cell-by-cell; `LightOverrides` also computes
  affected faces only from cells that actually changed instead of every
  overridden cell.
- **`force_cpu` is pruned.** `Gpu::remesh` can pin a section to CPU meshing
  (missing arena slot — transient — or extras overflow — persistent); the set
  was never pruned, so pins accumulated forever and leaked positions across
  unloads. Removal paths and the `gone` sweep now remove the position.
- **Near-eye promotion for parked sections.** The `SWEEP` only promoted
  `deferred` entries via `settled()`; a section parked while far away stayed
  parked up to 8 s even after the player walked into its neighbourhood,
  leaving a visible hole. The sweep now also promotes anything inside
  `NEAR_SQ`.

Still ruled out during the audit: `MeshBudget::admit`'s `used != 0` guard
admits the first mesh per frame regardless of size (no head-of-line stall);
`occlusion_camera_safe` is a <=4096-cell AABB scan (cheap, not a per-frame
concern); `remesh`/`receive_world` run on every presented frame; chunk-data
packets mark the full 0-256 column so Nether y>=8 slots arrive as
`TAG_CLEAR_SECTION` and set `received` bits — the completeness gate isn't
Nether-blocked.

### Round-4 audit fixes (deployed)

- **Diagonal-neighbour marking gap.** `mark_neighbour_faces` marked only the
  6 face neighbours, but `mesh_key` (and the GPU mesher's 27-slot halo) keys
  on the full ±1 cube — vertex AO and smooth light read one cell into edge
  and corner-diagonal sections. A change on an edge or corner cell left the
  diagonal sections' corner shading stale until some unrelated mark remeshed
  them (vanilla marks a ±1 cube per `setBlockState` for the same reason).
  The face bitmask now expands each touched axis into ±1 offsets and marks
  every non-empty product: interior 1, face 1, edge 3, corner 7 neighbours,
  all-faces 26 — exactly `mesh_key`'s read domain. `mark_with_neighbours`
  (fresh sections, ghost removal) and `UnloadChunk`'s rebuild-neighbours
  loop now use the same ±1 expansion.
- **Stale halo slots under batch truncation.** `GpuSection` slot payloads
  shipped only for `present` — the nearest-`take` (~`workers*4`) dirty
  batch. When `dirty` exceeded the batch, a dispatched GPU job could read
  an unselected dirty neighbour's older slot and bake stale border cells
  permanently — nothing re-marks the job's section afterward. The dispatch
  now also ships slots for in-world dirty members of `present`'s ±1
  neighbourhood.

Also verified this round: `mesh_key` covers every mesh input (blocks, light,
tints, cell lights/quads for all 26 neighbours, biome columns, column
colours, state-def/AO/sky globals) so the CPU content cache can't serve
stale; every mutating apply arm refreshes the section fingerprint;
`FromWorld::Pending` sends only on count change; `ToWorld::Remesh` pins
`force_cpu` + re-dirties (no GPU-decline loop); `gui_segments` kept-sets
reset on `Update::Reset`; `deferred` entries for gone sections self-heal
through the settle sweep.

### Round-5 audit fixes (deployed)

- **Generated-mesh lifetime vs stored GUI segments.** The per-commit retire
  sweep dropped any generated (glyph/leash/panorama) mesh unused in that
  commit's records — but a stored `gui_segments` kept-set survives
  unreplayed indefinitely (a second screen opening over the first stops its
  replays). Re-opening the screen had Java emit an op>=2 replay against a
  kept set whose mesh ids were retired: replay draws dead ids (replay
  itself doesn't re-intern) until the segment re-recorded. The sweep now
  unions `gui_segments`-referenced mesh ids into the used set — kept
  segments keep their meshes alive exactly as long as they're retained.
- **`MeshCache` accounting on same-key insert.** `mesh_key` is content-
  keyed (no position), so two identical-content sections in one batch
  (e.g. air sections) both miss, both build, and both `insert` the same
  key: `map.insert` overwrote but `bytes` double-counted and `order`
  queued the key twice — eviction removed the entry once, leaving a
  phantom charge that permanently shrank effective capacity. Insert now
  nets the replaced payload's bytes and skips the duplicate order entry.

Also verified this round: Java unload bookkeeping prunes every per-section
set (`lightDirty` lingers one tick but `queueLightChanges` gates on
`sent.contains` — records can't send post-unload); `knownChunks`
intentionally survives `resetMirror` (the recovery paths iterate it);
`AmbientOcclusion`/`WorldFlags` XOR-fold is change-gated (not resend-
toggleable); `mesh_gen` epoch + submit-time slot check make stale GPU
results unreachable; FBO lanes are strictly flat (`laneSwap` ENDs before
BEGIN); `trash` drains under a 2 ms per-frame budget; `neighbours_received`
treats out-of-range y as received (no boundary parking).

### Round-6 audit fixes (deployed)

- **`Neighbourhood` cache sized for the ±1 cube.** The per-mesh section
  cache held 8 entries — enough for self + 6 faces + one spare — but edge
  and corner cells' AO/light samples read diagonal sections too, so the
  9th+ distinct section re-queried `sections`/`light`/`cell_lights` on
  every sample. Now 27 entries — a mesh can never touch more than the
  ±1 cube.

Also verified this round: `ready` drains nearest-512-windowed with a
first-mesh `admit` guard + time cap (no stalls); `consumed` clamps the
`outstanding` subtract (no underflow); every mesh send is consumed exactly
once (upload, removed, superseded, or reset); `upload`/`upload_packed`
invalidate `visibility` unconditionally so new sections reach the cull;
GPU slot lifetime is safe by queue ordering — `write_buffer`s queued
after a dispatch can't affect in-flight jobs, `flush_slots` runs before
`submit` each pass, freed indices resolve `NO_SLOT`, and last-writer-wins
dedup covers free/reuse within a batch; entity `texture_groups` are
pruned on texture delete/dirty and by the per-prepare retain; GPU-mesher
`pending` is bounded by `MAX_OUTSTANDING` and drains `MAX_JOBS` per
dispatch.

### Round-7 audit fixes (deployed)

- **Animated sprites froze on non-mipmapped atlases** (`entity_textures.rs`).
  `TextureCache::animate` skipped any ready texture whose CPU pixels had been
  released — but `release_uploaded` frees exactly the *non*-mipmapped
  textures (mipmapped ones keep the copy so regions can regenerate lower
  levels). A `mipmapLevels=0` options.txt makes the blocks atlas
  non-mipmapped: after the first release, `animate` skipped it forever and
  water/lava/fire stuck at frame 0 — vanilla still animates there. The
  level-0 `Region` is all the GPU patch needs for a non-mipmapped texture,
  so it's now emitted regardless; the CPU paste is skipped only when the
  copy is gone.
- **`layer_quads` FaceData stride could allocate ~275 GB** (`model_bake.rs`).
  Forge's `v * vMax + u` bit-array index needs `vMax² + uMax` bits — Java's
  `BitSet`, one bit per entry. The Rust port used `vec![bool]` — one *byte*
  per entry — so a pathological sprite (the PNG decoder allows strips up to
  512K tall) requests ~275 GB and aborts the process where Java merely
  OOMs. The stride is now capped at `1 << 22` entries (~4 MB × 4 sides;
  still covers ~2048-px icons vs vanilla's 16px) — oversized sprites keep
  their front/back sheets and just skip rim quads.

Also verified this round: the `feed.rs` ring drain bounds every record
(dead-tail wrap rule matches the writer's; corrupt regions are consumed
and counted for Java's resend recovery); `terrain_batch` grow/copy only
needs pre-allocation bytes (resize-at-end tails are rewritten by the same
upload; reused mid-arena ranges can never exceed capacity); the occlusion
BFS is conservative (monotone-axis moves, bounded u8 node state, unknown
or unbounded sections never cull); protocol decode caps every count
before allocation (`palette_section` requires exact long counts per
layout); `patch_texture` regenerates GPU mips per 16×16 tile so animated
sprites don't bleed neighbours; `terrain_upload` chunk lifecycle and the
`allowed` admission semantics (defer busy, admit one idle oversized);
`weather.rs` column validation + exact-fit buffers; `sky.rs` slot bounds
and the prepare-key covering every input; GUI `frame_slots` Rc-pointer
dedup is safe (the commands slice pins every Rc for the pass) and
`replay_input_key` mixes `entities.texture_version()` at every
`texture_groups` mutation.

### Round-8 audit (transport + FFI boundary — all verified clean)

Java side and the shared-memory contracts, first full pass:

- `FeedBuffer` enforces the declared-size contract at every `begin`/`flush`;
  `splice` replays only complete records and re-walks framing for
  `GuiCapture.interleave`; `NativeRender.submit` pre-validates batch framing
  before copying, writes `TAG_PAD` headers matching the Rust reader's
  dead-tail rule, publishes `write` once with release, drops-and-rescues on
  ring-full (2 s coalesce), and defers `drainRescue` past the staging reset
  so recovery records never interleave into a live batch. `backlogged()`
  skips whole frames — lossless pacing — instead of overflowing.
- `EntityRepeat` is sound: proof-by-compare retires entities whose bytes
  drift under an identical fingerprint; windows are frame-walked and
  rejected if they contain referents outside the window (SAME/REF/MV/
  SEGMENT), cross an FBO lane edge, or overrun 64 KiB;
  `MAX_AGE_FRAMES` (256) sits under half the body-resend margin (512), and
  spliced full calls drop the matching Java probe so a later SAME can't
  bind to the rebased wire state. `EntityCapture`'s owner mirrors
  (`sentOwner`/`syncSentOwner`/`dropCallBase`) match the contract.
- `WorldFeed.queueLightChanges` is triple-gated (`sent`, not-`dirty`,
  hash-diff) and RLE sizes match the decoder exactly (`(value,count)`
  pairs, 255-cap, exact half-fill enforced Rust-side).
- `input.rs`/`RustWindowBridge` rings are disciplined SPSC both ways —
  evict-oldest policy matches `LegacyInputQueues`; producer-bumps-read can
  in theory tear a mid-read slot but needs ~256 events inside a
  nanosecond-scale window (cosmetic, unreachable in practice). `Title`
  shares one slot (a same-tick double-title could read the newer bytes —
  cosmetic only); `Icon` is properly serialized through `icon_ack`.
- FFI: `rv_last_error`/`rv_screenshot`/`rv_gl_proc_address`/`rv_shutdown`
  are null-safe and panic-free; `rv_init` is guarded; block pointers are
  process-lifetime statics. `camera.rs`'s seqlock is correct (odd/even +
  acquire both ends, all-atomic fields, `surface_size` outside the lock),
  proven by the no-tear contention test.
- `JavaModelCapture` scope stack pops only on exact owner match and warns
  once on a leak — a nested-scope bug degrades to vanilla rendering rather
  than corrupting pose attribution.

No code changes this round; the transport layer passed end-to-end.

### Round-9 audit (asset-decode and small-module bounds — four fixes)

The shared `decode_png` bound (8192 x 512K for animated strips) is far
larger than any caller that sizes a GPU texture straight from the image:

- `decode_png` allocated the decode buffer (`output_buffer_size`) *before*
  checking dims — a hostile PNG's IHDR alone requested up to 17 GB
  transiently. IHDR dims are now validated before the allocation.
- `panorama::set_faces` built a `w x h x 6` array from face[0]'s raw dims
  (8192^2 x 6 = 1.5 GB+). Dims now clamp under `FACE_CAP` (2048, 8x
  vanilla's 256) via aspect-preserving `Image::fit_dims` + shared
  `atlas::resample_nearest` (moved out of panorama).
- `sky::bind_group` and `weather::set_texture` created textures from raw
  image dims the same way — capped at 4096 (HD packs) and 1024
  (vanilla ships 64) respectively.
- `loading.rs` — a malformed `bar` record with `steps = -1` divided by
  zero computing the fill width (render-thread panic). Steps now clamp at
  parse.
- `input::mouse_button` — `1u64 << button.min(63)` only clamped high; a
  future negative caller would shift-panic. Now `clamp(0, 63)`.

Verified clean: `entity_state`/`entity_models` (pipeline-key
normalization, whitelist enums, topological part ordering, atomic pose
emission), `post.rs` (atomic bind-group rebuild on resize, ping-pong
indexing), `performance.rs` (histogram bin math exactly bounded;
`unreachable!` safe by the count invariant), `acquire_profile.rs`
(nested-scope invalidation, matched-only accounting), `input.rs`
remainder (evict-oldest SPSC both rings, focus-loss key release),
`fog.rs` (full snapshot validation), `pipe_cache.rs` (pending-key dedup),
`noise.rs` (bit-exact vectors), `loading.rs` remainder (seqlock poll,
len clamp, `Texture::new` bounds on upload, `max(1)` memory guard),
`panorama.rs` remainder (blur-copy ordering matches vanilla's
sample-then-draw; face reload keyed on locations + store growth).

Noted, not fixed: `DrawState::blend_constant` can't express a mix of
`CONSTANT_COLOR` and `CONSTANT_ALPHA` in one RGB blend pair (wgpu has a
single blend constant; the alpha-broadcast picks one). Vanilla never
combines them; a mod doing so renders slightly wrong for that draw.

### Java renderer: entity details and world overlays (2026-12-06)

The Java-owned wgpu renderer gained the remaining per-frame world visuals,
each ported from its proven Rust implementation and verified in game:

- **Particles** (`JavaParticles` + `javagpu/ParticlePipeline`): vanilla's
  billboard corner math with interpolated-angle quaternion rotation about the
  camera axis, camera-relative positions, per-particle texture runs.
- **Entity ground shadows** (`JavaShadows`): `NativeShadow`'s exact block scan
  tapped at `Render.renderShadow`, quads expanded into the particle pipeline
  (same vertex layout/blend/depth state), shadow.png resolved lazily through
  the texture manager.
- **Entity fire** (`JavaParticles.captureFire`): port of `entity_fire.rs` —
  stacked flame billboards rotated about the entity's Y axis toward the viewer,
  shrinking 0.9x/rising 0.45 per layer, alternating mirrored fire sprites.
- **Selection outline** (`JavaSelection` + `javagpu/SelectionPipeline`): port
  of `selection_box.rs` — screen-space fat lines replicating glLineWidth(2),
  static 72-vertex mesh in a storage buffer, black 0.4 alpha, no depth write.

- **Block-break crack overlay** (`JavaDamage` + a crack variant of the particle
  pipeline): the `drawBlockDamageTexture` scan resolves Forge's `getDamageModel`
  retextured quads in Java exactly as vanilla's `renderBlockDamage` consumes
  them — DST_COLOR/SRC_COLOR double-multiply, depth bias mirroring Forge's
  polygon offset, per-face neighbour lighting, halved vertex alpha matching
  vanilla's colour for the alpha test. Verified with a DevAuto `crackTest`
  hook (injecting+refreshing a `DestroyBlockProgress`; vanilla expires entries
  after 400 cloud ticks).
- **TESRs** (chests, signs, beds, banners, skulls, shulker boxes): one-line
  capture fix — `ModelBase.isChild` defaults true and entity renderers re-set
  it per render, but TESR models never touch it, so the isChild gate rejected
  every tile-entity pose in both renderers. The gate now only applies to
  entity owners. Verified in game: bed, chest and sign post render correctly.

- **Weather** (`JavaWeather` + a repeat-sampler variant of the particle
  pipeline): rain/snow ported from `weather.rs`, fed by the same column grid
  `EntityCapture.weather` resolves for the wire — per-column java.util.Random
  drift with cached gaussian, radial extents with the degenerate centre
  skipped, inverted V scrolling, snow brightening, edge fade. Verified in
  game with /weather rain.

- **Leashes** (`JavaLeashes`): port of `entity_leash.rs` — two 24-segment
  catenary ribbons interpolated linearly in x/z and on (t2+t)/2 in y with the
  (24-j)/18 + 0.125 neck-to-hand ramp, alternating dark/bright brown segments
  and both strips' corner offsets verbatim, vertex-lit through the entity's
  brightness over the untextured white fallback. Expansion is deferred to the
  particle-pass flush because the pipeline's beginFrame resets its vertex
  buffer at draw time — vertices written during the entity pass would be
  wiped. Verified in game: leashed cow on a fence post shows the rope with
  the correct sag, thickness, anchor points and striping. Test-harness note:
  summoning a fence-leashed animal needs `Leashed:1b` alongside the
  `Leash:{X,Y,Z}` compound, and the fence must exist before the summon.

- **Nameplates** (`JavaNameplates`, committed, verified in game): port of
  `entity_text.rs` — pen-space glyph quads with vanilla's corner math (ASCII
  cells off charWidth, unicode off glyphWidth, italic shear), the 25%-black
  plate, CPU-transformed through the captured billboard root into
  camera-relative space, streamed into the particle pipeline at the
  particle-pass flush. Two bugs found: (1) a debugging red herring — a
  `@Shadow` probe on `canRenderName` failed to apply in the reobfuscated
  runtime (no refmap entry), killing the whole mixin with a FATAL apply
  error during startup, so every probe in the game never fired because the
  game never reached the world — lesson: never `@Shadow` methods that lack
  refmap entries, and check `latest.log` for mixin apply errors before
  trusting silent probes; (2) the real renderer bug — the particle pipeline
  drops runs whose texture has no captured view, and nothing captured the
  font sheet: `JavaTextures.captureRebinding` at emission time in
  `JavaNameplates.capture` fixes it. Verified: a `CustomName`+`CustomNameVisible`
  cow shows its plate with correct text, position, billboarding and the
  see-through pass.

- **Enchant glint / flat item poses** (committed, verified in game — dropped
  enchanted swords show blue blade + purple glint sheen; plain drops render):
  the entity pipeline's draw record carries the captured GL texture matrix
  (applied to UVs in the vertex shader, identity for non-glint draws), and
  `EntityModels.flatPose` now feeds a new `JavaEntities.flatPose` world-space
  path — item entities, item frames and glint redraws were all Rust-feed-only
  before, so this also ports plain dropped items, not just the glint.
  The fix: pipelines are per-draw state variants keyed on the captured GL
  state (cull, depth func/write, blend factors+equations), created lazily.
  Remaining minor gap: the pipeline sampler is ClampToEdge but the glint
  noise tiles (texture matrix scales UV by 8) — repeat-wrap per draw would
  be exact; visually close already. Test-harness notes: `timedCommands`
  only run when a `commands=` property is present in the dev properties file
  (even empty) — a rig without it silently never executes. `Age:-32768` item
  entities never despawn, so repeated summon rigs accumulate copies.

The entity hurt overlay is verified in game (commit ae9a996): a cow with
pinned hurtTime renders solid red exactly like vanilla's damage flash —
capture, transport and the shader overlay-mix confirmed end to end. The
DevAuto `hurtTest=<radius>` dev hook follows the crackTest pattern. The
desktop-freeze window-pump experiment in
`RustWindowBridge.java`/`LoadingScreen.java` remains uncommitted.

### Sign text — completed and verified in game

`SignTextCapture` + `SignRendererMixin` implement the design that was
researched here (it was a NEW capture path — the Rust renderer never had
one): the mixin arms at `TileEntitySignRenderer.render` HEAD and closes at
RETURN, glyphs route through `GuiCapture.glyph` alongside the nameplate
check, the root matrix snapshots lazily at the first glyph (the fully
composed sign-face transform), same-material runs emit into
`JavaNameplates.capture` with width 0 (no plate). Verified in game: four
lines render centered, black, correct scale and orientation on a standing
sign's face, no background plate, no interference with GUI text.

Test-harness gotcha found the hard way: `rustvulkan-dev.properties` is
read by `java.util.Properties`, which eats backslashes — NBT JSON in a
`blockdata` command needs doubled backslashes (`\\"` in the file for each
`\"` in the command) or the parse silently fails and the test rig is blank.
Also: standing sign rotation 0 faces south (+z), rotation 4 is edge-on to
a south viewer; and a `/tp` target even half a block past a platform edge
drops the player to the ground between repeat intervals.

### Texture animation — fixed and verified (commit feac431)

Water/lava/portal/fire froze at frame 0 because the Rust design cancelled
vanilla `updateAnimations` once the atlas shipped its sprite layout (Rust
re-animated from strips; the Java renderer never did). Now vanilla stays
authoritative: with the probe active (`JavaGpuProbe.active()` — new static,
set when `wrap` succeeds) the tick runs, and `TextureUtilMixin` forwards
each sprite rectangle into the captured wgpu texture at every mip level
via `JavaTextures.writeRegion`. Verified: waterfall/lava regions change
frame to frame while static stone is pixel-identical.

### Creative-menu items — reproduced, diagnosed, NOT yet fixed

Reproduction harness that works: `build/press-key.ps1 -Key 'e'` opens the
inventory (SendKeys keystrokes DO reach the game — only mouse clicks don't),
`build/type-command.ps1 -Command '/give ...'` types chat commands. Crop-zoom
with `build/cropimg.ps1`. Findings:

- Enchanted items in GUI — FIXED and verified in game (commit 53a9aa9):
  books and swords render with their base textures plus the purple glint
  sheen confined to the item shape, animating with the sweep. Three
  compounding defects, all fixed in the item pipeline: (1) the shared
  sampler was clamp-to-edge, so the 8x-scaled glint sweep UVs clamped to
  the glint texture's purple edge — samplers are now keyed per texture on
  the captured GL sampler flags (MeshPipeline's pattern); (2) the fixed
  alpha-blend/LEQUAL pipeline is now lazy state-keyed variants (same key
  layout as the mesh floor) replicating vanilla's SRC_COLOR/ONE additive
  glint with EQUAL depth and no writes, batches splitting at state
  transitions; (3) the whole-slot glint spill was the missing alpha test —
  the base pass discards a sprite's transparent fragments before depth
  writes, so the glint's EQUAL-depth redraw only survives on item pixels.
  The shader now replicates the per-draw fixed-function alpha test (raw GL
  enum + ref in the instance). The texture-matrix sweep folds into quad
  UVs on the CPU at emission.
- Tooltip backgrounds — FIXED (commit 7dc6ddb): Forge's
  GuiUtils.drawGradientRect (every drawHoveringText tooltip in the game)
  captured into the Rust feed and cancelled vanilla but never emitted into
  JavaGui — a one-line omission. The vanilla Gui helpers already did both.
- Creative-menu cube shading/culling — FIXED earlier (commit ca98096):
  vanilla's two-light GUI diffuse gated on the captured GL_LIGHTING state,
  plus back-face culling. Matthew confirmed.

### First-person hand/items — in progress (2026-12-06)

The capture chain exists end to end (FirstPersonCapture + JavaFirstPerson +
JavaEntities framePose into HAND draws through EntityPipeline). Verified in
game: non-enchanted flat items (flint-and-steel) render correctly. Two open
problems:

- Enchanted items render GIANT in hand (dev.98): the enchanted book fills a
  quarter of the screen, clearly oversized, while a held block looked closer
  to correct scale. The base emission path is shared with the working flint
  case, so the scale error is either in how multi-part/tint item models
  resolve or an interaction exposed only once hasEffect items pass the gate
  (they were previously rejected and invisible). NOT yet diagnosed — compare
  JavaFirstPerson.matrix against native/src/first_person.rs (the Rust chain
  was verified correct) and check whether root/display-transform composition
  differs. The glint emission itself (tex matrix) cannot scale geometry —
  it only touches UVs — so the giant base-shaped book points elsewhere.
- The dev.98 crash had two independent layers: (1) deploy-while-running zip
  corruption (the jar was overwritten at 20:48 while the JVM lazily loaded
  classes — NEVER deploy while the game is up; close-test-game.ps1 first),
  and (2) a genuine ItemPipeline overflow: the state-key scan hit index
  1048576 == capacity, meaning ~1M item quads in one frame or op ranges
  desynced from written quads. Diagnostics committed: one-shot stack capture
  when the batch crosses 64k quads, plus a scan clamp. Reproduce with an
  enchanted item in hand + inventory open and read the logged stack.

The hand glint emission (FirstPersonCapture.glint) is UNCOMMITTED in the
working tree — it exposes enchanted items to the broken-scale path, so it
should not ship until the scale bug is fixed. The Material constructor order
was verified correct (texture, sampler, color, lightmap, flags, depth,
blend, alphaFunc, alphaRef, blendColor, overlay, tex).

### Hand debugging session state (2026-12-06 late)

- dev.100 deployed+running with diagnostics: logged-once arm-bail reasons in
  FirstPersonCapture.arm() (renderer class / model unregistered / arm nodes
  null) and a one-shot "hand item root" matrix dump in item(). Neither has
  logged yet even with empty hand selected and invisible arm — meaning arm()
  is never REACHED: the bail is upstream in hand() (feed/frameOpen/
  replaceEnabled/fov gate) or the mixin. NOTE: items DID render in hand in
  the previous build so the hand() gate passes at least sometimes.
- CONFIRMED FACTS for the scale bug: baked item quads are in 0..1 block units
  (FaceBakery divides by 16; GUI scales x16 separately). Vanilla first-person
  chain verified from Cleanroom sources: camera mv x swing-translate x
  transformSideFirstPerson x transformFirstPerson x [handleCameraTransforms
  applies display matrix to GL] x renderItem translate(-0.5) x geometry.
  Java port composition matches structurally: base = handMatrix x root where
  root = display x translate(-0.5). JavaModelCapture.mul(a,b)=a*b column-major
  verified. transformFirstPerson/rotate chain numerically identical.
  REMAINING SUSPECTS: (1) display() vecmath-to-GL conversion transpose error
  (Matrix4f getElement(r,c) -> out[c*4+r] is correct column-major ONLY if
  vecmath semantics are row-vector x matrix; javax vecmath uses row-major
  storage with column-vector math — possible transpose bug), (2) the display
  matrix from handlePerspective being null/identity so scale 0.68 never
  applies — the "hand item root" dump distinguishes these (root diag values).
- Build gotcha: dev-run's jar task is reobfJar NOT jar; version number bumps
  per commit so check build/libs by TIME not name; reobfJar up-to-date check
  can go stale — use --rerun-tasks (build/buildjar.ps1 has it now).
- Empty-hand arm never renders (Matthew-confirmed) — diagnostics in dev.100
  will identify the bail once the game is played with an empty hand.

### Hand scale/root-cause progress (2026-12-06 late 2)

- FIXED: empty-hand arm never rendered — JavaEntities.framePose read REGISTERED
  but only the world pose() path lazily registers entity models; first-person
  players never pose in the world. framePose now lazily registers too. VERIFIED:
  arm renders in game.
- Numeric verification (logged once per session in JavaEntities.framePose,
  diagnostic still in tree): item base scale is EXACTLY correct (0.68 handheld),
  hand projection is textbook vanilla fov-70 (proj[0]=0.803 [5]=1.428 [11]=-1),
  shader composition proj*mv is direct. NOT the bug.
- THE BUG: handMatrix translation is wrong — e.g. hm-trans [0.56,-1.70,-0.60]
  where vanilla rest state is ~(0.56,-0.52,-0.72); item center ends up at
  eye-space z=-0.36 (vs correct -0.72) making it appear ~2x giant and shifted
  off-screen right/down — matches Matthew's giant-book visual exactly.
- ROOT CAUSE NARROWED: vanilla EntityRenderer.renderHand does loadIdentity on
  the modelview then applies ONLY hurtCameraEffect+applyBobbing (verified in
  bundled Cleanroom sources line ~695) — NO camera yaw/pitch/translation. The
  captured mv apparently contains the WORLD camera transform (rotation+eye
  translation), consistent with all numeric fingerprints. Next step: log the
  raw captured mv translation/columns in FirstPersonCapture.writeHand to
  confirm, then find why the capture sees pre-loadIdentity state (mixin timing?
  GL stub matrixMode mistracking? Forge hook order?).

### Hand scale — the discriminator (2026-12-06 late 3)

STEADY-STATE in-game evidence (after equip animation settles):
- Diamond sword (handheld parent, scale 0.68): renders CORRECT-ish size/angle.
- Enchanted book (generated parent): renders GIANT — fills bottom-right quarter+,
  extends off-screen. Glint visible but renders RED-ish streaks (color suspect too).
- Empty arm: renders correctly (registration fix committed).

Numeric facts established: captured mv is pure rotation, zero translation, unit
scale — correct per vanilla (renderHand does loadIdentity + hurt/bob; ItemRenderer
then applies rotateArroundXAndY + rotateArm itself). Projection textbook correct.
Sword display matrix verified numerically correct (m11=0.616=0.68*cos25 exact).
The sword's hm-trans magnitude 1.44 matches equip=1 mid-animation — join-time
diagnostics fire during the equip raise, not a bug.

LEADING THEORY: the generated-parent display transform inheritance fails —
perspective.getRight() returns null for models whose display transforms live on
the item/generated parent (or the generated scale 0.4 path differs), so display()
falls back to IDENTITY and the item renders at scale ~1. Handheld items inherit
correctly (sword verified). NEXT STEP: log perspective.getRight()==null per
model class in FirstPersonCapture.item() (once per model) — confirms identity
fallback; then fix inheritance lookup (vanilla ItemModelGenerator/ModelBakery
transform inheritance: transforms are resolved at bake time into each model's
ItemCameraTransforms — check how Forge handlePerspective merges parent transforms).
ALSO: glint renders RED — vanilla enchanted_item_glint glColor is
(-8372020) — check the channel packing/order in the glint color array.
Diagnostics in tree: hand mv raw + hand base (JavaEntities), hand item root
(FirstPersonCapture) — remove before merge.

### Hand glint missing + next queue (2026-12-07)

Matthew confirmed: no enchant glint renders in hand at all (the red streaks in
screenshots were just the enchanted-book texture). Verified mechanically correct
so far: emission path runs (no rejection warnings), texture captured (miss0 in
probe stats), blend factor mapping SRC_COLOR/ONE correct, draw order is emission
order (base before glint), depth func 514/alphaFunc validation fine, color
packing 0xFF8040CC correct purple. UNTESTED ISOLATION: whether world/dropped
enchanted items glint (flatPose path shares the entity pipeline machinery).
Next suspects in order: (1) depth-EQUAL failing in the hand pass — check how
the hand pass depth buffer is cleared/shared and whether base item depth writes
actually land (Depth24PlusStencil8 bit-exactness should hold for identical
geometry); (2) the tex matrix or material state breaking the draw silently in
the shader; (3) glint emission never actually firing (hasEffect false for these
stacks? — log once per item). Game process gotcha RESOLVED: close-test-game
only closes windows titled 'Cleanroom'; the javaw may have no visible title —
verify with Get-Process javaw and Stop-Process -Force when needed; Prism
silently ignores launches while the instance runs, so ALL "relaunches" between
22:54 and 23:32 were no-ops against the old process.

QUEUE from Matthew: (1) hand glint in progress, (2) splash screen in the
Rust/Vulkan window (window-pump experiment still uncommitted in LoadingScreen/
RustWindowBridge), (3) main-menu panorama missing — verify + port,
(4) stock Cleanroom -Instance stock compat, (5) pre-splash Cleanroom 0.8.0.
Diagnostics still in tree to remove before merge: hand mv raw / hand base /
hand item root per-model logging in FirstPersonCapture+JavaEntities.

### Splash screen in javagpu mode — design (2026-12-07)

Matthew's report: black screen for the whole load; the main menu shows a stale
world snapshot instead of the panorama. Root cause of the black load found:
RustWindowBridge.install in javagpu mode calls suppressRustWindow() — the
winit window never appears, Java owns the SDL game window through
JavaGpuProbe.wrap. Therefore the native loading.rs splash (741 lines,
still intact) is architecturally dead in javagpu mode: it renders into a
window that is never shown. The splash must be reimplemented in Java.

Design constraints discovered:
- LoadingScreen.java already has all bar state (push/step/pop via mixins on
  ProgressManager), splash.properties parsing, the confirm prompt, and the
  window-pump experiment (committed in db0dcfa — no longer uncommitted).
- Threading shortcut available: bars update ON the loading thread, so splash
  frames can be rendered synchronously inside the bar hooks (throttled ~16ms)
  — no separate GL-style splash thread needed, and no contention with the
  game loop because it has not started yet. wgpu device/queue are internally
  synchronized. Vanilla's rotating-logo animation would need a timer-driven
  redraw too (memory bar already wants 1Hz).
- loading.rs is the reference layout: background color, forge.png logo
  rotated over time, progress bars with border fill, memory bar, prompt text.
  Textures come from the asset files (forge.png / mojang.png) — the Java port
  can load them directly from the jar/resource packs instead of the texture
  capture machinery since nothing GL-ish exists during loading.
- Lifecycle: the splash can only render once the probe's surface exists
  (game window created, JavaGpuProbe.wrap); before that the black window
  is unavoidable (short). Ends when the game loop's first real frame presents
  (WorldFeed/LoadingScreen.finish already exists as the signal).
- The splash rendering must NOT use the entity/GUI capture pipelines (nothing
  is capturing during loading) — it needs its own minimal path: ortho
  projection, textured rect for the logo, colored rects for bars. The
  existing RectPipeline/TexRectPipeline are close but keyed to the capture
  op-stream; simplest correct: a small dedicated SplashRenderer with its own
  tiny pipeline (or reuse TexRectPipeline standalone if decoupled).

QUEUE: (1) splash — this design, (2) main-menu panorama — the menu shows a
stale world frame because vanilla's panorama (GuiMainMenu.renderSkybox, the
spinning 6-face cube map + blur + gradient overlays) is never drawn in
javagpu mode; needs a Java port rendering into the menu frame behind the
widgets, (3) stock Cleanroom compat, (4) 0.8.0 pre-splash verify.

### Java splash — state (2026-12-07 evening)

Implemented and committed: JavaSplash renders the loading splash through the
probe surface in javagpu mode (bars, memory bar, ascii-font text, vanilla
colors, 640x480 virtual layout centered at 1:1 pixels). Rendering is
client-thread-only (LoadingScreen.onClientThread) — the daemon-thread variant
poisoned JavaGpuProbe through the Foundation class-loading race (crash fixed).
Splash pass needs the depth attachment even for depth-off pipelines; surface
configured through ensureSurfaceConfigured. Matthew verdict so far: splash
RENDERS (bars, text, memory all visible) but centering is wrong — first the
in-bar progress text was left-of-center (fixed: subtract width/2 not width),
then "not fixed" with the second screenshot. Open visual defects visible in
his screenshots: (1) bars can overflow the window bottom on tall bar stacks —
the fixed 480-tall virtual layout does not scale to the window; (2) text
glyph advance/spacing unverified; (3) labels are left-aligned at bar edge
(vanilla behavior unconfirmed). Missing entirely: mojang + rotating forge
logo, splash.properties parsing. Panorama not started: vanilla renderSkybox
is FBO-heavy (256x256 offscreen + 7 blur passes + fullscreen sample quad);
port needs offscreen pipeline or a no-blur approximation.

### Java splash — layout corrected (2026-12-07 late evening)

Matthew supplied a vanilla reference screenshot: the mojang logo is huge and
centered (512x512 virtual quad), drawn UNDER the bars; the forge hammer/anvil
strip sits bottom-right. Layout now matches Forge SplashProgress numerically
(extracted the 1.12.x source): memory bar at virtual y=20, max THREE progress
bars (first/penultimate/last — never more), text at 2x scale, glyph advance
scan identical to vanilla FontRenderer.readFontTexture, glyph quads cropped
to advance-1 columns, bars 400x20 at 55px spacing, 1:1 pixels centered on
(320,240). Implemented since: mojang logo textured rect emitted FIRST in the
batch and drawn before the bars pass (z-order: mojang, bars, text, forge
logo); forge logo strip frame-animated ((angle/5)%frames, angle++ per frame).
Still missing: splash.properties parsing (defaults hardcoded — rotate=false
is vanilla default so no rotation), the pre-window black seconds. Ops note:
relaunch.ps1 (kill javaw + correct Prism path + answer low-memory dialog)
in build/ — the Roaming PrismLauncher path is WRONG, correct is
AppData/Local/Programs/PrismLauncher/prismlauncher.exe.

### Java renderer audit + ports (2026-12-07 night)

Audit of the Java renderer against `native/src`, with fixes and three ports.
Verified in game on wide-ids: menu panorama, F2 on the menu, world, F1.

Bugs fixed (all in what already existed):
- **Stale world behind every menu**: `JavaTerrain.frameOpen` was set by the
  first world frame and never cleared, so `JavaTerrain.draw` kept drawing the
  last world frame after leaving the world. This, not only the missing
  panorama, was the "main menu shows a stale world snapshot" report.
- **Frame-scoped state leaked across skipped frames** (most frames are
  skipped: the probe presents at display Hz): hand draws buffered in
  `JavaEntities.HAND_*` were only cleared by `drawHand`, so the hands of every
  skipped frame replayed on the next presented one (additive glint multiplied);
  `terrainBegun` stayed true, so clouds were always classified "after terrain".
  One hook now ends every game frame, presented or skipped:
  `JavaGpuProbe.endFrame` -> `JavaTerrain.endFrame` -> `JavaEntities.endFrame`.
- **F1 froze the window**: with the HUD hidden and no screen open neither
  `hudBegin` nor `screenBegin` runs, `guiRedrew` is never set and the probe
  never presents. `GuiCapture.consumeGuiScoped` detects such frames; the probe
  presents them at `GuiCapture.redrawIntervalNanos()`.
- **Batches grew while minimised / on failed acquires**: those early returns
  skipped the per-frame reset (pipelines grow up to 128 MiB each). They call
  `endFrame` now.
- **Validation errors and device loss aborted the JVM**: wgpu-native's default
  uncaptured-error and device-lost handlers panic. `GpuContext` installs both
  callbacks: errors are logged (first 40, then counted: `wgpuErrors=` in the
  probe summary) and the object is merely invalid; device loss stops the probe
  with one message. Not exercised yet: no validation error occurred in the
  test runs, so the non-fatal path itself is unverified. Not every native
  panic goes through these (configuring a surface with a live acquired
  texture still aborts).
- **Per-resize allocations in shutdown-lifetime arenas** (`GpuContext.configure`,
  the probe's depth texture): scratch arenas now. New code should use
  `javagpu/GpuBuild` (scratch-arena builders for shaders, layouts, groups,
  textures, samplers, pipelines, passes); wgpu copies descriptors at creation.
  Still open: the older pipelines' `bindGroupFor` allocate per texture in the
  probe arena.

Ports:
- `post.rs` + `screenshot.rs` -> `javagpu/PostPipeline`. Every frame renders
  into a renderer-owned scene texture; one fullscreen pass puts it on the
  surface, applying the active `shaders/post` effect (`EntityCapture.postEffectId`,
  world frames only). `JavaGpuProbe.screenshot()` reads the scene back for F2
  (`ScreenShotHelperMixin`; before, F2 blocked 1 s on the hidden Rust window
  and saved the GL stub's image). The Rust original rewrote one params buffer
  between passes of one encoder, so multi-pass effects all saw the last value;
  the port uses one buffer per pass role. Only effect 0 (plain blit) has run
  in game: the mob-vision and phosphor paths are untested. NOT ported: the
  glowing-entity outline mask composite (effect 22) - Java entities have no
  outline pass yet.
- `panorama.rs` -> `javagpu/PanoramaPipeline` + `JavaPanorama`
  (`GuiMainMenuMixin` asks both renderers). Same algorithm and matrices;
  geometry is static in a storage buffer pulled by `vertex_index` (no vertex
  buffers, like the other pipelines). Faces load through the resource manager
  and reload with resource packs; foreign mixins on `GuiMainMenu` decline.

Input/presentation latency (Matthew: small delay on main-menu clicks):
- Screen input runs every frame, not every tick (`MinecraftMixin.rvFrameInput`
  calls `currentScreen.handleInput()` before `updateCameraAndRender`; the
  tick's call then finds empty queues). Removes up to 50 ms.
  `-Drustvulkan.frameInput=false` restores vanilla timing. Watch for mods that
  assume one `handleInput` per tick.
- Menus were capped at the 60 fps fallback: `RustWindowBridge.monitorRefresh()`
  reads the suppressed Rust window. Java mode uses `GuiCapture.displayRefresh()`.
- Surface: `desiredMaximumFrameLatency = 1` (wgpu default 2), and the game's
  VSync option now selects the present mode (on: Fifo; off: Mailbox, else
  Immediate), reconfiguring when toggled.
- NOT measured: no click-to-photon number was taken before or after, and
  Matthew has not yet confirmed the delay is gone.

Still missing in the Java renderer (from the module inventory):
- glowing-entity outlines (`post.rs` mask path, `RenderGlobalMixin` outline scope);
- `splash.properties` parsing in `JavaSplash`;
- the hand diagnostics still in tree (hand mv raw / hand base / hand item root);
- sky/cloud/entity/particle pipelines are never closed in `JavaGpuProbe.close`;
- a render exception sets `failed` for the whole session (no recovery path);
- stock Cleanroom and 0.8.0 pre-splash runs (queue items 3 and 4) not done.

Agent note: exec heredocs execute backticks even with a quoted delimiter
(this section was first mangled that way). Write text containing backticks
or dollar signs with the file tool, using a Windows path (C:\...).

### No vanilla-GL fallback in the world pass (2026-12-07 late night)

Matthew: "can we account for everything so we don't have to fall back?"
Found by summoning test entities: baby animals, glowing entities, arrows,
TNT/falling blocks and held chests were all INVISIBLE in the Java renderer.
Whatever the semantic paths declined ran vanilla GL, which nothing shows.
Now two layers cover the entity/tile-entity pass, neither of them vanilla GL:

1. Model parts always pose (`JavaModelCapture.supportedUncached`, Java mode only;
   the Rust path keeps its old gates). Lifted: child models (`isChild`), baby
   mobs, glowing, invisible-to-others, `ticksExisted <= 0`, swelling creepers,
   debug bounding boxes, nested scopes, and model scales other than 1/16.
   - A pose is keyed on its root matrix, so parts drawn under different GL
     transforms open separate poses of one model. That is all child models need.
   - Nested scopes (a TESR run for an item an entity holds) anchor to the
     outermost scope (`Scope.anchor`): its position and entry matrix place the pose.
   - Scale k = scale / 0.0625 folds into the root; node offsets are divided by
     k in `EntityModels.writeNode` (GL scales rotation points, not offsets).
   - Light is the GL lightmap coordinate the draw would use
     (`OpenGlHelper.lastBrightnessX/Y`), not a world lookup per owner: right for
     eye layers, held tile-entity models (no world), and mod renderers.
   Still declined: the glow OUTLINE replay (no mask pass yet; the entity itself
   renders), and a child part rendered directly without its parent.
2. `JavaWorldMesh` + a second `MeshPipeline`: every `Tessellator.draw`,
   direct `WorldVertexBufferUploader.draw` (FastTESR) and `glEnd` inside the
   entity pass is drawn from its vertices under the GL state at the call
   (`JavaText.meshInto`, shared with the GUI floor). Recorded between the opaque
   and translucent terrain layers (`TerrainPipeline.draw(..., betweenLayers)`).
   Added to the shared conversion: per-vertex fixed-function lighting from
   normals and the GL light state (world floor only), line modes widened to
   screen-space quads, and the current lightmap coordinate for formats with no
   unit-1 element (arrows were black without it).

Verified in game: baby cow, glowing cow, ignited creeper, baby zombie holding
a chest and shield, spider eyes, TNT, lit arrows, item frame, minecart, ender
crystal, armoured skeleton with pumpkin.

Not verified / known gaps:
- XP orbs (collected before the screenshot), falling blocks, beacon beams,
  F3+B boxes and fishing lines were not looked at.
- World meshes have no fog and no back-face culling.
- Tessellator draws OUTSIDE the entity pass (RenderWorldLastEvent mods) still
  go through the GUI op stream after the hand's depth clear, so they are not
  depth-tested against the world.
- The first-person held item still looks oversized (work queue item 1).
- `JavaSplash` now reads `config/splash.properties` (colours, rotate,
  showMemory, logoOffset, the three texture keys, resourcePackPath); not
  looked at during a load, and only defaults were in effect.
- The earlier "hand diagnostics still in tree" note is stale: only
  logged-once bail warnings remain in `FirstPersonCapture`.

### Follow-ups from Matthew's play test (2026-12-07, ~20:00-20:30)

- **Primed TNT** (dark block + white box beside it): `renderBlockBrightness` was
  cancelled at HEAD, but vanilla's `renderModelBrightness` rotates 90 degrees
  about Y before drawing and never undoes it. The pose root was taken without
  the rotation, and the caller's next call (the white flash) was placed without
  it. `JavaModelCapture.blockModel` now takes the root under the rotation and
  leaves it applied when the vanilla body is cancelled; non-MODEL render types
  decline. Matthew confirmed fixed. Same path: minecart contents, enderman's block.
- **Dirt background streaks** (world-loading screen, options screens):
  `MeshPipeline.samplerFor` pinned wrap to clamp "because GL_REPEAT draws seams
  on the minimap"; vanilla tiles that background with UVs up to width / 32.
  Wrap follows the captured GL state now. The likely real cause of the minimap
  seams was that bind groups were cached per texture pair without the sampler,
  so a texture kept the sampler of its first draw; groups are now per
  (pair, sampler bits). Matthew confirmed the dirt; the MINIMAP WAS NOT
  RE-CHECKED for seams.
- **First-person held items**: in Java mode `FirstPersonCapture.hand` no longer
  rebuilds vanilla's transform chain for items. It lets the per-hand body run
  and `JavaModelCapture.handFlat` draws the item (and the glint redraw) when
  `RenderItem.renderModel` is reached, with the GL modelview as the whole
  transform and the material from GL state (`JavaFirstPerson.KIND_RAW`). Use
  animations and mod hand transforms come for free. Items render in hand with
  this; whether the SIZE now matches vanilla is not confirmed (no vanilla
  reference was taken). The empty-hand arm keeps the old path. Built-in (TEISR)
  hand items and maps still do not render in the hand.
- **Desktop unresponsive while the game loads**: the window's messages were
  only pumped from progress-bar steps. `GlTransform.transform` now also ticks
  the pump (client thread, 16 ms gate), since class loading runs through every
  loading phase. The state must live in `GlTransform` itself: a separate
  helper class is loaded through the transformer that calls it
  (ClassCircularityError, which crashed one launch). `build/hung-probe.ps1`
  over the next load: 421 samples, 0 hung. No before number exists, and
  Matthew has not yet confirmed that clicking works during a load.

### Desktop freeze while loading: taskbar progress flood (2026-12-07, ~20:35)

Supersedes the "Desktop unresponsive while the game loads" bullet above.

- The class-load message pump (`GlTransform` ticking `LoadingScreen.pumpWindow`)
  is REMOVED. It did not cure the freeze and it killed the splash:
  `Display.processMessages()` evidently failed when run inside a class load,
  and `pumpWindow`'s catch sets `windowThread = null`, after which
  `onClientThread()` is false and `JavaSplash` never renders. (The failure
  itself was not captured; the splash came back with the pump removed.)
  Do not pump from the transformer: a class load failing inside it can also
  mark that class invalid for the session.
- Matthew's suspicion was right: Cleanroom's `LoadingTracker` mirrors loading
  progress on the Windows taskbar button in 10,000 steps with one update per
  step. It declares `TASKBAR_UPDATE_DEBOUNCE_NANOS` / `lastTaskbarUpdateNanos`
  but `updateProgress` never uses them - in every local checkout, including
  `cleanroom-main-check`, so this is unfixed upstream, not a branch problem.
  Each update is `SDL_SetWindowProgressState` + `SDL_SetWindowProgressValue`,
  i.e. two synchronous cross-process calls into Explorer.
- `mixin/LoadingTrackerMixin` applies the missing debounce (one determinate
  update per 100 ms; state changes and 100 % pass). Measured on the next load:
  `taskbar progress updates: sent=41 debounced=3426` - about 3,470 updates in
  roughly six seconds before, 41 now. The line prints once per load.
- NOT confirmed by Matthew yet that the desktop stays clickable. If it still
  stalls, the next suspect is the game window pumping too rarely between
  progress-bar steps while it is the foreground window.
- Upstream: this belongs in Cleanroom (apply the debounce in
  `LoadingTracker.updateProgress`). No issue or PR drafted yet; show Matthew
  a draft first.
- `build/console-dump.ps1` writes the whole Prism console to
  `%TEMP%\rv-console.txt` (game stderr is only there).

### Perf figures in the window title, refresh-rate caps (2026-12-07, ~20:50)

- `JavaPerf` (counterpart of `performance.rs`): log-scale histograms (16
  buckets per power of two, no allocation per frame), fed from
  `JavaGpuProbe.render`. Once a second the window title becomes
  `<game title> | N fps (1% low N) | frame ms p50/p95/p99 a/b/c | N presents/s | heap used/max MiB`
  (like the Rust debug window's title; a title some mod sets is kept as the
  base). Every 10 s one log line adds present-interval percentiles, the
  renderer's CPU ms per presented frame, committed heap, client-thread
  allocation rate and GC runs/ms. Verified in game (title and log).
- First numbers (854x480, test world, VSync off, Max Framerate 260... the loop
  is not capped in free play): ~2,100-2,700 fps, 1 % low ~360-480, frame p99
  ~2.1-2.9 ms, ~226 presents/s, render CPU p50 ~0.35 ms per presented frame.
  **Client thread allocates ~560-590 MiB/s (22-24 young GCs per 10 s)** - the
  obvious next optimisation target (per-frame `new float[16]`, clones, lists
  in the pose/hand/terrain-draw paths). Not profiled yet.
- Refresh-rate caps, VSync on or off: any open screen now caps the game loop
  at the display refresh in Java mode, in a world too
  (`MinecraftMixin` `getLimitFramerate`; menus already did). The HUD and
  screens were already redrawn and presented at most once per refresh
  (retention). `JavaSplash` draws one frame per refresh instead of a fixed
  16 ms, and its logo animation runs by the clock (Forge's 100 steps/s), not
  per frame. Only free play with no screen keeps Max Framerate with VSync off.
  The screen cap and the splash pacing were NOT measured after the change
  (the menu-run that would have shown it was interrupted).

Still unported from Rust: the glowing-entity outline pass (`post.rs` mask +
composite), fog on world meshes, built-in-renderer items and maps in the
first-person hand, `pipe_cache.rs` (on-disk pipeline cache).

### Allocation rate: vanilla's chunk draw loop cancelled (2026-12-07, ~21:10)

- `build/jfr-alloc.ps1` records the running game with JFR for N seconds and
  prints the client thread's top allocation sites (the client thread is
  `main` under Prism). Its absolute MiB figure is the sampler's extrapolation
  and is far too high; use it for ranking only and `JavaPerf`'s
  `client-thread alloc` for the real rate.
- Finding: over 95 % of the client thread's allocation was
  `VboRenderList.renderChunkLayer` - vanilla's per-chunk draw loop
  (`vertexbuffer.drawArrays` into the GL stub's capture path), which still
  ran for every visible chunk layer although the Java renderer already has
  the list from `addRenderChunk`.
- Fix: `mixin/VboRenderListMixin` cancels the loop while
  `JavaTerrain.drawsTerrain()`, keeping the method's lasting effects (list
  cleared, array buffer unbound, colour reset). `ChunkRenderContainerAccessor`
  exposes the list.
- Measured with `JavaPerf`: client-thread allocation ~560-590 MiB/s -> ~76-83
  MiB/s; GC 22-24 runs per 10 s -> 1-3. Terrain still renders. FPS was NOT
  compared: Matthew had moved to a heavier area (BuildCraft machines) between
  the two runs (2,100-2,700 fps at the old spot before, 770-990 fps at the new
  spot after), so there is no like-for-like number yet.
- Next allocation sites by rank are in the Rust-feed GUI wire path
  (`GuiCapture.writeDrawRecord` from `GuiQuadCapture.draw`, `JavaText.mesh`
  recording copies). They disappear when the Rust feed is retired in Java
  mode, which is the larger remaining step (PLAN "Order" item 4).

### Glow outline ported; JourneyMap waypoint plate is wrong (2026-12-07, ~21:40)

- **Glowing-entity outline** (the `post.rs` mask path) now runs in Java:
  - `JavaModelCapture.supportedUncached` lets the outline replay pose;
    `JavaEntities.pose` buffers those poses (`OUTLINE_*`, flat team colour via
    the overlay slot, depth ALWAYS, no write, lighting and fog off) instead of
    drawing them into the scene. Team colour: `JavaModelCapture.teamColor`.
  - `JavaGpuProbe.render`, after the hand and before the GUI ops: a mask pass
    into `PostPipeline.maskView()` (`JavaEntities.drawOutlines`), then
    `PostPipeline.outline` adds the blurred mask onto the scene (effect 23,
    additive pipeline, `GpuBuild.BLEND_ADD`), then the main pass resumes with
    colour and depth loaded.
  - The glow is cut by the mask's own alpha, so it is a ring outside the
    silhouette. The first version (Rust's formula, filled) drew solid white
    entities.
  - Verified in game on one glowing cow at distance: textured cow with a white
    ring. Not verified: team colours, many glowing entities, held items
    (flat models are skipped in the replay, so they add nothing to the ring).
- `JavaWorldMesh` skips everything during the outline replay
  (`EntityCapture.outlining()`): unsupported parts replay their display lists
  as immediate mode there, in outline-mode GL state with depth ALWAYS.
- **OPEN, visible to Matthew:** a large opaque black quad in the world at
  about (-102, 64, 348) in the test world. It is NOT the outline: it stays
  with the outline routing switched off, and appeared once the world mesh
  floor existed. Best explanation, not confirmed: JourneyMap's death waypoint
  there (the minimap shows a red "Death 11:10..." label at that spot; the
  player died to the test TNT). `EntityCapture.inEntityPass` stays true until
  frame end, so RenderWorldLast draws now reach `JavaWorldMesh` through
  `Tessellator.draw` / `glEnd`. The plate should be translucent with white
  text: ours is opaque and the text is missing (world-space `FontRenderer`
  glyphs go to the GUI text path, which is not open during the world pass).
  Next: confirm by deleting the waypoint or moving away, then fix the plate's
  blending and route world-space text.

### Black quad resolved: it was the outline shader's quads (2026-12-07, ~22:10)

Corrects the "OPEN" item above: the JourneyMap waypoint theory was WRONG.

- Cause: with a glowing entity present, `RenderGlobal.renderEntities` runs
  `entityOutlineShader.render` in the middle of the entity pass. Each shader
  pass draws a screen-sized POSITION_COLOR quad through the Tessellator, placed
  by the GLSL program's own matrices. `JavaWorldMesh` drew those quads as
  fixed-function world geometry (world MVP, depth ALWAYS, texel (0,0) of the
  bound framebuffer texture = black). Found with a temporary draw probe
  (removed): 4 vertices, depth func 519, scope `entities`.
- Fix: `JavaWorldMesh.wanted()` skips draws while a GLSL program is bound
  (`GlState.program() != 0`). A second condition comparing the draw
  framebuffer with `mc.getFramebuffer().framebufferObject` was tried and
  removed: with it the floor drew nothing at all (`wmesh=0`); why was not
  investigated.
- Verified in game: four glowing cows render textured with white outline
  rings, no black quad, and the floor still draws (`wmesh=` counts up).
- Agent note: do NOT type into the game with `build/type-command.ps1` /
  `press-key.ps1` while Matthew is at the machine. The keystrokes go to
  whatever has focus; one summon command landed in his chat box. Use
  `commands=` in `rustvulkan-dev.properties` (run at join, `~` coordinates
  work there) and restore the file afterwards.

### Hand model items and world-mesh fog (2026-12-07, ~22:40)

- **Built-in-renderer items in the first-person hand** (shield, and other
  TEISR items that draw a `ModelBase`): `JavaModelCapture.handPart` poses a
  root model part drawn inside a hand body with no entity scope, from the GL
  modelview and GL material, as a frame pose of that hand (same idea as
  `handFlat`). Only root parts at 1/16 scale. Verified in game: shield in the
  off hand. Not looked at: banners on shields, skulls, chests in hand, maps
  (maps draw through the Tessellator inside the HAND scope, a different path).
- **Fog on world meshes**: `MeshPipeline`'s uniform grew to 48 bytes (fog
  mode/start/end/density + colour); a mesh recorded with `fogged` (world floor,
  GL_FOG enabled, not a widened line) fogs per vertex by clip w (the eye depth
  under a perspective projection; planar even when the game asked for radial).
  `JavaWorldMesh.beginFrame` snapshots the fog. The shader compiles and runs
  (`wgpuErrors=0`, meshes still draw); the fog itself was NOT checked visually
  (clear day, everything near).
- Tooling note: `build/cc-errors.ps1` run in the foreground from the agent
  shell can hang on the Gradle daemon's inherited pipe (one 5-minute stall);
  run it in the background with output to a file and read the file.

### World mesh floor: run kinds for late world draws and the hand (2026-12-07, ~23:10)

Matthew asked whether this is generic. It is: nothing added today names an
item, block or entity type. The hooks are the entry points every renderer
uses (`ModelRenderer.render`, `RenderItem.renderModel`,
`renderBlockBrightness`, `Tessellator.draw`, `WorldVertexBufferUploader.draw`,
`glEnd`). The only type checks left (`EntityCreeper`, `ItemMap`) are in the
old Rust-path gates, which Java mode returns before.

- `JavaWorldMesh` runs now carry a kind:
  - `ENTITY`: entity/tile-entity pass, drawn between opaque and translucent terrain;
  - `LATE`: draws in the `WORLD_LAST` and `BORDER` scopes
    (`RenderWorldLastEvent` handlers, the world border). They used to go to
    the GUI op stream, replayed after the hand cleared depth, so they showed
    through walls. Now drawn at the end of the world pass with world depth.
  - `HAND`: whatever the first-person hand scope tessellates that no pose
    path took. These were dropped entirely (`JavaText.active()` is false
    during the world pass). Drawn after `JavaEntities.drawHand` in the
    depth-cleared hand pass; the pass now also starts when only mesh draws
    exist.
  Routing is in `GuiCapture.javaMeshFloorEmit` by the open scope.
- Verified in game: a filled map in the off hand shows its paper and picture
  with both arms. NOT verified: the `LATE` path (no world-last content was
  visible in the test view; JourneyMap's waypoint beam would be the test),
  the world border.

### Entity/tile-entity survey and frame-failure recovery (2026-12-08)

- **Survey**: a test platform at y=90 (x -126..-94, z 300..316 in "New World")
  with about 30 entity types and 8 tile-entity blocks, placed through
  `commands=` in the dev properties. Seen rendering in the Java renderer:
  wither (and its boss bar), iron golem, witch, enderman carrying TNT, blaze,
  villager, slime, wolf, parrot, squid, falling sand, bed, chest, ender chest,
  enchanting table with its book, standing banner, skull. No pose rejections
  or wgpu errors in the console. NOT seen in any screenshot (out of view, so
  unknown, not confirmed missing): ender crystal, armor stand, boat, shulker,
  guardian, horse, sheep, snowman, dropped item, painting, TNT minecart, mob
  spawner, end portal.
  Suspicious and unresolved: four small white ring shapes on the floor near
  the player in one view (possibly XP orbs drawn without their fill).
  Expect the end portal / end gateway to be wrong: vanilla draws them with
  `glTexGen`, which the mesh floor does not implement.
- **Frame-failure recovery** (`JavaGpuProbe.render`): an exception while
  recording a frame no longer disables the renderer for the session. The
  frame's batches are dropped and the next frame tries again; only 120
  consecutive failed frames stop it. The first three failures log a stack
  trace, the summary line shows `frameFailures=`. Not exercised: no frame
  failed in the runs since.
- `build/crop.ps1` crops and enlarges a region of a screenshot
  (`cropzoom.ps1` breaks when run with `-File`: its untyped parameters arrive
  as strings).

Known missing after this round, in rough order of how visible they are:
1. world-space text outside nameplates and signs (mod floating text,
   waypoint labels): the GUI text path is closed during the world pass;
2. `glTexGen` content (end portal, end gateway);
3. the `LATE` world-mesh path and the world border are unverified;
4. fog on world meshes is unverified visually;
5. the on-disk pipeline cache (`pipe_cache.rs`);
6. retiring the Rust feed in Java mode (the remaining client-thread
   allocation is its GUI wire path).

### World-space text (2026-12-08)

- Before: text drawn in the world that is not an entity nameplate or a sign
  (a mod's floating label, a waypoint name, `EntityRenderer.drawNameplate`
  called directly) was lost in Java mode. `TextCapture.renderString` cancels
  vanilla's glyph loop and only fed the Rust wire and, with the GUI overlay
  scope open, `JavaText`.
- Now: `TextCapture` has a third sink. When the GUI scope is not open, a world
  frame is (`JavaWorldMesh.textWanted()`), and neither `NameplateCapture` nor
  `SignTextCapture` is collecting, each glyph becomes vanilla's own triangle
  strip (`renderDefaultChar` / `renderUnicodeChar` geometry and UVs, italic
  shear) through `JavaWorldMesh.glyph`, under the GL state of the moment
  (matrices, bound font page, colour, depth, blend). The kind follows where
  it was drawn: `HAND` in the hand scope, `ENTITY` in the entity pass, else
  `LATE`. Strikethrough/underline lines are not emitted for world text.
- Test hook: `worldTextTest=x,y,z` in the dev properties makes `DevAuto` draw
  `EntityRenderer.drawNameplate(...)` at that world position from a
  `RenderWorldLastEvent` handler.
- Verified in game: the label renders at the position with its colour code
  and bold. This also exercises the `LATE` world-mesh path (first
  confirmation of it). The label's translucent background plate could not be
  made out against a dark storm sky: unconfirmed.

### Texture-coordinate generation: end portal and end gateway (2026-12-08)

- `TexGen` tracks `glTexGen` for texture unit 0 from `GlStateManager`
  (`mixin/GlStateManagerTexGenMixin`: mode, eye/object planes, per-coordinate
  enable). Eye planes are stored multiplied by the inverse modelview current
  when they were specified, as GL does. Raw `GL11.glTexGen` calls that bypass
  `GlStateManager` are not tracked.
- The mesh floor (`JavaText.meshInto`, world draws only) generates (s, t, r, q)
  per vertex when S and T are enabled, applies unit 0's texture matrix, and
  keeps q separate. The canonical mesh vertex grew from 8 to 9 floats (q last);
  `MeshPipeline`'s fragment stage divides uv by q, so projective texturing is
  exact per fragment (q is 1 for everything else).
- Verified in game: a 3x3 end portal and an end gateway block show the layered
  starfield. Not compared side by side with vanilla (layer colours, scroll
  speed), and other eye-linear users are untested.
- Still unresolved from the survey: XP orbs draw as small white rings with a
  transparent middle (five of them hover near the player on the test
  platform). Expected: filled yellow-green translucent balls. The vertex
  format (POSITION_TEX_COLOR_NORMAL) should carry their colour; not diagnosed.

- Correction to the XP orb item above (Matthew, 2026-12-08): the XP orbs he
  sees in game look fine. The "white rings" were only ever seen in the
  agent's 854x480 screenshots and were never identified; calling them XP orbs
  was an assumption (one had been summoned and orbs follow the player). They
  are not the glow outlines of the test cows, which are elsewhere. Treat as
  not a known bug unless Matthew sees white rings himself.

### Stock Cleanroom run attempted, blocked in Prism (2026-12-08, ~20:56)

`dev-run-agent.ps1 -Instance stock` built and deployed the jar (dev.114) to
`1.12.2 Cleanroom-Rust-Vulkan Mod`, but Prism never started a JVM. Its console
says: "Instance update failed because: Component metadata update task failed
while downloading from remote server: Could not download metadata for LWJGL 2
2.9.4-nightly-20150209 / Forge 14.23.5.2864." No `latest.log` was written, so
nothing about the mod on stock is known yet. The stock instance has no
`rustvulkan-dev.properties`, so a run there tests the Rust-window mode; add
`javagpu=true` to test the Java renderer on stock too.

### Stock Cleanroom 0.7.19 instance created and passing startup (2026-12-08, ~21:03)

- New Prism instance `1.12.2 Cleanroom-0.7.19 stock rustvulkan`, built from
  the official release pack (`cleanroom-0.7.19-alpha.zip`, GitHub release of
  2026-12-07): Java 25 (`jdk-25.0.6.4-hotspot`), 4 GiB, mods `rustvulkan.jar`,
  `+Fugue-0.25.5.jar`, `scalar-3.10.0.jar`, `javagpu=true`, the wide-ids
  instance's vanilla-off tokens. The old stock instance (Forge 2864 +
  relauncher) is left as it was; it cannot launch because Prism fails to
  fetch its Forge/LWJGL 2 metadata.
- Result on stock, Java renderer: loads to the main menu with no ERROR lines
  in `latest.log`. The Java wgpu probe is active, the splash presented, the
  panorama faces loaded, the taskbar debounce mixin applied
  (`sent=35 debounced=3608`), and the window title showed ~1,870 fps on the
  menu. NOT done on stock: entering a world, and the Rust-window mode (no
  `javagpu`).
- `dev-run.ps1 -Instance stock` still points at the old instance name; it was
  not changed.

### 0.8.0 pre-splash instance run; dev-run stock target (2026-12-08, ~21:07)

- `dev-run.ps1 -Instance stock` now targets
  `1.12.2 Cleanroom-0.7.19 stock rustvulkan`. Matthew confirmed that instance
  works (main menu, Java renderer).
- `1.12.2 Cleanroom-0.8.0 presplash` with the current jar: loads to the main
  menu. It has no `rustvulkan-dev.properties`, so this was the RUST-WINDOW
  mode, not the Java renderer: `rustvulkan.log` shows ~239 presents/s with no
  skips, the taskbar debounce mixin applied, and the only ERROR in
  `latest.log` is BuildCraft's `mj_dynamo` recipe (unrelated). Not looked at
  on screen (pre-splash hand-over to the Rust window), no world entered, and
  the Java renderer was not tried there (add `javagpu=true`).

### Warm-up, uploads at the source, End fixes (2026-12-08, late)

(This section was first appended through a shell heredoc that executed its
backticked words; rewritten through the file tool.)

- **End rendering** (Matthew: blue sky, dark band at the top, gray endermen):
  - `JavaSky` kept drawing the overworld's last recorded sky (the dome, and
    the dark void box, which was the band) in dimensions with no surface sky.
    `JavaSky.endFrame` now invalidates it every frame.
  - The End sky (and any provider sky/cloud renderer) is tessellated in the
    SKY/CLOUDS scopes; those draws were dropped in Java mode. They go to
    `JavaWorldMesh` (kind `SKY`, drawn first; clouds as `LATE`). The mesh
    frame opens lazily (`ensureFrame`) because the sky runs before terrain.
    Verified: the End shows its dark static sky. Matthew finds it "grainy";
    NOT compared with vanilla (see the reference-run note below).
  - `EntityPipeline` and `ParticlePipeline` copied `FogCapture.snapshot`
    (mode, start, end, density) straight into a shader block laid out as
    (start, end, density, mode): entities and particles fogged between 1 block
    and the real fog START, in every dimension. Fixed to the remap
    `TerrainPipeline` uses. Verified in the End: endermen are black again.
  - The fog distances are the game's own, captured, not re-derived: at render
    distance 32 with the dragon alive the log shows start 25.6, end 96.0,
    radial. That is vanilla's boss fog (`setupFog`: start = far * 0.05,
    end = min(far, 192) * 0.5); without the boss bar it is far * 0.75 .. far.
  - End stone looking dark olive is vanilla: the End lightmap floor is
    (0.22, 0.28, 0.25); the log's lightmap texel is 3d/4c/44, which matches.
- **Vanilla reference run does not work**: `-Drustvulkan.disable=true`
  crashes at start-up in the current tree (`GL11.glGetString` with no GL
  context while Minecraft builds a crash report). A marker-file switch for it
  was tried and removed. A working vanilla baseline is needed to settle
  "does this look like vanilla" questions such as the End sky.
- **Texture uploads at the source** (`JavaTextures.allocated` / `subImage`,
  from the `GlStateManager.glTexImage2D` / `glTexSubImage2D` hooks, vanilla's
  BGRA int format only): pixels go straight to the wgpu texture; a
  glTexSubImage2D updates the copy in place. Other upload forms keep the
  read-back-on-first-use path.
- **Warm-up** (`javagpu/Warmup`, `LoadWarmup`, file
  `config/rustvulkan-warmup.txt`): pipeline variant keys and lazily loaded
  class names from earlier sessions. Variants are compiled at probe init
  (measured: 49 variants in 10 ms, so pipelines were never the hitch);
  classes are loaded (not initialised) in 2 ms slices per frame after
  loading (3368 classes, 177 ms in total; with autoJoin most were already
  loaded by then, so the benefit is unproven).
- **Click line** now attributes first-use work: classes loaded, textures
  read back, pipelines compiled between the click and the present. One
  sample: a 21 ms click with zero of each, i.e. the time was game-side
  (opening the creative inventory with HEI).
- **Rust feed**: GUI item quads the Java renderer drew are no longer also
  sent to the Rust renderer (`GuiCapture.wire()`; `-Drustvulkan.feed=true`
  restores it). The rest of the feed is still written.
- Mobs "popping in and out" with camera movement: reported once, then
  reported fixed by Matthew after a relaunch; cause not identified.
- Agent shell: `$NAME` variables are eaten in the exec shell. A command that
  wrote to "$G/..." wrote to the WSL root instead (cleaned up). Use literal
  paths.

### Vanilla reference run repaired; End matches vanilla (2026-12-08, ~22:16)

- **Reference run**: a file named `rustvulkan-disable` in the game directory
  (or `-Drustvulkan.disable=true`) now gives the unmodified game:
  - `MixinGate` (the mixin config's plugin) applies none of our mixins;
  - `GlTransform` rewrites no class;
  - `RustWindowBridge.install` does not put the Java wgpu probe on the window
    (that was the start-up crash: a wgpu surface on a window whose GL context
    the game then tried to adopt).
  Before this the hooks stayed in and still cancelled parts of vanilla's
  drawing (black sky, no HUD), so the "vanilla" run was not a reference.
  Remove the file afterwards; it is not left in the instance.
- **Screenshots without key presses**: `timedCommands=200:screenshot` in the
  dev properties calls the game's own F2 path (files in `screenshots/`). It
  works in both modes and reads the right image in each.
- **End compared** (same position, same two camera angles, 854x480):
  - Sky: statistically identical. Region mean/sd per channel, vanilla
    R 12.0/4.1 G 9.2/3.5 B 16.0/5.7, Java R 11.9/4.1 G 9.2/3.5 B 16.0/5.7,
    same min/max. The "grain" is vanilla's End sky texture.
  - Ground view: end stone colour, fog distance and falloff, pillars,
    endermen, HUD and boss bar look the same by eye. Entities had moved
    between the runs, so this is not a pixel diff.
- `build/pixstats.ps1`: mean/sd/min/max per channel of an image region.

### Distant endermen grey: per-draw black fog (2026-12-08, ~22:45)

- Cause: `LayerEndermanEyes` (also spider eyes, the end portal's additive
  layers) is drawn with blend ONE/ONE between `setupFogColor(true)` and
  `setupFogColor(false)`: vanilla makes the fog colour BLACK for additive
  layers so they fade out. The Java renderer used one fog colour per frame, so
  the eyes layer, which redraws the whole model, added the fog colour over the
  enderman, more with distance.
- Fix: `EntityDrawState.FOG_BLACK` (bit 18, Java renderer only, stripped from
  the Rust wire in `EntityModels.Material`), set in
  `JavaModelCapture.stateFlags` when fog is enabled and `FogCapture.black()`;
  entity shader flag 4 and mesh instance `pad0 == 2` select black as the fog
  colour. The material fast path compares the bit, since the fog colour is not
  part of the mirrored state version.
- The first build of this crashed the game on world join ("Invalid model
  material": the `Material` validator rejected the new bit). Fixed before this
  entry; mentioned because Matthew's session was killed by it.
- Verified: End ground view, distant endermen are dark as in the vanilla
  reference shot. Spider eyes and the end portal in fog not looked at.
- Dev properties are re-read while the game runs: restoring the file before a
  `timedCommands` entry fires cancels it.

### Vanilla comparison of the test platform (2026-12-09, morning)

Same positions and angles, renderer on vs `rustvulkan-disable`, game
screenshots (854x480).

- Matches by eye in both views: first-person diamond sword (size and
  position, the long-standing "oversized hand item" worry is closed for this
  item), slime, sheep, wolf, horse, boat, armor stand with armour, ender
  crystal, villager, witch, blaze, wither and boss bar, iron golem, enderman
  carrying TNT, dropped diamond pickaxe, skull, banner, enchanting table, ender
  chest, end portal and gateway, clouds, sky, HUD, JourneyMap minimap.
- ONE DIFFERENCE, UNIDENTIFIED: four small markers (about 10x16 px) in a
  diamond pattern. Vanilla: white with a black outline. Java: only a white
  outline with two small prongs, hollow.
  What is known:
  - they keep their place relative to the camera when the player moves 5
    blocks, and move vertically with pitch, so they are far away (or drawn
    from a far position), about 13 degrees left of south and 29 degrees below
    the horizon from the platform;
  - they are not client entities within 20 blocks, not tile entities, and no
    spell-type particles exist (particle classes present: Explosion, Portal,
    SmokeLarge, SmokeNormal, Suspend);
  - they are not in `JavaWorldMesh` (the only mesh draws were JourneyMap's
    red waypoint beams, 16 vertices, POSITION_TEX_COLOR, V coordinates around
    1.45 million, and one 88-vertex entity-scope draw), and not among the HUD
    mesh-floor draws probed (those were minimap tiles and icons);
  - JourneyMap here is Matthew's fork with a render-backend layer
    (`journeymap/client/render/backend/mc12`); its immediate renderer uses the
    Tessellator.
  Best guess, NOT confirmed: JourneyMap's screen-space icons for the four
  death waypoints, drawn through a semantic GUI path (textured rect), where a
  second pass or a colour is lost. An earlier note called these XP orbs, then
  arrows (a `/testfor` from the server console measures from the world origin,
  not the player); both were wrong.
- `/tp @p @e[type=arrow,c=1]` from the dev command sender teleported the
  player to the arrow nearest the WORLD ORIGIN (underground at 0,-0.4,-4)
  twice; the player was moved back. Use `/execute @p ~ ~ ~ ...` or absolute
  coordinates.
- DevAuto `timedCommands` entry `entities`: logs client entities within 20
  blocks, tile entities within 10, particle classes, non-stone blocks around
  the player, and the player's potion effects.
- Temporary draw probes in `JavaWorldMesh` and `GuiCapture` were removed.
- Test items were added on the platform at z=303.5 (two spawn eggs, an egg,
  a snowball, no gravity, no pickup), and hotbar slot 1 now holds a diamond
  sword.

### Markers identified; allocation pass 2 (2026-12-09)

- The four "unidentified markers" are the glow outlines of the four glowing
  test cows near the BuildCraft area, seen from far away through the terrain
  (Matthew). Remaining difference from vanilla, minor: at a few pixels in size
  vanilla's outline blur fills the silhouette (white with a dark edge); ours
  cuts the inside away, leaving a hollow ring. Not a bug in any other path;
  everything written above about JourneyMap icons was a wrong guess.
- `build/jfr-alloc.ps1` now ranks allocation sites by SAMPLE COUNT. Ranked by
  the samples' weights it showed a different site at "90 %" in every run
  (first the glyph lambda, then vanilla's `renderName`), which was an artefact.
  The earlier "95 % VboRenderList" finding was real: `JavaPerf`'s rate dropped
  7x when that loop was cancelled.
- Client-thread allocation on the entity test platform (about 30 entities,
  rain): 135 MiB/s before, about 99 MiB/s after:
  - `ParticlePipeline.vertex` built a float[11] per particle vertex (about a
    quarter of all samples): written field by field now;
  - `JavaTextures` maps are fastutil int-keyed (an Integer was boxed on every
    texture lookup, several per draw);
  - the particle brightness cache returns the boxed value it stored instead
    of boxing per particle per frame;
  - recorded GUI glyphs go into one int array per run instead of one lambda
    per glyph.
  What is left is flat: the GUI mesh floor's recording copies
  (`JavaText.mesh`, about 17 % of samples: a buffer copy, three array clones
  and a lambda per mesh per HUD redraw), then vanilla's own sites.
- State of the Rust renderer in Java mode: it presents nothing (every acquire
  is skipped as occluded) and its only work is decoding the feed, about
  0.23 ms per loop. Java still writes the feed except for GUI item quads.
  Fully retiring it means not writing the feed at all in Java mode; not done.

### Rust feed switched off in Java mode (2026-12-09)

- `FeedBuffer.flush` drops the staged records when the Java renderer presents
  (`!GuiCapture.wire()`): the one place records cross to the Rust renderer, so
  every producer and every `feed != null` gate keeps working unchanged.
- `WorldFeed.worldUnused()`: the world is no longer streamed to Rust in Java
  mode (dirty/waiting/light/quad queues cleared each tick, section encode
  workers idle, no Rust copy of the world).
- `-Drustvulkan.feed=true` restores both, for comparing the two renderers.
- Measured after: the Rust thread makes 441 loop attempts per 10 s (was 4,666)
  at 0.05 ms each (was 0.23 ms), presenting nothing. The scene renders as
  before (entity test platform, rain). Client-thread allocation is unchanged
  by this (about 100-107 MiB/s there): the records are still written, only
  not sent. No fps difference outside run-to-run noise (544-573 fps).
- Not measured: process memory before and after, and join time.
- The camera block and the GL stub are still used from the native library;
  the Rust renderer thread and window still exist, idle.
- Agent shell, again: backticks inside ANY heredoc are executed, python
  heredocs included. STATUS sections go through the file tool, always.

### Cleanroom taskbar debounce: upstream draft prepared (2026-12-09)

- Confirmed on upstream `origin/main` at `0f5118e3` (0.7.19-alpha): the
  debounce constant and field exist and are unused.
- Local branch `fix/taskbar-progress-debounce` in `../cleanroom-fix`, from
  `origin/main`, with the 5-line fix in `LoadingTracker.updateProgress` in the
  working tree. NOT committed, NOT pushed, NOT compiled. The worktree was on
  `fix/sdl-text-field-background` before (clean).
- Issue and PR drafts: `%TEMP%\cleanroom-taskbar-draft.md`. Nothing posted.
  The drafts do not claim the Explorer freeze, because Matthew has not yet
  confirmed that the debounce cures it.

### Taskbar debounce confirmed; what is left of Rust (2026-12-09)

- Matthew confirmed: with the debounce the desktop stays clickable during a
  load. The upstream history explains "I thought that got fixed": Cleanroom
  commit 37281f39 (baka-gourd, 2026-08-13) added the debounce, and the project
  overhaul 6bb602ec (Rongmario, 2026-09-23) lost the check when it rewrote
  `setWindowProgress` for SDL. Nothing about it was ever posted by us (GitHub
  search, 2026-12-09). The draft in `%TEMP%\cleanroom-taskbar-draft.md` now
  says it is a regression and names both commits.
- Inventory for removing the Rust renderer (`native/src`, 37.6k lines):
  - still needed in Java mode: `gl_stub.rs` (2.7k lines; LWJGL binds its
    function addresses, Java reads its state block). It depends on nothing in
    the crate but `crate::lock`, so it can become its own small crate.
  - not needed in Java mode: everything else (renderer, world, entities, GUI,
    sky, weather, panorama, post, loading, input, feed, protocol, ...). The
    renderer thread, its wgpu device and its hidden window are still created
    at start-up today.
  - blockers before deleting: the Java renderer is opt-in (`javagpu=true` or
    `-Drustvulkan.javagpu=true`), so the Rust renderer is still the default;
    when the Java probe cannot start, the fallback is the Rust window; the
    cargo tests, `entityBridgeCheck` and the feed/protocol contracts in
    AGENTS.md all belong to the Rust renderer.

### Java renderer is the default; adapter fallback chain; iGPU and CPU runs (2026-12-09 evening)

- **Cleanroom**: issue #762 and PR #763 opened on CleanroomMC/Cleanroom for
  the taskbar debounce regression (branch `fix/taskbar-progress-debounce` on
  geyesborg/Cleanroom, commit b6e415a6, authored as Matthew, `compileJava`
  passes after `git submodule update --init module/kirino` in `cleanroom-fix`).
  Both were OPEN when created; later state not checked.
- **Default**: `JavaGpuProbe.enabled()` is true unless
  `-Drustvulkan.javagpu=false` or `javagpu=false` in the dev properties (the
  system property wins). The Rust renderer is now the opt-out, kept until it
  is removed. On a non-Win32 window system the Java renderer steps aside for
  the Rust one (not a failure).
- **Adapter chain** (`GpuContext.chooseAdapter`, `JavaGpuProbe.wrap`): every
  adapter that can present is a candidate, best first: discrete, integrated,
  other, CPU (software); Vulkan before DX12 within each. If the whole renderer
  fails to come up on one, the reason is logged and the next is tried. Only
  when all fail does the game stop, with every reason in the crash report
  and the `rustvulkan-disable` hint. Matthew's direction: fall back to the
  CPU, never to OpenGL, and support integrated GPUs. The chain itself (a
  failing adapter followed by a working one) has NOT been exercised: no
  adapter failed at start-up in any run.
- Pinning for tests: `-Drustvulkan.gpu.adapter=integrated|cpu|discrete|<name>`
  or `gpuAdapter=` in the dev properties.
- **Integrated GPU** (AMD Radeon(TM) Graphics, Vulkan), entity platform, render
  distance 32, 854x480: renders correctly, 28 fps (frame p50 36 ms). The RTX
  4080 does ~550 fps on the same scene. No tuning done for integrated GPUs.
- **CPU adapter** (Microsoft Basic Render Driver = WARP, DX12): starts, draws
  the splash and the world, but:
  - loading took over 4.5 minutes: each splash frame is software-rendered on
    the client thread. `JavaSplash` now spends at most a quarter of the
    client thread on frames (interval >= 4x the last frame's cost). Not
    re-measured.
  - in the world at render distance 32: frame p50 about 110-160 ms with only
    133 sections resident, then `wgpuQueueWriteTexture: Not enough memory
    left` and the device is lost (40+ validation errors, then nothing valid
    is drawn; the title showed 1 fps). So the CPU path is NOT usable yet.
    Open: why WARP runs out of memory (256 MiB terrain arena, 128 MiB ring
    caps, scene + mask targets are the suspects), device-loss recovery, and a
    software profile (short render distance, reduced internal resolution, no
    post pass). No measurement exists of what that profile would reach.
- Kirino (Matthew asked): on the 0.8.0 instance Kirino's pre-splash and its
  ImmediateClientServices (text/gui modules) initialise fine against our GL
  stub; the Kirino engine itself is `enable=false` in `kirino_engine.cfg`
  and has not been tried together with this mod.

### CPU adapter measured; where a software frame goes (2026-12-09 night)

Corrects the entry above: the "1 fps" on the CPU adapter was genuine software
rendering speed, not only the lost device.

- New measurement aids (all off by default):
  - the 10 s perf line always carries the surface size and
    `acquire/record/submit/present ms avg` (client-thread time per phase);
  - `-Drustvulkan.gpu.timeSubmit=true` (or `gpu.timeSubmit=true` in the dev
    properties; any `gpu.<name>=` line there becomes
    `-Drustvulkan.gpu.<name>`): waits for the GPU after each submit, so its
    execution time shows as "submit" instead of hiding in the next acquire,
    and reports "pending writes" (queue writes issued by the game frame);
  - `GpuSkip`: with timeSubmit on, parts named in `rustvulkan-gpu-skip.txt`
    (world, sky, clouds, entities, terrain, particles, weather, wmesh, hand,
    gui, depth, post) are left out, re-read every second while the game runs;
  - the first two wgpu errors print the Java stack of the call that raised
    them.
- **Fixed for every adapter**: the unchanged frame went through
  `PostPipeline`'s `fs_main`, whose effect `switch` the shader compilers
  flatten (every effect's texture samples run for every pixel). It now uses
  its own one-sample entry point `fs_copy` / `copyPipeline`. On WARP that
  switch alone was about half a second per frame.
- **WARP (Microsoft Basic Render Driver), 854x480, render distance 4, 114
  terrain sections, raining**, GPU ms per frame by leaving parts out:
  everything 687; without the world 87; terrain about 300; particles and
  weather about 225; sky and clouds about 80; GUI about 60; entities about
  20; hand about 0; clear plus the final copy 42 (the copy alone about 33);
  nothing but the clear 9. Texture animation uploads add about 80 ms per
  presented frame ("pending writes", several client ticks per frame).
  So 1.5 fps, and about 11 fps with no world at all. Not playable, and not
  close.
- The earlier out-of-memory device loss at render distance 32 did not recur
  in these runs (render distance 4); its cause is still unknown.
- Alternatives to WARP (web, 2026-12-09; none tried here): Mesa's Lavapipe is
  a Vulkan 1.3-conformant CPU driver with an LLVM JIT that runs on Windows
  (unofficial builds: pal1000/mesa-dist-win); its developers measured it 42 %
  faster than SwiftShader in vkmark (Igalia, Vulkanised 2025), and say it is
  tuned for few large textured quads and weak on high triangle counts, tiny
  triangles and transparency. SwiftShader (Google) is the other Vulkan CPU
  driver. wgpu would see either as a CPU-type Vulkan adapter, so the adapter
  chain needs no change; whether it beats WARP on these frames is unmeasured.
- Test side effect: `options.txt` render distance was set to 4 for the runs
  and is back at 32 (the file has CRLF line endings; a `sed` with `$` does not
  match its lines).

### Frame pacing: render only the frame that is presented (2026-12-09 night)

Matthew's priorities: latency and p50/p90/p95 first, the fps number second;
focus on integrated and dedicated GPUs, not the CPU adapter.

- Before: frames were presented at most once per display refresh, but every
  game-loop iteration in between still rendered the whole world and HUD and
  threw the result away (550 loops/s for ~205-229 presents/s on the entity
  platform, each loop about 1.4 ms of client thread).
- `MinecraftMixin.rvPaceFrame` / `rvPaceFrameEnd` (Java renderer only,
  `-Drustvulkan.pace=false` turns it off): an iteration renders only when a
  refresh interval has passed since the last rendered one, using vanilla's own
  `skipRenderWorld` switch for the others (so Forge render-tick events fire
  for rendered frames only). The cadence is kept exact (last + interval)
  unless the loop fell behind by more than a frame. `GuiCapture.frameDue`
  makes the retained HUD/screens redraw in exactly those frames, so a rendered
  frame is never dropped for clock jitter.
- `JavaPerf`: new "latency" = render start (the pacer's decision, newest input
  already pumped) to the present call returning. It does not include the
  input device, the wait before the pacer's frame, or display scan-out. Title
  and log line now show presents/s with interval p50/p90/p95 and latency
  p50/p90/p95.
- Measured, RTX 4080, entity platform, render distance 32, 854x480, VSync off:
  presents exactly 240/s (was 196-229), interval p50/p90/p95 4.19/5.51/5.77 ms
  (10 s window), latency p50/p90/p95 2.88/3.28/3.41 ms, max interval 11.67 ms.
  The loop counter ("fps", also what F3 shows) reads 86,000-136,000: those are
  loop iterations, almost all of them without a render. It is comparable to
  the Rust-era "game fps" only in that both count loop iterations.
- NOT changed by this: the integrated GPU. AMD Radeon(TM) Graphics, same
  scene: 28 presents/s, interval p50/p95 35.65/39.85 ms, and the time is GPU
  execution (acquire waits 29.6 ms; record 0.47 ms). That needs GPU-side work
  (what the frame draws), not pacing.
- Open: the loop spins a full core between frames (vanilla only yields). A
  sleep until shortly before the next frame would cut CPU and power use; not
  done, because sleep granularity on Windows can cost latency and that needs
  measuring first. Mods that do per-frame work in RenderTickEvent now get the
  display refresh rate, not the loop rate.

### Honest fps figures (2026-12-09 night)

Matthew: "so the fps number is kind of lying". It was: with pacing, the number
labelled fps counted game-loop passes, almost all without a render.

- Title and log now lead with **fps = frames shown** (presents per second),
  then interval and latency p50/p90/p95, then
  `frame cost X ms (~N fps uncapped)`: the p50 of render start to present, and
  its reciprocal as an estimate of the uncapped rate. The loop rate is still
  shown, labelled `loop N/s`.
- Check of the estimate: entity platform, RTX 4080: frame cost 1.90 ms, about
  526 fps uncapped; the same scene measured about 550 fps when every pass
  really rendered (before pacing). On a GPU-bound adapter the cost includes
  the wait for the GPU, so the estimate covers that case too.
- F3 and `Minecraft.getDebugFPS()` count rendered frames only: the pacer takes
  a skipped pass back out of vanilla's `fpsCounter` (`MinecraftAccessor`).
- A first version used `@Shadow private int fpsCounter` in `MinecraftMixin`:
  the refmap got no entry for it and the game failed to launch ("@Shadow field
  fpsCounter was not located"). `@Accessor` fields do get refmap entries in
  this build; use accessors for Minecraft fields.
- For comparing with the old Rust-renderer figures (9-17k "game fps"): those
  were loop passes too, each doing the capture work while Rust presented on
  its own thread. The like-for-like figure today is the uncapped estimate, or
  a run with `-Drustvulkan.pace=false`.

### Pacer sleeps between frames (2026-12-09 night)

- `MinecraftMixin.rvIdle`: in a loop pass that does not render, the client
  thread sleeps until shortly before the next frame is due, then spins the
  rest. The wake margin follows the oversleep actually seen (twice the last
  oversleep plus 0.1 ms, floor 0.2 ms, cap 3 ms) and relaxes again when it is
  too wide to sleep at all. No sleep while scheduled tasks are pending or the
  terrain backlog is deep. `-Drustvulkan.pace.sleep=false` keeps spinning.
- `PreciseSleep`: a Windows high-resolution waitable timer through FFM.
  `LockSupport.parkNanos` was tried first and woke late enough to miss frames
  (title showed 202 fps and latency p95 7 ms). The timer's oversleep here:
  avg 0.26 ms, max usually under 1 ms (one 7.4 ms outlier in three windows).
  Not Windows, or no such timer: nothing sleeps and the pacer spins as before.
- The perf line reports `sleeps N oversleep ms avg/max`.
- Measured, RTX 4080, entity platform, 240 Hz, before -> after:
  client thread 0.84 -> 0.63 cores, process 1.13 -> 0.90 cores; 240 -> 239-240
  fps shown; interval p50/p90/p95 4.19/4.98/5.51 -> 4.19/5.51/5.77 ms; latency
  p50 1.9-2.9 -> 2.0-3.0 ms (both vary that much between 10 s windows). So no
  measurable latency cost, and a modest CPU saving: on this scene a frame
  costs 2-3 ms of the 4.17 ms interval, so there is little idle time to give
  back. A lighter scene or a 60 Hz display should save much more; not measured.
- Two bugs on the way, both fixed: the first sleep's "oversleep" included the
  timer's set-up time and pinned the margin at its cap, and the margin only
  relaxed after a sleep, so once too wide it never slept again.
- `build/cpu-sample.ps1`: cores used by the game and its busiest threads.

### Integrated GPU: the frame is terrain (2026-12-09 night)

AMD Radeon(TM) Graphics (Vulkan), entity platform, render distance 32, 854x480,
clear weather, `gpu.timeSubmit=true`, GPU ms per frame by leaving parts out
(`build`-less: `%TEMP%\rv-skiptest.py` drives `rustvulkan-gpu-skip.txt`):

- everything 34.0; without the world 0.8; without terrain 1.2; without
  entities / sky+clouds / particles+weather / GUI / hand: 32.3-35.1 (no
  difference outside noise). So terrain is about 33 of 34 ms and nothing else
  matters on this GPU.
- The frame draws 7,529 section layers and 3.1 million quads (20,584 section
  layers resident). New in the `[javaterrain]` log line: `sections=` and
  `quads=` of the last drawn frame.
- The `post` row of that test (3.4 ms with the final copy skipped) is NOT a
  measurement of anything: half the frames stopped presenting (121 fps); an
  acquired surface image that is never written is probably rejected.
- **Indexed terrain draws**: quads were expanded in the vertex shader from
  `vertex_index` with unindexed draws, six vertex-shader runs per quad. They
  now use one shared index buffer (0 1 2, 0 2 3 per quad, grown to the largest
  section) with `MultiDrawIndexedIndirect` / `DrawIndexed`; the shader reads
  corner `vi` directly. Indirect records are 20 bytes. Same picture on the RTX
  4080 (checked by eye), no wgpu errors. Integrated GPU: 34.0 -> 28.5 ms
  (23 -> 29 fps with the timing wait on). RTX 4080: frame cost 1.9 -> 1.5 ms in
  one sample each, not a controlled comparison.
- What is left is still all terrain. Likely vertex-bound and memory-bound
  (12.5 M vertex runs, 28 bytes read per vertex from a shared-memory GPU), but
  vertex versus fragment cost was not separated. Candidates, not started:
  1. skip quads facing away before the vertex shader: sort each section's
     opaque quads by facing at upload and draw only the groups that can face
     the camera (about half the quads for most sections). Needs MAX_DRAWS
     above 16,384 (7,529 sections x several groups).
  2. GPU occlusion culling (depth pyramid + compute + indirect).
  3. a smaller vertex (16 bytes instead of 28).
  4. the opaque layer through its own shader: no discard, one atlas sample
     instead of two.

### Client-thread CPU profile; terrain draw list (2026-12-09 late)

Compact vertex is parked (Matthew). This round: where the client thread goes
on the RTX 4080.

- `build/jfr-cpu.ps1`: JFR execution samples of the client thread, self time
  and inclusive time. With the pacer sleeping there are only about 420-500
  samples per 20 s, so single-digit percentages are a handful of samples.
- First profile (entity platform, render distance 32, 7,530 section layers):
  25-30 % of samples in `ChunkRenderContainer.addRenderChunk` -> our hook,
  shown as `Int2LongOpenHashMap.get`: one hash lookup per visible section
  layer per frame. Next: JourneyMap's HUD overlay about 9-10 %, entity
  rendering about 7 %, tile entities (the end portal renderer) up to 14 % in
  one run, `JavaGpuProbe.render` 5-9 %.
- Change: a render chunk now carries its position and its four layers' arena
  entries (`TerrainChunk`, implemented by `RenderChunkMixin`), valid while its
  stamp equals `TerrainPipeline.stamp()`; the stamp moves on every arena
  upload/release and on `setPosition` the chunk drops its cache. The frame's
  draw records are built in plain int arrays and copied to the upload staging
  once (`drawInts`/`sortedInts`/`indirectInts`).
  - A first version cached per `VertexBuffer` and still spent 30-48 % there:
    the cost is the memory walk per layer (chunk -> buffer array -> buffer ->
    entry), not the hashing. Caching on the chunk removes those hops.
  - A version that did not bump the stamp on uploads was wrong for chunks
    whose buffers are replaced; the stamp bump is back.
- New perf figure `terrain list`: client-thread ms per presented frame inside
  `renderBlockLayer` (vanilla's loop plus our hook): 0.35 ms for 7,530 layers.
  There is NO before figure for it, and frame cost before/after (2.6 vs 2.1 ms)
  is one sample each, within the window-to-window spread. So the gain is not
  established; the profile after the change was taken while chunks were still
  loading (`refresh` 27 %) and is not a steady-state reading either.
- Present mode: `-Drustvulkan.gpu.present=immediate|mailbox|fifo` (or
  `gpu.present=` in the dev properties) picks the VSync-off mode. Immediate
  versus the default mailbox on the 4080: interval p50/p90/p95 4.19/5.5-5.8/
  5.8-6.0 and latency p50 2.1-2.9 ms in both. No measurable difference, so
  the default stays mailbox (it cannot tear).
- Unexplained: latency p50 and `render cpu` p50 flip between about 0.5 and
  1.5 ms (latency 2.0 vs 3.0) from one 10 s window to the next on an
  unchanged scene.
- Not done: facing-based culling, GPU occlusion culling, the solid-layer
  shader. Those are the GPU-side items; this round was CPU-side only.

### Terrain facing culling (2026-12-09 late)

- Opaque chunk layers (solid, cutout-mipped, cutout) are stored sorted by
  facing at upload: `TerrainPipeline.sortByFacing` groups quads as normals
  -X, +X, -Y, +Y, -Z, +Z, then everything else, stable inside a group. A quad
  is in an axis group only when all four corners share that coordinate
  exactly, the plane lies inside the section's 0..16 box, and the winding
  gives the normal a sign. Slanted, degenerate or out-of-box quads (mod
  models) go to the last group, which is always drawn.
- Per frame, `TerrainPipeline.add` draws only the groups that can face the
  eye (eye position in the section's coordinates, 0.01 slack); neighbouring
  visible groups merge into one draw. The eye comes from the modelview
  (`camera(pj, mv)`), so third person is covered by construction; culling is
  off for a non-perspective projection or a modelview that is not a pure
  rotation + translation. Layers under 96 quads stay one draw.
- Not sorted: the translucent layer (vanilla's distance order must stay),
  GPU-mesher direct uploads, and BLOCK-format buffers uploaded outside
  `ChunkRenderDispatcher.uploadChunk` (`JavaTerrain.uploadLayer`, set by
  `ChunkRenderDispatcherMixin`).
- `MAX_DRAWS` 16,384 -> 65,536. `TerrainChunk` also caches each opaque
  layer's group sizes. Log: `quads=drawn/total`.
- Off switch: `-Drustvulkan.gpu.facing=false` (dev properties:
  `gpu.facing=false`); with `gpu.timeSubmit=true`, the word `facing` in
  `rustvulkan-gpu-skip.txt` turns it off live.
- Measured in ONE session each, toggling live, same view (from -110,120,301
  looking over the forest, render distance 32, 854x480):
  - integrated AMD Radeon: GPU 25.2-26.2 ms -> 17.7-18.0 ms per frame
    (32 -> 43-44 fps with the timing wait on); 2.0 M of 3.4 M quads drawn,
    13,577 draws instead of 7,992.
  - RTX 4080: GPU 0.75 -> 0.56 ms; `terrain list` (client thread) 0.43 ->
    0.555 ms. Net about 0.07 ms better: a wash there.
- Correctness: screenshots with culling on and off in the same session differ
  in 0.00-0.02 % of pixels in the four terrain bands (the top bands differ by
  moving clouds and the title text). One view only; third person, caves and
  a camera inside a section were not compared.
- An earlier comparison across two launches was invalid (the player's yaw
  differed between them); compare by toggling inside one session.
- `build/img-diff.ps1 -A x.png -B y.png`: share of differing pixels per band
  plus a mask image. Agent shell: shell variables are unreliable here (a
  variable for the instance path expanded to nothing and a file went to the
  WSL root); cd to the directory or spell the path out.

### Integrated GPU: vertex-bound; SOLID layer shader (2026-12-09 night)

- Measurement aid: the word `scissor` in `rustvulkan-gpu-skip.txt` (with
  `gpu.timeSubmit=true`) draws terrain through a 1x1 scissor: vertex work
  stays, pixel work goes. `solidfs` draws the SOLID layer through the cutout
  shader again.
- Integrated AMD Radeon, forest view from (-110,120,301), render distance 32,
  facing culling on, GPU ms per frame:

  | | 854x480 | 1920x1080 |
  |---|---|---|
  | whole frame | 19.7-20.2 | 27.9-28.2 |
  | terrain through a 1x1 scissor (vertex work only) | 16.9 | 20.4 |
  | without terrain | 1.0 | 3.1 |
  | without the world | - | 2.0 |

  So terrain is 85 % vertex-side at 480p and still about 70 % at 1080p: about
  2 million quads (4 million triangles), most of them far away and smaller
  than a pixel. Pixel work is about 7.5 ms at 1080p. Fewer triangles is the
  only large lever left on this GPU; nothing was done about that this round.
- **SOLID layer shader** (`fs_solid`, `solidPipeline`): vanilla draws SOLID
  without the alpha test, so its shader has no `discard` (the GPU may reject
  hidden pixels on depth before shading) and takes one atlas sample instead of
  two. Draws are now sorted solid / cutout layers / translucent, then page.
  Integrated GPU at 1080p, toggled live twice: 27.8-28.4 -> 26.7-26.9 ms, about
  4-5 %. Image diff on/off (threshold 12): 0.00-0.02 % in the terrain bands;
  0.21 % in the bottom band (hand and hotbar) and the usual clouds/title on
  top. Not measured on the RTX 4080.
- CORRECTION to what Matthew was told earlier ("terrain occlusion culling
  exists only on the Rust side"): `native/src/occlusion.rs` is CPU portal
  connectivity between sections, the same idea as vanilla's own visibility
  graph, and vanilla's graph IS active in Java mode
  (`RenderGlobalMixin.openVisibility` only opens it when vanilla terrain is
  off). Nothing was lost. Depth-based occlusion culling (hide sections behind
  hills) would be new work in either renderer: a depth pyramid from the
  previous frame, a compute pass over the section boxes, and a frame split so
  the pyramid is built before the hand clears depth. Its gain is unmeasured.
- Test side effect: `options.txt` `overrideWidth/overrideHeight` were set to
  1920x1080 for the runs and are back at 0.

### Bug pass over this session's changes (2026-12-10)

Found by review, each reproduced or measured before fixing:

- **Pacer dropped frames whenever vanilla limits the loop** (VSync on, any
  open screen, a Max Framerate at or below the refresh rate): the loop then
  arrives once per refresh and the pacer gated it against a second clock at
  the same rate. Reproduced with VSync on: loop 239-240/s but 235-236 frames
  shown, each miss a doubled interval. Now, when `getLimitFramerate()` is below
  the unlimited value and at or below the refresh rate, every pass renders
  (240 of 240 after). Otherwise a pass may render up to 1/16 of an interval
  early (the cadence keeps the average exact). Screens (inventory, menus)
  were affected the same way; not separately measured.
- **Terrain cache re-read every visible chunk on every upload**: the global
  stamp moved on each chunk-layer upload, so in a world where chunks rebuild
  every frame the draw list did four lookups per visible chunk per frame,
  worse than before the cache. Uploads and deletes now invalidate only the
  owning chunk (`JavaTerrain.OWNERS`, `TerrainChunk.rvInvalidate`); the stamp
  moves only when a pipeline is created. Steady state: `lookups=0 stamp=2`.
  Not measured under continuous rebuilds.
- **wgpu warning, real on some GPUs**: the entity, mesh and item vertex
  shaders are used with depth compare EQUAL (glint and overlay passes) and
  did not mark their position `@invariant`; wgpu-native warned that this "can
  cause bad artifacting". Added; the warning is gone. No artifact was observed
  here before or after.
- **Main-framebuffer blit every loop pass**: vanilla's
  `framebuffer.framebufferRender` at the end of `runGameLoop` ran its stubbed
  GL calls and a Tessellator draw tens of thousands of times a second between
  frames. Skipped while the Java renderer is active
  (`MinecraftMixin.rvMainBlit`). Loop passes per second went from about 39,000
  to 71,000-78,000 on the same scene (less work per pass); client thread 0.57-
  0.63 -> 0.52 cores (one sample).
- **A WARN every 2 seconds, forever, that reported nothing wrong**: "gui: N
  draws not emitted (inactive=N)". The steady-state sites were Forge's FastTESR
  batch draw and model display-list compiles (both taken by `EntityCapture`)
  and vanilla's outline-framebuffer blit. Those are no longer counted; the log
  is quiet in steady state. When a draw really is outside every scope, its
  call site is logged once (six sites at most, after the first 2,000 frames).
- `gpu.<name>=` lines in the dev properties were ignored when
  `-Drustvulkan.gpu.adapter` was given on the command line; fixed.

Checked and found correct: the post pass's plain copy equals the old
effect-0 path (`default: return scene(uv)`); the feed is only dropped while
the probe is active (`GuiCapture.wire()`); `JavaGpuProbe.enabled()` reads its
file once, at window creation.

Open, not fixed:
- With VSync on the interval p95 is 6.8 ms against 5.8 ms with VSync off:
  vanilla's `Display.sync` paces those frames with ordinary sleeps. Our
  precise pacer could take that over.
- Periodic log lines (probe summary and frame cycle every 5 s; perf, terrain
  and mesher every 10 s) add up to roughly 15 MB of log a day. Within the
  "periodic summary" rule, but they are developer diagnostics and should
  slow down or go behind a switch before this is used for days.
- The adapter fallback chain is still unexercised.
