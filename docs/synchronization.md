# Synchronization rules

Which synchronization objects exist, who may signal and wait on them,
and the rules every pass must follow. The full audit behind this page
is item 427 (2026-11-19); the renderer closure report's D3 row is
closed on the basis of that audit.

## Inventory (the only creation sites)

Swapchain/frame-pair semaphores are binary; queue completion and cross-queue handoffs use Vulkan 1.2 timeline semaphores (`FrameTimeline`).

| System | Objects | Owner |
|---|---|---|
| Frame pair | `waitSemaphore` / `doneSemaphore` per frame target, plus one `presentDone` semaphore per swapchain image | `GllessFrameTarget` |
| Swapchain | acquire semaphore pool (one owner image tracked per semaphore), one `renderFinished` semaphore per image | `VulkanSwapchain` |
| Graphics timeline | one `frameTimeline` (`VK_SEMAPHORE_TYPE_TIMELINE`) signalled only by the graphics queue, with host batch completion waits and async HiZ seed waits | `VulkanContext` (`hal/FrameTimeline`) |
| Async compute timeline | one `computeTimeline` (`VK_SEMAPHORE_TYPE_TIMELINE`) signalled only by the dedicated compute queue, with graphics HiZ waits and host descriptor-reuse waits (requires a dedicated compute family and `timelineSemaphore`) | `AsyncComputeQueue` (`hal/FrameTimeline`) |
| Submission | one fence created per submission (`submitWithSemaphores`, bootstrap, non-timeline deferred fallback) | `VulkanContext` |
| Pack one-shot | one fence and one command pool per activation-time upload, waited on with a bounded wait; on timeout the destruction is retired through `VulkanContext.facet$retireCleanup`, on error the handles are abandoned to the device teardown | `ShaderPackRuntime` |
| Slots | one persistent fence per command slot | `VulkanTerrainGpuBackend` (policy: `FrameSubmissionScheduler`) |

No other code creates semaphores or fences. The async presenter
(`VulkanContext.facet$presentAsync`) creates none of its own; it
consumes the swapchain's acquire/renderFinished pair it is handed.

## Lane 1 HiZ handoff

The graphics queue reads the exclusive depth attachment, writes mip 0 and
restores the depth layout. On a dedicated compute family, the R32F pyramid
uses concurrent sharing across the graphics and compute families. Once the
graphics batch containing the seed is accepted, the reduction command
buffer waits on that batch's `frameTimeline` value at `COMPUTE_SHADER`,
builds mips 1 through the final level, then signals `computeTimeline`.
Reduction barriers order successive levels in `GENERAL`.

The next graphics cull waits at `COMPUTE_SHADER | DRAW_INDIRECT`. The
next seed for the same pyramid also waits at `COMPUTE_SHADER` to protect
mip 0 from overwrite while a reduction reads it. A queued seed flushes
before a later graphics batch can register its corresponding compute
wait. The per-slot descriptors retain their pyramid and wait for their
last compute use before rebinding. Backend teardown drains both queues
before destroying the descriptors, images and diagnostic query pool.

On a single queue, the full mip chain uses the existing graphics barriers
and exclusive sharing, with no compute timeline, submission or query pool.

## Rules

- R1: Do not create synchronization objects outside the inventory
  above. Decide which system a new object belongs to first.
- R2: Signal a binary semaphore only when its previous signal is
  known to be consumed by a wait. A frame that was abandoned drains
  its outstanding signal with a wait-only submission before the next
  `beginFrame` (double signalling is VUID-vkQueueSubmit-pSignalSemaphores-00067).
- R3: Never reuse a consumed pair in a later pass. Cross-pass
  synchronization uses the object dedicated to that image or slot
  (`presentDone`, `renderFinished`, slot fences).
- R4: Pooled objects track their owner; an owned object is never
  reused, the pool grows instead. A replaced object is destroyed
  deferred, never immediately.
- R5: Submission fences are created per submission and never reused.
  Waits are always bounded by a timeout, and a fence whose wait
  reported `VK_ERROR_DEVICE_LOST` is never reset.
- R6: A thread that submits asynchronously (the presenter) does not
  own the objects it submits. Its result is read only after joining
  it, and nothing touches its in-flight batch before the join.
- R7: Whole-device synchronization (`vkDeviceWaitIdle`) belongs only
  at named boundaries (for example `settleGpu`), documented as
  unbounded. It is not a substitute for per-pass synchronization.
