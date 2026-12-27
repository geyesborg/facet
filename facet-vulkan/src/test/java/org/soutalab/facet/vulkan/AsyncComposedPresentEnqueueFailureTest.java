package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hal.AsyncComputeQueue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

/**
 * Issue #6862: the async composed present used to mark its image initialized before the
 * enqueue/submit and let an enqueue exception escape, stranding the acquired swapchain image
 * (core Vulkan cannot hand it back, so repeated failures exhaust the image set and hang the
 * acquire). The enqueue failure contract is executed directly through its package-private seam,
 * a queued Hi-Z reduction failure after a successful enqueue is exercised through a fake
 * reduction on the context, the worker's initialization confirmation is executed through the
 * real submitter and verdict consumer, and the device-bound cut-over wiring is pinned by source
 * shape (AGENTS.md).
 */
class AsyncComposedPresentEnqueueFailureTest {

    private static final String SWAPCHAIN =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java";

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static int intField(Object target, String name) throws Exception {
        return ((Number) field(target, name)).intValue();
    }

    private static VulkanSwapchain swapchainShell(int imageCount) throws Exception {
        VulkanSwapchain swapchain = TestInstances.allocate(VulkanSwapchain.class);
        setField(swapchain, "imageInitialized", new boolean[imageCount]);
        setField(swapchain, "imageInitializationFailed", new boolean[imageCount]);
        setField(swapchain, "imageInitializationWanted", true);
        return swapchain;
    }

    private static AsyncPresentSubmitter<String, String> composedSubmitter(int presentResult,
            Throwable submitFailure) {
        return new AsyncPresentSubmitter<>(
                (batch, entries) -> null,
                (borrowed, renderFinished) -> VK_SUCCESS,
                (batch, entries) -> {},
                borrowed -> null,
                new AsyncPresentSubmitter.ComposedPresentOps() {
                    @Override
                    public Throwable submit(long cmd, long acquire, long rf, long fence) {
                        return submitFailure;
                    }

                    @Override
                    public int present(long swapchain, int imageIndex, long rf) {
                        return presentResult;
                    }
                });
    }

    private static void consumeVerdicts(VulkanSwapchain swapchain) throws Exception {
        Method consume = VulkanSwapchain.class.getDeclaredMethod("facet$consumeAsyncPresentVerdicts");
        consume.setAccessible(true);
        consume.invoke(swapchain);
    }

    @Test
    void enqueueFailureRetiresTheAcquiredImageAndRecordsInitializationFailure() throws Exception {
        VulkanSwapchain swapchain = swapchainShell(3);
        // Pre-set as if the previous present succeeded: the failure must clear both verdict flags.
        setField(swapchain, "lastPresentSubmitDone", true);
        setField(swapchain, "lastPresentSucceeded", true);
        AtomicInteger drains = new AtomicInteger();
        RuntimeException failure = new IllegalStateException("async present queue stalled");

        String error = swapchain.facet$handleAsyncComposedEnqueueFailure(1, true, failure,
                drains::incrementAndGet);

        assertNotNull(error);
        assertTrue(error.contains("could not be enqueued"), error);
        assertTrue(error.contains("async present queue stalled"), error);
        assertFalse(swapchain.lastPresentSubmitDone(), "a failed enqueue did not submit");
        assertFalse(swapchain.lastPresentSucceeded(), "a failed enqueue did not present");
        assertTrue(swapchain.rebuildNeeded(),
                "an acquired image that cannot be presented retires the swapchain");
        assertTrue(swapchain.outOfDate(), "the retired generation is out of date");
        assertEquals(1L, swapchain.abandonedAcquisitions(),
                "the acquired image is retired through the rebuild, never left stranded");
        assertEquals(1, drains.get(), "the retirement drains the queue before the rebuild");
        boolean[] initialized = (boolean[]) field(swapchain, "imageInitialized");
        boolean[] failed = (boolean[]) field(swapchain, "imageInitializationFailed");
        assertFalse(initialized[1], "an unsubmitted initialization variant stays unset");
        assertTrue(failed[1], "the initialization failure is recorded against the image");
        assertEquals(1, intField(swapchain, "imageInitializationFailures"));
        assertEquals(0, intField(swapchain, "imagesInitializedCount"));
    }

    @Test
    void nonInitializationEnqueueFailureStillRetiresWithoutRecordingAnInitFailure() throws Exception {
        VulkanSwapchain swapchain = swapchainShell(2);
        AtomicInteger drains = new AtomicInteger();

        String error = swapchain.facet$handleAsyncComposedEnqueueFailure(0, false,
                new LinkageError("simulated linkage failure"), drains::incrementAndGet);

        assertTrue(error.contains("simulated linkage failure"), error);
        assertFalse(swapchain.lastPresentSubmitDone());
        assertFalse(swapchain.lastPresentSucceeded());
        assertTrue(swapchain.rebuildNeeded());
        assertEquals(1L, swapchain.abandonedAcquisitions());
        assertEquals(1, drains.get());
        boolean[] initialized = (boolean[]) field(swapchain, "imageInitialized");
        boolean[] failed = (boolean[]) field(swapchain, "imageInitializationFailed");
        assertFalse(initialized[0]);
        assertFalse(failed[0], "a normal present did not run the initialization variant");
        assertEquals(0, intField(swapchain, "imageInitializationFailures"));
        assertEquals(0, intField(swapchain, "imagesInitializedCount"));
    }

    @Test
    void queuedHiZReductionFailureAfterEnqueuePropagatesWithoutRetiringTheQueuedPresent() throws Exception {
        AtomicInteger submits = new AtomicInteger();
        AtomicInteger presents = new AtomicInteger();
        AsyncPresentSubmitter<String, String> submitter = new AsyncPresentSubmitter<>(
                (batch, entries) -> null,
                (borrowed, renderFinished) -> VK_SUCCESS,
                (batch, entries) -> {},
                borrowed -> null,
                new AsyncPresentSubmitter.ComposedPresentOps() {
                    @Override
                    public Throwable submit(long cmd, long acquire, long rf, long fence) {
                        submits.incrementAndGet();
                        return null;
                    }

                    @Override
                    public int present(long swapchain, int imageIndex, long rf) {
                        presents.incrementAndGet();
                        return VK_SUCCESS;
                    }
                });
        try {
            VulkanContext context = TestInstances.allocate(VulkanContext.class);
            setField(context, "asyncPresentSubmitter", submitter);
            setField(context, "asyncComputeQueue", TestInstances.allocate(AsyncComputeQueue.class));
            ArrayDeque<Runnable> reductions = new ArrayDeque<>();
            IllegalStateException hiZFailure = new IllegalStateException("async HiZ submit failed");
            AtomicBoolean reductionRan = new AtomicBoolean();
            reductions.addLast(() -> {
                reductionRan.set(true);
                throw hiZFailure;
            });
            setField(context, "submittedHiZReductions", reductions);

            context.facet$enqueueAsyncComposedPresent(0x6862L, 0x200L, 1, 0x300L, 0x400L, 0x500L, false);

            assertFalse(reductionRan.get(),
                    "the enqueue path does not run queued Hi-Z reductions inside its failure scope");
            assertEquals(1, reductions.size(),
                    "the queued reduction waits for the caller's post-enqueue drain");
            submitter.awaitIdle();
            assertEquals(1, submits.get(), "the present job was handed to the worker by the enqueue");
            assertEquals(1, presents.get(),
                    "the already-enqueued present still runs even though the Hi-Z reduction failed");

            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    context::facet$drainSubmittedHiZReductions);
            assertSame(hiZFailure, thrown,
                    "the queued Hi-Z reduction failure propagates as itself, not as an enqueue failure");
            assertTrue(reductionRan.get());
            assertTrue(reductions.isEmpty(), "the failing reduction was drained, not retried");
        } finally {
            submitter.close();
        }
    }

    @Test
    void workerSubmitSuccessMarksTheImageInitializedWhenItsVerdictIsConsumed() throws Exception {
        AsyncPresentSubmitter<String, String> submitter = composedSubmitter(VK_SUCCESS, null);
        try {
            submitter.enqueueComposed(null, null, 0x6862L, 0x200L, 2, 0x300L, 0x400L, 0x500L,
                    true, null);
            submitter.awaitIdle();
            VulkanContext context = TestInstances.allocate(VulkanContext.class);
            setField(context, "asyncPresentSubmitter", submitter);
            VulkanSwapchain swapchain = swapchainShell(3);
            setField(swapchain, "context", context);
            setField(swapchain, "swapchain", 0x6862L);

            consumeVerdicts(swapchain);

            boolean[] initialized = (boolean[]) field(swapchain, "imageInitialized");
            boolean[] failed = (boolean[]) field(swapchain, "imageInitializationFailed");
            assertTrue(initialized[2],
                    "the worker's successful submission confirms the initialization variant");
            assertFalse(failed[2]);
            assertEquals(1, intField(swapchain, "imagesInitializedCount"));
            assertEquals(0, intField(swapchain, "imageInitializationFailures"));
        } finally {
            submitter.close();
        }
    }

    @Test
    void retiredGenerationInitializationVerdictIsDiscarded() throws Exception {
        AsyncPresentSubmitter<String, String> submitter = composedSubmitter(VK_SUCCESS, null);
        try {
            submitter.enqueueComposed(null, null, 0x1111L, 0x200L, 1, 0x300L, 0x400L, 0x500L,
                    true, null);
            submitter.awaitIdle();
            VulkanContext context = TestInstances.allocate(VulkanContext.class);
            setField(context, "asyncPresentSubmitter", submitter);
            VulkanSwapchain swapchain = swapchainShell(3);
            setField(swapchain, "context", context);
            setField(swapchain, "swapchain", 0x2222L);

            consumeVerdicts(swapchain);

            boolean[] initialized = (boolean[]) field(swapchain, "imageInitialized");
            assertFalse(initialized[1], "a verdict from a retired swapchain generation is ignored");
            assertEquals(0, intField(swapchain, "imagesInitializedCount"));
        } finally {
            submitter.close();
        }
    }

    @Test
    void theAsyncBranchEnqueuesBeforeClaimingSuccessOrMarkingInitialized() throws Exception {
        String source = Files.readString(findRepoFile(SWAPCHAIN)).replace("\r\n", "\n");
        String branch = asyncComposedBranch(source);

        int tryAt = branch.indexOf("try {");
        int enqueueAt = branch.indexOf("facet$enqueueAsyncComposedPresent(");
        int catchAt = branch.indexOf("catch (RuntimeException | LinkageError enqueueFailure)");
        int failureAt = branch.indexOf("facet$handleAsyncComposedEnqueueFailure(");
        int presentedIndexAt = branch.indexOf("this.lastPresentedImageIndex = index.get(0);");
        int submitDoneAt = branch.indexOf("this.lastPresentSubmitDone = true;");
        assertTrue(tryAt >= 0 && enqueueAt > tryAt,
                "the enqueue runs inside the try that catches backpressure/device-lost/shutdown throws");
        assertTrue(catchAt > enqueueAt && failureAt > catchAt,
                "the catch records the failure through the shared enqueue-failure contract");
        assertTrue(presentedIndexAt > catchAt && submitDoneAt > presentedIndexAt,
                "success is claimed only after the enqueue returned");
        assertFalse(branch.contains("markImageInitialized("),
                "the image is never marked initialized before the worker confirms the submission");

        int consumeStart = source.indexOf("private void facet$consumeAsyncPresentVerdicts(");
        int consumeEnd = source.indexOf("private int acquireNextImage(", consumeStart);
        assertTrue(consumeStart >= 0 && consumeEnd > consumeStart, "the verdict consumer is bounded");
        String consume = source.substring(consumeStart, consumeEnd);
        assertTrue(consume.contains("v.initializedImageIndex >= 0 && v.swapchainHandle == this.swapchain"),
                "the worker's initialization confirmation is applied only to this generation");
        assertTrue(consume.contains("markImageInitialized(v.initializedImageIndex)"),
                "the confirmation marks the initialized image");
    }

    @Test
    void hiZReductionDrainRunsOutsideTheEnqueueFailureCatch() throws Exception {
        String source = Files.readString(findRepoFile(SWAPCHAIN)).replace("\r\n", "\n");
        String branch = asyncComposedBranch(source);

        int tryAt = branch.indexOf("try {");
        int enqueueAt = branch.indexOf("facet$enqueueAsyncComposedPresent(");
        int catchAt = branch.indexOf("catch (RuntimeException | LinkageError enqueueFailure)");
        int failureAt = branch.indexOf("facet$handleAsyncComposedEnqueueFailure(");
        int drainAt = branch.indexOf("facet$drainSubmittedHiZReductions(");
        assertTrue(tryAt >= 0 && enqueueAt > tryAt && catchAt > enqueueAt,
                "only the composed-present enqueue runs inside the enqueue-failure try");
        assertTrue(failureAt > catchAt && drainAt > failureAt,
                "the Hi-Z reduction drain runs after the enqueue-failure catch returns");
        assertFalse(branch.substring(tryAt, catchAt).contains("facet$drainSubmittedHiZReductions("),
                "no Hi-Z reduction runs inside the enqueue-failure try");
        assertEquals(drainAt, branch.lastIndexOf("facet$drainSubmittedHiZReductions("),
                "the drain appears once, outside the enqueue-failure handling");
        int presentedIndexAt = branch.indexOf("this.lastPresentedImageIndex = index.get(0);");
        assertTrue(drainAt < presentedIndexAt,
                "the present is only claimed as successful after both enqueue and Hi-Z drain return");
    }

    private static String asyncComposedBranch(String source) {
        int start = source.indexOf("private String facet$presentImage(");
        int end = source.indexOf("private static final int CACHED_PRESENT_IMAGE_INDICES", start);
        assertTrue(start >= 0 && end > start, "facet$presentImage is bounded");
        String body = source.substring(start, end);
        int branchStart = body.indexOf("if (!FRESH_SEMAPHORES && !syncDiagnosticsDue");
        int branchEnd = body.indexOf("this.presentWaitSemaphores[0] =", branchStart);
        assertTrue(branchStart >= 0 && branchEnd > branchStart, "the async composed branch is bounded");
        return body.substring(branchStart, branchEnd);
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
}
