# GPU compute mesher for the JavaTerrain path — design (2026-12-04)

Goal: move JavaMesher's per-quad lighting/AO/vertex work onto GPU compute,
keeping byte-exact output vs the CPU path. Sections the GPU declines keep the
JavaMesher CPU path unchanged — it remains the universal fallback.

This is a NEW pipeline in `javagpu/` (Java-owned, per PLAN.md "CURRENT
DIRECTION" — no Rust renderer involvement). The existing `native/` `gpu_mesh.rs`
is the Rust debug-window mesher and only serves as reference for slot/dispatch
machinery.

## Why harness-first

Bit-exactness in WGSL is the core risk: Java float ops are strict IEEE-754;
WGSL specifies IEEE-754 semantics but implementations vary on division/sqrt
rounding and denormals. The lattice weight table (91% of vertices) already
eliminates all divides there — it ports as a 125-entry LUT computed once on
CPU. The generic path still divides; whether WGSL matches bit-for-bit must be
proven against real data, not assumed.

Therefore step 1 is an offline harness: Java dumps real compiles (inputs +
outputs), a test runner replays them through the compute shader and compares
bytes. No game loop integration until parity is proven.

## Hybrid split — what stays on CPU even in the GPU path

Cheap, stateful, arbitrarily-modable Java logic stays in JavaMesher:

- actual/extended state resolution (`getActualState`/`getExtendedState` are
  arbitrary mod code, but cheap: per-cell, results cached).
- model lookup (`getModelForState`) and `getQuads` calls — baked quads are
  static per resolved state, so their data is exported once into the state
  table; position-dependent `rand` is a pure hash of pos, ported.
- per-section input packing (already what SectionWorld does).

Everything quadratic — per-quad × per-vertex light matrix, weights, tints,
packing — moves to the shader.

## Inputs

### Global state table (rebuilt on resource reload, shared by all sections)

Indexed by state id (`Block.getStateId`, u32; wide-ids safe).

- **Raw facts** (keyed by raw state id): renderType, layerMask,
  defaultInvisible, opaqueCube/fullCube, hasTileEntity, aoLightValue,
  lightOpacity, lightValue (static cases), neighbor-cull behaviour class
  (vanilla patterns: opaque-cull, same-block-cull (glass), never-cull;
  anything else → section ineligible), offset type (none/xz/xyz + the hash),
  liquid static facts (level, fluid id).
- **Resolved model** (keyed by resolved extended state id): per render layer
  × (general + 6 faces) quad lists. Each quad: decode plan id + raw
  vertexData verbatim (bit assembly is plan-driven, same semantics as
  LightUtil.unpack), face, tintIndex, shade/diffuse, format flags. Quads with
  custom `pipe()` override are never in the table — a section referencing
  them is ineligible (detected at export because the table only contains
  pipe-safe quads).

### Per-section volume (packed per compile)

- raw state ids, 18³ (u32 v0; palette-pack later — the Rust slot design did
  u16 palette + packed cells, ~⅓ the bytes).
- resolved extended state ids, 16³ inner cells (u32).
- combined light nibbles, 18³ (sky|block, 1 byte → pack 4/u32).
- biome ids, 18² (u8).
- per-cell rand is recomputed in-shader (hash port).

## Bit-exactness-critical semantics (from JavaMesher, the spec)

- Light matrix: 3³ neighbourhood per cell, `combine()` with exact int
  arithmetic then one int→float convert; AO values are float sums of 0.2/1.0
  per position — cacheable per position per section (as now).
- Lattice weights: 125-entry LUT computed CPU-side in f64-free f32 exactly as
  `computeLwEntry` does — the shader replays accumulation order verbatim.
  Generic coords: full transform chain incl. branches; must verify divide
  bit-exactness on hardware (harness tells us).
- Vertex colours: tint multiplier blend, diffuse shade factor, lightmap pack.
  Vanilla biome colours are computed from the 18² biome halo plus the static
  permutation-table simplex temperature-noise port; spruce/birch/no-handler
  constants are state semantics, not captured per-cell colours.
- Fluid path: port of `emitFluid` incl. corner heights and atlas sprite UVs
  (already proven portable — the old Rust mesher did a version of it).

## Output

Same layout the CPU compile produces: per-layer BLOCK-format vertex bytes
(28 B/vertex), per-layer counts, plus the small metadata vanilla needs:
layer-used mask, VisGraph opaque bitmask (4096 bits) so visibility can be
computed CPU-side, tile-entity presence flags.

## Integration (after parity proof)

`JavaMesher.rebuild` becomes: pack inputs → enqueue GPU job → the compile
completes when results land. Vanilla's compile pipeline is already async
across worker threads, so a one-frame pipeline latency is acceptable; the
drain runs per frame on the client thread and finalizes CompiledChunks.
Ineligible sections (custom pipe quads, exotic culling, nonstandard element
types) fall back to today's CPU compile inside the same class — coverage
logic identical to v9's fusion gates.

## Near-term milestones

1. Dump harness (Java): `-Drustvulkan.meshdump=<dir>` — state table +
   per-section input/output records.
2. Replay harness: parse dumps, run shader, byte-compare.
3. Shader slices in parity order: full-cube smooth-AO cubes (biggest volume)
   → flat lighting → non-cube ITEM quads (stairs etc.) → generic formats →
   fluids → offsets/tints.
4. Only then: javagpu compute plumbing + compile-loop integration.

## Harness status (2026-12-04, verified)

**CPU replay is now byte-exact for the complete validated capture: 256/256
sections, all four layers, zero count mismatches and zero content mismatches.**
This is the offline proof-of-semantics milestone required before WGSL work:
the Rust CPU replay is now the executable specification to transliterate. Its
emitter uses the same generic LightUtil.unpack-style decode plan as JavaMesher
and the GPU replay rather than hard-coding only ITEM-layout quads.

Validated command:

```powershell
cd native
..\tools\cargo.ps1 build --release --bin mesh_replay
.\target\release\mesh_replay.exe ..\build\meshdump
```

Final summary line:

```text
sections byte-exact: 256/256
layer mismatch counts: [0, 0, 0, 0] (count-mismatch 0, content-only 0)
```

### MSC3 capture format

`MeshDump.java` currently writes big-endian `DataOutputStream` records despite
the older stale comment saying little-endian.

- `sections.bin` magic `MSC3`. Per compile: section origin, rebuild camera
  position, 18^3 raw state ids, 18^3 state-dependent packed-light/opacity
  memo data, 18^3 **raw** `getCombinedLight(pos, 0)` values, 18^3 AO values,
  18^2 biome ids, 16^3 resolved-state ids, exact per-(cell,tint) color
  multipliers, and the finished vertex bytes for each layer.
- `statetable.bin` magic `MST1`. Raw-state records carry render type, layer
  mask, opacity/fullness, light/opaque/AO/offset facts, class/registry names,
  material/liquid facts, bounding box, and per-face `BlockFaceShape.SOLID`
  bits. Model records kind 4/5 store quad lists for **each render layer**;
  kinds 2/3 were the older layer-independent experiment.
- `fluids.bin` stores min/max U/V for water still/flow, lava still/flow, and
  `water_overlay` (80 bytes total).
- Capture with `tools/run-meshdump.ps1`; close an existing test game first
  because Prism refuses a second copy.

### Exact semantics the replay had to model

These were all required to reach 256/256 and are mandatory WGSL requirements,
not optional approximations:

1. Translucent layers are stable-sorted descending by quad-centre distance in
   `BufferBuilder.sortVertexData`; the centre average uses sequential float
   addition then one multiply by 0.25f, and the camera input is the compile's
   rebuild camera position.
2. Vanilla culling first uses the meshed state's bounding-box face-plane test
   and only then the neighbor's `isOpaqueCube`. Capture implements the
   observed overrides for leaves/snow/fence-like blocks; unmodelled exotic
   overrides must make a production section CPU-fallback/ineligible.
3. Forge/Vanilla baked models may branch on `MinecraftForgeClient.getRenderLayer()`.
   BuildCraft pipes do. Capture therefore evaluates `getQuads` separately for
   every render layer; reusing one layer's quads duplicates geometry into
   layers where vanilla emits nothing.
4. Fluid slope angle casts `MathHelper.atan2` and `Math.PI/2` to **float
   before subtracting**. Subtracting in double and casting afterwards gives
   visibly tiny UV bit differences.
5. Fluid lightmaps use `BlockLiquid.getPackedLightmapCoords`: byte-wise max
   of raw combined light at the query position and the position above. This
   cannot be derived from the state-dependent memo light array when the above
   cell is itself liquid, hence the MSC3 raw-light array.
6. Side-face water overlay uses the separate `water_overlay` sprite. For this
   capture its atlas UVs are `[0.671875, 0.6875, 0.28125, 0.3125]`; they are
   now explicitly exported.
7. Flat lighting is not simply "read the neighbor state's packed light".
   Vanilla calls the **meshed state's** `getPackedLightmapCoords` at the
   neighbor position, so the meshed state's own `lightValue` is applied there.
   This is why a redstone torch's downward face is lit as torchlight even when
   the neighbor below is opaque grass/stone.
8. `getFluidHeight`, `getFlow`, `Vec3d.normalize` (including the float
   truncation of `MathHelper.sqrt(double)`), `MathHelper.atan2` tables, sine
   table indexing, and all float/double conversion points must be reproduced
   verbatim.

### GPU replay status (2026-12-04, verified)

native/src/bin/mesh_gpu_replay.rs plus native/src/mesh_replay_gpu.wgsl now
run the MSC3 inputs through a wgpu compute shader on the RTX 4080 and compare
both per-cell oracle bytes and dense golden layer bytes. Every output-producing
cell in the capture is GPU-eligible and byte-exact:

    coverage: gpu-eligible output cells 54557/54557
    GPU-compacted opaque/cutout golden sections exact 256/256; dense overflows 0
    GPU slice result: cells exact 256515/256515; oracle vertices exact 871236/871236; mismatching cells 0

Covered on GPU: vanilla/weighted MODEL cells, the capture's BuildCraft
ModelPipe cells, standard-layout and custom contiguous baked-quad formats,
smooth and flat lighting, bbox/override culling, xz/xyz block offsets, and the
full liquid path (corner heights, slope LUT, overlay sprite, face order, fluid
lighting). The per-cell vertex capacity is now 128 vertices per layer (capture
maximum 96, from pipe models). Two exactness hazards needed table-driven
treatment rather than trusting native shader evaluation:

- fluid corner heights are a finite 18^4 corner-category closure and are
  looked up from a host-computed f32 table, because GPU division/reciprocal
  rounding was observably one ulp off Java float division;
- block offsets are lookup tables for the 16 possible hash digits, preserving
  Java's float-division -> double-arithmetic -> float-cast chain exactly.

Generic quad decoding is a GPU port of LightUtil.unpack for FLOAT, UBYTE,
BYTE, USHORT and SHORT elements in any position/color/uv0/uv1/normal
arrangement captured in MSC3. It includes byte assembly across int-boundaries,
UV1 baked-lightmap maxima, missing-color/zero behaviour, UV0 decode/re-encode,
and the normal sentinel/cross-product fallback. Normalization divisions are
host-exact LUTs (256 byte entries and 65536 short entries per signedness), and
generated cross-product normals are precomputed host-side to preserve Java's
f32 cross/sum then double sqrt/reciprocal chain. Only plain BakedQuad records
are eligible because subclasses can override pipe() arbitrarily. BuildCraft's
ModelPipe is additionally admitted only after bytecode audit showed random is
unused and behaviour is deterministic for resolved extended state plus render
layer; the capture stores layer-specific quad lists for exactly that reason.

Biome/colorizer tints are now computed rather than replayed from the captured
per-cell multiplier table. The host ports the Java random generator and the
2D simplex permutation/value chain for the biome temperature noise in double
precision, precomputing one f32 noise sample per halo column (the input
coordinate is itself the vanilla float x/z divided by 8.0f). The shader
applies vanilla's height adjustment, clamp, rainfall*temperature colormap
indexing, 3x3 integer channel averaging, water colour selection, and fixed
spruce/birch/no-handler constants. Exact Java-double host audit over the capture:

    tint audit: semantic 45317/45317, exact 45317/45317, constants 3251, fallback 0

The full GPU byte-exact result above was rerun with those computed tints.
The current replay adapter recognises the four observed old-leaf flattened
state ids as oak/birch groups because MSC3 does not export blockstate
properties; production must key this behaviour from actual state properties
and must CPU-fallback custom/modded color handlers rather than guessing.

A second single-workgroup compute pass compacts the fixed per-cell output
slots into dense layer streams. It uses a two-level workgroup scan (16
compile-order cells per thread, then a scan of the 256 thread totals) and
copies each layer in exact compile order. Dense layers 0-2 are byte-exact
against golden output end-to-end:

    GPU-compacted opaque/cutout golden sections exact 256/256; dense overflows 0

The harness uses a fixed 32768-vertex capacity per layer (capture maximum
23632, in layer 1). Production must replace this fixed per-section capacity
with shared pool allocation/overflow fallback, but the deterministic scan
ordering is now proven rather than host-assembled.

A third single-workgroup compute pass compacts layer 3 in exact compile scan
order (x, then y, then z), computes quad-centre distances with every Java
float intermediate forced through workgroup memory, bitonic-sorts by distance
descending with original-index tie-breaks, and emits dense sorted bytes. That
matches the captured golden translucent layer end-to-end:

    translucent sorted sections exact 256/256; overflows 0

The harness capacity is 1024 translucent quads per section (capture maximum
951). Overflow is detected and must remain a CPU-fallback/ineligibility gate in
production unless a multi-pass global sort is implemented. Both compaction
scans are correctness-first implementations, not final performance designs.

### Production eligibility and CPU-fallback gates

The production table builder must treat eligibility as a proof obligation, not
as a best-effort fast path. A section is GPU-eligible only when every
output-producing cell satisfies all of these gates; otherwise that section
uses the existing JavaMesher CPU compile unchanged:

- **State/render gate:** render type is MODEL with a nonempty layer mask, or
  a liquid using the ported vanilla fluid semantics. INVISIBLE defaults,
  tile-entity-only render types and unknown render types emit no GPU geometry.
  Static light/opacity/AO/offset facts must come from the exact raw state.
- **Culling gate:** the block's shouldSideBeRendered and
  doesSideBlockRendering implementations are either vanilla's base behaviour
  or one of the explicitly modelled vanilla shapes (leaves, snow, fence-like,
  stairs/piston-like, beacon, cauldron, hopper). Any other override or
  position-dependent/exotic culling makes the section CPU-only.
- **Model-determinism gate:** models may be vanilla wrappers, multipart,
  weighted models, or explicitly bytecode-audited deterministic mod models
  (currently only the capture's BuildCraft pipe model). getQuads must be a
  deterministic function of resolved extended state, side and per-layer
  context; unaudited random/position/world-dependent mod models are CPU-only.
  Weighted selection is allowed only because vanilla's position-random hash
  and weight modulo chain are ported exactly.
- **Quad-class gate:** plain BakedQuad records are eligible. Subclasses are
  eligible only when reflection proves they do not override pipe() or when
  the exact subclass has been audited. UnpackedBakedQuad is acceptable only
  after it has been packed into an immutable standard BakedQuad equivalent.
- **Format gate:** POSITION, COLOR, UV0/UV1 and NORMAL elements may use only
  FLOAT, UBYTE, BYTE, USHORT or SHORT, in a contiguous standard arrangement,
  with at least three position components and at most the current 28 bytes
  per vertex (112 bytes per quad) table capacity. UINT/INT, missing POSITION,
  wider strides, non-contiguous/interleaved external storage, or usage types
  the decoder does not understand are CPU-only until implemented and proven.
- **Tint gate:** vanilla grass/foliage/water/lava constants and biome noise
  colour resolution are eligible only when the state/property mapping is
  explicit (not flattened-id guessing). Modded IBlockColor/IItemColor
  handlers, biome overrides, or non-vanilla biome property tables are CPU-only
  unless their exact behaviour has been ported.
- **Fluid gate:** only the vanilla water/lava material/property shapes and
  sprite set are eligible. Custom fluids, custom fluid renderers, missing
  sprites, or unexpected level/material behaviour are CPU-only.
- **Capacity/correctness gates:** per-cell vertex count, per-layer dense
  capacity/pool allocation, translucent quad capacity, palette/table capacity,
  and halo availability must all be checked before dispatch. Overflow or a
  missing prerequisite is never partial output; it is a CPU remesh.
- **Environment gate:** smooth lighting uses the current ambient-occlusion
  setting and the exact light/biome halo. If those inputs cannot be made
  consistent with the compile's SectionWorld snapshot, the section is CPU-only.

These gates mirror the harness proof. Passing them means the GPU path should
be byte-exact; failing any one is not an error or a visual approximation —
it simply selects the already-correct CPU mesher.

### First live production integration (2026-12-04, correctness slice)

The first Java-owned production slice now exists behind dev switches; it is not
enabled by default and is not yet a performance win:

- `GpuMeshTable` exports static state facts, deterministic/audited models,
  weighted variants, baked quad records and exact host LUTs.
- `GpuMeshInput` packs the harness-proven 18^3 input volume, including raw
  state, combined light, light opacity/AO, resolved model ids, biome ids and
  the vanilla temperature-noise samples. Halo state/light export and gate
  evaluation are cached/bulk-copied; the redundant per-cell 3x3x3 prefill was
  removed after measurement showed it dominated packing.
- `GpuMeshCompute` creates three wgpu compute pipelines (mesh, dense
  compaction, translucent sort), uploads the table/input, dispatches one
  section, reads back dense and sorted output, and exposes exact per-layer
  vertex arrays. wgpu-native 29 does not implement `wgpuInstanceWaitAny`, so
  mapping uses `wgpuInstanceProcessEvents`/`wgpuDevicePoll`.
- With `gpumesher.validate=true`, JavaMesher keeps CPU output authoritative
  and compares every dispatchable section byte-for-byte. Final live result in
  the modded test world after the camera/readback/input fixes:

      validate=704/704 mismatches=0 overflows=0

  Earlier count shortfalls in intermediate logs were lost non-atomic counter
  updates across chunk-worker threads, not skipped or mismatched sections.
- With `gpumesher.use=true`, dispatchable sections skip CPU quad emission and
  insert the GPU layer bytes into the vanilla `BufferBuilder`s with
  `addVertexData`. Tile entities, visibility-opaque marking, layer-used
  bookkeeping, vanilla finishing and upload remain unchanged. Ineligible
  sections still run the CPU mesher. A live run completed the initial world
  load without fallbacks or capacity overflows and rendered the world
  correctly; this is a correctness integration path, not yet fast.

The layer-3 ordering bug found in live validation was exact camera arithmetic:
`BufferBuilder.sortVertexData` effectively compares against camera plus the
buffer's negative section-origin translation, with the addition performed in
double precision before the float cast. The job now packs
`(float)((double)camera - sectionOrigin)` per axis. After that fix every
validated section was exact.

Important implementation hazards already fixed:

- Dense output capacity is counted in vertices, not quads.
- Dense layer data begins after a 16-word header; sorted translucent data
  after a 4-word header and is 28 words per quad.
- `Result` copies only the populated output extent. Reusing the dispatcher's
  scratch arrays after the synchronized dispatch would race another worker.
- Dense and sorted output share one combined readback mapping; mapping them
  separately cost two coarse readback round trips, and copying the fixed
  megabyte-sized dense buffer per section cost more CPU than the mesh itself.

Current performance verdict: `gpumesher.use` is deliberately synchronous and
single-section. It is much slower than JavaMesher v7 (roughly 7-8 ms/compile
in the test load versus about 1 ms CPU) because each compile pays input
packing plus a blocking queue/readback round trip, and the single dispatcher
serializes all workers. Final optimized-input measurements were approximately
resolve 0.19 ms, pack 0.83 ms (fill 0.34, volume 0.28, gate 0.17), write
0.03 ms, inner upload/encode/map/copy 0.13/0.17/1.04/0.03 ms, with about
8.4 ms of lock convoy per section while eight workers share the synchronous
single-section dispatcher.
A per-worker duplicated-dispatcher experiment removed the lock but duplicated
the conservative fixed per-cell scratch (hundreds of MiB) and made concurrent
wgpu upload/poll traffic worse; it was reverted. Do not productize that
experiment. The correct performance direction is a batched/asynchronous
section scheduler and eventually direct GPU-arena output, not more synchronous
readback tuning.

### Exact GPU arithmetic contract (2026-12-04, verified)

WGSL/SPIR-V/Vulkan do not promise Java float semantics, and no wgpu version
changes that: drivers may contract `a*b + c` into one fused operation, and
Vulkan bounds f32 `/` to 2.5 ULP and `sqrt` as an approximation. Most inputs
round identically, which is why the first capture passed; live validation then
found real one-unit colour/AO differences. Every operation whose result must be
byte-identical to JavaMesher therefore goes through these helpers in
`mesh_replay_gpu.wgsl` (kept identical in `native/src` and `src/main/resources`):

- `nf(v)`: rounds `v` as its own operation. It ORs the bits with
  `job.reserved >> 16` (always zero, but opaque to the compiler), so the
  product cannot be fused into a following add. Used for every accumulated
  product (AO interpolation, lattice weights, lightmap sums), the diffuse
  term, `l2`, `jround(c * 255)` / `jround(lm * 32767)`, and the fluid cos index.
- `jdiv(a, b)`: correctly rounded (half-even) division by 24-bit integer long
  division; zero/subnormal/non-finite operands or results use the hardware
  quotient. Used for light combine, lightmap scale, `calcLightmap` weights and
  normalisation, signed-byte normal decode and fluid-height percent.
- `jsqrt(x)`: correctly rounded sqrt by integer square root of the significand
  (`calcLightmap`'s `(float) Math.sqrt`).
- `unorm8(n)`: Java's `(float) n / 255.0f` from the host table, used for tint
  channels.

`jdiv`/`jsqrt` were checked against exact rounding on ~275k random inputs with
zero failures. Integer division costs more GPU ALU than hardware division; it is
negligible next to dispatch/readback today. If it shows up later, the light
combine (61 possible numerators) can become a table.

New arithmetic added to the shader must use these helpers whenever it feeds
output bytes. Do not rely on a driver "happening" to round like Java.

### Host-resolved biome tint (2026-12-04, verified)

Grass/foliage/water tints are no longer recomputed in the shader for
production. `GpuMeshInput` resolves them per eligible tinted cell and writes
them to `SEC_TINT`; job word 7 bit 0 tells the shader to use `SEC_TINT` for
tint kinds 1-3. The shader's own biome path stays only for old captures.

- Column colours come from the same calls `BiomeColorHelper`'s resolvers make:
  `Biome.getGrassColorAtPos`, `getFoliageColorAtPos`, `getWaterColor`. That
  includes swamp/mesa/roofed-forest overrides, Forge `BiomeEvent` colour hooks,
  modded biomes and wide (>255) biome ids, none of which the shader modelled.
- The 3x3 same-height blend is `BiomeColorHelper.getColorAtPos`'s integer
  sum/divide. Columns are computed lazily once per (kind, height) per section.
- `BlockColors`' double_plant handler samples the upper half at `pos.down()`.
  Above y=64 temperature varies with height, so the upper half uses the colour
  row one below (row -1 for a section-bottom upper half).
- The harness sets the same job bit, so it validates GPU output against the
  captured CPU multipliers: the production contract.

Live validation then went 18 -> 1 (double_plant rule) -> 0 (exact arithmetic).

### Batched dispatch coordinator (2026-12-04, not a performance win yet)

`GpuMeshCompute.dispatch` now enqueues to one `gpumesher-compute` thread that
collects up to 8 sections (0.5 ms window) and submits them in one compute pass.
Each batch slot owns its section-input/job/dense/sorted buffers and bind group;
the per-cell intermediate buffers stay shared because the slots run in order
in one pass. A tiny header readback comes first, then only the populated
dense/sorted extents are copied to per-slot readbacks. Chunk workers still
block on their own result. Measured average batch size was about 3 with up to
8; total compile time stayed around 7-12 ms versus about 1 ms CPU, because
input packing (~1 ms) plus the blocking readback still dominate. The
`-Drustvulkan.meshdump` JVM flag was still on the test instance during these
runs and added compile cost (it records 256 sections each launch), so those
timings are pessimistic. It has since been removed from the instance's JVM
args (edit `instance.cfg` only while Prism is fully closed; Prism rewrites it
from memory otherwise). Keep it off when measuring.

### GPU-resident section store and shader lighting (2026-12-04, verified)

Step 1 of the performance plan. With `gpumesher.resident` (default on) the
shader no longer reads a per-compile 18^3 volume:

- `GpuSectionStore` keeps up to 8192 world sections in one storage buffer
  (binding 11): 4096 u16 state ids plus 4096 `sky<<4|block` bytes per slot,
  exactly `Chunk.getLightFor`. Each compile passes its 27 neighbour slot
  indices in `SEC_NEIGHBORS`. Sections with state ids above 65535 fall back
  to the CPU.
- The store is owned by the `gpumesher-compute` thread. Client-thread
  `IWorldEventListener`/`ChunkEvent` signals only mark sections dirty, and dirty
  slots are re-uploaded when a batch is prepared. Consistency guards: a
  `changeSeq` stamped at `SectionWorld` construction (a mark newer than the
  compile's snapshot sends that compile to the CPU), a two-pass torn-read
  check, chunk-object identity against the compile's `ChunkCache`, and no
  rewrite of a slot that an earlier section of the same batch already uses.
- The shader computes packed light, light opacity and AO from combined light
  plus state facts (vanilla dynamic cases: magma, liquid max-with-above, slab
  fallback, emitted light, `ChunkCache.getLightForExt` neighbour brightness).
  The earlier one-step lightmap regression in this path was the arithmetic
  hazard fixed by the exact-arithmetic contract above.
- Positional light hooks are a per-slot conservative flag; position-dependent
  bounding boxes gate culling except for fence-like cells, which the shader
  always renders.

Bugs found while validating live, worth remembering:
- `ensureTables` must run after the store prepares a batch: filling slots
  registers facts for states first seen in neighbour sections, and an earlier
  table upload left the shader reading zeroed facts for them in that batch.
  The symptom was a deterministic mismatch that was exact on re-dispatch.
- The dev switches re-read `rustvulkan-dev.properties` on every call, about
  1 ms per compile. They are now read once.
- Exact divisions with few possible inputs (light combine, lightmap scale,
  fluid percent, `maxl`) come from per-workgroup tables built with `jdiv` at
  the start of `mesh_cells`; `(3 + ny) / 4` is an exact `* 0.25`.

Live result (validate, resident, this world): 576-640 sections, all
dispatchable, `mismatches=0`, offline harness still 287888/287888. Host input
pack fell from about 1.4 ms to 0.34 ms per section. Compute-thread wall time is
about 2.5 ms per section; the GPU work is latency-bound, because each section
is three sequential dispatches of 16/1/1 workgroups. The next performance
steps are many sections per dispatch, direct terrain-arena output and
asynchronous completion.

### One dispatch per stage per batch (2026-12-04, verified)

`gpumesher.gputime=true` adds GPU timestamps per stage. Measured before this
change: mesh 1.19 ms, compaction 0.16 ms, sort 0.006 ms per section; mesh was
16 workgroups per section on a GPU with ~76 SMs. Changes:

- Section inputs, jobs, counts, dense and sorted outputs are single buffers
  indexed by batch slot; jobs are a storage array (binding 8) read into a
  private copy at each entry point; one bind group. Each stage dispatches
  once for the whole batch with `workgroup_id.y` = slot.
- The 59 MB per-section fixed per-cell vertex scratch became one batch pool
  with an atomic bump allocator (binding 12, zeroed per batch). Model cells
  reserve exactly the vertices of their visible faces (culling is evaluated
  first), fluids reserve a bound of 64 and are guarded; pool exhaustion flags
  the batch as overflowed (CPU fallback). Compaction copies through the
  recorded offsets, so output bytes and order are unchanged.
- The translucent sort gathers keys from the already-compacted dense layer 3
  in parallel instead of one thread walking all 4096 cells.

Result: GPU mesh 0.64 ms/section, compute-thread wall 1.3-1.7 ms/section,
validation 0 mismatches, harness unchanged.

Use-mode comparison in the test world (`compileAvgMs`, 1260 compiles):
CPU JavaMesher 0.91-1.09 ms; `gpumesher.use` 5.26 ms. The compute thread
needs about 1.3 ms per section, but the 8 chunk workers block on it in
series, so batches average only about 4 sections and each worker waits for
the whole batch, including two readback round trips. That caps throughput
near 760 sections/s against about 8000 for 8 CPU workers. Exact output is
no longer the limit; synchronous handoff and readback are. Next: asynchronous
completion so workers stop blocking (larger batches, several in flight) and
direct terrain-arena output to remove the readback.

### Client render settings (2026-12-04, verified)

The shader previously ignored three client-side inputs that JavaMesher honours:

- Smooth lighting off (`Minecraft.isAmbientOcclusionEnabled()`): captured per
  section in `GpuMeshInput.ambientOcclusion`. Job bit 2 set means every cell
  takes the flat lighter. Live validation with `ao:0` gave 637/639,
  `mismatches=0`.
- Anaglyph 3D (job bit 3): the shader applies JavaMesher's per-vertex mix in
  Java float order with `nf`/`jdiv`. It is applied to model quads only, as
  on the CPU, where fluids don't get it. Live validation with
  `anaglyph3d:true` gave 506/512, `mismatches=0`.
- Debug world type: no shader change needed, because model resolution already
  happens on the host with the debug flag. It is validated in a generated
  debug world (save `GPU Debug`): 280/286, `mismatches=0`. Validating it found
  two real bugs:
  - An empty table (first batch with no model quads) was bound as 4 bytes
    while the WGSL struct array needs one record; table buffers are now
    at least one record each.
  - `MultipartBakedModel.getQuads` hands each part `rand, rand+1, ...`, so a
    multipart with a weighted part (fire's alternating textures) picks a
    position-dependent variant. Such models are now ineligible
    ("random-part multipart"). The label must not contain the class name,
    because `deterministicModelClass` matches on it.
- Separate, not a mesher bug: the debug world also crashed JavaTerrain's
  terrain draw with "Texture has been destroyed" (MultiDrawIndirect). This
  happens in the arena renderer while validation keeps CPU output
  authoritative.

### Audit fixes (2026-12-04, verified)

- Terrain renderer (CPU side, also hit by the debug world): `JavaTextures.invalidate`
  destroyed textures without telling `TerrainPipeline`, which matched its
  atlas/lightmap bind group by view pointer. A replacement view can reuse the
  address, so it kept drawing a destroyed texture ("Texture has been
  destroyed", MultiDrawIndirect). Terrain now registers for invalidation and
  rebuilds the bind group.
- Stale per-state caches (both meshers): JavaMesher's `CellInfo` (layer mask,
  opaque) and the GPU facts/eligibility caches were never invalidated.
  Fancy graphics flips leaves between SOLID/CUTOUT_MIPPED and their opacity,
  so toggling it (or reloading resources) left stale layers and culling.
  `RenderGlobal.loadRenderers` TAIL now bumps an epoch that clears all of
  them and resets the section store.
- Neighbour culling: Forge's `Block.shouldSideBeRendered` asks the
  neighbour's `doesSideBlockRendering`, which slabs, stairs and modded blocks
  override. The shader only knows the neighbour's opaque-cube fact, so such
  states in the halo (or any of the 27 resident slots) now make the section
  ineligible (`haloIneligibilityReason`). Cells' own overrides were already
  gated. Full support would carry a per-cell mask from the host.
- Forge light pipeline disabled (`forgeLightPipelineEnabled=false`): the
  CPU falls back to vanilla's BlockModelRenderer, which the shader doesn't
  model, so the GPU path is off in that configuration.
- Residual difference, CPU mesher vs Forge `rebuildChunk`: JavaMesher resolves
  actual/extended state and model once per cell instead of once per layer.
  This is exact unless a mod's `getExtendedState` depends on the current render
  layer.

Validated: fancy and fast graphics both 0 mismatches; offline replay exact.

### Design: asynchronous completion and direct arena output (proposed, not built)

Vanilla lifecycle (verified in the 1.12.2 sources): a `ChunkRenderWorker`
takes a `RegionRenderCacheBuilder` from a small pool
(`countRenderBuilders`, at most 10 by default), runs `rebuildChunk`
synchronously, then calls `ChunkRenderDispatcher.uploadChunk` for every
started layer. Off the main thread that queues a `ListenableFutureTask` that
the main thread runs in `runChunkUploads`. Only when all upload futures succeed
does the worker's callback free the builder, call `setCompiledChunk` and
mark the task DONE. `updateChunkNow` compiles near chunks synchronously on the
main thread, and `stopChunkUpdates`/reload drains uploads until every builder
has been returned.

Plan:

1. Scope: only with JavaTerrain active (the arena is the renderer), only for
   chunk-worker compiles (main-thread `updateChunkNow` compiles stay on the
   CPU mesher, about 1 ms, so the main thread never waits on the GPU), and
   only for dispatchable sections. Validation keeps today's synchronous path.
2. The GPU path returns from `rebuildChunk` right after capture
   (about 0.5 ms of resolve, tint and gating) with a pending GPU handle on the
   task. Layers that can produce geometry (state layer masks) are marked
   started; `setLayerUsed` is decided when the result arrives.
3. A mixin on `uploadChunk` returns, for GPU-pending layers, a future that
   completes when the batch result is in: layers 0-2 are copied GPU-to-GPU
   from the dense slot into a `TerrainPipeline` allocation keyed by that
   layer's `VertexBuffer` GL id (same device and queue as the arena). No
   readback and no `BufferBuilder` bytes. The translucent layer still reads back,
   because `CompiledChunk.setState` needs CPU vertex data for vanilla's later
   `resortTransparency`. Upload futures complete on the main thread, so the
   arena stays main-thread-owned as it is now.
4. The compute thread pipelines: batch N+1 is submitted while batch N's
   header (vertex counts, needed to size the arena allocation) is read back.
   With workers no longer blocking, batches can grow (MAX_BATCH 16, 59 MB of
   dense slots) and several can be in flight.
5. Builder pool: GPU-pending tasks hold a builder until completion, capping
   in-flight sections at the pool size. If that becomes the limit, free the
   builder at capture time for GPU tasks (their opaque layers no longer need
   it) via a `ChunkRenderWorker` mixin.
6. Cancellation: `generator.finish()` cancels the upload future. A late GPU
   result for a cancelled task frees its arena allocation and is dropped.
   Reload and world unload must complete or cancel every pending GPU task
   before vanilla's builder-drain loop, or it deadlocks.
7. Failure: an overflowed batch section, or any GPU error, re-queues that
   section as a CPU compile (`markForRerender`), never a hole.

Acceptance: use-mode `compileAvgMs` (worker time per compile) clearly below the
CPU mesher's ~1 ms, terrain visually identical, no holes during fast flight,
clean F3+A reloads and world switches, validation still 0 mismatches.

`gpumesher.residentHalo=true` is an A/B debug aid: it also fills the halo
arrays and re-dispatches each validated section through the halo path,
logging `residentXdiff` differences.

### Async completion — design investigation (2026-12-05, not yet implemented)

The remaining synchronous handoff was investigated against the actual vanilla
compile/upload plumbing (1.12.2 Forge, cleanroom-wide-ids stripped sources).
Key facts that shape the design:

- **Upload is already a deferred future.** `ChunkRenderWorker.processTask`
  finishes the compile without reading geometry bytes, then enqueues one
  `uploadChunk` ListenableFuture per started layer. The futures run on the
  client thread and read `generator.getRegionRenderCacheBuilder()
  .getWorldRendererByLayer(layer)` — the SAME BufferBuilder objects the
  worker compiled into. The bytes are not consumed by vanilla between
  compile-finish and upload, except as noted below.
- **Therefore the async injection seam is natural**: key pending GPU handles
  by BufferBuilder identity (weak/identity map), and materialize the GPU
  bytes into the builder inside the upload path before vanilla reads it.
  Workers never block; the GPU gets a full compile-to-upload window
  (typically a frame or more) to finish, so the upload-time wait is almost
  always zero.
- **Compile-time consumers that must still be satisfied in the worker:**
  - `postRenderBlocks` (mirrored in JavaMesher's bridge) calls
    `sortVertexData` + `setState(vertexState)` for translucent and
    `finishDrawing` for every started layer, IN THE WORKER. The vertex
    state is the resort data source, so a GPU-materialized translucent
    layer must re-run the state capture after injection — or injection
    must happen before the postRenderBlocks-equivalent fixup. Simplest
    correct rule: at injection time do bytes + translucent state capture +
    correct layer-used fixup together, before anything reads them.
  - `compiledChunk.setLayerUsed/isLayerStarted` drive both upload iteration
    and rendering. GPU vertex counts are unknown at compile time, so the
    worker must conservatively mark every layer the input analysis says the
    section may produce (a proven superset of what the shader can emit,
    from the same source facts the gates use). An over-marked layer uploads
    an empty or absent buffer — verify empty-upload cost is acceptable; an
    under-marked layer loses geometry.
- **RESORT_TRANSPARENCY compiles** read the builder contents at resort time
  (`bufferBuilderIn.sortVertexData` in the resort task) — safe if injection
  materialized real bytes at first upload. But the compile-time `setState`
  snapshot would be empty without the fixup above.
- **Aborted compiles** (chunk unload before upload) leak registry entries:
  the map must be weak-keyed or explicitly cleaned on compile discard.
- **finishDrawing-after-injection semantics** need checking: the worker's
  postRenderBlocks already calls finishDrawing on the (empty) builder;
  whether addVertexData + a second finishDrawing on the client thread is
  legal in 1.12 BufferBuilder must be verified in vanilla source before
  implementing. If not, the worker must skip finishDrawing for GPU-pending
  layers and injection performs the single finishDrawing.

Implementation order: (1) `GpuMeshCompute.enqueue` returning a Handle with
isDone/await/result (dispatch stays enqueue+await — behaviour unchanged,
independently committable); (2) JavaMesher async branch behind a new
`gpumesher.async` switch, conservative layer marking, registry; (3) upload
injection hook in the uploadChunk path or in VertexBufferMixin.bufferData
HEAD keyed by buffer identity, with the fixups above; (4) validate-mode
byte comparison must pass with async on before any timing measurement.

### Async completion implemented (2026-12-05, verified live)

`gpumesher.async=true` (with `gpumesher.use`) implements the design above:

- `GpuMeshCompute.enqueue` returns a Handle; `dispatch` remains enqueue+await.
- `GpuMeshAsync` keys pending handles per BufferBuilder (identity map).
  JavaMesher clears the compile's builders at every compile start (region
  builders are pooled and reused) and, in async use-mode, enqueues without
  blocking, registers all four layer builders and conservatively marks every
  layer started. Workers never wait on the GPU.
- `ChunkRenderDispatcherMixin` injects at uploadChunk HEAD on the client
  thread only: uploadChunk re-enters itself through the deferred upload
  queue, so the hook runs immediately before vanilla reads the builder.
  Injection awaits the handle (normally long done), then replays exactly
  what the synchronous worker did: begin/translation, addVertexData, the
  translucent sortVertexData + setState capture with the compile-time
  camera, finishDrawing, setLayerUsed.
- Known first-slice limitations: all four layers upload even when empty;
  a deep upload queue can still find the GPU unfinished and briefly block
  the client thread (bounded by GPU throughput; workers never block).

Live result in the modded test world: 832/832 sections dispatchable, zero
injection failures, world renders correctly. Worker-side cost per compile
fell to resolve 0.217 + pack 0.452 + dispatch 0.004 = ~0.67 ms (CPU
JavaMesher: 0.91-1.09 ms) — the GPU path now beats the CPU mesher per worker
even before parallelism, because the 8 workers no longer serialize behind
the compute thread. Compute-thread wall remains ~1.25 ms/section (~800
sections/s GPU throughput, latency-bound); that is now parallel capacity
rather than blocked workers. Next: direct terrain-arena output (removes the
readback entirely) and larger in-flight batching.

### Direct terrain-arena output — design investigation (2026-12-05, not yet implemented)

Goal: remove the GPU→CPU→GPU round trip. Today the compute thread reads
mesh output back to the CPU only for upload to push it straight back into
the terrain arena with queueWriteBuffer. The bytes are never needed on the
CPU for opaque layers.

Facts from TerrainPipeline that shape the design:

- The arena is per-page GPU buffers with a CPU free-range allocator, keyed
  by glBuffer id. `upload` allocates exact bytes then queueWriteBuffer;
  `release` frees the range. All of this is client-thread state.
- The batch slots' dense output buffers are scratch reused by later
  batches, so a device-local copy out of them must be encoded before the
  slot is reused — injection time (a frame later) is far too late.
- The compute thread already reads back the tiny counts header before the
  byte readback, so it knows exact per-layer sizes immediately after the
  mesh pass — without waiting for the byte copy.

Design (staging variant):

1. After the counts readback, the compute thread encodes exact-sized
   dense→staging buffer-to-buffer copies into a per-section device-local
   staging allocation (simple bump/pool allocator owned by the compute
   thread). No CPU byte traffic beyond the count header, which the async
   result already carries.
2. Injection (client thread, counts already in the Result) allocates the
   arena range via TerrainPipeline and encodes one staging→arena copy per
   layer instead of queueWriteBuffer; the staging allocation returns to
   the pool once the copy submits.
3. Layer 3 (translucent) keeps the CPU readback + queueWriteBuffer path:
   RESORT_TRANSPARENCY compiles operate on CPU bytes in the builder
   (setVertexState/sortVertexData), so those bytes must exist host-side
   unless the resort is itself ported to the GPU (possible later — the
   mesher inputs stay resident and the sort is already a shader pass).
   Layers 0-2 never resort, so they are the safe bulk win: most terrain
   bytes are opaque.
4. The injection still writes the CPU builder bytes for layer 3 exactly as
   today; layers 0-2 skip builder materialization entirely (nothing reads
   them — verify: resort touches only translucent, visibility is
   geometry-independent, getByteBuffer consumers are upload-only).

Open questions to settle while implementing:

- Whether wgpu queue write timing vs copy encoding ordering needs the
  copies in the same submit as the mesh pass or a follow-up submit.
- Staging pool sizing/eviction for sections whose upload never arrives
  (aborted compiles) — the pool must expire entries, not just leak.
- Interaction with arena growth: injection-time allocation can trigger
  page growth/rebind — same as today, but confirm no assumption that
  uploads only happen at vanilla upload time is violated by the earlier
  GPU-side write.

Estimated win: removes the largest remaining per-section cost in the
compute thread (the byte readback round trip) and the client-thread
upload write. After this, remaining costs are input packing (~0.45 ms)
and the latency-bound multi-pass dispatch structure itself.

### Direct arena output implemented (2026-12-05, verified live)

The staging variant above is implemented behind use+async:

- The output-copy encoder additionally copies each opaque layer (0-2) into
  its own per-section device-local staging buffer — per-layer because
  uploads are independently cancellable and consumption is single-owner.
  Layer 3 keeps the full CPU path (the translucent resort reads builder
  bytes host-side).
- Async injection registers opaque-layer copies per glBuffer (obtained
  from renderChunk.getVertexBufferByLayer) instead of materializing
  builder bytes. Vanilla always reaches bufferData even for empty
  builders, so JavaTerrain.uploaded consumes the registration right there
  as a buffer-to-buffer arena copy (TerrainPipeline.uploadGpu, one-off
  encoder submit per layer). Staging releases are reference-exact:
  consumed at upload, released in sync/validation paths and on
  aborted-compile builder cleanup.
- Dispatch-time ineligibility (resident-store facts the shader cannot
  reproduce) can surface only at batch time, where async has no worker to
  fall back to. Injection now marks the section CPU-only permanently and
  schedules a recompile instead of throwing into the upload pipeline.

Verified live in the modded test world: 2621/2624 sections dispatchable,
zero injection failures, terrain renders correctly through the GPU-direct
path. Worker cost per compile: resolve 0.224 + pack 0.471 + dispatch 0.005
+ write 0.000 ms — the write stage is now free for opaque layers. The CPU
readback of the bytes themselves still happens (validation, layer 3 and
the resort contract); removing it for layers 0-2 is the remaining
follow-up, after which the compute thread drops the megabyte round trip
entirely for opaque-only sections.

### Remaining gaps before production-quality GPU meshing

- The capture is now fully covered, but it is still only one modded test
  world. Formats wider than the harness's 28-byte-per-vertex table
  record (112 bytes per four-vertex quad), UINT/INT element types, quad
  subclasses/pipe() overrides, unaudited mod models with
  position/random-dependent getQuads behaviour, exotic culling
  implementations, modded biome colour overrides, and non-vanilla biome
  property tables must remain conservative ineligibility/CPU-fallback gates.
  Production tint for grass/foliage/water is host-resolved (see above);
  custom `IBlockColor` handlers remain ineligible until per-cell host
  evaluation of `BlockColors.colorMultiplier` is added.
- Performance needs, in order: GPU-resident section state/light (removes the
  ~1 ms per-compile input pack), direct terrain-arena output (removes readback
  and `BufferBuilder`), then asynchronous batching. Only then measure against
  JavaMesher and broaden coverage (host-evaluated hook results, then an opt-in
  declarative mod geometry API).
- mesh_replay.rs is intentionally a correctness oracle, not the production
  architecture. Do not optimize it at the expense of transparent exactness.

## Replay progress log

- Initial CPU replay: 140/256 byte-exact.
- Weighted-model variants and position-random selection: positions/UVs exact.
- Signedness fix in generic light weights: 141 -> 216/256.
- Fluid port plus camera-aware translucent sorting: 218 -> 237/256.
- Float-cast order in fluid slope angle: 237 -> 241/256.
- Liquid lightmap max-vs-above and water overlay UVs: 241 -> 249/256.
- Bounding-box culling and observed vanilla overrides: 249 -> 251/256.
- MSC3 per-layer quad capture + raw combined light capture: 251 -> 255/256.
- Meshed-state lightValue at flat-lighting neighbor positions: **255 -> 256/256**.
- First WGSL slice (smooth-AO full-cube ITEM quads): GPU byte-exact on eligible cells.
- GPU flat lighting, bbox culling, weighted variants: **250533/250533 cells, 816852/816852 vertices exact**.
- GPU fluid port with host-exact slope/height LUTs: **255551/255551 cells, 855428/855428 vertices exact**.
- GPU xz/xyz block offsets: **256509/256509 cells, 870756/870756 vertices exact, 0 mismatches**.
- GPU translucent compaction/sorting: **256/256 sections byte-exact against golden layer 3, 0 overflows**.
- GPU computed biome/colorizer tints: **semantic tint audit 45317/45317 exact**.
- GPU generic baked-quad formats + BuildCraft pipe models: **coverage 54557/54557 output-producing cells; direct golden layers 0-2 exact in 256/256 sections; full replay 256515/256515 cells and 871236/871236 vertices exact, plus 256/256 sorted translucent sections**.
- GPU deterministic dense compaction: **opaque/cutout golden layers exact in 256/256 sections directly from GPU-compacted streams, 0 overflows**.
- Host-resolved biome tint + double_plant `pos.down()` rule: live mismatches **18 -> 1**.
- Exact GPU arithmetic (`nf`/`jdiv`/`jsqrt`/`unorm8`): live validation **0 mismatches**; fresh frozen capture (`build/meshdump-frozen`) **287888/287888 cells, 558920/558920 vertices exact, 256/256 sorted sections**. The 2 golden-layer section mismatches contain correctly gated BuildCraft pipe/frame cells.
