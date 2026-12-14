package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

/** The present worker's idle task: the loading screen draws there while no frame is queued. */
class AsyncPresentIdleTaskTest {
    private final AtomicInteger insideWorker = new AtomicInteger();
    private final AtomicInteger frames = new AtomicInteger();
    private final AtomicBoolean overlapped = new AtomicBoolean();
    private final AsyncPresentSubmitter<String, String> submitter = new AsyncPresentSubmitter<>(
            (batch, entries) -> {
                if (this.insideWorker.incrementAndGet() != 1) this.overlapped.set(true);
                this.frames.incrementAndGet();
                this.insideWorker.decrementAndGet();
                return null;
            },
            (borrowed, renderFinished) -> VK_SUCCESS, (batch, entries) -> { }, borrowed -> null);

    @AfterEach
    void close() {
        this.submitter.close();
    }

    @Test
    void keepsRunningWhileTheOwnerIsBusyAndNeverOverlapsAFrame() throws Exception {
        CountDownLatch runs = new CountDownLatch(20);
        this.submitter.startIdleTask(() -> {
            if (this.insideWorker.incrementAndGet() != 1) this.overlapped.set(true);
            runs.countDown();
            this.insideWorker.decrementAndGet();
            return 1_000_000L;
        });
        for (int i = 0; i < 50; i++) {
            this.submitter.enqueue("b" + i, this.submitter.borrowEntriesList(), 1L, null, 1L);
        }
        assertTrue(runs.await(5, TimeUnit.SECONDS));
        this.submitter.awaitIdle();
        assertEquals(50, this.frames.get());
        assertFalse(this.overlapped.get());
    }

    @Test
    void stopReturnsOnlyAfterTheRunInProgressAndKeepsAnsweringTheWindow() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch windowAnswered = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        AtomicBoolean running = new AtomicBoolean();
        this.submitter.startIdleTask(() -> {
            running.set(true);
            runs.incrementAndGet();
            entered.countDown();
            try {
                windowAnswered.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            running.set(false);
            return 0L;
        });
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        assertTrue(this.submitter.stopIdleTask(windowAnswered::countDown));
        assertFalse(running.get(), "the worker must be out of the task when the stop returns");
        int after = runs.get();
        Thread.sleep(30L);
        assertEquals(after, runs.get(), "a stopped task must not run again");
    }

    @Test
    void aWedgedRunIsReportedInsteadOfWaitingForever() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        this.submitter.setWaitBoundMillis(50L);
        this.submitter.startIdleTask(() -> {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return -1L;
        });
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        try {
            assertFalse(this.submitter.stopIdleTask(() -> { }));
        } finally {
            release.countDown();
        }
    }

    @Test
    void aNegativeDelayEndsTheTask() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        this.submitter.startIdleTask(() -> {
            runs.incrementAndGet();
            return -1L;
        });
        Thread.sleep(50L);
        assertTrue(this.submitter.stopIdleTask(() -> { }));
        assertEquals(1, runs.get());
    }
}
