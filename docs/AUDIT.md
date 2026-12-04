# Performance and robustness audit

Scope: the Java capture layer (`src/main/java/com/rustvulkan`) and the Rust renderer (`native/src`).
No code was changed by this audit. "Measured" figures come from the `perf` lines in the game console log;
everything else is from reading the code and has not been profiled.

## Measured A/B (same dev-rig scene, F3 fps from the game)

`logFps=true` in `rustvulkan-dev.properties` logs game fps plus client-thread ms/frame spent in the capture hooks
(`CaptureTimer`); `sceneB=true` opens F3 and the creative inventory 35 s after join.

| Run | Idle scene (rain, pigs) | F3 + creative inventory |
|---|---|---|
| Renderer disabled (vanilla baseline) | ~585 fps | ~420 fps |
| Capture on, paced presents | ~108 fps | ~41 fps |
| Capture on, free-running presents (`uncapped`) | ~108 fps (99-119) | not run |

- The capture hooks, not the Rust window, are what limits the game. In the inventory scene the hooks cost about
  18 ms of a 24 ms frame: GUI capture ~12.3 ms (~1,230 calls/frame, ~10 us each) and entity capture ~6 ms
  (~345 calls/frame, ~17 us each). In the idle scene entity capture alone is ~6 ms of a ~9 ms frame.
- Free-running Rust presents cost the game at most ~10% (within run-to-run noise); pacing saves Rust CPU/GPU but
  does not raise game fps much.
- So Tier 3 (GL state queries in the capture hooks, items 16-19) is the main lever for game fps.

### Why capture costs what it costs, and what cancelling vanilla work would save

`glBench=true` in the dev properties times the queries the hooks rely on (ns per call, after JIT warm-up):
`glIsEnabled` ~490, `glGetInteger` ~510, `glGetFloatv(matrix)` ~500, `glGetTexEnvi` ~520, `glActiveTexture` ~8
(deferred, not a query). About 0.5 us per query matches the measured hook cost: a GUI draw probes ~20 values
(~10 us) and an entity call makes ~34 queries (~17 us). The queries are essentially all of the capture cost, so
capture can reach ~0 by never asking GL: track state in Java (shadow state with a verify mode).

The `terrain` token in `rustvulkan-vanilla-off.txt` cancels vanilla's chunk draw and chunk upload
(`RenderGlobalMixin`). With the renderer disabled, so this is vanilla minus terrain:

| Scene | Vanilla | Vanilla, terrain cancelled | Saved |
|---|---|---|---|
| Idle (872 visible sections) | ~585 fps (1.71 ms) | ~850 fps (1.18 ms) | ~0.53 ms/frame |
| F3 + creative inventory | ~430 fps | ~550 fps | ~0.5 ms/frame |

The implementation plan for zero-cost capture is in `docs/PLAN-GL-SHADOW.md`.

So parity with vanilla needs capture to cost ~0 (shadow state). Beating vanilla needs vanilla's GL work cancelled
for what Rust owns (terrain first), which only makes sense once the Rust window is the display.

Not audited in depth: `sky.rs`, `post.rs`, `occlusion.rs`, `terrain_batch.rs`, `atlas.rs`, `models.rs`.
Already good: the camera seqlock (zero FFI calls), the Java dedup caches, arena batching for opaque terrain,
entity preparation reuse, the sky frame cache, and palette-based section transfer.

## Tier 1: large wins, low effort

1. **Present only when there is new data.** *(Done: `Pace` in `renderer.rs`; `uncapped` debug flag restores
   free-running. Item 2's per-loop file read is gone with it.)* The Rust window redraws about 13x more often than the game renders.
   Measured: ~1,580 presents/s against ~123 entity frames/s, with `fresh/reused` presentations of 1254/14400, so
   about 92% of presents redraw an identical frame. Each redundant frame costs ~0.3 ms of encoding, ~0.2 ms of GPU
   time, and the weather rebuild. Fix: redraw only when the camera sequence or a feed record changes, and keep an
   `uncapped` debug flag for benchmarking. See `renderer.rs` `about_to_wait` (lines 948-962).
2. **`debug_enabled()` does an env lookup and a file read on every call.** `about_to_wait` calls it once per
   event-loop iteration (~1,600/s); that call was added with the ring work. Estimated cost is a few percent of a
   core. Fix: cache the flags once per second, like `acquire()` already does. `renderer.rs` lines 2172-2176.
3. **Weather quads are rebuilt and uploaded on every present** (a Java `Random` port plus f64 matrix math per
   column). They depend only on the captured snapshot, so cache them by snapshot sequence. `weather.rs` 410-432.
4. **The log has no rate limit or size cap.** This caused the 6M-line, 154 MB log. `FileLogger` calls `eprint!`
   and writes the file for every record. Fix: allow N identical messages per second, then log "(x suppressed)",
   plus a hard file-size cap. `lib.rs` 250-260.
5. **Cargo release profile:** add `codegen-units = 1`. Keep `panic = "unwind"` because the FFI uses
   `catch_unwind`. `native/Cargo.toml`.
6. **Replace SipHash with `rustc-hash`** at the 62 `HashMap`/`HashSet` sites. Keys are mostly `IVec3` or small
   integers. It matters most in the mesher and in per-frame `meshes[pos]` lookups.
7. **Avoid per-frame and per-upload clones:**
   - `self.visibility.opaque.clone()` every frame (`renderer.rs` 1815).
   - `upload()` clones the whole vertex `Vec` into `Pending` (`renderer.rs` 1647-1652); take the mesh by value.
   - `entities.prepare` allocates a `Vec<u8>` per call just to list topologies (`entities.rs` 534-536).

## Tier 2: meshing and world sync

8. **`light_matrix` and `id_at` do 27+ hash lookups per lit block**, plus `flat_lights` for unlit ones. Build one
   padded 18x18x18 snapshot of ids and light per `mesh()` call and index arrays instead. This is the biggest
   meshing cost. `world.rs` 748-775.
9. **`section_tints` recomputes 256 columns x 9 biome samples for every section**, but the result depends only on
   the chunk column. Cache it per column (up to 16x less work). `world.rs` 717-731.
10. **Fluid meshing allocates and hashes strings per fluid cell** (`still_name.replace(...)` plus three atlas name
    lookups). Cache the sprites per state id. `world.rs` 909-916.
11. **Decode packed section storage once** into a flat array instead of calling `Blocks::get` per cell.
12. **Meshing runs on the render thread**, which is where the load stutter comes from (world-prep max 23 ms).
    Share sections as `Arc` and mesh on a small worker pool.
13. **`remesh()` collects and sorts every dirty section every frame** (`renderer.rs` 1204-1205). Use
    `select_nth_unstable` or a heap, and reorder only when the set or camera changes. Java's `queueDirtySections`
    has the same pattern (`WorldFeed.java` 355-370).
14. **Block updates are not coalesced.** `/fill` produces one `SET_BLOCK` per block plus six neighbour lookups.
    Past about 64 updates in one section per tick, mark the section dirty and send it once.
    `WorldFeed.java` 676-693.
15. **Translucent sections use one buffer pair per section**, while opaque sections use the arena. Moving
    translucent into the arena removes many small allocations.

## Tier 3: Java GL queries (main client-thread cost)

16. **~17 GL queries per entity call and ~20 to ~70 per GUI draw** (counted from the code; real cost is estimated,
    so confirm with JFR first).
    - Entity path: `EntityCapture.java` 837-889, `EntityDrawState.java` 38-76.
    - GUI path: `GuiCapture.java` 564-619 (probe) and 1327-1415 (`writeDraw`).

    Fix: a shadow state.
    - Read vanilla `GlStateManager`'s tracked fields (blend, depth, alpha, cull, lighting, colour mask, active
      unit, bound texture, current colour).
    - Track matrices with the existing `CameraTransform` and `GlProxy` hooks.
    - Add a debug mode that periodically compares the shadow state against real `glGet` calls to catch drift.
17. **Per-call allocations in the GUI path:** `BufferUtils.createByteBuffer(4)` (a direct buffer) per clear
    (`GuiCapture.java` 1274); `new Binding[3]`, `new float[3][4]` and `new int[4]` per draw; the constant arrays at
    lines 1457-1462 should be `static final`.
18. **`EntityTextures.captureUnit` boxes ints** (`HashSet<Integer>`/`HashMap<Integer,...>` for `SENT`, `VERSIONS`,
    `FRAME_HANDLES`) on the per-draw path. fastutil is already on the classpath; use its primitive collections.
    `EntityTextures.java` 81-122.
19. **`TerrainSamplingCapture` makes ~10 GL queries per layer every frame** (~40 per frame). The `glTexParameter*`
    hook already exists, so re-query only when the atlas parameters were touched.
    `TerrainSamplingCapture.java` 42-105.

## Tier 4: robustness and correctness

20. **Live `decode_record` ignores trailing payload bytes.** An under-read like the tag-41 bug would now pass
    silently instead of desyncing. The jar and dll ship together, so treat trailing bytes on a known tag as
    `invalid` and rely on new tag numbers for forward compatibility. `protocol.rs` 227-232.
21. **Extend the Java bridge check to emit one record of every tag**, and have Rust assert each decode consumes
    exactly its length. Generate tag constants and sizes from a single schema; hand-synced wire formats caused both
    bugs found this week.
22. **The ring is single-producer, but nothing enforces it.** Add a cheap debug assertion that
    `FeedBuffer.begin` runs on the client thread.
23. **A ring-full drop forces a full world resend.** Keeping the staged bytes and retrying on the next flush would
    be cheaper. Low priority: it only happens if Rust stalls for over a second.
24. **Pacing:** the unconditional `request_redraw` loop and `AutoNoVsync` will need proper pacing once Rust is
    authoritative for the game window.

## Suggested order

Items 1-7 first (about an hour). Then profile the client thread with JFR to decide whether the shadow state in
item 16 is worth the risk. Meshing items 8-12 are next, since they dominate world-load stutter.
