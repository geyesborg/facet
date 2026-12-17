# Presentation / Frame Present / Swapchain Census: 595bd8a68..dfe2070c1

Repo: `~/workspace/facet` (Minecraft 1.12.2 Vulkan rendering mod, Java)
Range: `595bd8a68191ce661fdf9d4887bbd2371575bb73` ("Merge pull request #1722 from souta-lab/perf/structural-lossless-wave6", 2026-12-14) .. `dfe2070c1bd0043e695ee29e16059d911f9481fc` ("Merge pull request #1728 from souta-lab/perf/wave9-lane2-mdi-pack-overhaul", 2026-12-15)

Commands used: `git log --oneline 595bd8a68..dfe2070c1`, `git diff --stat/--numstat 595bd8a68..dfe2070c1`, `git log --reverse --name-status`, `git show` per non-merge commit, keyword grep over the full range diff (`present|swapchain|borrow|owned|imageIndex|acquire|transparent|clearColor|VkClear|deferredClear|stale|frameSlot|framePacket|snapshot`).

## Totals

- 9 commits in range: 5 non-merge content commits + 4 merges (`761229ecc`, `db0f600b1`, `e25c4794c`, `dfe2070c1`; merges introduce no files of their own).
- Full range diff: 21 files, +1149 / −24.
- New files in range (only 3): `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2AsyncStream.java`, `facet-vulkan/src/test/java/org/soutalab/facet/vulkan/TitleScreenOrderBracketContractTest.java`, `facet-vulkan/src/test/java/org/soutalab/facet/vulkan/Wave8GlsmLane2OverhaulTest.java`. No new pipeline / render-thread / frame-packet class in range other than `Lane2AsyncStream` (see Q2).
- Named presentation files — **unchanged in range (0 lines)**:
  - `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java`
  - `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameSubmissionScheduler.java`
  - `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java`
  - `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java`
  - `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java`
  - `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/AsyncPresentSubmitter.java`
  - Also unchanged: `VulkanSwapchain.java`, `PresentFlip.java`, `SwapchainCreateArguments.java`, `hal/PresentEngine.java`, `hal/SwapchainAccess.java`. (Verified: `git diff --numstat 595bd8a68..dfe2070c1 -- <those paths>` is empty.)
- The only named-scope files touched at all: `FrameCoordinator.java` (+4/−0) and `Lane2ImmediateRecorder.java` (+379/−7). Neither hunk is in a present/final-pass/swapchain section (details below).

## Per-commit census (presentation-relevant files only)

### 1. `900bed98a7e063ec5e92f9c9121e4f4574a67921` — fix(gui): open screen bracket around ForgeHooksClient.drawScreen (#1723)
Tangential to presentation (GUI bracket, not present/swapchain), included because it changes `closedInUiBracket` behaviour consumed by `Lane2ImmediateRecorder`/`Lane2AsyncStream`.

- `forge122/src/main/java/org/soutalab/facet/forge/mixin/core/ForgeHooksClientMixin.java` +38/−0 — New `@Inject` HEAD/RETURN hooks `facet$drawScreenBegin`/`facet$drawScreenEnd` on `ForgeHooksClient.drawScreen` opening the `screen` bracket (`FramePassTimings.begin("screen")`, `FrameBudgetTimings.RENDER_BRACKET_SCREEN`, `FrameCoordinator.ensureFrameRecordingAny()`) across the whole screen draw incl. pre-`super.drawScreen` overrides (e.g. `GuiMainMenu` logos), so those draws get `closedInUiBracket=true`.
- `facet-vulkan/src/test/java/org/soutalab/facet/vulkan/TitleScreenOrderBracketContractTest.java` +138/−0 (new) — Contract test for the above bracket.

### 2. `d1cc5274800ccbdac68256286b395302d148871b` — fix(vulkan): retain oversized announced images instead of materializing them at eviction (#1626)
**Not swapchain images**: "announced images" here are announced CPU `BufferedImage` texture uploads in `VulkanTextureRegistry`. No present/swapchain code touched.

- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java` +29/−0 — New `MAX_EVICT_MATERIALIZE_BYTES` (16 MiB): byte-cap eviction of an announced image >16 MiB now retains it (counted in new `evictedAnnouncedRetainedLarge`) instead of synchronously materializing it on the announcing thread; first draw materializes via the ordinary path. ≤16 MiB behaviour unchanged.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BackendDiagnostics.java` +2/−0 — Diagnostic line gains `announcedEvictedRetainedLarge=...` (this same file also gets the Wave 8 counters in commit 3).
- `facet-vulkan/src/test/java/org/soutalab/facet/vulkan/AnnouncedEvictionMaterializeContractTest.java` +21/−0 — New test `evictionRetainsOversizedAnnouncementInsteadOfMaterializingIt`.

### 3. `a8215d704893dd729148f6ec395f686c1eb8fd38` — perf(vulkan): Wave 8 GLSM/Lane 2 overhaul (64-bit state cache, VK 1.3 dynamic state, batch MDI, async stream)
The main commit. Lane 2 recording-side only; no present/swapchain/final-pass code.

- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java` +4/−0 — In the frame-recording opening (after slot fence wait / ring reset, alongside existing `passFrontFace`/`passVp*`/`passSc*` sentinel resets): also reset new trackers `funnel.passCullMode/passDepthTest/passDepthWrite/passDepthCompareOp = -1`. No slot-count, submit, present, or target-selection change; `FRAME_SLOTS` (delegating to `FrameSubmissionScheduler.FRAME_SLOTS`) untouched.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2AsyncStream.java` +207/−0 (**new class**) — Lock-free SPSC worker (`Thread "Facet-Lane2-Async"`, daemon, 1024-slot ring) started lazily by `Lane2ImmediateRecorder`; worker only (a) computes translucent centroid distance keys into `ImmediateGroup.asyncDistanceKey` and (b) pre-warms bindless array pipeline twins via `ImmediateRecordsPipelines.facet$prewarmArrayTwin`. It records no Vulkan command buffers and presents nothing. `drain()` blocks the client thread until the ring is empty; called before group retire/clear and at `drawPendingImmediateForTarget` entry and teardown (`close()`).
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java` +372/−6 — Wave 8A: 64-bit packed GLSM state-key cache (`facet$packedKeyCacheSlot`, 64 slots) in `prepareImmediate`'s key path; `facet$pipelineStateKey()` canonicalizes keys by zeroing dynamic-state slots 3/4/5/7 (depthTest/depthWrite/cull/depthCompare) so pipelines differing only there share one `VkPipeline`; new `facet$issueDynamicRasterState()`/`facet$issueGroupDynamicState()` issuing `vkCmdSetCullMode/DepthTestEnable/DepthWriteEnable/DepthCompareOp` (+front face) deduped against new `passCullMode/passDepthTest/passDepthWrite/passDepthCompareOp` trackers, with tracker invalidation at masked-clear seat, `facet$resetDynamicStateTrackers()`, and `drawPendingImmediateForTarget` entry. Wave 8B: batch MDI — `BatchDrawSink` coalesces consecutive zero-push draws into `vkCmdDrawIndexedIndirect` using per-frame-slot `VulkanHostBuffer` indirect buffers (`facet$ensureBatchIndirectBuffer`, keyed by `frame.frameSlot`/`frame.frameId` cursor reset), flushed via new `finish()`; `facet$sameDynamicRasterState()` added to `facet$sameBatchState()`. Wave 8C wiring: `asyncStream.offer(group, context)` at group queueing; `asyncStream.drain()` before `drawPendingImmediateForTarget` recording and on retire paths; async distance key consumed in the batch-ordering seat with synchronous fallback (`distanceHits`/`distanceFallbacks`); `asyncStream.close()` + indirect-buffer release in teardown. **No present, swapchain, final-pass, clear-colour, or frame-slot-count code changed** (see Q1/Q3).
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateGroup.java` +2/−0 — New field `volatile int asyncDistanceKey = Lane2AsyncStream.UNCOMPUTED_DISTANCE` (Wave 8C result slot).
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java` +30/−0 — New `facet$hasArrayTwinCached(Object)` (O(1) twin-cache check for all 4 records-pipeline families) and `facet$prewarmArrayTwin(Object, long)` (builds/caches bindless array twin on the async worker).
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeRasterState.java` +24/−0 — New `packedCullBits()` packing cullEnabled/cullFace/frontFace into 4 bits for the 64-bit state key (−1 = fall back to full signature).
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/lane2/Lane2ImmediateState.java` +15/−0 — New `packedKeyState()` delegating to `RenderStateTable.packedKeyState()` plus coverage bit 45.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/lane2/RenderStateTable.java` +92/−0 — New `packedKeyState()`/`computePackedTableBits()` packing blend/alpha/depth/lighting/colorWriteMask into bits 0..44, cached against `keyVersion`; pack helpers for blend factors/equations/compare funcs.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateBlockRecordsPipeline.java` +5/−1 — Dynamic-state list gains `VK_DYNAMIC_STATE_CULL_MODE/DEPTH_TEST_ENABLE/DEPTH_WRITE_ENABLE/DEPTH_COMPARE_OP` (front-face already present).
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateItemRecordsPipeline.java` +5/−1 — Same 4 added dynamic states.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateParticleRecordsPipeline.java` +5/−1 — Same 4 added dynamic states.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java` +17/−5 — Same 4 added dynamic states; new `facet$usesZeroPushArrayShader()` (push-fallback OR batch-MDI-capable context) making array variants report 0 push bytes so they can coalesce into MDI draws.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateColourRecordsPipeline.java` +8/−0 — Same 4 added dynamic states (two pipeline-creation sites).
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BackendDiagnostics.java` +2/−0 — Frame summary line gains `batchMdi=...` and `asyncLane2=...` counters.
- `facet-vulkan/src/test/java/org/soutalab/facet/vulkan/Wave8GlsmLane2OverhaulTest.java` +96/−0 (new) — Tests for packed key cache, dynamic-state issuance, MDI sink, async stream.

### 4. `fde8ed51cf201ccac369267547e18017130fe77a` — fix(vulkan): read Wave 8 opt-out flags via DebugProps and register keys
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2AsyncStream.java` +2/−1 — `ENABLED` now reads `!DebugProps.bool("facet.vulkan.disableAsyncLane2")` instead of `!Boolean.getBoolean(...)`.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java` +1/−1 — `BATCH_MDI_ENABLED` likewise via `DebugProps.bool("facet.vulkan.disableBatchMdi")`.
- `facet-core/src/main/java/org/soutalab/facet/core/FacetDebugFlags.java` +6/−1 — Registers both keys (115→117 keys; ceiling stays 144). (Adjacent in file: existing key `"facet.vulkan.frameSlots"` is context only, not modified.)

### 5. `d4d7d07ec137d4564f24862689a4a757171a6976` — perf(vulkan): Wave 9 prepareCache canonical key (-44% prepareImmediate), Colour MDI zero-push, async drain & pack model constants
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java` +7/−1 — `facet$pipelineStateKey()` canonicalization additionally applied at `prepareImmediate`'s prepare-cache lookup (commit 3 applied it in pipeline get-or-create/resolve); `asyncStream.drain()` added at the two remaining group-clear/retain seats (`facet$retainQueuedImmediateGroups` and the retire seat) so no queued mesh is read after release.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2AsyncStream.java` +1/−1 — `needsAsyncDistance()`: removed `group.geometryLease != null` exclusion (leased groups now also eligible for async distance keys; still excluded: `closedInUiBracket`, `fromFontRun`).
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateColourRecordsPipeline.java` +12/−2 — New `facet$usesZeroPushShader()` (push-fallback OR MDI-capable): colour family now reports 0 push bytes and loads the fallback (no-push-block) shader pair when MDI is available, enabling zero-push MDI coalescing for colour draws; pipeline-layout push range creation keyed on the same predicate.
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelReplay.java` +11/−6 — Hoists pack-replay constants to shared statics (`PACK_ZERO_UV`, `PACK_FULL_BRIGHT_LIGHTMAP`, `PACK_DEFAULT_CONSTANTS`); reuses the shared `DrawConstants` when colour/overlay are null and lightmap is full-bright. Pack model-replay constants only — no `PackFrameExecutor`/`PackAttachments`/final-pass change.

Merge commits in range (no own diff): `761229ecc` (PR #1725, commit 1), `db0f600b1` (PR #1726, commit 2), `e25c4794c` (PR #1727, commits 3–4), `dfe2070c1` (PR #1728, commit 5).

## Per-file totals over the range (presentation-relevant subset)

| File | +/− |
|---|---|
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java` | +4/−0 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java` | +379/−7 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2AsyncStream.java` (new) | +208/−0 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateGroup.java` | +2/−0 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateRecordsPipelines.java` | +30/−0 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeRasterState.java` | +24/−0 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/lane2/Lane2ImmediateState.java` | +15/−0 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/lane2/RenderStateTable.java` | +92/−0 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateBlockRecordsPipeline.java` | +5/−1 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateColourRecordsPipeline.java` | +20/−2 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateItemRecordsPipeline.java` | +5/−1 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateParticleRecordsPipeline.java` | +5/−1 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java` | +17/−5 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelReplay.java` | +11/−6 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BackendDiagnostics.java` | +4/−0 |
| `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java` | +29/−0 |
| `facet-core/src/main/java/org/soutalab/facet/core/FacetDebugFlags.java` | +6/−1 |
| `forge122/src/main/java/org/soutalab/facet/forge/mixin/core/ForgeHooksClientMixin.java` | +38/−0 |
| Tests: `TitleScreenOrderBracketContractTest.java` +138/−0, `Wave8GlsmLane2OverhaulTest.java` +96/−0, `AnnouncedEvictionMaterializeContractTest.java` +21/−0 | +255/−0 |

All other 21-file range diff entries are exactly the files above; nothing else changed.

## Specific questions

### Q1. Does any change alter how a presented image is chosen (borrow vs owned, image index, re-present of a previous frame)?
**No.** `PresentSwapchain.java`, `AsyncPresentSubmitter.java`, `VulkanSwapchain.java`, `PresentFlip.java`, `hal/PresentEngine.java`, `hal/SwapchainAccess.java`, `GllessFrameTarget.java`, `FrameSubmissionScheduler.java` are byte-identical between the refs. A keyword grep of the full range diff for `present|swapchain|borrow|owned|imageIndex|acquire` yields zero added/removed lines (only hits are `frame.frameSlot` for the MDI indirect buffer and the word "owned" in a `RenderStateTable` comment). No borrow/owned, acquire/image-index, or re-present logic was touched. `FrameCoordinator.java`'s only change is resetting four dynamic-state dedup trackers when a frame recording opens.

### Q2. Does any change introduce a mechanism that could present a STALE (previous) frame while a new frame is being prepared?
**No stale-frame presentation mechanism in range.** The one new worker-thread mechanism, `Lane2AsyncStream` (commit `a8215d704`, flag `facet.vulkan.disableAsyncLane2`, default ON), cannot present anything: it never touches a command buffer, swapchain, or frame target. It only (1) computes `ImmediateGroup.asyncDistanceKey` (a sort key) and (2) pre-warms bindless array pipeline twins (`ImmediateRecordsPipelines.facet$prewarmArrayTwin`). Its results are consumed only synchronously on the client thread at draw time — `drawPendingImmediateForTarget` calls `asyncStream.drain()` before recording, and drain is also called before group retire/clear (`Lane2ImmediateRecorder`, commits 3 and 5) and `close()` at teardown — so a worker-computed key from an earlier group cannot be recorded into a later frame by the worker itself. There is no frame-packet queue, no snapshot, and no pipelined render thread in range; the only "packet"-like structures are the SPSC ring of `ImmediateGroup` references (immediate-mesh pre-processing, drained before use) and the per-`frameSlot` MDI indirect buffers (cursor reset on `frameId` change in `facet$ensureBatchIndirectBuffer`, written and flushed synchronously by `BatchDrawSink` on the recording thread). Frame slot count is unchanged (`FrameSubmissionScheduler.FRAME_SLOTS` untouched; `facet.vulkan.frameSlots` key appears only as diff context).

### Q3. Any change to deferred clear / transparent-black clear behavior?
**No.** No clear-colour, clear-mask, `VkClearAttachment` value, or deferred-clear (`facet$attachDeferredMainPreClear` appears only as unchanged context) logic changed. The sole clear-adjacent hunk is in `Lane2ImmediateRecorder`'s masked-clear seat inside the queued-clear loop: after the masked clear draw (`facet$maskedClearDraw().recordInPassDynamic(...)` + `facet$restorePassViewportScissor`), the code now also resets `passCullMode/passDepthTest/passDepthWrite/passDepthCompareOp` to −1 alongside the pre-existing `passFrontFace`/bias resets, because the masked-clear pipeline declares none of those dynamic states (VUID-07840/07845-class invalidation). The clear values recorded (`clear.rgba`, `clear.mask` bits, `facet$recordNativeQueuedClear` path) are untouched; no transparent-black (0,0,0,0) clear behaviour is introduced or altered anywhere in the diff.

## Appendix (out of range): PR #1729 Stage 1 pipelined render thread

PR #1729 is **not** in `595bd8a68..dfe2070c1`. As of this census it is OPEN (`gh pr view 1729`: head `exp/pipelined-render-thread-stage1` @ `94c999bab1ce17939477c11caafdc60b85103607`, base `main`, `mergedAt: null`), branched from `db0f600b1` (a commit inside the range). `git merge-base --is-ancestor 540ab6671 dfe2070c1` = false. For completeness, its 4 commits not in the range:

- `e6231c6ab` exp(terrain): add default-off terrain-only Render Worker Thread prototype and overlap timings — new `TerrainRenderWorker.java` +378, `TerrainWorkerPacket.java` +142, `Lane1TerrainFrontend.java` +181, `PipelineOverlapTimings.java` +197, `Lane1QuadIndices.java` +8, `hal/VulkanDynamicRendering.java` +9; `VulkanBackendAdapter.java` +53/−17; test +184.
- `9283c81ff` exp(pack): resolve Stage 1 Class C blockers P-1..P-5 and add PackRenderWorker (default OFF) — new `pack/PackRenderWorker.java` +413, `pack/PackWorkerPacket.java` +47, `pack/PackCommandBatch.java` +130, `pack/PackFrameBracket.java` +177, `pack/PackFrameEnvironmentSnapshot.java` +128, `pack/PackDepthSeedSnapshot.java` +71, `pack/PackFrameSink.java` +14, `pack/PackTextures.java` +74, `terrain/lane1/PackTerrainSnapshot.java` +158, `terrain/lane1/SnapshotPackTerrainDriver.java` +286, `terrain/lane1/TerrainSectionStore.java` +64; `pack/PackFrameExecutor.java` +127/−38, `FrameCoordinator.java` +54, `pack/ShaderPackRuntime.java` +21; test +479.
- `540ab6671` exp(pack): wire Stage 1 one-frame pipeline: frozen ShaderFrameState packet copy and PackRenderWorker finishSeatedCapture — `ShaderFrameState.java` +66 (frozen packet copy), `pack/ShaderPackRuntime.java` +124/−7, `pack/PackFrameExecutor.java` +61/−18, `pack/PackWorkerPacket.java` +20, `pack/PackRenderWorker.java` +2, `terrain/lane1/TerrainDrawStage.java` +16; test +57.
- `94c999bab` test(pack): follow Stage 1 executor renames in source-pin contract tests — 9 test files, +16/−16 (renames only).

Note for Q2 reading: that out-of-range branch *does* introduce worker-thread + packet/snapshot machinery (`PackRenderWorker`, `PackWorkerPacket`, `TerrainRenderWorker`, `TerrainWorkerPacket`, frozen `ShaderFrameState` copy) of the kind Q2 asks about — but none of it exists at `dfe2070c1`, and it is default-OFF experimental code on an open PR. It must not be counted in the `595bd8a68..dfe2070c1` census above.
