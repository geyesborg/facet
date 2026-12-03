package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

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
}
