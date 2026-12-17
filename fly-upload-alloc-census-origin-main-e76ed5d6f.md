# Fly/upload per-frame allocation census — origin/main `e76ed5d6f`

Repo: `~/workspace/facet`
Commit confirmed: `e76ed5d6f Merge pull request #1917 from souta-lab/fix/1822-executor-ledger-mirrors`
(Working tree was on older local branch `fb126436a`; I detached to the requested `origin/main` `e76ed5d6f` before reading line numbers.)

Scope: the Fly/upload frame path — `pack/` capture/execution/snapshot, terrain snapshot capture, and upload flush/batching helpers under `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/`.
Patterns searched: `new float/int/byte/long/boolean/double[]`, `new String[]`, `new Matrix4f`, `new Vector*`, `.clone()`, `Arrays.copyOf`, `new ArrayList`, `new HashMap/LinkedHashMap/HashSet/LinkedHashSet`, boxing (`Long.valueOf`, `Integer.valueOf`, `merge` with primitive longs), and string building (`timingLabel`, `StringBuilder`, `String.format`) on methods reached once per frame or from a once-per-frame method.

Already-fixed item verified and **not reported** below:
- `PackFrameExecutor.captureTerrainSnapshot` now calls `computePackMainViewProj(..., packViewProjScratch, packViewProjArr)` at `PackFrameExecutor.java:1621-1623`; the shared scratch fields are declared at `:584-585` and `computePackMainViewProj` at `:598-604` allocates nothing. The old per-frame `new Matrix4f` + `new float[16]` (fixed via #1918/#1822) is gone.

---

## Confirmed leads

### 1. `TerrainSectionStore.captureSlotTableSnapshot()` — 8 defensive array clones per frame

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java`
Method: `public synchronized SlotTableSnapshot captureSlotTableSnapshot()` (`:1619-1646`)

| Line | Allocation expression | Escape analysis |
|---|---|---|
| `:1623` | `SectionDesc[] descsCopy = Arrays.copyOf(slotDescs, hw);` | Escapes: stored in `SlotTableSnapshot.descs` (`:1635`), returned to `PackTerrainSnapshot.slotTable` (`PackTerrainSnapshot.java:139-143`), then carried in `PackWorkerPacket.terrainSnapshot` (`ShaderPackRuntime.java:597-599`) and consumed on the pack worker thread. Retained for the worker-frame lifetime. |
| `:1624` | `LayerRange[][] layersCopy = Arrays.copyOf(slotLayers, hw);` | Escapes in `SlotTableSnapshot.layers` (`:1636`); same handoff. Outer array only; nested rows are shared references. |
| `:1625` | `int[][] faceCountsCopy = Arrays.copyOf(slotFaceCounts, hw);` | Escapes in `SlotTableSnapshot.axisFaceCounts` (`:1637`); same handoff. |
| `:1626` | `float[][] centroidsCopy = Arrays.copyOf(slotCentroids, hw);` | Escapes in `SlotTableSnapshot.translucentCentroids` (`:1638`); same handoff. |
| `:1627` | `boolean[] coplanarCopy = Arrays.copyOf(slotCoplanar, hw);` | Escapes in `SlotTableSnapshot.translucentCoplanar` (`:1639`); same handoff. |
| `:1628` | `int[] coordsCopy = Arrays.copyOf(slotCoords, hw * 3);` | Escapes in `SlotTableSnapshot.sectionCoords` (`:1640`); same handoff. |
| `:1629` | `int[] activeCopy = Arrays.copyOf(activeSlots, ac);` | Escapes in `SlotTableSnapshot.activeSlots` (`:1641`); same handoff. |
| `:1630` | `int[] translucentCopy = Arrays.copyOf(translucentSlots, tc);` | Escapes in `SlotTableSnapshot.translucentSlots` (`:1643`); same handoff. |
| `:1631` | `return new SlotTableSnapshot(...)` | Escapes (record carrying all eight copies). |

Why per-frame (caller chain, all on the once-per-frame seated pack finish):
- `forge122/.../EntityRendererMixin.java:111` calls `ShaderPackAccess.onWorldPassEnd()` once per world pass; `ShaderPackAccess.java:801` calls `rt.finishSeatedCapture(ctx, env)`.
- `ShaderPackRuntime.finishSeatedCapture` (`:984`) -> `PACK_WORKER_STAGE1` is true by default (`:66-67`: `!DebugProps.bool("facet.vulkan.disablePackWorker")`) -> `tryPipelinedFinish` called at `:1030-1031`.
- `tryPipelinedFinish` calls `executor.captureTerrainSnapshot(env, prePackCmd, ...)` at `:589-590`.
- `PackFrameExecutor.captureTerrainSnapshot` (`:1612-1647`) -> `stage.capturePackSnapshot(...)` at `:1646`.
- `TerrainDrawStage.capturePackSnapshot` (`:525-531`) -> `PackTerrainSnapshot.captureFrom(...)` at `:529`.
- `PackTerrainSnapshot.captureFrom` (`:106-152`) -> `world.store().captureSlotTableSnapshot()` at `:139`.

Note: unlike `TerrainSectionStore.snapshotSlotView()` (`:1553-1582`), which caches an immutable `SlotView` by `slotMutationSeq ^ generation` and is zero-allocation in steady state, `captureSlotTableSnapshot()` has no cache and clones unconditionally on every call.

---

### 2. `VulkanContext.facet$recordPendingUploadBatch(...)` — per-flush long[] arrays (plus prelude barrier arrays)

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java`
Method: `private long[] facet$recordPendingUploadBatch(VkCommandBuffer commandBuffer, boolean framePrelude)` (`:7719-7887`)

| Line | Allocation expression | Escape analysis |
|---|---|---|
| `:7755` | `long[] destinations = new long[pendingCount];` | Does not escape. Local scratch only; consumed by the grouping loops and dead on return. |
| `:7756` | `long[] sources = new long[pendingCount];` | Does not escape. Local scratch; dead on return. |
| `:7777` | `long[] distinctDestinations = new long[pendingCount];` | Does not escape. Local scratch; dead on return. |
| `:7795` | `long[] distinctSources = new long[pendingCount];` | Does not escape. Local scratch; dead on return. |
| `:7886` | `return new long[] {copies, recordedBytes, uploadSlotMask};` | Transient escape: returned to `facet$flushUploads` (`:7617-7620`) or `facet$flushUploadsIntoFrame` (`:7680-7683`), read into three locals and immediately discarded; not retained. |
| `:7730` -> `:7895` | `facet$recordPreludeBarrier2(commandBuffer, stack, facet$preludePreBarrier2())`; `facet$preludePreBarrier2()` returns `new long[] { ... }` (4 elements) | Does not escape. Passed synchronously into `facet$recordPreludeBarrier2` (`:7921`) and not stored. Only on `framePrelude == true`. |
| `:7872` -> `:7910` | `facet$recordPreludeBarrier2(commandBuffer, stack, facet$preludePostBarrier2())`; `facet$preludePostBarrier2()` returns `new long[] { ... }` (4 elements) | Does not escape. Synchronous use only. Only on `framePrelude == true`. |

Why per-frame/per-flush (caller chain):
- `UNIFIED_TRANSFER_PRELUDE` is hard-coded `true` at `VulkanContext.java:728-729`.
- Frame recording opens in `FrameCoordinator.beginFrame(boolean)` (`:1272`); at frame head it calls `this.context.flushUploads()` at `:1422`.
- `VulkanContext.flushUploads()` (`:7566`) -> `facet$flushUploads(true)` (`:7581`). It early-returns when `pendingUploads.isEmpty()` (`:7582`/`:7596`), so these arrays are paid on every frame/flush that actually carries pending uploads (the Fly upload case).
- Prelude path: `facet$flushUploads` sees the open frame buffer at `:7606`, calls `facet$flushUploadsIntoFrame` (`:7608`/`:7679`), which calls `facet$recordPendingUploadBatch(frameBuffer, true)` at `:7680`.
- Standalone fallback: `facet$recordPendingUploadBatch(commandBuffer, false)` at `:7617`; also reached from mid-frame `FrameCoordinator.java:1681` (direct-submit path) and `VulkanBackendAdapter.java:1279` (`settleUploads`/flush path).

---

### 3. `PackRepackCache` probe-key re-materialization

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRepackCache.java`

The reusable `probeKey` itself (`:324`) is zero-allocation on a cache hit (`set`/`setSpan` at `:160-198` only overwrite fields). The allocations happen when the probe result must be materialized into a stored key:

| Line | Method / expression | Why reached per frame / per draw | Escape analysis |
|---|---|---|---|
| `:200-216` | `CacheKey.snapshot()`: if `spanBacked`, `:206 byte[] owned = new byte[byteLength];` + `MemoryUtil.memByteBuffer(...).get(owned)`; `:211 return new CacheKey(owned, ...)`; else `:214 return new CacheKey(sourceBytes, ...)` | Called from lookup/insert paths below. | Returns a newly allocated key; the byte copy (when span-backed) and key escape into whichever map receives them. |
| `:420` | `lookupProbe(byte[]...)` persistent-hit branch: `intraFrame.put(probeKey.snapshot(), entry.hit);` | Per draw whose persistent cache entry hits (`:417-421`). For the heap-array form this allocates a fresh `CacheKey` per hit. | Escapes into `intraFrame` map; retained until next `beginFrame()` clear (`:368-382`, `:370`). |
| `:454` | `lookupProbe(MemorySegment...)` persistent-hit branch: `intraFrame.put(probeKey.snapshot(), entry.hit);` | Per draw whose persistent entry hits (`:450-456`). Production exclusive capture arms the ring in `FrameCoordinator.beginCapture` (`:777-783`), so Lane 2 inputs are span-backed by default; `probeKey.setSpan` sets `spanBacked = true`, so each persistent hit pays `new byte[byteLength]` + copy (`:206-210`) **and** `new CacheKey` (`:211`). | Same: `owned` and key escape into `intraFrame`, retained until frame reset. |
| `:428-430` | `materializeProbeKey()` -> `probeKey.snapshot()` | Called on every cache miss from `PackLane2Windows.tryDraw` `:1415` after `lookupProbe` returns null (`:1409-1413`). For span-backed inputs this allocates `byte[] owned` (`:206`) + `CacheKey` (`:211`); heap inputs allocate `CacheKey` (`:214`). | Escapes: assigned to `cacheKey` in `tryDraw`, then either stored in `intraFrame` via `recordIntraFrame` (`:1484` or `:1510`) or passed to `storePersistentIfAdmitted` (`:1475`/`:1504`). If admitted, `storePersistent` calls `copyForPersistence` (`:521`/`:532`) and stores the owned key in the persistent `LinkedHashMap` (`:534`/`:562`); if not admitted, the materialized key is retained in `intraFrame` until frame end. |
| `:220` | `copyForPersistence()`: `Arrays.copyOf(sourceBytes, sourceBytes.length)` | Persistent admission (`storePersistentIfAdmitted` -> `storePersistent`) after the two-hit admission filter (`:495-500`), not every draw. | Escapes into persistent key stored in `persistent` map; retained until eviction/close. |
| `:223-225` | `constColor/constTex/constLightmap != null ? Arrays.copyOf(..., length) : null` | Same persistent admission path. | Escapes in owned key in `persistent`. |
| `:226` | `List.copyOf(attributes)` | Same persistent admission path. | Escapes in owned key in `persistent`. |

Why per-frame (caller chain):
- `PackFrameExecutor.executeFrame` (`:1703`, once per frame on worker/client) drives `runShadowStage`/`runGBufferStage`/`runHandStage` -> `PackLane2Windows.drawShadow(...)` / `drawMain...` -> `emit(...)` (`:1267-1306`) -> `tryDraw(...)` (`:1341-1578`) per captured Lane 2 input.
- `PackLane2Windows.tryDraw` calls `cache.lookupProbe(...)` at `:1409-1413`; on miss calls `cache.materializeProbeKey()` at `:1415`, then `storePersistentIfAdmitted` (`:1475`/`:1504`) and/or `recordIntraFrame` (`:1484`/`:1510`).
- Per-frame reset: `PackFrameExecutor.beginWindowFrame` (`:6400-6409`) calls `repackCache.beginFrame()` at `:6408`, which clears `intraFrame` at `PackRepackCache.java:370`.

Important nuance: an **intra-frame cache hit** (`:411-415`, `:445-449`) allocates nothing. The cost is on persistent hits (`:420`, `:454`) and misses (`:1415` -> `snapshot()`).

---

## Additional per-frame allocations found on the same paths

### A. Pack capture / snapshot / worker-packet path

#### A1. `ShaderFrameState.deepCopy()` — full JOML Matrix/Vector construction per worker packet

File: `facet-vulkan/src/main/java/org/soutalab/facet/shader/uniforms/ShaderFrameState.java`
Method: `public ShaderFrameState deepCopy()` (`:390-447`)

- `:391` `ShaderFrameState c = new ShaderFrameState();` runs the field initializers below on every call:
  - `:227` `new Vector3d(0.0, 64.0, 0.0)`
  - `:228` `new Vector3d(0.0, 64.0, 0.0)`
  - `:229` `new Vector3f(0.47f, 0.65f, 1.0f)`
  - `:230` `new Vector3f(0.75f, 0.85f, 1.0f)`
  - `:260` `new Vector4f(1.0f, 1.0f, 1.0f, 1.0f)`
  - `:272-281` ten `new Matrix4f().identity()` (`gbufferModelView`, `gbufferModelViewInverse`, `gbufferPreviousModelView`, `gbufferProjection`, `gbufferProjectionInverse`, `gbufferPreviousProjection`, `shadowModelView`, `shadowModelViewInverse`, `shadowProjection`, `shadowProjectionInverse`)
  - `:283-286` four `new Vector3f(...)`
  - `:297` `new Vector4f(...)`
  - `:309-310` `new java.util.LinkedHashMap<>()`
  - `:320-323` four `new Vector4f()`
  - `:332` `new Vector4f(...)`
  - `:373` `new Vector3f(...)`
- `:428` `c.biomeIdsByDefine.putAll(biomeIdsByDefine)` (may allocate table growth).
- Why per-frame: `ShaderPackRuntime.tryPipelinedFinish` (`:532`) is called from `finishSeatedCapture` at `:1030-1031` (worker stage1 default on, `:66-67`); at `:599` it calls `compiledPack.frameState().deepCopy()`.
- Escape: stored in `PackWorkerPacket.frameState` (`PackWorkerPacket.java:36,65`) passed to `new PackWorkerPacket(...)` at `ShaderPackRuntime.java:597-599`, submitted to `PackRenderWorker.submit` at `:601`; escapes main thread and is retained by the packet/ticket until the worker frame completes.

#### A2. `PackTerrainSnapshot.captureFrom(...)` and constructor — per-frame view records and shadow block-entity list

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/PackTerrainSnapshot.java`

| Line | Method / expression | Why per-frame | Escape analysis |
|---|---|---|---|
| `:124` | `new ViewSnapshot(mp, mf, 0.0f, world.mainFrameId())` | `captureFrom` called once per frame via `PackFrameExecutor.captureTerrainSnapshot` -> `TerrainDrawStage.capturePackSnapshot` (`:529`) -> `PackTerrainSnapshot.captureFrom`. | Stored in `PackTerrainSnapshot.mainView`; escapes in worker packet snapshot. |
| `:129` | `new ViewSnapshot(sp, sf, world.shadowDistance(), world.shadowFrameId())` | Same call, when shadow pose/frustum non-null. | Stored in `shadowView`; escapes in snapshot. |
| `:133` | `List<ShadowBlockEntitySnapshot> list = new ArrayList<>();` | Same call when `gatherShadowBlockEntities && sp != null && sf != null` (shadow rebuild frames). | Returned via `gathered` into snapshot constructor; original list is copied at `:87`, then discarded after constructor (transient). |
| `:135` | `new ShadowBlockEntitySnapshot(...)` per block entity | Same gather loop. | Elements stored in snapshot's unmodifiable list; escape to worker thread. |
| `:140` | `return new PackTerrainSnapshot(...)` | Same call. | Escapes into `PackWorkerPacket.terrainSnapshot`. |
| `:87` | `Collections.unmodifiableList(new ArrayList<>(shadowBlockEntities))` | Constructor called at `:140`; only when list non-empty. This is a **second** list allocation/copy after `:133`. | Escapes as snapshot field `shadowBlockEntities`; retained on worker side. |

#### A3. `SnapshotPackTerrainDriver` field initializers — per worker-frame driver

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/SnapshotPackTerrainDriver.java`

- `:38` `private final double[] shadowPlaneSweepScratch = new double[24];`
- `:39` `private int[] packedScratch = new int[256];`
- Why per-frame: `PackRenderWorker.VulkanPrimaryBatchBackend.recordFrame` constructs `new SnapshotPackTerrainDriver(...)` at `PackRenderWorker.java:367-370` for every worker packet with a terrain snapshot (once per worker frame).
- Escape: the arrays are fields of the driver; the driver is installed on the executor via `setActiveTerrainDriverOverride` (`PackRenderWorker.java:379`), consumed synchronously during `executeFrame`, and detached at `:389`. They do not outlive the frame, but are freshly allocated each frame. (`:271` `Arrays.copyOf(packedScratch, ...)` is growth-only, not every frame.)

#### A4. `PackRenderWorker.VulkanPrimaryBatchBackend.recordFrame` / `submit` — per-frame worker-wrapper allocations

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackRenderWorker.java`

| Line | Method / expression | Why per-frame | Escape analysis |
|---|---|---|---|
| `:350` | `int[] nextSegment = { 1 };` | `recordFrame` runs once per worker packet (`:345-397`), one packet per frame from `ShaderPackRuntime.tryPipelinedFinish:601`. | Local, consumed by splice lambda `:355-365` within frame; does not outlive `recordFrame`. |
| `:351` | `PackCommandBatch.Builder batchBuilder = new PackCommandBatch.Builder(packet.frameId, slot);` | Same call. | Builder captured by splice lambda; at end `batchBuilder.build()` at `:396`; builder itself local. |
| `:352` | `VkCommandBuffer[] activeCmd = { segments[0] };` | Same call. | Local/splice lambda; no cross-frame escape. |
| `:355-365` | lambda `(currentCmd, cachedPrimary) -> { ... }` capturing `nextSegment`, `batchBuilder`, `segments`, `activeCmd` | Same call. | Stored on executor as active splice target in `:376`, cleared at `:386` after `executeFrame`; synchronous within frame. |
| `:368` | `new SnapshotPackTerrainDriver(...)` | Same call when `packet.terrainSnapshot != null`. | See A3; retained only for the frame's executeFrame. |
| `:394` | `new PackFrameBracket.RecordingOutcome(...)` | Same call (returned by recordFrame). | Escapes via `Ticket.complete` (`:80-81`) to main thread join; consumed by `PackFrameBracket.commitOutcome` / `ShaderPackRuntime.tryPipelinedFinish`. |
| `:396` + `PackCommandBatch.java:52` | `batchBuilder.build()` -> `new PackCommandBatch(...)`; constructor `Collections.unmodifiableList(new ArrayList<>(primaryBuffers))` | Same call. | Escapes in RecordingOutcome to main thread `sink.submitExternalBatch`; retained until submitted. |
| `PackCommandBatch.java:94` | `Builder` field `new ArrayList<>(4)` | Constructed once per `recordFrame` at `PackRenderWorker.java:351`. | Owned by builder; copied into `PackCommandBatch` at build, then transient until method return. |
| `PackRenderWorker.java:148` + `:64-66` | `Ticket ticket = new Ticket(packet)`; `Ticket` constructors create two `new AtomicReference<>()` (`:64-65`, `:66`) | `submit` called once per frame packet at `ShaderPackRuntime.tryPipelinedFinish:601`. | Ticket escapes to `ShaderPackRuntime.pendingPackTicket` (`:633`) and its ring; retained until `drainPendingPackFrame`/`await` over one frame. |

#### A5. Other worker-packet per-frame objects (non-array but same capture path)

- `PackFrameEnvironmentSnapshot.copyOf(env)` (`PackFrameEnvironmentSnapshot.java:64-82`) allocates `new PackFrameEnvironmentSnapshot(...)` at `:69`; stored in `PackWorkerPacket.environment` (`ShaderPackRuntime.java:598`, `PackFrameBracket.PreparedSeat` `:557`) and escapes to worker.
- `PackFrameBracket.PreparedSeat` (`ShaderPackRuntime.java:557`), `PackWorkerPacket` (`:597`), `PackDepthSeedSnapshot.captureCurrent()` (`:538`, returns `NONE` singleton normally; allocates a record at `PackDepthSeedSnapshot.java:43-47` only when held Lane 3 entries exist), and `PackRenderWorker.Ticket` above are per-frame objects on the same path. Listing separately from the named array/collection patterns for completeness.

---

### B. Pack execute / record path (called from `executeFrame`)

#### B1. `PackFrameExecutor.readBackTimings` / `mergeStageTiming` / `timingLabel` — boxing, per-span string building, and per-frame String[]

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java`

| Line | Method / expression | Why per-frame | Escape analysis |
|---|---|---|---|
| `:7026` | `mergeStageTiming`: `sums.merge(label, delta, Long::sum);` | `readBackTimings(slot)` called once per frame from `executeFrame` at `:1871`; `mergeStageTiming` called per harvested span at `:7099`. Autoboxes primitive `delta` into `Long` per span per frame. | Boxed values are placed in reused `timingSumsScratch` (`:524`) and copied into `stageTimingsNanos` (`:7149`); retained in the executor map until replaced/removed. |
| `:7098` (+ `:6983-6995`) | `String spanLabel = spanPasses[i] != null ? timingLabel(spanPasses[i]) : spanNames[i];`; `timingLabel` returns `COMPOSITE_TIMING_PREFIX + pass.name()` (`:6986`), `DEFERRED_TIMING_PREFIX + pass.name()` (`:6989`), `GBUFFERS_TIMING_PREFIX + pass.name()` (`:6992`) | Resolved once per harvested composite/deferred/gbuffers span per frame at `:7098`. Despite the C8 comment (avoids eager concat at record time), this still creates a new String per such span per frame at readback. | Offered to `mergeStageTiming(sums, ...)`; `timingSumsScratch` then copied into `stageTimingsNanos` at `:7149`. On first insertion the String becomes a retained key; on equal-key replacement it may be transient garbage but is still allocated. |
| `:7128` | `sums.put("shadow", 0L);` | Per frame when pack has shadow pass and shadow was reused (no shadow span harvested). | Autoboxes `0L` (typically `Long` cache, implementation-dependent) and stores in `timingSumsScratch`/`stageTimingsNanos`. |
| `:7139` | `for (String stage : new String[] {"deferred", "composite", "final"})` | Executed once per harvested frame in `readBackTimings`. | Local array; loop only, does not escape. |
| `:7149` | `stageTimingsNanos.putAll(sums);` | Once per harvested frame. | Retains the newly boxed `Long` values (and any new String keys) in `stageTimingsNanos`. |

#### B2. `PackGpuVertexRepack.prepareAndDispatch` / `classifyDraw` / `CrossFrameCache.commitGeneration`

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java`

Called once per frame from `PackFrameExecutor.executeFrame` at `:1967` (`ensureGpuVertexRepack().prepareAndDispatch(...)`), then scans every eligible Lane 2 input.

| Line | Method / expression | Why per-frame | Escape analysis |
|---|---|---|---|
| `:853` | `PreparedDraw prepared = new PreparedDraw(outBufHandle, dstOffset, pj.expanded);` | Per genuine miss job in `prepareAndDispatch` (`:764-788` classify, `:832-857` job emission). | Stored in `frameDedup` (`:855`) and `preparedMain`/`preparedShadow` (`:856`); handed out by `lookup` (`:721-723`) to `PackLane2Windows.tryDraw` `:1396`; retained until next `beginFrame()` clears maps (`:708-710`). Also copied into `CrossFrameCache` retained entries. |
| `:385` | `Map<DedupKey, RetainedEntry> next = new HashMap<>(frameEntries.size() * 2);` in `commitGeneration` | Called each frame from `prepareAndDispatch` at `:799` or `:864` when frame entries exist and generations changed. | Assigned to `CrossFrameCache.retained` at `:409`; escapes across frames until next commit/invalidate. |
| `:402` | `next.put(ownedKey, new RetainedEntry(ownedKey, e.getValue()));` | Per retained entry during commitGeneration when changed. | Escapes into `CrossFrameCache.retained` map (long-lived). |
| `:398` -> `:300` or `:302`, `:309-313` | `rawKey.copyForRetention()` -> `ownedBytes = this.bytes.clone()` (`:300`) or `new byte[this.byteLength]` (`:302`); `new DedupKey(...)` (`:309`); `List.copyOf(attributes)` (`:310`); `constColor/constTex/constLightmap.clone()` (`:311-313`, `:314` returns new key) | Per newly retained cross-frame key when the key was not already owned and no existing retained entry matched. | Escapes into `CrossFrameCache.retained` (owned key retained across frames). |
| `:1061-1065` (+ `:203-212`) | `pj.key = ringBacked ? DedupKey.spanKey(...) : new DedupKey(...)`; `DedupKey.spanKey` allocates `new DedupKey()` at `:208` | In `classifyDraw` per genuine miss draw (the reusable `dedupProbe` at `:505`/`:1001` is zero-alloc on hits/dedup paths). | Stored in `pendingByKey` (`:1073`), then `frameDedup` (`:855`) / `CrossFrameCache.retained` if committed (`:398-409`); escapes at least until frame end, possibly across frames. |

#### B3. `PackAttachments` per-pass target-list copies and `PackFrameExecutor.executeFrame` `List.of`

These are per pass inside the once-per-frame `executeFrame`, not once-per-frame total; included because they are on the same pack execute/record path and are `new ArrayList` / collection allocations.

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java`

| Line | Method / expression | Why per-frame / frequency | Escape analysis |
|---|---|---|---|
| `:1539` | `activeTargets(...)`: `List<...> colors = new ArrayList<>();` | Called per pass from `PackFrameExecutor`: `runShadowStage` `:2592`/`:2705`, `runGBufferStage` `:2964`, `runHandStage` `:3106`/`:3117`, `runFullscreenPass` `:4385`, half-res `:4710`. Several times per frame. | Returned inside `ActiveRenderTargets`; consumed synchronously by rendering scope in the same pass; not retained by `PackAttachments`. |
| `:1551`, `:1572` | `new ActiveRenderTargets.RenderTargetView(...)` | Same `activeTargets` builds, per color/depth attachment per pass. | Escapes into returned `ActiveRenderTargets`; consumed synchronously in pass, then garbage. |
| `:1595` | `return new ActiveRenderTargets(colors, depth, width, height);` | Same call. | Returned to `PackFrameExecutor` caller; synchronous per pass; not retained across passes. |
| `:1803`, `:1807`, `:1814`, `:1817` | `deriveLoadVariant(...)`: `new ArrayList<>(count)`, `new RenderTargetView(...)`, `new RenderTargetView(...)` for depth, `new ActiveRenderTargets(...)` | Called from `runShadowStage` `:2600` per shadow stage. | Escapes into local `load`/`clear`; consumed synchronously in shadow stage; not retained. |
| `:1757`, `:1766`, `:1774` | `discardUnusedColorAttachments(...)`: `new ArrayList<>(colorCount)`, `new RenderTargetView(...)`, `new ActiveRenderTargets(...)` | Called from `runShadowStage` `:2602`/`:2604` when `shadowDeadMrtElisionEnabled && !unreadShadowColorTargets.isEmpty()`. | Same: local return consumed synchronously in stage. |
| `:2169` | `copyReadToWrite(...)`: `copyReadToWrites(cmd, sourceName, List.of(destName));` | Called from `executeFrame` `:2194` (DepthCopyPass) and `snapshotShadowDepth` `:2878`, etc., per copy call. | Passed synchronously to `copyReadToWrites`, not retained. `List.of(1)` allocates an immutable List12 per call. |
| `:2183` | `copyReadToWrites(...)`: `List<Target> dests = new ArrayList<>(destNames.size());` | Called from `executeFrame` `:2192` (`List.of("depthtex1","depthtex2")`) and `copyReadToWrite` `:2169`; per depth copy. | Local, consumed within method; dead on return. |
| `:2229` | `copyReadToOwnWrite(...)`: `copyReadsToOwnWrites(cmd, List.of(name));` | Called from `runHandStage` `:3097` when `alternateOutputs.contains("depthtex0")`; per hand stage. | Synchronous into `copyReadsToOwnWrites`; not retained. |
| `:2241` | `copyReadsToOwnWrites(...)`: `List<Target> eligible = new ArrayList<>(names.size());` | Called from `runGBufferStage` `:2951` with `alternateOutputs`; per g-buffer stage when feedback targets exist. | Local, dead on return. |
| `:2073` | `snapshotStaticTerrainShadow(...)`: `List<String> names = new ArrayList<>(shadowOutputTargets.size());` | Called from `runShadowStage` `:2650` and `:2682` per shadow stage on snapshot-eligible frames. | Local, consumed synchronously for image copies; dead on return. |
| `:2127` | `restoreStaticTerrainShadow(...)`: `List<String> names = new ArrayList<>(shadowOutputTargets.size());` | Called from `runShadowDynamicOverlayStage` `:2704` per partial-overlay frame. | Local, dead on return. |

In `PackFrameExecutor.java` itself:
- `:2192` `attachments.copyReadToWrites(cmd, "depthtex0", List.of("depthtex1", "depthtex2"));` — allocates a two-element immutable `List.of(...)` per DepthCopyPass frame when distinct `depthtex2` exists. Consumed synchronously in `copyReadToWrites`; not retained.
- `:2241`/`:2243` `List.of()` empty literals in `runFullscreenPass` final call are the shared empty-list singleton (no allocation); not reported as candidates.

#### B4. `PackFrameExecutor` telemetry conditional allocations (not every frame)

- `maybeLogU2StampSummary` (`:2359-2367`) and `logGraphRegistrationCensus` (`:2423-2453`) call `String.format`/`new StringBuilder` only on the 300-frame cadence or executor construction, not per frame.
- `applyFinalPoison` (`:2464-2493`) allocates `new ArrayList<>()` (`:2466`), `new float[...][]` (`:2467`), `new RenderTargetView` (`:2470`, `:2477`), and `new ActiveRenderTargets` (`:2481`) only when `PackFinalPoison.current().enabled()` (debug probe, default off). Not steady-state per-frame, listed only as conditional.

---

### C. Upload flush / texture batch / frame submit helpers

#### C1. `VulkanContext` texture-prelude boxing and texture slice arrays

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java`

| Line | Method / expression | Why per-frame | Escape analysis |
|---|---|---|---|
| `:1017` | `facet$recordTextureBatchIntoFrame`: `stagingOffset -> this.framePreludeTextureSlices.add(Long.valueOf(stagingOffset))` | Called from `facet$submitTextureBatch` (`:954-965`) when `UNIFIED_TRANSFER_PRELUDE` and frame buffer open; `facet$recordTextureBatchChunked` invokes `sliceSink.accept(resolved.stagingOffset)` at `:1064` once per resolved texture upload. At frame head, `FrameCoordinator.beginFrame` calls `context.facet$flushTextureUploads()` at `:1428`; `VulkanContext.facet$flushTextureUploads` passes `this::facet$submitTextureBatch` to `service.flush` (`:1302`, `:1307`, `:1330`). | Boxes each `stagingOffset` into a `Long` stored in `framePreludeTextureSlices` (`:738`); escapes until drained at frame submit (`:2624-2631`) and cleared. |
| `:982` | `facet$submitTextureBatch`: `long[] slices = new long[batch.size()];` | Coalesced standalone texture-batch path (`!textureDrainActive`, `:976-988`); per submitted texture batch. | Passed to `facet$submitDeferredTexture(commandBuffer, slices)` at `:986` -> `facet$submitDeferredInternal` (`:2548-2550`), stored into `entry.textureStagingSlices` at `:2564`; escapes/retained in `DeferredSubmit` until reclaim (`:2908-2913`). |
| `:2625` | `facet$submitDeferredFrame`: `long[] slices = new long[this.framePreludeTextureSlices.size()];` | Once per frame submit when `!framePreludeTextureSlices.isEmpty()` (`:2624`), draining the boxed offsets from C1 above. | Stored into `entry.textureStagingSlices` at `:2629`; escapes/retained by `DeferredSubmit` until its reclaim (`:2908-2913`). List then cleared (`:2631`). |
| `:2671` | `facet$submitDeferredExternal(VkCommandBuffer, long, long)` scalar path: `waits = new long[] {waitSemaphore};` | Called per frame from `VulkanSwapchain.java:2920` when the present transition was not folded into the frame (fallback present path); scalar fast path avoids caller arrays but builds these internally. | Stored on `DeferredSubmit` (`:2747-2749`); escapes/retained until reclaim clears fields (`:2884-2886`). |
| `:2672` | same method: `stages = new int[] {org.lwjgl.vulkan.VK10.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT};` | Same call, when `waitSemaphore != VK_NULL_HANDLE`. | Same escape into `entry.waitStages`. |
| `:2674` | same method: `long[] signals = signalSemaphore != VK_NULL_HANDLE ? new long[] {signalSemaphore} : null;` | Same call, when `signalSemaphore != VK_NULL_HANDLE` (present path supplies `renderFinished`). | Same escape into `entry.signalSemaphores`. |
| `:3114` | `facet$attachPresentSignalToLastPending`: `last.signalSemaphores = new long[] {signalSemaphore};` | Called per folded direct-present frame from `VulkanSwapchain.java:2893`. | Escapes/retained on the pending `DeferredSubmit` until reclaim clears `signalSemaphores` (`:2886`). |
| `:3116` | same method: `long[] grown = java.util.Arrays.copyOf(last.signalSemaphores, last.signalSemaphores.length + 1);` | Same call when the last pending entry already has signal semaphores (uncommon on the folded-present path but per attach). | Same escape; old array garbage. |

#### C2. `TextureUploadService.flush(...)` — per non-empty texture flush batch

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureUploadService.java`
Method: `public FlushResult flush(long completedValue, BatchSubmitter submitter, DeferralGate gate)` (`:475-540`)

| Line | Allocation expression | Why per-frame / frequency | Escape analysis |
|---|---|---|---|
| `:487` | `java.util.ArrayList<ResolvedUpload> batch = new java.util.ArrayList<ResolvedUpload>();` | One per non-empty batch formed in `facet$flushTextureUploads` (`VulkanContext.java:1302/1307/1330`), which is called at frame head from `FrameCoordinator.java:1428` and at mid-frame drain points. | Passed to `submitter.submit(Collections.unmodifiableList(batch))` at `:520` -> `VulkanContext.facet$submitTextureBatch` (`:954`); consumed synchronously during recording; not retained (only the separate `long[] slices` is retained for frame-riding/standalone submissions). |
| `:497` | `batch.add(new ResolvedUpload(request, offset));` | Per resolved upload request in the batch. | Escapes in `batch` to submitter; consumed synchronously, then garbage. |
| `:520` | `submitter.submit(java.util.Collections.unmodifiableList(batch))` | Per non-empty batch. | Wrapper/list transient; consumed by submitter synchronously. |
| `:539` | `return new FlushResult(...)` | Per non-empty flush (and per blocked retry in `VulkanContext.facet$flushTextureUploads` while loop). | Returned to `facet$flushTextureUploads` local; fields read, object not retained. |

#### C3. `CaptureUploadContext` upload filing (per upload request, adjacent to upload path)

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CaptureUploadContext.java`
Method: `public void recordExtentForName(int name, int level, int internal, int width, int height)` (`:282-301`)

- `:283` `int[] previous = store().putTexLevel(name, level, putTexLevelKey(name, level), new int[] { width, height, internal });`
- Why per-frame/path: called from `TextureCaptureStore.texImageForName` at `TextureCaptureStore.java:955` and `recordExtent` at `:830`/`:1390` for each GL texture upload filed into the capture store (texture uploads during Fly/loading frames, multiple per frame possible; not strictly once per frame).
- Escape: new `int[3]` is stored as the new tex-level metadata value in the capture store via `putTexLevel`; `previous` is returned from the old value and consumed synchronously for the respecify diagnostic check. Stored dimensions escape in the store, not per-frame scoped.

---

### D. `FrameCoordinator` per-frame submit arrays (adjacent to upload flush path)

File: `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java`

| Line | Method / expression | Why per-frame | Escape analysis |
|---|---|---|---|
| `:1709` | `submitCommands()` (`:1659`): `stageArray = new int[] { VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT \| VK_PIPELINE_STAGE_TRANSFER_BIT };` | Once per frame direct-submit path when `waitArray != null` (borrowed present acquire); `submitCommands` is the frame boundary submit (`FrameCoordinator.java:1659`). | Passed to `facet$submitSlotDeferred` (`:1736`) -> `context.facet$submitDeferredFrame` (`:2597`) stores it in `entry.waitStages` (`:2610`); escapes/retained until `DeferredSubmit` reclaim clears `waitStages` (`:2885`). |
| `:1867` | `facet$finishFrameBuffer()` (`:1765`): same `new int[] { ... }` when `waitArray != null` | Called once per frame to finish the unified frame buffer. | Same: passed at `:1895` -> `facet$submitDeferredFrame`, retained in the deferred entry until reclaim. |
| `:382-384`, `:432-434`, `:492-494` | `spliceExternalPrimary` / `submitExternalBatch` / `submitDeferredPackBatch`: `new int[] { VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT \| VK_PIPELINE_STAGE_TRANSFER_BIT }` when `waitArray != null` | Per splice/batch on the worker pack/fullscreen-chain path when aux command buffers are spliced; may occur once or multiple times per frame when splices happen. | Passed to `facet$submitDeferredExternal` (`:389`, `:439`, `:499`) -> stored in `DeferredSubmit.waitStages` (`:2748`); escapes/retained until reclaim clears (`:2885`). |

---

## Verified non-candidates / notes

- `PackFrameExecutor.computePackMainViewProj` (`PackFrameExecutor.java:584-604`, called at `:1621-1623` and `:1925-1926`) uses caller-owned `packViewProjScratch` (`Matrix4f`) and `packViewProjArr` (`float[16]`); no new `Matrix4f`/`float[16]` per frame. This is the already-fixed #1918 item.
- `PackRepackCache.lookupProbe` **intra-frame hit** branches (`:411-415`, `:445-449`) return the stored `Hit` directly with no `snapshot()` and no array copy.
- `TerrainSectionStore.snapshotSlotView()` (`:1553-1582`) is cached across frames while `slotMutationSeq ^ generation` is unchanged; its 8 `Arrays.copyOf` calls (`:1565-1573`) only fire on slot-table mutation, not steady-state per frame. `captureSlotTableSnapshot()` is the uncached per-frame sibling that does fire every capture.
- `PackCaptureRing.copyEntryBytes/copyEntryModelView/copyEntryProjection` (`PackCaptureRing.java:144-166`, allocating `new byte[length]` / `new float[16]`) are only reached through `Lane2CaptureSession.payload(long)` (`:269-291`); the production draw path uses zero-copy `resolveInputFacts` (`:564-600`) / `inputVertexSegment` (`:349-352`) instead. Not per-frame in the steady pack path. (The `MemorySegment` view created per ring draw at `resolveInputFacts:577` via `entrySegment` is an object allocation outside the requested primitive-array/collection pattern list.)
- `PackFrameExecutor` `List.of()` empty literals at `:2241`, `:2243` are shared empty singletons (no allocation). `List.of("depthtex1", "depthtex2")` at `:2192` does allocate and is listed in B3.
- `PackSubmitter` (`PackSubmitter.java`) is activation-only and has no per-frame allocation.
