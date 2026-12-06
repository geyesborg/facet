package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hal.PresentEngine;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.lwjgl.vulkan.KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR;
import static org.lwjgl.vulkan.KHRSwapchain.VK_SUBOPTIMAL_KHR;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsyncPresentSubmitterTest {

    private static PresentEngine.BorrowedImage dummyBorrow() {
        try {
            return TestInstances.allocate(PresentEngine.BorrowedImage.class);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void executesJobsInStrictFifoOrderAndAwaitIdleDrains() {
        List<String> events = new CopyOnWriteArrayList<>();
        AsyncPresentSubmitter<String, String> submitter = new AsyncPresentSubmitter<>(
                (batch, entries) -> {
                    events.add("submit:" + batch + ":" + entries.size());
                    return null;
                },
                (borrowed, renderFinished) -> {
                    events.add("present:" + renderFinished);
                    return VK_SUCCESS;
                },
                (batch, entries) -> events.add("fail:" + batch),
                borrowed -> null);
        try {
            for (int i = 1; i <= 5; i++) {
                ArrayList<String> entries = submitter.borrowEntriesList();
                entries.add("cmd" + i);
                submitter.enqueue("b" + i, entries, 100L, dummyBorrow(), i);
            }
            submitter.awaitIdle();
            assertEquals(10, events.size());
            for (int i = 1; i <= 5; i++) {
                assertEquals("submit:b" + i + ":1", events.get((i - 1) * 2));
                assertEquals("present:" + i, events.get((i - 1) * 2 + 1));
            }
            assertEquals(5L, submitter.asyncEnqueues());
            assertEquals(5L, submitter.workerCompleted());
            assertTrue(submitter.drainVerdicts().isEmpty());
        } finally {
            submitter.close();
        }
    }

    @Test
    void recordsNonSuccessPresentVerdictsWithSwapchainGenerationTag() {
        AsyncPresentSubmitter<String, String> submitter = new AsyncPresentSubmitter<>(
                (batch, entries) -> null,
                (borrowed, renderFinished) -> renderFinished == 1L ? VK_SUBOPTIMAL_KHR : VK_ERROR_OUT_OF_DATE_KHR,
                (batch, entries) -> {},
                borrowed -> null);
        try {
            ArrayList<String> e1 = submitter.borrowEntriesList();
            submitter.enqueue("b1", e1, 0xAAAAL, dummyBorrow(), 1L);
            ArrayList<String> e2 = submitter.borrowEntriesList();
            submitter.enqueue("b2", e2, 0xBBBBL, dummyBorrow(), 2L);
            submitter.awaitIdle();

            List<AsyncPresentSubmitter.Verdict> verdicts = submitter.drainVerdicts();
            assertEquals(2, verdicts.size());
            assertEquals(0xAAAAL, verdicts.get(0).swapchainHandle);
            assertEquals(VK_SUBOPTIMAL_KHR, verdicts.get(0).presentResult);
            assertEquals(1L, verdicts.get(0).renderFinishedSemaphore);
            assertEquals(0xBBBBL, verdicts.get(1).swapchainHandle);
            assertEquals(VK_ERROR_OUT_OF_DATE_KHR, verdicts.get(1).presentResult);
            assertEquals(2L, verdicts.get(1).renderFinishedSemaphore);
            assertTrue(submitter.drainVerdicts().isEmpty());
        } finally {
            submitter.close();
        }
    }

    @Test
    void submitFailureAbandonsBorrowSkipsPresentAndReportsVerdict() {
        AtomicInteger presentCalls = new AtomicInteger();
        AtomicInteger failCallbacks = new AtomicInteger();
        AtomicInteger abandonCallbacks = new AtomicInteger();
        RuntimeException boom = new RuntimeException("simulated submit error");
        AsyncPresentSubmitter<String, String> submitter = new AsyncPresentSubmitter<>(
                (batch, entries) -> boom,
                (borrowed, renderFinished) -> {
                    presentCalls.incrementAndGet();
                    return VK_SUCCESS;
                },
                (batch, entries) -> failCallbacks.incrementAndGet(),
                borrowed -> {
                    abandonCallbacks.incrementAndGet();
                    return null;
                });
        try {
            ArrayList<String> entries = submitter.borrowEntriesList();
            submitter.enqueue("b1", entries, 0x1234L, dummyBorrow(), 99L);
            submitter.awaitIdle();

            assertEquals(0, presentCalls.get());
            assertEquals(1, failCallbacks.get());
            assertEquals(1, abandonCallbacks.get());
            List<AsyncPresentSubmitter.Verdict> verdicts = submitter.drainVerdicts();
            assertEquals(1, verdicts.size());
            assertNotNull(verdicts.get(0).submitFailure);
            assertEquals(boom, verdicts.get(0).submitFailure);
        } finally {
            submitter.close();
        }
    }

    @Test
    void awaitIdleBlocksUntilInFlightWorkerFinishes() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger finished = new AtomicInteger();
        AsyncPresentSubmitter<String, String> submitter = new AsyncPresentSubmitter<>(
                (batch, entries) -> {
                    entered.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    finished.incrementAndGet();
                    return null;
                },
                (borrowed, renderFinished) -> VK_SUCCESS,
                (batch, entries) -> {},
                borrowed -> null);
        try {
            submitter.enqueue("b1", submitter.borrowEntriesList(), 1L, dummyBorrow(), 1L);
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            assertEquals(0, finished.get());
            Thread releaser = new Thread(() -> {
                try {
                    Thread.sleep(30);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                release.countDown();
            });
            releaser.start();
            submitter.awaitIdle();
            assertEquals(1, finished.get());
            releaser.join(2000);
        } finally {
            submitter.close();
        }
    }
}
