package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hal.PresentEngine;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

/**
 * Contract tests for the Phase 1 pre-submit barrier separating CPU-side deferred pack recording /
 * cold shader compilation ({@code Facet-Pack-Worker} -> {@code Facet-PresentSubmit}) from the
 * bounded 5s GPU-execution wait ({@code vkWaitSemaphores} / {@code vkWaitForFences}).
 *
 * <p>Regression guard for Anomaly A (q-facet-shadow-0134 / PR #4232 comment 7986678675):
 * {@code facet$enqueueAsyncBatchAndPresent} pre-allocates {@code batch.timelineValue} before
 * {@code vkQueueSubmit}. When cold Mesa cache compilation on {@code Facet-Pack-Worker} parked
 * {@code Facet-PresentSubmit} inside {@code submitBatch} for &gt;5s, {@code Client thread}'s
 * {@code facet$awaitDeferredEntryTimeline} started its 5s GPU-hang timer before
 * {@code vkQueueSubmit} had even run, latching {@code VulkanContext.usable = false}.
 */
class DeferredBatchPreSubmitBarrierContractTest {

    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";
    private static final String COORDINATOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java";

    private static PresentEngine.BorrowedImage dummyBorrow() {
        try {
            return TestInstances.allocate(PresentEngine.BorrowedImage.class);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void awaitSubmitOutcomeWaitsThroughSlowPackResolverThenWakesImmediatelyOnSubmit() throws Exception {
        CountDownLatch enteredSubmit = new CountDownLatch(1);
        CountDownLatch finishCompile = new CountDownLatch(1);
        AtomicBoolean submittedBeforeRelease = new AtomicBoolean(false);

        AsyncPresentSubmitter<VulkanContext.SharedBatch, String> submitter = new AsyncPresentSubmitter<>(
                (batch, entries) -> {
                    enteredSubmit.countDown();
                    try {
                        finishCompile.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        batch.markFailed();
                        return e;
                    }
                    batch.markSubmitted(System.nanoTime());
                    return null;
                },
                (borrowed, renderFinished) -> VK_SUCCESS,
                (batch, entries) -> {
                    if (batch != null) {
                        batch.markFailed();
                    }
                },
                borrowed -> null);
        submitter.setOnBatchDropped(batch -> {
            if (batch != null) {
                batch.markDropped();
            }
        });
        try {
            VulkanContext.SharedBatch batch = new VulkanContext.SharedBatch();
            assertEquals(VulkanContext.SharedBatch.SUBMIT_STATE_PENDING, batch.submitState());
            assertFalse(batch.isSubmitted());

            ArrayList<String> entries = submitter.borrowEntriesList();
            entries.add("pack-frame");
            submitter.enqueue(batch, entries, 0x1000L, dummyBorrow(), 1L);
            assertTrue(enteredSubmit.await(2, TimeUnit.SECONDS),
                    "worker must enter submitBatch (simulating PackRenderWorker.Ticket.await)");

            Thread releaser = new Thread(() -> {
                try {
                    Thread.sleep(120L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                submittedBeforeRelease.set(batch.isSubmitted());
                finishCompile.countDown();
            }, "test-pack-compile-releaser");
            releaser.start();

            long waitStart = System.nanoTime();
            int outcome = batch.awaitSubmitOutcome(submitter::isWorkerAlive,
                    TimeUnit.SECONDS.toNanos(5), 10L);
            long waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - waitStart);
            releaser.join(2000L);

            assertFalse(submittedBeforeRelease.get(),
                    "batch must remain unsubmitted while pack resolver is still compiling");
            assertEquals(VulkanContext.SharedBatch.SUBMIT_STATE_SUBMITTED, outcome,
                    "awaitSubmitOutcome must wait through slow compilation and return SUBMITTED");
            assertTrue(batch.isSubmitted());
            assertTrue(waitedMillis >= 80L,
                    "awaitSubmitOutcome must actually block until vkQueueSubmit completes (waitedMs="
                            + waitedMillis + ")");
        } finally {
            finishCompile.countDown();
            submitter.close();
        }
    }

    @Test
    void awaitSubmitOutcomeUnblocksImmediatelyOnSubmitFailure() {
        AsyncPresentSubmitter<VulkanContext.SharedBatch, String> submitter = new AsyncPresentSubmitter<>(
                (batch, entries) -> {
                    batch.markFailed();
                    return new IllegalStateException("simulated VK_ERROR_DEVICE_LOST");
                },
                (borrowed, renderFinished) -> VK_SUCCESS,
                (batch, entries) -> {
                    if (batch != null) {
                        batch.markFailed();
                    }
                },
                borrowed -> null);
        try {
            VulkanContext.SharedBatch batch = new VulkanContext.SharedBatch();
            ArrayList<String> entries = submitter.borrowEntriesList();
            entries.add("failing-frame");
            submitter.enqueue(batch, entries, 0x2000L, dummyBorrow(), 2L);

            int outcome = batch.awaitSubmitOutcome(submitter::isWorkerAlive,
                    TimeUnit.SECONDS.toNanos(5), 10L);
            assertEquals(VulkanContext.SharedBatch.SUBMIT_STATE_FAILED, outcome);
            assertFalse(batch.isSubmitted());
        } finally {
            submitter.close();
        }
    }

    @Test
    void awaitSubmitOutcomeUnblocksImmediatelyOnStaleBorrowDrop() throws Exception {
        PresentEngine engine = new PresentEngine(null, null);
        engine.adoptSwapchain(0x7777L, new long[] { 11L }, new long[] { 12L }, 37);
        PresentEngine.BorrowedImage borrow = TestInstances.allocate(PresentEngine.BorrowedImage.class);
        setField(borrow, "owner", engine);
        setField(borrow, "image", 11L);
        setField(borrow, "view", 12L);
        setField(borrow, "generation", engine.generation());
        setField(borrow, "valid", true);

        CountDownLatch enteredWedge = new CountDownLatch(1);
        CountDownLatch releaseWedge = new CountDownLatch(1);
        AsyncPresentSubmitter<VulkanContext.SharedBatch, String> submitter = new AsyncPresentSubmitter<>(
                (batch, entries) -> {
                    if (entries.contains("wedge")) {
                        enteredWedge.countDown();
                        try {
                            releaseWedge.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    batch.markSubmitted(System.nanoTime());
                    return null;
                },
                (borrowed, renderFinished) -> VK_SUCCESS,
                (batch, entries) -> {
                    if (batch != null) {
                        batch.markFailed();
                    }
                },
                borrowed -> null);
        submitter.setOnBatchDropped(batch -> {
            if (batch != null) {
                batch.markDropped();
            }
        });
        try {
            VulkanContext.SharedBatch wedge = new VulkanContext.SharedBatch();
            ArrayList<String> wedgeEntries = submitter.borrowEntriesList();
            wedgeEntries.add("wedge");
            submitter.enqueue(wedge, wedgeEntries, 0x7777L, null, 1L);
            assertTrue(enteredWedge.await(2, TimeUnit.SECONDS));

            VulkanContext.SharedBatch staleBatch = new VulkanContext.SharedBatch();
            ArrayList<String> staleEntries = submitter.borrowEntriesList();
            staleEntries.add("stale");
            submitter.enqueue(staleBatch, staleEntries, 0x7777L, borrow, 2L);

            engine.retireSwapchain();
            assertTrue(borrow.isGenerationRetired());
            releaseWedge.countDown();

            int outcome = staleBatch.awaitSubmitOutcome(submitter::isWorkerAlive,
                    TimeUnit.SECONDS.toNanos(5), 10L);
            assertEquals(VulkanContext.SharedBatch.SUBMIT_STATE_DROPPED, outcome,
                    "stale-dropped batch must wake pre-submit waiters as DROPPED so they never wait on an unsignaled timeline");
        } finally {
            releaseWedge.countDown();
            submitter.close();
        }
    }

    @Test
    void awaitSubmitOutcomeReturnsPendingWhenWorkerDeadOrBoundExpires() {
        VulkanContext.SharedBatch batch = new VulkanContext.SharedBatch();
        int deadOutcome = batch.awaitSubmitOutcome(() -> false, TimeUnit.SECONDS.toNanos(5), 10L);
        assertEquals(VulkanContext.SharedBatch.SUBMIT_STATE_PENDING, deadOutcome,
                "must exit immediately when canStillSubmit is false (dead worker / deviceLost)");

        long start = System.nanoTime();
        int expiredOutcome = batch.awaitSubmitOutcome(() -> true, TimeUnit.MILLISECONDS.toNanos(60), 10L);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertEquals(VulkanContext.SharedBatch.SUBMIT_STATE_PENDING, expiredOutcome,
                "must return PENDING when pre-submit safety bound expires");
        assertTrue(elapsedMs >= 40L && elapsedMs < 2000L,
                "must respect maxWaitNanos cleanly (elapsedMs=" + elapsedMs + ")");
    }

    @Test
    void awaitDeferredEntryWaitsForBatchSubmissionBeforeStartingTimelineOrFenceTimeout() throws IOException {
        String context = read(CONTEXT);

        String awaitEntry = window(context, "private void facet$awaitDeferredEntry(", 4000);
        int barrierAt = awaitEntry.indexOf("facet$awaitBatchSubmitted(entry.batch)");
        int timelineAt = awaitEntry.indexOf("facet$awaitDeferredEntryTimeline(entry, reason)");
        int fenceAt = awaitEntry.indexOf("vkWaitForFences(");
        assertTrue(barrierAt >= 0, "facet$awaitDeferredEntry must wait for batch submission first");
        assertTrue(timelineAt > barrierAt,
                "Phase 1 pre-submit barrier must run before Phase 2 timeline timeout wait");
        assertTrue(fenceAt > barrierAt,
                "Phase 1 pre-submit barrier must run before Phase 2 fence timeout wait");

        String currentBatch = window(context, "private SharedBatch facet$currentBatch()", 1500);
        assertTrue(currentBatch.contains("batch.submitState = SharedBatch.SUBMIT_STATE_PENDING;"),
                "pooled SharedBatch instances must reset submitState to PENDING on reuse");

        String poll = window(context, "public int facet$pollDeferredSubmits(long knownCompletedTimelineValue)", 3000);
        assertTrue(poll.contains("head.batch.submitState() == SharedBatch.SUBMIT_STATE_PENDING"),
                "poll must stop at an unsubmitted async batch instead of querying the timeline");

        String submitBatch = window(context, "private Throwable submitBatch(", 18000);
        assertTrue(submitBatch.contains("batch.markSubmitted("),
                "submitBatch must mark the batch SUBMITTED only after vkQueueSubmit chunks succeed");
        assertTrue(submitBatch.contains("batch.markFailed()"),
                "submitBatch must mark the batch FAILED on chunk submission failure");
    }

    @Test
    void frameCoordinatorSlotWaitsGuardAgainstUnsubmittedAsyncBatches() throws IOException {
        String coordinator = read(COORDINATOR);

        String waitForSlot = window(coordinator, "boolean waitForSlot(int slot)", 4000);
        int submitGuard = waitForSlot.indexOf("facet$awaitDeferredTokenSubmitted(deferredToken");
        int timelineAwait = waitForSlot.indexOf("timeline.awaitValueResult(timelineValue, IDLE_TIMEOUT_NANOS)");
        assertTrue(submitGuard >= 0 && timelineAwait > submitGuard,
                "waitForSlot must ensure the batch reached vkQueueSubmit before starting timeline.awaitValueResult");

        String beginDeferred = window(coordinator, "long timelineValue = this.context.facet$timelineValueForDeferredToken(deferredToken);", 1200);
        int deferredGuard = beginDeferred.indexOf("facet$awaitDeferredTokenSubmitted(deferredToken");
        int deferredAwait = beginDeferred.indexOf("timeline.awaitValue(timelineValue, IDLE_TIMEOUT_NANOS)");
        assertTrue(deferredGuard >= 0 && deferredAwait > deferredGuard,
                "beginDeferredFrame must ensure the batch reached vkQueueSubmit before timeline.awaitValue");
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static String window(String text, String anchor, int length) {
        int start = text.indexOf(anchor);
        assertTrue(start >= 0, "anchor is present: " + anchor);
        return text.substring(start, Math.min(text.length(), start + length));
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
