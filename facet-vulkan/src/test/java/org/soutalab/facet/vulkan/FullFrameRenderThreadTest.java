package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

final class FullFrameRenderThreadTest {

    @Test
    void executesPacketsInStrictFifoOrderOnWorkerThread() {
        FullFrameRenderThread thread = new FullFrameRenderThread();
        List<Long> executed = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<Thread> workerThreadRef = new AtomicReference<>();
        try {
            for (long frame = 1; frame <= 12; frame++) {
                int slot = (int) (frame % FrameSubmissionScheduler.FRAME_SLOTS);
                FullFrameRenderThread.DeferredFramePacket packet =
                        new FullFrameRenderThread.DeferredFramePacket(frame, slot, p -> {
                            workerThreadRef.set(Thread.currentThread());
                            executed.add(p.frameId);
                        });
                packet.addOp(new FullFrameRenderThread.Op(FullFrameRenderThread.OP_FINISH_AND_PRESENT));
                thread.submit(packet);
            }
            thread.awaitIdle();
            assertEquals(12, executed.size());
            for (int i = 0; i < 12; i++) {
                assertEquals(i + 1L, executed.get(i).longValue());
            }
            assertNotEquals(Thread.currentThread(), workerThreadRef.get());
            assertTrue(thread.isIdle());
            assertEquals(12L, thread.packetsSubmitted);
            assertEquals(12L, thread.packetsExecuted);
        } finally {
            thread.close();
        }
    }

    @Test
    void releasesSlotOwnershipAfterPacketCompletion() throws Exception {
        FullFrameRenderThread thread = new FullFrameRenderThread();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            FullFrameRenderThread.DeferredFramePacket packet =
                    new FullFrameRenderThread.DeferredFramePacket(1L, 0, p -> {
                        entered.countDown();
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
            thread.submit(packet);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertTrue(thread.isSlotOwnedByWorker(0));
            assertFalse(thread.isSlotOwnedByWorker(1));
            release.countDown();
            thread.awaitSlotAvailable(0);
            assertFalse(thread.isSlotOwnedByWorker(0));
            thread.awaitIdle();
        } finally {
            release.countDown();
            thread.close();
        }
    }

    @Test
    void propagatesWorkerFailureOnAwaitIdle() {
        FullFrameRenderThread thread = new FullFrameRenderThread();
        try {
            FullFrameRenderThread.DeferredFramePacket packet =
                    new FullFrameRenderThread.DeferredFramePacket(1L, 0, p -> {
                        throw new IllegalStateException("synthetic worker failure");
                    });
            thread.submit(packet);
            IllegalStateException ex = assertThrows(IllegalStateException.class, thread::awaitIdle);
            assertTrue(ex.getMessage().contains("synthetic worker failure"));
            assertTrue(thread.isIdle());
        } finally {
            thread.close();
        }
    }

    @Test
    void clearStateSnapshotIsolatesWorkerReplayFromMainThread() {
        FramebufferClearState main = FramebufferClearState.current();
        main.clearColor(0.25f, 0.5f, 0.75f, 1.0f);
        main.clearDepth(0.8);
        main.issue(0x4100, 0, true);
        assertTrue(main.hasPending());

        FramebufferClearState snapshot = main.snapshotAndConsumePending();
        assertFalse(main.hasPending());
        assertTrue(snapshot.hasPending());
        assertEquals(0x4100, snapshot.pendingMask());

        // Main thread mutates clear color for Frame N+1
        main.clearColor(1.0f, 0.0f, 0.0f, 1.0f);
        main.issue(0x4000, 0, true);

        // Worker replay sees Frame N's snapshotted values, never Frame N+1's
        FramebufferClearState.installReplayOverride(snapshot);
        try {
            FramebufferClearState active = FramebufferClearState.current();
            float[] rgba = new float[4];
            double depth = active.mainClearValues(rgba);
            assertEquals(0.25f, rgba[0], 1e-6f);
            assertEquals(0.5f, rgba[1], 1e-6f);
            assertEquals(0.75f, rgba[2], 1e-6f);
            assertEquals(0.8, depth, 1e-6);
            assertEquals(0x4100, active.consumePending());
        } finally {
            FramebufferClearState.clearReplayOverride();
        }

        // Main thread's Frame N+1 pending clear is completely untouched
        assertTrue(main.hasPending());
        assertEquals(0x4000, main.consumePending());
    }

    @Test
    void aFailureIsWrittenDownEvenWhenNobodyRethrowsIt() {
        FullFrameRenderThread thread = new FullFrameRenderThread();
        java.io.PrintStream before = System.err;
        java.io.ByteArrayOutputStream written = new java.io.ByteArrayOutputStream();
        System.setErr(new java.io.PrintStream(written, true));
        try {
            for (long frame = 1; frame <= 5; frame++) {
                thread.submit(new FullFrameRenderThread.DeferredFramePacket(frame, 1, p -> {
                    throw new IllegalStateException("broken frame " + p.frameId);
                }));
            }
            assertThrows(IllegalStateException.class, thread::awaitIdle);
        } finally {
            System.setErr(before);
            thread.close();
        }
        String text = written.toString();
        assertTrue(text.contains("FACET_FRAME_WORKER_FAILED frame=1 slot=1"), text);
        assertTrue(text.contains("broken frame 1"), text);
        assertEquals(3, text.split("FACET_FRAME_WORKER_FAILED", -1).length - 1, "a repeating failure must not flood the log");
    }

    private static FullFrameRenderThread.DeferredFramePacket patchPacket(VulkanGlTexture texture) {
        FullFrameRenderThread.DeferredFramePacket packet =
                new FullFrameRenderThread.DeferredFramePacket(-1L, -1, p -> { });
        FullFrameRenderThread.Op op = new FullFrameRenderThread.Op(FullFrameRenderThread.OP_TEXTURE_PATCH_BATCH_END);
        op.patchTexture = texture;
        packet.addOp(op);
        packet.hold = QueuedFrameHolds.open();
        return packet;
    }

    @Test
    void aPatchPacketDroppedByASubmitAfterAnAbandonSettlesThePendingBatchCount() {
        FullFrameRenderThread thread = new FullFrameRenderThread();
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        try {
            thread.closeAbandoningQueued();
            texture.noteAsyncPatchBatchQueued();
            assertTrue(texture.hasPendingAsyncPatchBatch());
            thread.submit(patchPacket(texture));
            assertFalse(texture.hasPendingAsyncPatchBatch(),
                    "a dropped patch packet must settle the batch count its queueing raised");
            assertFalse(QueuedFrameHolds.anyOpen());
        } finally {
            thread.close();
        }
    }

    @Test
    void aPatchPacketQueuedBehindAStuckWorkerIsSettledByTheAbandon() throws Exception {
        FullFrameRenderThread thread = new FullFrameRenderThread();
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            FullFrameRenderThread.DeferredFramePacket stuck =
                    new FullFrameRenderThread.DeferredFramePacket(1L, 0, p -> {
                        entered.countDown();
                        try {
                            release.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
            stuck.hold = QueuedFrameHolds.open();
            thread.submit(stuck);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            texture.noteAsyncPatchBatchQueued();
            thread.submit(patchPacket(texture));
            Thread abandoner = new Thread(thread::closeAbandoningQueued);
            abandoner.start();
            // Let the abandon set its flags and reach its join before the worker is released:
            // whichever of the worker drop or the ring sweep takes the patch packet, its batch
            // count must be settled by the time the abandon returns.
            Thread.sleep(200L);
            release.countDown();
            abandoner.join(15000L);
            assertFalse(abandoner.isAlive());
            assertFalse(texture.hasPendingAsyncPatchBatch(),
                    "a patch packet dropped for a stalled teardown must settle the batch count");
            assertFalse(QueuedFrameHolds.anyOpen());
        } finally {
            release.countDown();
            thread.close();
        }
    }

    @Test
    void aSubmitRacingACloseNeverStrandsAPacketOnTheExitedWorker() throws Exception {
        for (int iteration = 0; iteration < 40; iteration++) {
            FullFrameRenderThread thread = new FullFrameRenderThread();
            int packetCount = 16;
            Thread submitter = new Thread(() -> {
                for (int i = 0; i < packetCount; i++) {
                    FullFrameRenderThread.DeferredFramePacket packet =
                            new FullFrameRenderThread.DeferredFramePacket(
                                    i + 1L, i % FrameSubmissionScheduler.FRAME_SLOTS, p -> { });
                    packet.hold = QueuedFrameHolds.open();
                    thread.submit(packet);
                }
            });
            submitter.start();
            if ((iteration & 1) == 0) {
                submitter.join(10000L);
            }
            thread.close();
            submitter.join(10000L);
            assertFalse(submitter.isAlive(), "the submitter wedged on iteration " + iteration);
            assertTrue(thread.isIdle(), "a packet was stranded in the ring on iteration " + iteration);
            assertFalse(QueuedFrameHolds.anyOpen(),
                    "a packet's hold was never let go on iteration " + iteration);
        }
    }

    @Test
    void aProducerParkedInBackpressureDropsItsPacketWhenTheAbandonLands() throws Exception {
        FullFrameRenderThread thread = new FullFrameRenderThread();
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            FullFrameRenderThread.DeferredFramePacket stuck =
                    new FullFrameRenderThread.DeferredFramePacket(1L, 0, p -> {
                        entered.countDown();
                        try {
                            release.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
            stuck.hold = QueuedFrameHolds.open();
            thread.submit(stuck);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            // Fill the in-flight limit behind the stuck worker, then park a producer on the
            // next frame packet: it is inside submit's backpressure wait when the abandon lands.
            FullFrameRenderThread.DeferredFramePacket queued =
                    new FullFrameRenderThread.DeferredFramePacket(2L, 1, p -> { });
            queued.hold = QueuedFrameHolds.open();
            thread.submit(queued);
            // The executing packet no longer counts against tail-head, so a second queued
            // packet is what fills the in-flight limit behind the stuck worker.
            FullFrameRenderThread.DeferredFramePacket queuedSecond =
                    new FullFrameRenderThread.DeferredFramePacket(4L, -1, p -> { });
            queuedSecond.hold = QueuedFrameHolds.open();
            thread.submit(queuedSecond);
            texture.noteAsyncPatchBatchQueued();
            AtomicBoolean parkedExecuted = new AtomicBoolean();
            FullFrameRenderThread.DeferredFramePacket parked =
                    new FullFrameRenderThread.DeferredFramePacket(3L, 2, p -> parkedExecuted.set(true));
            FullFrameRenderThread.Op patchOp =
                    new FullFrameRenderThread.Op(FullFrameRenderThread.OP_TEXTURE_PATCH_BATCH_END);
            patchOp.patchTexture = texture;
            parked.addOp(patchOp);
            parked.hold = QueuedFrameHolds.open();
            FullFrameRenderThread.DeferredFramePacket parkedPacket = parked;
            Thread producer = new Thread(() -> thread.submit(parkedPacket));
            producer.start();
            Thread.sleep(200L);

            Thread abandoner = new Thread(thread::closeAbandoningQueued);
            abandoner.start();
            // The producer rechecks the lifecycle flags as it leaves the wait and drops its
            // packet itself, while the abandon is still giving up on the stuck worker.
            producer.join(5000L);
            assertFalse(producer.isAlive(), "the parked producer never left its backpressure wait");
            assertFalse(parkedExecuted.get());
            assertEquals(0L, parkedPacket.hold, "the parked producer's hold is let go by its own drop");
            assertFalse(texture.hasPendingAsyncPatchBatch(),
                    "the parked producer's patch batch count is settled by its own drop");

            release.countDown();
            abandoner.join(15000L);
            assertFalse(abandoner.isAlive());
            assertFalse(QueuedFrameHolds.anyOpen());
        } finally {
            release.countDown();
            thread.close();
        }
    }

    @Test
    void aSecondAbandonAndACloseAfterItSettleNothingTwice() {
        FullFrameRenderThread thread = new FullFrameRenderThread();
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        try {
            thread.closeAbandoningQueued();
            texture.noteAsyncPatchBatchQueued();
            thread.submit(patchPacket(texture));
            assertFalse(texture.hasPendingAsyncPatchBatch(),
                    "the submit-after-abandon drop settled the batch it dropped");
            // A batch queued after the abandon is a different batch: repeating the abandon
            // (and closing after it) must not settle that batch's count a second time, and
            // must not wait for a head that will never reach the tail.
            texture.noteAsyncPatchBatchQueued();
            thread.closeAbandoningQueued();
            thread.close();
            assertTrue(texture.hasPendingAsyncPatchBatch(),
                    "a repeated abandon settled a batch it never dropped");
            texture.noteAsyncPatchBatchFinished();
            assertFalse(QueuedFrameHolds.anyOpen());
        } finally {
            thread.close();
        }
    }
}
