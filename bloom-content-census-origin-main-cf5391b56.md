# #1560 bloom content census — origin/main cf5391b56

Scope: read-only census of `origin/main` (`cf5391b565a61f2dd59a14d885e17be2d38a1e7f`, merge of PR #1885). No files edited. Line numbers are from `origin/main`.

## 1. Existing `5a6efdd97` bloomCensus instrument

Commit `5a6efdd97` (merged in `1e933bc79`, PR #1874) adds a default-OFF, 1024-line-bounded diagnostic keyed by `-Dfacet.debug.bloomCensus`. It is split across three seats, each with its own counter.

### 1.1 Sink seat — `VulkanDirectGlSink`

Files/lines:
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java`
- `resolveSamplers(VkCommandBuffer cmd, ProgramRec program, FboRec fbo)` at line 768.
- Stale predicate `static boolean facet$staleFramebufferPublication(long publishedImage, long mainColorImage)` at line 918.
- Instrumentation inside the sampler loop: lines 840–869.
- Counter/helper: `private static int BLOOM_CENSUS_LINES;` line 929; `private static void facet$bloomCensus(VulkanGlTexture texture, DirectGlFrameBridge.MainImages main, boolean stalePublication, int fboOfTexture, boolean hasPublisher, String branch, String publishOutcome, FboRec fbo)` lines 937–958.
- FBO attachment refresh instrument: `refreshStaleExternalAttachments(FboRec fbo)` starts line 3761; log at lines 3792–3798.

What it logs:
- Per `resolveSamplers` iteration for sampler texture id `3` (hard-coded `id == 3`, line 847/851/857/866):
  - `src=sink id=3`
  - `image=<texture.image()>` (the live/existing `VulkanGlTexture` image handle, line 945)
  - `live`, `external`, `depthExternal` (`VulkanDescriptorWrites.facet$isLive`, `isExternal`, `isDepthExternal`)
  - `mainNull`, `mainColor=<DirectGlFrameBridge.MainImages.colorImage()>` (lines 949–950)
  - `stale=<facet$staleFramebufferPublication(texture.image(), main.colorImage())>` (lines 836–839)
  - `fboOfTexture=<FramebufferAttachmentTable.current().framebufferOfTexture(3)>` and `hasPublisher=<DirectGlFrameBridge.hasFramebufferColorTexturePublisher()>` (lines 847–850)
  - `branch=entered` or `not-entered`; when entered, `publish=ok` or `refused` (lines 857–868)
  - `drawFboColor0=0x<fbo.colorImages[0].handle()>`, or `0x0` if `fbo == null`, no colorImages, or point 0 null (lines 956–957)
- In `refreshStaleExternalAttachments`, only when a live external wrapper for an attachment point changes identity/image:
  - `src=fbo-refresh point=<point> glName=<externalGlTextureId> oldImage=0x<old handle> newImage=0x<new image>` (lines 3792–3798).
- All sink + fbo-refresh lines share one static `BLOOM_CENSUS_LINES` counter capped at 1024 (`line 941`, `line 3793`).

### 1.2 Immediate seat — `Lane2ImmediateRecorder`

Files/lines:
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java`
- Counter: `static int BLOOM_CENSUS_LINES;` line 10394.
- Method: `PreparedImmediate prepareImmediateUncached(int format, int textureId, long key, int[] state, VulkanGlTexture resolved, boolean resolvedKnown, long targetKey)` starts line 19364.
- Log block lines 19431–19448, inside `if (textureId == 3 && DebugProps.bool("facet.debug.bloomCensus") && BLOOM_CENSUS_LINES++ < 1024)`.

Logs:
- `src=immediate id=3`
- `publishedImage=0x<presentSwapchain.publishedFrameImages.get(3)>`
- `depthKey=<presentSwapchain.publishedFrameDepthKeys.get(3)>`
- `recordedIdentity=0x<publishedFrameImageIdentities.get(3)>`
- `currentIdentity=0x<facet$framebufferIdentityForColorTexture(3)>`
- `frameColor=0x<frameTarget.colorImage() or 0>`
- `stale=<staleFramePublication>` (computed lines 19421–19429).

### 1.3 Borrow seat — `PresentSwapchain`

Files/lines:
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java`
- Counter: `private int BLOOM_CENSUS_LINES;` line 553.
- Method: `void facet$ensureBorrowedFrameImage()` starts line 575.
- Log block lines 643–652, immediately before the `if (funnel.mainColorSampled)` bypass at lines 653–656.

Logs:
- `src=borrow mainColorSampled=<funnel.mainColorSampled> targetColor=0x<target.colorImage()>`.
- Note placement: it is after the early returns for non-`GllessFrameTarget`, live borrow, recording-open, loading, shader-pack, and pending-readback; it fires only on borrow decisions that reach bypass condition 4.

What the instrument does NOT observe:
- **No pixel content/readback at all**: no `vkCmdCopyImageToBuffer`, no staging buffer, no `vkMapMemory`, no pixel statistics, no distinct/max/nonzero census, no frame dump. It only prints image handles and booleans/identities.
- **No bloom-side image content**: `drawFboColor0` is only a handle from `FboRec.colorImages[0]`; the pixels of the bloom FBO color-0 image are never read or sampled/censused. `fbo-refresh` likewise prints only old/new handles.
- **No main image content after composite**: `mainColor` is only the handle/layout-adjacent field; no post-composite copy or content check.
- **No draw/pass identity**: no program handle, pipeline handle, render-pass/dynamic-rendering identity, pass name, shader source, draw command, or attachment view/format. No source sampler list except the id-3 occurrence.
- **No layout values logged**: booleans/stale/image handles only; layout transitions are not printed.
- **Incomplete sampler coverage**: sink logs only when sampler texture id is exactly `3`; it does not log the composite draw if that draw samples the bloom texture (id ≠ 3). It also skips the `rec != null && rec.sampled != null` branch earlier (`resolveSamplers` lines 789–808 `continue`) and misses any call that returns before reaching sampler i, plus any draw refused after the census line (e.g. FEEDBACK at lines 891–894 / missing texture at 881–883).
- **Main-target FboRec is null**: in `submitDraw`, `FboRec fbo = mainTarget ? null : ...` (line 345). For a composite draw into main, `resolveSamplers(..., fbo)` receives `fbo == null`, so `drawFboColor0` prints `0x0`; it only prints a real `drawFboColor0` when the id-3-sampling draw is a side-FBO draw (e.g. extraction into bloom FBO).
- **Immediate cache misses only**: `prepareImmediateUncached` only; cache hits in `prepareImmediate` do not log. Only texture id `3`.
- **No clear/blit/write-event census**: no log for main clears, main blits, draw count, or ordering.
- **No frame/timestamp/sample binding** on lines (no frameId/present number).
- Bounded: lines stop after 1024 per counter.

## 2. Bloom composite path on origin/main

### 2.1 What is and is not in the repository

The GregTech / ShadersMod source files (`gregtech.client.utils.BloomEffectUtil`, `gregtech.client.shader.Shaders.renderFullImageInFBO`) are **not in this repository**. Repo evidence only references them:
- `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java:28`: bloom is the measured case; four programs bound from `Shaders.renderFullImageInFBO`, each a `#version 120` full-screen pass.
- `validation/client/src/main/java/org/soutalab/facet/validation/ValidationClient.java:15816`, `16667–16776`: reflective reads of `gregtech.client.utils.BloomEffectUtil` (`getBloomFBO`, `getRealBloomLayer`, `renderBloomInternal` comment), `gregtech.client.shader.Shaders.allowedShader`, `IMAGE_F`; `Shaders.IMAGE_F` null makes `renderFullImageInFBO` return before drawing.
- `forge122/src/main/java/org/soutalab/facet/core/FacetGllessNativeTransformer.java:2086` comment names GTCEu's bloom composite as a full-screen `POSITION_TEX` quad drawn with its own `ShaderProgram`.

Exact guest GL call sequence inside `renderFullImageInFBO` / `BloomEffectUtil` (which framebuffer is bound, whether the composite draw is an immediate-mode batch or a VBO/array draw, exact texture ids/order) is **UNKNOWN** from this repository.

### 2.2 How a guest draw enters the renderer

For a mod program draw (the `Shaders.renderFullImageInFBO` path is lowered by `ModGlslTranslator` and drawn as a mod graphics program):

1. **`DirectGlDrawAssembler.submit(DirectGlRecords.Program program, PrimitiveTopology topology, VertexBindingSpan span, IndexSpan indexSpan, DrawCommand command)`** — `facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java:1694`.
   - Bound draw framebuffer: `int fboId = framebufferController.boundFramebufferId(GL_DRAW_FRAMEBUFFER)` (line 1696).
   - If `fboId != 0`, checks `boundDrawIsGameMainTarget(fboId)` (line 1713). If true, leaves `renderTargetId = 0` and notes `DirectGlRefusalCensus.noteMainTargetRemap()`; otherwise calls `ensureSinkFramebuffer(fboId)` (line 1723) and sets `renderTargetId` to that sink id (line 1729).
   - Resolves sampler textures (`resolveSamplerTextures`, lines 1737–1739) and calls `this.shell.sink().submitDraw(state, span, indexSpan, command)` (line 1753).
2. **`DirectGlFramebufferController.boundDrawIsGameMainTarget(int fboId)`** — `facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlFramebufferController.java:238`:
   ```java
   boolean boundDrawIsGameMainTarget(int fboId) {
       FramebufferBindings bindings = FramebufferBindings.current();
       return bindings.drawIsMain() && bindings.drawFramebuffer() == fboId;
   }
   ```
   `FramebufferBindings` is populated at GL bind time (`bindFramebuffer`) and records `drawIsMain`/draw FBO. `fboId == 0` also maps to main target (`renderTargetId = 0`) in the assembler.

Final composite into main:
- **Class/method that records the final main-target draw**: `VulkanDirectGlSink.submitDraw(...)` (`facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java:326`) when `state.renderTargetId() == 0` (`mainTarget = true`, line 343).
  - Gets `DirectGlFrameBridge.MainImages main = DirectGlFrameBridge.mainImages()` (line 344 `main` is `ActiveRenderTargets`; `mainImages` at line 480) and `targets = main` (line 355).
  - Resolves samplers: `samplers = resolveSamplers(cmd, program, fbo)` line 381 (with `fbo == null` on main path).
  - Builds pipeline: `pipeline = pipelineFor(state, drawState, program, targets, vertices)` line 387.
  - Takes the `mainTarget` branch lines 494–508; calls `ensureMainRendering(cmd, stack, main)` line 508.
  - Binds pipeline/dynamic state/descriptors/vertex buffers (`vkCmdBindPipeline` line 510, `applyDynamicState` 512, descriptor binds 513–523, vertex/index binds 524–530) and issues the draw:
    - `vkCmdDrawIndexed` lines 530–531 or `vkCmdDraw` lines 533–534.
  - Under capture hold (`mainTarget && FrameCoordinator.captureActiveAny()`, line 440), the draw is held and emitted later by `emitHeldMainDraw(...)` lines 682–752 (same bind/draw sequence; `vkCmdDrawIndexed` lines 746–747, `vkCmdDraw` lines 749–750).
- **No VkRenderPass object**: the project uses Vulkan 1.3 dynamic rendering. `VulkanDynamicRendering` explicitly says “There are no render-pass or framebuffer objects anywhere in this HAL” (`facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/VulkanDynamicRendering.java:29–30`). Main rendering is opened by:
  - `VulkanDirectGlSink.ensureMainRendering(...)` lines 1335–1348 → `beginMainRendering` line 1529 → `resumeMain` line 1533.
  - `resumeMain` lines 1538–1545 records a `VkMemoryBarrier2`, then calls `VulkanDynamicRendering.beginRendering(cmd, stack, resumed, null, 1.0f, 0, images.colorLayout(), images.depthLayout(), stencil)` at lines 1552–1555.
  - Main color/depth layouts come from `DirectGlFrameBridge.MainImages` (`DirectGlFrameBridge.java:28`), constructed in `FrameCoordinator` (`FrameCoordinator.java:1498–1501`, `MainFramePublicationCache` lines 4876–4890/4935–4936): color = `GllessFrameTarget.COLOR_RENDER_LAYOUT` = `VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL` (`GllessFrameTarget.java:103`), depth = `DEPTH_RENDER_LAYOUT` = `VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL` (line 109).
- If the composite draw instead binds a guest FBO that is not classified as the game main target, `renderTargetId != 0` and `submitDraw` takes the side path lines 484–492: `closeOpenMainRendering(cmd)` line 490 → `beginSideRendering(cmd, stack, fbo, targets)` line 491 → draw lines 510–534 → `finishSideRendering(cmd, stack, fbo)` in `finally` line 538. Production code provides both; which branch the GT bloom writeback takes at runtime is **UNKNOWN** from static source (depends on `FramebufferBindings.drawIsMain` / GL FBO name).

### 2.3 What the bloom FBO color0 (`drawFboColor0`) is

- In `VulkanDirectGlSink`, `FboRec` (`line 4561`) holds:
  - `FramebufferImage[] colorImages` line 4570; `colorImages[0]` is the image the census prints as `drawFboColor0`.
  - `FramebufferImage` record line 3841:
    ```java
    private record FramebufferImage(long handle, int format, int aspects, int layout,
                                    VulkanGlTexture externalTexture, int externalGlTextureId) {}
    ```
  - `fbo.color` / `fbo.colorView` also alias point 0 (lines 3209–3212, 3805–3808, 4564–4568).
- FboRec creation path: `VulkanDirectGlSink`’s `FramebufferOps.createFramebuffer(long[] colorTextureIds, long depthTextureId, int width, int height)` lines 3140–3226:
  - For each point, if `textureRecs.get(colorTextureId) != null`: uses `textures.existing((int) colorTextureId)` and `new FramebufferImage(colorTexture.image(), colorRec.format, COLOR, SHADER_READ_ONLY_OPTIMAL)` (lines 3187–3195).
  - Otherwise: resolves an external attachment `VulkanGlTexture ext = textures.existingExternal(id)` and stores `new FramebufferImage(ext.image(), ext.format(), COLOR, ext.samplingLayout(), ext, (int) colorTextureId)` (lines 3196–3204). Prior validation calls `resolveExternalColorAttachment((int) colorTextureId)` (lines 3168, 3747–3759), which triggers `DirectGlFrameBridge.publishFramebufferColorTexture` if needed.
- Which GL texture names feed this: `DirectGlFramebufferController.ensureSinkFramebuffer(int fboId)` lines 803–863 (guest FBOs allocated through the stub) or `ensureExternalSinkFramebuffer(int fboId)` lines 871–930 (game/mod framebuffers recorded in `FramebufferAttachmentTable`, e.g. GregTech/MC `net.minecraft.client.shader.Framebuffer` — comment lines 865–869). `ensureExternalSinkFramebuffer` reads `FramebufferAttachmentTable.current().colorSlot(fboId, slot)` lines 874–875/889/915; slot 0 is color0. `FramebufferAttachmentTable` is `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FramebufferAttachmentTable.java` (attachColor line 52, colorSlot line 129, framebufferOfTexture line 139).
- External publication image selection: `Lane2ImmediateRecorder.facet$publishFramebufferColorTexture(int glTextureName)` lines 10438–10459 → `facet$publishFramebufferColorTexture(int glTextureName, long knownIdentity, long[] knownReported)` lines 10470–10635:
  - `isMain` computed lines 10489–10491; `route = GllessFrameTarget.routeLabelForBinding(identity, isMain)` line 10492.
  - `GllessFrameTarget.routeLabelForBinding(long identity, boolean isMain)` (`GllessFrameTarget.java:4029–4037`): `"frame-image"` if `isMain || identity == 0L`, otherwise `pairLabelForIdentity(identity)` (`"default-pair"` / `"chain-pair"` per class comment lines 4022–4023).
  - Frame-image route yields `frameTarget.colorImage()/colorView()` lines 10529–10582 (and sets `mainColorSampled = true` at 10538).
  - Non-frame routes yield `offTarget.chainPairColorImage(identity)` / `chainPairColorView(identity)` lines 10598–10603 for `"chain-pair"`, or `offTarget.offTargetColorImage()/offTargetColorView()` lines 10604–10608 for the default pair.
  - Final publish call `owner.facet$publishFrameTexture(glTextureName, image, view, width, height)` line 10620; `FACET_FBO_TEXTURE_PUBLISHED` log lines 10622–10627.
- Therefore: **from code alone, the exact bloom FBO color0 Vulkan image handle/family is runtime data (`FboRec.colorImages[0].handle()`), not a static constant.** For a non-main bloom FBO attachment published via `"chain-pair"` it is the per-identity chain-pair color image; for `"default-pair"` the default off-target pair; for a sink-created texture record it is that texture’s sink-owned image. `drawFboColor0` is logged by the existing census only when a draw sampling texture id 3 resolves with a non-null `FboRec` (lines 847–868 and 956–957).
- `refreshStaleExternalAttachments(FboRec fbo)` lines 3761–3811 can replace a point’s `FramebufferImage` with a newly resolved live external wrapper: `resolveExternalColorAttachment(current.externalGlTextureId())` line 3776, update `fbo.colorImages[point]` lines 3799–3800 with `live.samplingLayout()`. It runs before side draws (`submitDraw` lines 357–360) and side clears (`recordFramebufferClear` lines 3286–3288).

### 2.4 Layout transitions on this path

All transitions below are direct code facts:

| Seat | Image | Transition |
|---|---|---|
| Frame publication | main color | `FrameCoordinator` constructs `MainImages` with `GllessFrameTarget.COLOR_RENDER_LAYOUT` = `COLOR_ATTACHMENT_OPTIMAL` unconditionally (`FrameCoordinator.java:1498–1501`, `4935–4936`; `GllessFrameTarget.java:103`). Main depth = `DEPTH_STENCIL_ATTACHMENT_OPTIMAL` (`GllessFrameTarget.java:109`). |
| `resumeMain` / `beginMainRendering` before a main draw (includes composite) | main color/depth | `vkCmdPipelineBarrier2` memory barrier, then `VulkanDynamicRendering.beginRendering(..., colorLayout, depthLayout, ...)` declaring `COLOR_ATTACHMENT_OPTIMAL` / `DEPTH_STENCIL_ATTACHMENT_OPTIMAL` (`VulkanDirectGlSink.java:1538–1555`). |
| `beginSideRendering` before a side draw (bloom FBO write) | fbo color points | External wrapper: `color.externalTexture().ensureHandBackLayout(cmd, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)` (`VulkanDirectGlSink.java:1587–1589`). Non-external: `transition(cmd, stack, color, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, SIDE_SAMPLING_STAGE, SIDE_SAMPLING_ACCESS, SIDE_COLOR_ATTACHMENT_STAGE, SIDE_COLOR_ATTACHMENT_ACCESS)` (lines 1591–1594; stages/access constants lines 1569–1578). Depth: `restingLayout(cmd, fbo.depth) → DEPTH_STENCIL_ATTACHMENT_OPTIMAL` lines 1597–1599. `beginRendering(..., COLOR_ATTACHMENT_OPTIMAL, DEPTH_STENCIL_ATTACHMENT_OPTIMAL, ...)` lines 1606–1608. |
| `finishSideRendering` after a side draw | fbo color points | External wrapper: `color.externalTexture().ensureSampledLayout(cmd)` line 1615 → transitions to `samplingLayout()` (`VulkanGlTexture.java:1017–1024`, `2670–2674`: `GENERAL` if pair image, else `SHADER_READ_ONLY_OPTIMAL`). Non-external: `COLOR_ATTACHMENT_OPTIMAL → SHADER_READ_ONLY_OPTIMAL` lines 1617–1620. Depth → `SHADER_READ_ONLY_OPTIMAL` lines 1632–1626. |
| `prepareExternalSamplers(...)` before a draw | every external sampler | If `foreignTransitionFrom(cmd.address(), sampler.image(), sampler.imageLayout()) != -1`, closes held main rendering (`closeOpenMainRendering`) and calls `ext.ensureSampledLayout(cmd)` (`VulkanDirectGlSink.java:3819–3838`); returns the wrapper if it is `main.colorImage()` (lines 3833–3834). |
| `submitDraw` finally | main image sampled during draw | `mainSampledTexture.ensureHandBackLayout(cmd, mainImages.colorLayout())` lines 540–541 (hands sampled main back to `COLOR_ATTACHMENT_OPTIMAL`). |
| `transition(...)` | any `FramebufferImage` | Builds `VkImageMemoryBarrier2` oldLayout→newLayout, `vkCmdPipelineBarrier2`, then `VulkanGlTexture.noteExternalForeignLayout(cmd, image.handle(), newLayout)` (`VulkanDirectGlSink.java:1652–1675`). |
| `FboRec` external refresh | fbo point | Stores new `FramebufferImage(..., live.samplingLayout(), ...)` (`VulkanDirectGlSink.java:3799–3800`). |
| Sampling descriptor layout | source sampler | `resolveSamplers` sets `resolved[i]` layout to `VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL` for sink-held sampled images (lines 806–807) or `texture.samplingLayout()` for registry/foreign textures (lines 897–898); `ResolvedSampler` record lines 761–766 holds `image`, `imageView`, `sampler`, `imageLayout`, `externalTexture`. |

Additional layout detail: `TextureCopyService.readImageRectangle` (used by `facet$patchMean`, C-03 dump, etc.) does its own barrier pair to/from a caller-supplied `restingLayout` (see §2.5). `VulkanGlTexture.ensureSampledLayout` and `ensureHandBackLayout` delegate to `transitionForeignLayout`; `samplingLayout()` returns `GENERAL` for pair images, `SHADER_READ_ONLY_OPTIMAL` otherwise.

### 2.5 Existing readback / pixel-census / frame-dump utilities in the codebase

There is **no existing generic bloom-content census or per-draw pixel census**. Existing utilities:

1. **Rectangular colour readback (synchronous, frame-boundary style)** — `TextureCopyService.readImageRectangle`:
   - `facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java:2509`
     `public int[] readImageRectangle(long image, int x, int y, int width, int height)` (defaults resting layout `GENERAL`).
   - `line 2520`: `public int[] readImageRectangle(long image, int x, int y, int width, int height, int restingLayout)`.
   - `line 2532`: mip-level overload `(long image, int x, int y, int width, int height, int restingLayout, int mipLevel)`.
   - Implementation lines 2532–2712: allocates host-visible/coherent `VkBuffer` transfer-dst (lines 2583–2615), `context.beginCommands()` (line 2617), barrier `restingLayout → TRANSFER_SRC_OPTIMAL` (lines 2632–2648), `vkCmdCopyImageToBuffer` (lines 2649–2650), barrier back `TRANSFER_SRC_OPTIMAL → restingLayout` (lines 2651–2667), `endCommands(...)` which waits on the fence (line 2668–2672), `vkMapMemory` (line 2675), bulk copy to `int[]` and optional R/B swap (lines 2683–2697).
   - Refuses a frame-target format class other than RGBA8/BGRA8 (lines 2542–2554); assumes 4-byte pixels otherwise.
   - Caveat: it is a **one-shot submission that waits** (`beginCommands`/`endCommands`); not safe as a mid-recording, mid-draw capture of an open frame command buffer. Branch commit `af7f526b6` (not on origin/main) explicitly describes `VulkanBackendAdapter.facet$readImageRectangle` as “a frame-boundary-only operation, never callable mid-draw.”
   - Delegates:
     - `CopyReadSide.facet$readImageRectangle(long image, int x, int y, int width, int height)` line 730 and layout overload line 737 → `textureCopyService.readImageRectangle(...)`.
     - `VulkanBackendAdapter.facet$readImageRectangle(long image, int x, int y, int width, int height)` lines 2323–2326 flushes deferred frame + `awaitIdle` first (`this.frameCoordinator.flushDeferredFrameAndAwaitIdle("readImageRectangle")` line 2324); layout overload lines 2328–2330 does not flush.
   - Callers:
     - `Lane2ImmediateRecorder.facet$patchMean(long image, int x, int y, int size)` lines 881–911 (64×64 mean, guards outside/borrowed/undefined; rejects borrowed frame target).
     - `CopyReadSide.facet$dumpOwnedImage(String stage, long image, String base, String identity, int width, int height)` lines 666–707 (full-image readback, PNG + mean/opaque line `FACET_CHAIN_FRAME_DUMP`).
     - `PresentSwapchain` present seat lines 1168–1219 (`FACET_PRESENT_PATCH`, `patchMean`), lines 1224–1234 (`FACET_SKY_PRESENT_PROBE` full frame `readImageRectangle`), lines 1240–1289 (`FACET_C03_MAIN_TARGET_DUMP` full frame readback + PNG + pure-colour census counts).
2. **Presented-frame PNG dump / readback**:
   - `Lane2ImmediateRecorder.FRAME_DUMP_DIR` line 3535 (`HarnessConfig.path("frameDumpDir")`), `FRAME_DUMP_EVERY` line 3549, `FRAME_DUMP_COUNT` line 3551.
   - `PresentSwapchain.dumpFrameIfRequested(int presented)` lines 1398–1422; requests `facet$dumpPresentedImage` at line 1421.
   - `PresentSwapchain.facet$dumpPresentedImage(Path)` lines 1474–1491 → `VulkanSwapchain.requestPresentedImageDump`; actual write `VulkanSwapchain.writePresentedImage(Path, long image, int imageIndex)` lines 779–830.
   - `VulkanSwapchain.readBackBlock(VulkanContext context, long image, int format, int width, int height, int x, int y, int blockWidth, int blockHeight)` lines 895–1033: staging buffer, `PRESENT_SRC_KHR → TRANSFER_SRC_OPTIMAL`, copy, back to `PRESENT_SRC_KHR`, map, byte-order conversion. Centre-sample helper `readBackMean` lines 877–891.
   - `Lane2ImmediateRecorder.CHAIN_FRAME_DUMP` line 4388 and `CHAIN_FRAME_DUMPS` line 4397 (owned chain-pair dumps via `facet$dumpOwnedImage`).
3. **In-command-buffer readback patterns (the template for a non-stalling mid-frame capture)**:
   - `PackAttachmentReadbackProbe` (`facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachmentReadbackProbe.java`): `captureOne(...)` records `attachments.copyReadRegionToBuffer(cmd, ...)` into a slot of a host-visible buffer during command recording (lines ~526–551), and `poll(int slot)` decodes previously recorded captures at the next frame head after the slot’s fence has completed (lines 576–611). Configured by `facet.debug.packAttachmentReadback*`, bounded regions/slots.
   - `PanoramaVulkanSink.recordStageCopy(MemoryStack stack, long image, int stageIndex)` lines 926–940: in-open-command-buffer `COLOR_ATTACHMENT_OPTIMAL → TRANSFER_SRC_OPTIMAL`, `vkCmdCopyImageToBuffer`, back to `SHADER_READ_ONLY_OPTIMAL`; decoded after `endCommands` at lines 944–971. Pure helper `PanoramaStageReadback` (mean helpers, flags).
   - `HudFrontFaceReadback` pure helper plus `Lane2ImmediateRecorder.facet$hudFrontFaceReadbackFront(...)` lines 9347–9384 and other composite-seat hooks (uses owner synchronous `facet$readImageRectangle` on images that are not the currently open draw).
   - `AtlasEstablishmentReadback` (`facet-vulkan/src/main/java/org/soutalab/facet/vulkan/AtlasEstablishmentReadback.java`): `onAtlasEstablished(...)` reads atlas levels with `VulkanGlTexture.facet$readLevel(level)` and writes PNGs; armed by `-Dfacet.vulkan.atlasReadback=<dir>`.
   - `BloomContentCensus` / `facet.debug.bloomContentCensus` exists only on branch `diag/1560-bloom-content-1978` (commit `af7f526b6`), **not on origin/main**. It is a pure helper (`distinct`, `litPixels`, `maxChannel`, `meanR/G/B`, centre rect, line format); its commit message says seat wiring is a follow-up and cites `facet$readImageRectangle` as frame-boundary-only.

## 3. Cheapest hook points for a pixel-content census

### 3.1 (a) Bloom FBO color0 (or composite sampler) census right before composite

Exact seats/values available:
1. Extract/stage draw (side-FBO draw) that samples main texture id 3:
   - `resolveSamplers` already sees the bound draw FBO `fbo` and logs `fbo.colorImages[0].handle()` at lines 847–868 / 956–957. If instrument needs the bloom FBO color0 identity, latch `fbo.colorImages[0]` (`handle`, `format`, `layout`, `externalGlTextureId`) at `submitDraw` after target resolution lines 345–373 (or at the existing census lines 847–850).
   - The image the next composite actually samples is `ResolvedSampler.image()` for the composite draw (`resolveSamplers` lines 890–898; `ResolvedSampler` record lines 761–766), with declared layout `sampler.imageLayout()`.
2. Cheapest pre-composite capture seat:
   - In `VulkanDirectGlSink.submitDraw`, mainTarget branch, after `samplers = resolveSamplers(...)` (line 381), `mainImages = DirectGlFrameBridge.mainImages()` (line 480), and `prepareExternalSamplers(cmd, samplers, mainImages)` (line 481), before `ensureMainRendering(cmd, stack, main)` (line 508). At this point the composite's source sampler list and image handles are in local `samplers[]`, and any external sampler has just been moved to its `samplingLayout()` by line 481.
   - For a capture-held composite, the same point is `emitHeldMainDraw` before `ensureMainRendering(cmd, stack, main)` at line 707. Note held draw stores `samplerSet` handle, not the `ResolvedSampler[]` array; to identify its source image there, either persist the sampler seats alongside the held entry or track the last bloom FBO image / last drawFboColor0 handle from earlier.
   - To copy a region without stalling, record `vkCmdPipelineBarrier2` (layout `sampler.imageLayout()`/current resting layout → `TRANSFER_SRC_OPTIMAL`), `vkCmdCopyImageToBuffer` into a persistent host-visible staging buffer, and barrier back to the same layout, then decode at a frame boundary after the frame submission completes (PackAttachmentReadbackProbe `poll` pattern, or PresentSwapchain seat). **Do not call `TextureCopyService.readImageRectangle` synchronously inside the open frame recording**: it submits a separate command buffer and waits, and cannot see commands still open in the frame buffer.
   - Do not record a barrier while the held main dynamic-rendering instance is open: `DirectGlFrameBridge` comment lines 119–121 explicitly says a barrier or pass begin recorded inside the converter’s dynamic rendering instance is invalid (VUID 09553/09556/09586). Close first via `closeOpenMainRendering(cmd)` (lines 1499–1505), then record transfer; next main entrance reopens via `ensureMainRendering` (lines 1335–1348). If the preceding draw was a side draw, `finishSideRendering` already ended its rendering at line 1612.
   - Image family warning: `framebufferImage.format()` may be any format; `TextureCopyService` only supports 4-byte UNORM assumptions (lines 2542–2554), and `readImageRectangle` takes one rectangle per copy. A 16×16 sparse grid is not a single copy region: it requires either copying a larger centre rectangle and sampling the grid on CPU, or 256 small copies (each with layout barriers).

### 3.2 (b) Main color image census right after composite

Exact seats:
- Direct (non-held) main draw: inside `VulkanDirectGlSink.submitDraw`, main target branch, immediately after `vkCmdDrawIndexed` lines 530–531 or `vkCmdDraw` lines 533–534 (inside the `try`, before `finally` line 536).
  - Destination image = `DirectGlFrameBridge.MainImages mainImages.colorImage()` (line 480; record fields `MainImages` line 28), resting layout = `mainImages.colorLayout()` (declared `COLOR_ATTACHMENT_OPTIMAL` for main, `FrameCoordinator.java:4935–4936`, `GllessFrameTarget.java:103`).
  - Capture-held composite: same seat in `emitHeldMainDraw` after `vkCmdDrawIndexed` lines 746–747 / `vkCmdDraw` lines 749–750.
- Because the main rendering instance is held open across main draws (coalesced bracket; see class comments lines 1285–1325), record the post-composite health copy by first calling `closeOpenMainRendering(cmd)` (line 1499; records `VulkanDynamicRendering.endRendering`), then barrier `COLOR_ATTACHMENT_OPTIMAL → TRANSFER_SRC_OPTIMAL`, `vkCmdCopyImageToBuffer` into a staging buffer, then barrier back to `mainImages.colorLayout()` (`COLOR_ATTACHMENT_OPTIMAL`) so the next main entrance's `ensureMainRendering`/`resumeMain` (lines 1335–1348, 1532–1555) sees the declared layout. The next main draw will reopen the bracket.
- Alternative lower-risk boundary seat (not exactly “immediately after composite” in command order but already used by existing instruments): at the present seat in `PresentSwapchain` lines 1224–1234 / 1240–1289 read `funnel.frameTarget.colorImage()` with `funnel.frameTarget.colorImageLayout()`, or use `facet$patchMean` lines 881–911. This observes the frame image after everything recorded later in the frame too, so it cannot distinguish “composite wrote black” from “a later clear/blit overwrote main”; the in-command-buffer copy at the post-draw seat is the seat that can.
- A census over a centre rectangle can be done exactly as `TextureCopyService` does: staging buffer + `vkCmdCopyImageToBuffer` + map; compute distinct RGB, max channel, nonzero/lit fraction in Java. Existing helper formulas in `CopyReadSide.facet$dumpOwnedImage` (lines 676–687) and branch `BloomContentCensus` (not on main) show the shape. Remember readback byte order: `TextureCopyService` swaps R/B unless image class is BGRA (`line 2545`); VulkanSwapchain handles format-based swap lines 988–1008.

### 3.3 (c) Composite pass identity

Seats with all identifiers:
- **`DirectGlDrawAssembler.submit(...)`** lines 1694–1758 (before `sink.submitDraw`):
  - Guest bound draw FBO id `fboId` (line 1696), `boundDrawIsGameMainTarget(fboId)` classification (line 1713), `renderTargetId` (1697/1729), guest program record `program` (fields in `DirectGlRecords.Program`; sampler units `program.samplerUnits`; `guestNames` line 1700; resolved sampler sink ids via `resolveSamplerTextures` lines 1737–1739), `activeSinkHandle` line 1732.
  - Source image handles only appear after resolution inside the sink (`resolveSamplers`) or in `samplerResolveFields` if `GlProbeSamplerResolveLog` is enabled (lines 1740–1742).
- **`VulkanDirectGlSink.submitDraw(...)`** lines 326–548:
  - `state.programHandle()` / `ProgramRec program` (line 336; `ProgramRec` lines 4602–4615 includes `vertexModule`, `fragmentModule`, `geometryModule`, `samplerCount`, `samplerTextures`, `samplerDims`, `fragmentOutputs`), `pipeline` handle line 387, `drawLayout` line 427, `samplerSet` line 435, `drawState` line 384, `draw` (vertex/index counts/first etc.).
  - Destination: `mainTarget` line 343; `main` (`ActiveRenderTargets`) lines 344/355 with attachment view handles/formats/load/store (see `ActiveRenderTargets`), main image handles/layouts `DirectGlFrameBridge.MainImages` line 480/1551 (`colorImage`, `colorLayout`, `depthImage`, `depthLayout`, `stencilAttached`). For side FBO: `FboRec fbo` line 345; `fbo.colorImages[0].handle()/format()/layout()/externalGlTextureId()` lines 3841–3842 / 4570; `fbo.depth` similarly; `targets` (`effectiveTargets(fbo)`) line 367.
  - Source: `ResolvedSampler[] samplers` from line 381; each record has `image`, `imageView`, `sampler`, `imageLayout`, `externalTexture` (lines 761–766). Guest sink sampler ids are in `program.samplerTextures[i]` (assigned by assembler `setProgramSamplerTextures`, line 1738; `ProgramRec.samplerTextures` line 4614).
  - Render pass identity: no `VkRenderPass`; dynamic rendering call in `resumeMain` lines 1552–1555 (`VulkanDynamicRendering.beginRendering`, implementation lines 59–111) or `beginSideRendering` lines 1606–1608. Pipeline was built for target formats via `pipelineFor(...)` line 387; no render-pass object exists (`VulkanDynamicRendering.java:29–30`). Logging `pipeline`, `drawLayout`, `samplerSet`, target view handles/formats, and the `imageLayout` values passed to `beginRendering` is the available pass identity.
  - On the composite draw, the existing `facet$bloomCensus` will print nothing if the sampler id is not 3, and on a main-target draw `fbo == null` so `drawFboColor0` is `0x0`; the new identity log must therefore sit at `submitDraw` (all samplers/draws) or at the assembler submit, not rely on the id-3-only census.

## 4. `FacetDebugFlags` pattern and contract test

Files:
- `facet-core/src/main/java/org/soutalab/facet/core/FacetDebugFlags.java`
  - `REGISTERED_PROPERTIES = Set.of(...)` lines 87–~230; `facet.debug.bloomCensus` at line 160.
  - `MAX_DIRECT_PROPERTIES = 144` line 77. Basis comment lines 20–24 gives formula `ceil(registered / 16) * 16 + 16` (comment currently says basis 122 keys; the set currently has 123 string keys plus `PROBES_PROPERTY` = 124 entries, which also yields 144 by the formula).
  - `PROBES_PROPERTY = "facet.debug.probes"` line 80.
- `facet-core/src/main/java/org/soutalab/facet/core/DebugProps.java`
  - `public static boolean bool(String name)` line 31 (defaults off); `bool(String name, boolean defaultValue)` line 36; grammar: `"1"`/`"true"` on, `"0"`/`"false"` off, unset/unknown → default.
- `facet-core/src/test/java/org/soutalab/facet/core/FacetDebugFlagsContractTest.java`
  - `bloomCensusKeyIsARegisteredDirectProperty()` lines 128–135 asserts `FacetDebugFlags.REGISTERED_PROPERTIES.contains("facet.debug.bloomCensus")`.
  - `directPropertyCeilingFollowsTheRegistrationFormula()` lines 159–170 asserts `MAX_DIRECT_PROPERTIES == ((registered + 15) / 16) * 16 + 16`.
  - `directFacetPropertiesStayWithinMinimalSetCeiling()` lines 172–240 scans `facet-core`, `facet-vulkan`, `forge122` `src/main` Java sources (excluding `FacetDebugFlags.java`) with regexes:
    - direct literal reads: `System.getProperty`, `Boolean.getBoolean`, `Integer.getInteger`, `Long.getLong`, `(org.soutalab.facet.core.)?DebugProps.bool` with `"facet.*"` (lines ~44–49);
    - constant reads: same readers taking a static final String constant matching `static final String NAME = "facet.*";` (resolved per-file or qualified by class, lines ~52–55 / 192–229);
    - asserts every discovered key is registered and total ≤ `MAX_DIRECT_PROPERTIES`.
  - `registryShapeIsTheSanctionedNamespace()` verifies keys start with `facet.`, no spaces, immutable set.
- Pattern for adding a new flag:
  1. Direct property: add exact key string to `FacetDebugFlags.REGISTERED_PROPERTIES`. Read with `DebugProps.bool("facet.debug.<name>")` (or a `public static final String PROPERTY = "facet.debug.<name>";` then `DebugProps.bool(PROPERTY)`; the constant must match the contract regex). Add a contract test method asserting `REGISTERED_PROPERTIES.contains(...)` (as in lines 128–135).
  2. If crossing a 16-key boundary, update `MAX_DIRECT_PROPERTIES` to the formula value (and record the basis comment) — never hand-raise otherwise.
  3. Optional tunables/limits can instead be probe tokens read via `FacetDebugFlags.probeBool/probeInt/probeLong/probeString` under `-Dfacet.debug.probes=...` (e.g. `packAttachmentReadbackDumpLimit`, `hudFrontFaceReadback...`), which are not separate direct keys in `REGISTERED_PROPERTIES`; their constants are not matched by the direct-reader regex. Existing precedent: `PanoramaStageReadback.isEnabled()` uses `DebugProps.bool(PROPERTY, false) || FacetDebugFlags.probeBool(PROPERTY)`; `HudFrontFaceReadback` uses direct `PROPERTY` plus probe tokens for limit/frame/rect.

## 5. Unknowns / unverified

- The actual guest-side sequence in GTCEu `BloomEffectUtil` / `Shaders.renderFullImageInFBO` (FBO names, whether the final composite binds main FBO or a guest FBO, which texture names are sampled in the extraction and composite passes, whether vertices are immediate-mode or VBO) is **not in this repository**; only comments/reflective validator references exist.
- Which exact runtime branch the GT final composite takes (`DirectGlDrawAssembler.submit` main remap vs side FBO; immediate Lane 2 refusal path vs Lane 3 mod program path) is **UNKNOWN** from code alone; the code shows the Lane 2 path explicitly refuses a mod program (`Lane2ImmediateRecorder.java:13450–13465` comment and gate), so a mod-program draw is routed to the direct-GL converter (Lane 3) path documented in §2.2.
- The exact Vulkan image handle/family behind `drawFboColor0` for the GT bloom FBO at runtime depends on `FramebufferAttachmentTable` identity/route/publication state (`frame-image`/`default-pair`/`chain-pair`) and is **UNKNOWN** statically; the code only defines how it is selected.
- Whether any later clear/blit overwrites main after composite is not observed by the existing `5a6efdd97` census; no existing tick in origin/main logs that.
