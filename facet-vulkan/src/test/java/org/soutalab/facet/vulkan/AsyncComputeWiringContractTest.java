package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Wiring pins for v0.4.1 #10b Slice 1: verifies that {@code VulkanContext} consults
 * {@link QueueFamilySelection#chooseDedicatedComputeQueueFamily}, allocates 2 queue create infos
 * only when dedicated compute is requested, guards on {@code timelineSemaphoreSupported}, wires
 * cross-queue timeline waits into {@code submitChunk} without chaining duplicate
 * {@code VkTimelineSemaphoreSubmitInfo} structs, tears down {@code AsyncComputeQueue} before
 * {@code vkDestroyDevice}, and registers {@code computeTimeline} in {@code docs/synchronization.md}.
 */
class AsyncComputeWiringContractTest {

    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";
    private static final String ASYNC_QUEUE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/AsyncComputeQueue.java";
    private static final String LANE1 =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";
    private static final String COORDINATOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java";
    private static final String SYNC_DOC = "docs/synchronization.md";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }

    @Test
    void contextSelectsAndCreatesDedicatedComputeQueueWithCompatibilityGuard() throws IOException {
        String source = read(CONTEXT);
        assertTrue(source.contains("QueueFamilySelection.chooseDedicatedComputeQueueFamily("),
                "createLogicalDevice must consult QueueFamilySelection.chooseDedicatedComputeQueueFamily");
        assertTrue(source.contains("FacetDebugFlags.probeString(\"facet.vulkan.asyncCompute\")"),
                "async compute switch must use FacetDebugFlags.probeString to respect MAX_DIRECT_PROPERTIES");
        assertTrue(source.contains("VkDeviceQueueCreateInfo.calloc(\n                    this.dedicatedComputeQueueRequested ? 2 : 1, stack)"),
                "device creation must request 2 queue infos only when dedicated compute is requested");
        assertTrue(source.contains("FACET_ASYNC_COMPUTE mode="),
                "startup must emit the FACET_ASYNC_COMPUTE diagnostic line");
        assertTrue(source.contains("new org.soutalab.facet.vulkan.hal.AsyncComputeQueue("),
                "createQueueAndCommandPool must instantiate AsyncComputeQueue when active");
    }

    @Test
    void contextIntegratesComputeQueueInQuiescenceSubmitAndTeardown() throws IOException {
        String source = read(CONTEXT);
        assertTrue(source.contains("this.asyncComputeQueue.isIdle()"),
                "facet$isSubmissionCompleted must include asyncComputeQueue quiescence");
        assertTrue(source.contains("public void facet$addGraphicsTimelineWait("),
                "VulkanContext must expose cross-queue timeline wait registration for graphics batches");
        assertTrue(source.contains("if (attachWaitTimeline || attachSignalTimeline)"),
                "submitChunk must build a single VkTimelineSemaphoreSubmitInfo when both wait and signal apply");

        int asyncDelete = source.indexOf("this.asyncComputeQueue.delete(ringDrained);");
        int destroyDevice = source.indexOf("vkDestroyDevice(this.device, null);");
        assertTrue(asyncDelete > 0 && destroyDevice > asyncDelete,
                "asyncComputeQueue.delete must run before vkDestroyDevice");
    }

    @Test
    void asyncComputeQueueOwnsDedicatedTimelineAndSynchronizationDocRegistersIt() throws IOException {
        String queueSource = read(ASYNC_QUEUE);
        assertTrue(queueSource.contains("new FrameTimeline(device)"),
                "AsyncComputeQueue must own its own FrameTimeline (one queue = one timeline)");
        assertTrue(queueSource.contains("VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT"),
                "AsyncComputeQueue must create its own resettable command pool");
        assertTrue(queueSource.contains("quarantinedCommandBuffers"),
                "AsyncComputeQueue must quarantine unconfirmed command buffers on timeout/failure");

        String syncDoc = read(SYNC_DOC);
        assertTrue(syncDoc.contains("computeTimeline") && syncDoc.contains("AsyncComputeQueue"),
                "docs/synchronization.md must register computeTimeline per Rule R1");
    }

    @Test
    void onlyPyramidReductionMovesToCompute() throws IOException {
        String lane = read(LANE1);
        String seed = lane.substring(lane.indexOf("LongConsumer recordHiZBuild("),
                lane.indexOf("private void recordHiZLevels("));
        String reduction = lane.substring(lane.indexOf("private synchronized void submitHiZReduction("),
                lane.indexOf("private void waitForHiZ("));

        assertTrue(seed.contains("target.depthImage(), depthAspect, 1"));
        assertTrue(seed.contains("general, depthLayout, compute, allCommands"));
        assertTrue(seed.contains("recordHiZLevels(commandBuffer, stack, image, slot, 0, split ? 1 : image.levels)"));
        assertTrue(reduction.contains("VkCommandBuffer commandBuffer = async.beginCommands()"));
        assertTrue(reduction.contains("recordHiZLevels(commandBuffer, stack, image, slot, 1, image.levels)"));
        assertFalse(reduction.contains("depthImage()"));
        assertTrue(lane.contains("VK10.VK_IMAGE_USAGE_SAMPLED_BIT | VK10.VK_IMAGE_USAGE_STORAGE_BIT, levels > 1"));
        assertTrue(lane.contains("shareWithCompute && context.hasDedicatedComputeQueue()"));
        assertTrue(lane.contains("stack.ints(context.queueFamilyIndex(), context.computeQueueFamilyIndex())"));
    }

    @Test
    void fallbackRetainsAllMipsOnGraphicsAndPublishesWithoutCompute() throws IOException {
        String lane = read(LANE1);
        assertTrue(lane.contains("boolean split = async != null && image.levels > 1;"));
        assertTrue(lane.contains("recordHiZLevels(commandBuffer, stack, image, slot, 0, split ? 1 : image.levels)"));
        assertTrue(lane.contains("image.built = true;\n        hiZValid = !hiZGuarded;\n        return null;"));
        assertTrue(lane.contains("if (source.computeValue != 0L)"));
        assertTrue(lane.contains(".sharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE)"));
    }

    @Test
    void graphicsAndComputeWaitOnEachOthersOwnedSignals() throws IOException {
        String coordinator = read(COORDINATOR);
        int finish = coordinator.indexOf("void facet$finishFrameBuffer()");
        assertTrue(coordinator.indexOf("this.facet$submitSlotDeferred(", finish)
                < coordinator.indexOf("this.context.facet$afterHiZSeedSubmit(hiZReduction)", finish));

        String context = read(CONTEXT);
        int flush = context.indexOf("public void facet$flushBatchedSubmits()");
        int submit = context.indexOf("Throwable submitError = submitBatch(batch, entries);", flush);
        int handoff = context.indexOf("reduction.accept(batch.timelineValue);", flush);
        assertTrue(submit > flush && handoff > submit);
        assertTrue(context.substring(submit, handoff).contains("if (submitError != null)"));
        assertTrue(context.contains("lastChunk && batch.timelineValue > 0L ? this.frameTimeline.semaphore()"));

        String lane = read(LANE1);
        assertTrue(lane.contains("async.submit(commandBuffer, context.frameTimeline().semaphore(),"));
        assertTrue(lane.contains("graphicsValue, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT"));
        assertTrue(lane.contains("context.asyncComputeQueue().timelineSemaphore(), image.computeValue, stages"));
        assertTrue(lane.contains("waitForHiZ(source, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT"));
        assertTrue(lane.contains("| VK10.VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT);"));
        assertTrue(lane.contains("waitForHiZ(image, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);"));
        assertTrue(lane.contains("context.facet$awaitHiZDescriptors(bound.computeValue);"));

        String queue = read(ASYNC_QUEUE);
        assertTrue(queue.contains(".pSignalSemaphores(stack.longs(this.timeline.semaphore()))"));
        assertTrue(queue.contains("vkQueueSubmit(this.queue, submitInfo, VK_NULL_HANDLE)"));
    }
}
