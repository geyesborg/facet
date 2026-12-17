# Presentation-path census — `dfe2070c1..origin/main` (`4e2b1aad9`)

Range: `dfe2070c1bd0043e695ee29e16059d911f9481fc..4e2b1aad94ce722a8d675d3bf135b7f0b6c19c9b`
85 commits, 135 files, +13513/-570 (`git diff --stat dfe2070c1..origin/main`). All line refs are at `origin/main`.
Note: working tree had unrelated pre-existing modifications; this census used only `git show/diff origin/main:<path>`.

## Q1 — Named presentation-path files: changed or byte-identical?

| File | Verdict | Diffstat | Blob old → new |
|---|---|---|---|
| `facet-vulkan/.../vulkan/PresentSwapchain.java` | **changed** | +179/-9 | `f1c7491… → 9368a1c…` |
| `facet-vulkan/.../vulkan/FrameCoordinator.java` | **changed** | +384/-14 | `4793426… → 907eb2d…` |
| `facet-vulkan/.../vulkan/FrameSubmissionScheduler.java` | **byte-identical** | — | `d01ca446… = d01ca446…` |
| `facet-vulkan/.../vulkan/GllessFrameTarget.java` | **changed** | +223/-29 | `f769c10… → 5cb9a75…` |
| `facet-vulkan/.../vulkan/pack/PackFrameExecutor.java` | **changed** | +243/-56 | `f9ae643… → 4e7f9f5…` |
| `facet-vulkan/.../vulkan/pack/PackAttachments.java` | **byte-identical** | — | `62c26192… = 62c26192…` |
| `facet-vulkan/.../vulkan/AsyncPresentSubmitter.java` | **changed** | +23/-0 | `ea39282… → 5c17475…` |
| `facet-vulkan/.../vulkan/VulkanSwapchain.java` | **byte-identical** | — | `56f1f66c… = 56f1f66c…` |
| `facet-vulkan/.../vulkan/Lane2ImmediateRecorder.java` | **changed** | +751/-85 | `5492cee… → b4c08b3…` |

6 changed, 3 byte-identical. No file named `*Screenshot*` appears in `git diff --name-only` for the range.

## Q2 — New frame-presentation mechanisms

### 2a. FullFrameRenderThread — Wave 15 (`7cc141f88`, merged `e94b2a5c6` PR #1753; touched again `4789d12fc` Wave 17)
New file `FullFrameRenderThread.java` (+311 in `7cc141f88`, 339 in range).

(a) **Enabled by default.** `FullFrameRenderThread.java:31-32`:
```java
static final boolean ENABLED =
        FacetDebugFlags.probeBool("facet.vulkan.fullFrameAsyncRender", true);
```
Guard: `FrameCoordinator.java:3552` `if (!FullFrameRenderThread.ENABLED) { lastDeferRefusal="disabled"; return false; }`
(plus warmup `<16` presented frames, pack/lane4 exclusion at `:3565-3570`.)

(b) **Yes — holds deferred ops and presents a frame recorded later on the worker; no double-submit of one packet.**
- Design (`FullFrameRenderThread.java:15-27`): MC thread appends `Op` records to a per-frame `DeferredFramePacket`, hands off at `presentFrameBody()`, "immediately returning to advance to Frame N+1 while this worker records and submits Frame N".
- Bounded hold: `MAX_IN_FLIGHT = Math.max(1, FRAME_SLOTS-1)` (`:34`); `slotOwnedByWorker[slot]=true` on submit (`:181-193` vicinity), cleared only in `runLoop` after execution; producer `awaitSlotAvailable(slot)` blocks reuse (`FrameCoordinator.java:3631`).
- Worker execution (`FrameCoordinator.executeDeferredPacket`, `:3660-3734`): iterates `packet.ops`, replays groups (`facet$replayDeferredGroupsOp`), and on `OP_FINISH_AND_PRESENT` calls `owner.facet$finishFrameBuffer()` + `presentSwapchain.facet$presentDeferredFrameOnWorker(packet.frameId)`.
- Single submission: callers null the active packet before submitting — `PresentSwapchain.java:1032-1037` (`activeDeferredPacket=null; … submit(packet)`) and `FrameCoordinator.java:3643-3649`. No code path re-queues an executed packet.

### 2b. PipelinedRenderThread — Wave 10 (`43bb20e93`, merged `04e8551a0`/`57b606075` PR #1740/#1741)
New file `PipelinedRenderThread.java` (+872).

(a) **Enabled by default (opt-out).** `PipelinedRenderThread.java:74`:
```java
static final boolean ENABLED = !DebugProps.bool("facet.vulkan.disablePipelinedRender");
```
Gate: `Lane2ImmediateRecorder.java:24967,24995` (`if (!PipelinedRenderThread.ENABLED || …) return null/false;`); also requires `plan.entryCount() >= MIN_OFFLOAD_ENTRIES` (default 8, `:76-77`).

(b) **No whole-frame present/re-present.** This class never calls present; it records *segments* of Lane 2 batches into per-slot worker-owned CBs spliced into `FrameCoordinator`'s queue.
- `PipelinedRenderThread.java:62-70`: packet enqueued lock-free; "Before `vkQueueSubmit` … `VulkanContext` calls `awaitTicket(long)` so every spliced command buffer is guaranteed ended before submission".
- `awaitTicket:395-…` waits `completedTicket >= ticket` (10s bound) before submit proceeds. Ring capacity checked in `canAccept:337-349` (`h-t >= PACKET_RING_SIZE → false`); per-slot slice table keyed by `frameId` (`preparePacket:360-368`). A completed segment CB is therefore held only until the frame's submit awaits its ticket; the class contains no `vkQueuePresent`/replay stage.

### 2c. PackRenderWorker — Wave 11 / Stage-1 (`9283c81ff`, `540ab6671`; enabled `f291d0ce3`, merged `57b606075` PR #1741)
New file `pack/PackRenderWorker.java` (+413 initially, +440 in range).

(a) **Enabled by default at `origin/main` (opt-out), despite a stale "default OFF" comment.**
`pack/ShaderPackRuntime.java:66-67`:
```java
private static final boolean PACK_WORKER_STAGE1 =
        !org.soutalab.facet.core.DebugProps.bool("facet.vulkan.disablePackWorker");
```
The adjacent comment (`:62-65`) still says "default OFF"; the contract test pins the code: `PackPipelineStage1ContractTest.java:45-46` *"PackRenderWorker must default to ON (opt-out via `-Dfacet.vulkan.disablePackWorker=true`)"*. `PackFrameExecutor.java:786` branches on `ShaderPackRuntime.packWorkerStage1Enabled()`.

(b) **Yes — one-frame pipeline: holds the previous frame's ticket and commits it at the next finish; frozen packet inputs. It does not itself present.**
- `ShaderPackRuntime.java:74-76`: `pendingPackTicket / pendingPreparedSeat / pendingPackSink` — "the previous frame's in-flight worker ticket … joined and committed at the next finishSeatedCapture".
- `drainPendingPackFrame:507-518`: `PackRenderWorker.awaitAndRecordOverlap(ticket,…)` then `PackFrameBracket.commitOutcome(prepared, outcome, sink,…)`.
- `tryPipelinedFinish:601-630`: builds frozen `PackWorkerPacket` (env/terrain/depth-seed snapshots, `deepCopy()` of `ShaderFrameState`), `ensurePackWorker(context).submit(packet)`; deferred path resolves via `sink.submitDeferredPackBatch(resolver)` where the resolver awaits the ticket and returns `batch.primaryBuffers()`.
- `PackRenderWorker.Ticket.await:86-119` spin/parks until worker sets the outcome; worker loop (`:205-215`) executes each ticket exactly once and `complete()`s it.

### 2d. Wave 14 — async swapchain pre-acquire + coalesced HUD composite (`c8ab43b91`, PR #1746)
Files: `GllessFrameTarget.java`, `AsyncPresentSubmitter.java`, `PresentSwapchain.java`, `HudCacheCompositePass.java`, `hal/PresentEngine.java`, `VulkanContext.java`, `Lane2ImmediateRecorder.java`, `FullscreenPassPipeline.java`.

(a) **Both enabled by default.**
- `GllessFrameTarget.java:321-322`: `ASYNC_PRE_ACQUIRE_ENABLED = FacetDebugFlags.probeBool("facet.vulkan.asyncPreAcquire", true)`
- `Lane2ImmediateRecorder.java:9669-9670`: `HUD_COMPOSITE_COALESCE_ENABLED = FacetDebugFlags.probeBool("facet.vulkan.hudCompositeCoalesce", true)`

(b) **Pre-acquire: holds an acquired (empty) swapchain image, not a recorded frame.**
- Post-present hook: `AsyncPresentSubmitter.java` `postDirectPresentHook` run after successful direct present only when `queue.isEmpty()`; wired in `PresentSwapchain` via `frame.context.setAsyncPreAcquireHook(() -> hookTarget.tryPreAcquireNextPresentImage(...))` and `VulkanContext.setAsyncPreAcquireHook`.
- `GllessFrameTarget.tryPreAcquireNextPresentImage`: non-blocking acquire (`PresentEngine.tryAcquireNextImageNonBlocking`, `timeout=0`) stored in `preAcquiredBorrow/preAcquiredSemaphore/preAcquiredSlot`; consumed at next `borrowNextPresentImage` if `pre.isValid()` (`presentBorrow = pre; presentAcquireWaitPending = true; return true`), else `engine.abandon(pre)` + `drainUnconsumedAcquire(preSem)`. Stale pre-acquires are abandoned, not presented.
- **Coalesced HUD: records into the currently open pass; no held/re-presented frame.** `HudCacheCompositePass.recordInOpenPass` draws `hudTarget.faceImage(frontFace)` into the open dynamic-rendering pass; gated in `Lane2ImmediateRecorder.facet$compositeHudCacheFront` on `mainCoalescedPassOpen && recording() && frameBufferOpen && !frameImageAcquireNeeded() && faceLayout == SHADER_READ_ONLY_OPTIMAL && canReuseMainCoalescedPass(...)`, else falls back to closing the pass.

## Q3 — PR #1765 (merge `a524380a8`, geyesborg, `fix/screenshot-closed-frame-list`)
- Merge `a524380a8e2b23a28d199356cdbc6422fbefd100` (parents `413574f17` + `cf8392941`); branch contained exactly one commit, `cf8392941` (see Q4).
- **Changed 1 file, +9/-0:** `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java` only.
- **Bug fixed (commit body):** an F2 screenshot readback's idle wait submits the open frame buffer via `queueOpenFrameBuffer`, which called the coordinator's finish directly and skipped the adapter finish's epoch bump + `DirectGlFrameBridge.unbindFrame()`. The bridge kept answering the ended buffer, the direct-GL sink never reopened a frame, and the next draw recorded a barrier into a non-recording buffer (`VUID-vkCmdPipelineBarrier-commandBuffer-recording`; NVIDIA/AMD driver crash).
- **Screenshot ↔ presented frames:** no screenshot-specific file changed, and the fix does not present anything. Interaction is indirect and documented in-code (`Lane2ImmediateRecorder.java:28625-28653`, `queueOpenFrameBuffer` javadoc): the readback serve (world capture `getTexImage`/`readPixels`) drives `submitOpenFrameBuffer()`/`queueOpenFrameBuffer()`, which ends and queues the open frame buffer (seat closed `BOUNDARY`) so the readback can proceed. `git grep -i screenshot` at `origin/main` hits capture/readback plumbing, not a changed screenshot path in this range.

## Q4 — `cf8392941` "unbind the direct-GL frame when a mid-frame submit ends its buffer"
Full SHA `cf839294175d6c7c43c89818bdb00874aed1785b`, author geyesborg, 2026‑12‑14. 1 file, +9 lines, in `Lane2ImmediateRecorder.queueOpenFrameBuffer()` (now `:28638-28651` at `origin/main`):
```java
this.recordingEpoch++;   // new: "whatever records next is a new recording"
try {
    this.frame.facet$finishFrameBuffer();
} finally {
    ShaderPackRuntime.endNativeFrame(SeatCloseReason.BOUNDARY);
    DirectGlFrameBridge.unbindFrame();   // new
}
```
Why (commit body): this mid-frame submit path (idle wait behind F2 readback) bypassed what the adapter's finish does around the coordinator finish — bump recording epoch and unbind `DirectGlFrameBridge` — so the bridge kept answering the ended buffer, the sink saw a frame and never reopened one, and the next direct-GL draw (Advanced Rocketry sky display list) recorded `vkCmdPipelineBarrier` into a buffer that was not recording, crashing the driver.

## Q5 — Other commits in range touching the listed areas

| SHA | One-line summary (category) |
|---|---|
| `7cc141f88` | Wave 15 FullFrameRenderThread: deferred clear replay (`FramebufferClearState`/`GlsmFrameState.PendingClear` snapshot → `OP_CLEAR_AND_DRAW_GROUPS`), deferred present (`facet$presentDeferredFrameOnWorker`), HUD runtime hook. (deferred clear, present submit) |
| `c8ab43b91` | Wave 14: async swapchain pre-acquire + coalesced HUD composite (Q2d). (swapchain acquire, HUD composite) |
| `d4be8d121` | Sync frame `colorImage` layout transitions with `VulkanGlTexture` foreign ledger: `noteColorImageLayout` in acquire/release barriers, clear-to-attachment/transfer notifications, composed-present confirmed layout — touches `GllessFrameTarget`, `PresentSwapchain`, `FrameCoordinator`. (swapchain borrow/acquire, deferred/foreign layout) |
| `43bb20e93` | Wave 10 PipelinedRenderThread: `VulkanContext.awaitTicket` before `vkQueueSubmit` on async/sync paths. (present submit) |
| `f291d0ce3` | Wave 11: enable PackRenderWorker by default; `FrameCoordinator.submitDeferredPackBatch` deferred CB resolver in submit path. (present submit) |
| `4789d12fc` | Wave 17: `PresentSwapchain` caches `Display.processMessages` MethodHandle; `FrameCoordinator` seed-wait treats reclaimed deferred token (`fenceHandle==0`) as complete instead of `vkWaitForFences(0)`; `FullFrameRenderThread` slot-release/`workerWaiting` notification rework. (present submit) |
| `c3917e8e2` | Direct-GL: re-publish stale framebuffer colour names in `resolveSamplers` (main name kept naming the owned image while frames draw into borrowed direct-present image). (frame target pair/publication) |
| `56602df28` | Direct-GL: drop draw-target exemption from stale-publication gate. (frame target pair/publication) |
| `7cde75f76` | Direct-GL: drop stale chain-pair owner when a published name's identity has moved (`facet$effectivePublishedIdentity`). (frame target pair selection) |
| `cf8392941` | PR #1765 mid-frame submit unbind (Q4). (present submit) |

No other commit in `dfe2070c1..origin/main` modifies `FrameSubmissionScheduler.java`, `PackAttachments.java`, or `VulkanSwapchain.java` (byte-identical, Q1); `git log -S QueuedClear/deferredMainPreClear/borrowNextPresentImage` hits only `7cc141f88` (clear) and `c8ab43b91` (borrow).
