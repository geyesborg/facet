package org.soutalab.facet.vulkan;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.soutalab.facet.vulkan.bindless.BindlessDeferredReleaseQueue;
import org.soutalab.facet.vulkan.bindless.BindlessTextureTable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The game deletes textures while an earlier frame still waits for the full-frame worker. That frame has no submission
 * yet, so counting submissions alone let the texture be destroyed before the frame that samples it was even recorded.
 */
@Timeout(20)
class QueuedFrameHoldsTest {
    private static final long DEVICE = 0x51DEL;

    private final FullFrameRenderThread worker = new FullFrameRenderThread();
    private final CountDownLatch recordFrame = new CountDownLatch(1);

    @BeforeEach
    void nothingIsQueued() {
        assertFalse(QueuedFrameHolds.anyOpen(), "an earlier test left a frame open");
    }

    @AfterEach
    void stopWorker() {
        this.recordFrame.countDown();
        this.worker.close();
        VulkanRetireQueue.dropFor(DEVICE);
    }

    @Test
    void aTextureOutlivesTheQueuedFrameThatMaySampleIt() throws Exception {
        AtomicBoolean destroyed = new AtomicBoolean();
        queueFrame();

        VulkanRetireQueue.retire(DEVICE, () -> destroyed.set(true));
        assertEquals(0, VulkanRetireQueue.flushFor(DEVICE), "the queued frame may still sample it");
        assertFalse(destroyed.get());

        this.recordFrame.countDown();
        this.worker.awaitIdle();
        assertEquals(1, VulkanRetireQueue.flushFor(DEVICE));
        assertTrue(destroyed.get());
    }

    @Test
    void laterFramesDoNotKeepAnOlderRetirementWaiting() {
        long first = QueuedFrameHolds.open();
        VulkanRetireQueue.retire(DEVICE, () -> { });
        long second = QueuedFrameHolds.open();

        QueuedFrameHolds.close(first);
        int drained = VulkanRetireQueue.flushFor(DEVICE);
        QueuedFrameHolds.close(second);

        assertEquals(1, drained, "the second frame was opened after the texture was gone");
    }

    @Test
    void aFrameFinishedOutOfOrderDoesNotReleaseWhatTheOlderOneNames() {
        long frame = QueuedFrameHolds.open();
        long patches = QueuedFrameHolds.open();
        VulkanRetireQueue.retire(DEVICE, () -> { });

        QueuedFrameHolds.close(patches);
        int early = VulkanRetireQueue.flushFor(DEVICE);
        QueuedFrameHolds.close(frame);

        assertEquals(0, early);
        assertEquals(1, VulkanRetireQueue.flushFor(DEVICE));
    }

    @Test
    void aFrameDroppedWithoutWorkReleasesWhatWaitedForIt() throws Exception {
        FrameCoordinator coordinator = coordinator();
        coordinator.activeDeferredPacket = new FullFrameRenderThread.DeferredFramePacket(1L, 0, ignored -> { });
        coordinator.activeDeferredPacket.hold = QueuedFrameHolds.open();
        coordinator.deferredFrameActive = true;

        coordinator.flushDeferredFrameAndAwaitIdle("test");

        assertFalse(QueuedFrameHolds.anyOpen());
    }

    @Test
    void aFailedFrameStillReleasesWhatWaitedForIt() {
        FullFrameRenderThread.DeferredFramePacket packet = new FullFrameRenderThread.DeferredFramePacket(1L, 0,
                ignored -> {
                    throw new IllegalStateException("expected by the test");
                });
        packet.hold = QueuedFrameHolds.open();
        this.worker.submit(packet);
        try {
            this.worker.awaitIdle();
        } catch (IllegalStateException expected) {
            // The worker hands its failure to whoever waits next.
        }

        assertFalse(QueuedFrameHolds.anyOpen());
    }

    @Test
    void aFlushInTheMiddleOfAFrameKeepsTheHoldUntilTheFrameIsSubmitted() throws Exception {
        FrameCoordinator coordinator = coordinator();
        coordinator.frameBufferOpen = true;
        FullFrameRenderThread.DeferredFramePacket packet = new FullFrameRenderThread.DeferredFramePacket(1L, 0,
                coordinator::executeDeferredPacket);
        packet.addOp(new FullFrameRenderThread.Op(-1));
        packet.hold = QueuedFrameHolds.open();
        coordinator.activeDeferredPacket = packet;
        coordinator.deferredFrameActive = true;
        AtomicLong newestSubmission = new AtomicLong(10L);
        AtomicLong slabStamp = new AtomicLong();
        QueuedFrameHolds.afterQueuedFrames(() -> slabStamp.set(newestSubmission.get()));
        BindlessTextureTable table = new BindlessTextureTable(4);
        BindlessDeferredReleaseQueue slots = new BindlessDeferredReleaseQueue();
        table.register(7);
        slots.defer(table, 7, newestSubmission::get);

        coordinator.flushDeferredFrameAndAwaitIdle("test");
        long stampWhileRecording = slabStamp.get();
        int slotsWhileRecording = slots.drain(table, 10L, newestSubmission::get);
        // The frame is ended and submitted, as submission 11.
        newestSubmission.set(11L);
        coordinator.frameBufferOpen = false;
        coordinator.flushDeferredFrameAndAwaitIdle("test");

        assertEquals(0L, stampWhileRecording, "the open buffer has no submission to stamp yet");
        assertEquals(0, slotsWhileRecording);
        assertEquals(11L, slabStamp.get());
        assertEquals(0, slots.drain(table, 10L, newestSubmission::get));
        assertEquals(1, slots.drain(table, 11L, newestSubmission::get));
        assertFalse(QueuedFrameHolds.anyOpen());
    }

    @Test
    void aFinishedFrameKeepsItsHoldUntilItsBatchIsFlushed() {
        RecordedFrameHolds recorded = new RecordedFrameHolds();
        Object batch = new Object();
        recorded.addRecorded(QueuedFrameHolds.open());

        recorded.settle(false, batch);
        boolean heldInTheBatch = QueuedFrameHolds.anyOpen();
        // The batch left with its timeline value; a newer one, and a newer recording, are no reason to wait.
        recorded.settle(true, new Object());
        boolean heldAfterTheFlush = QueuedFrameHolds.anyOpen();
        recorded.closeAll();

        assertTrue(heldInTheBatch);
        assertFalse(heldAfterTheFlush);
    }

    @Test
    void aCoordinatorThatShutsDownLetsGoOfEverything() {
        RecordedFrameHolds recorded = new RecordedFrameHolds();
        recorded.addRecorded(QueuedFrameHolds.open());
        recorded.addSubmitted(QueuedFrameHolds.open(), new Object());

        recorded.closeAll();

        assertFalse(QueuedFrameHolds.anyOpen());
    }

    @Test
    void aRetirementWaitsForAFrameAnotherThreadIsOpening() throws Exception {
        AtomicBoolean ran = new AtomicBoolean();
        Thread retiring = new Thread(() -> QueuedFrameHolds.afterQueuedFrames(() -> ran.set(true)));
        long frame;
        synchronized (QueuedFrameHolds.class) {
            // Opening a frame holds this lock; the retirement has to ask under it, not beside it.
            retiring.start();
            while (retiring.getState() != Thread.State.BLOCKED && retiring.getState() != Thread.State.TERMINATED) {
                Thread.onSpinWait();
            }
            frame = QueuedFrameHolds.open();
        }
        retiring.join();
        boolean early = ran.get();
        QueuedFrameHolds.close(frame);

        assertFalse(early, "the frame was open before the retirement was let through");
        assertTrue(ran.get());
    }

    @Test
    void aStalledTeardownLetsGoOfQueuedAndRecordedHolds() throws Exception {
        FrameCoordinator coordinator = coordinator();
        coordinator.activeDeferredPacket = new FullFrameRenderThread.DeferredFramePacket(1L, 0, ignored -> { });
        coordinator.activeDeferredPacket.hold = QueuedFrameHolds.open();
        coordinator.deferredFrameActive = true;
        coordinator.recordedHolds.addRecorded(QueuedFrameHolds.open());

        coordinator.abandonQueuedFrameHolds();

        assertFalse(QueuedFrameHolds.anyOpen());
    }

    @Test
    void aHoldHandedOverAfterCloseAllIsLetGoAtOnce() {
        RecordedFrameHolds recorded = new RecordedFrameHolds();
        recorded.addRecorded(QueuedFrameHolds.open());
        recorded.closeAll();
        assertFalse(QueuedFrameHolds.anyOpen());

        // A worker still replaying when the teardown gave up on it hands its hold over only
        // afterwards, from its packet's finally block. The closed instance must not take it in:
        // nothing will ever settle or close it again, so it is let go on the spot.
        recorded.addRecorded(QueuedFrameHolds.open());
        assertFalse(QueuedFrameHolds.anyOpen(), "a recorded hold handed over after closeAll is let go at once");
        recorded.addSubmitted(QueuedFrameHolds.open(), new Object());
        assertFalse(QueuedFrameHolds.anyOpen(), "a submitted hold handed over after closeAll is let go at once");
    }

    @Test
    void aPacketSubmittedAfterAnAbandonIsDroppedUnexecuted() {
        this.worker.closeAbandoningQueued();
        AtomicBoolean executed = new AtomicBoolean();
        FullFrameRenderThread.DeferredFramePacket packet = new FullFrameRenderThread.DeferredFramePacket(1L, 0,
                ignored -> executed.set(true));
        packet.hold = QueuedFrameHolds.open();

        this.worker.submit(packet);

        assertFalse(executed.get(), "an abandoned worker's thread must not replay a packet inline");
        assertEquals(0L, packet.hold);
        assertFalse(QueuedFrameHolds.anyOpen());
    }

    @Test
    void aStalledTeardownClearsTheActiveDeferredPacket() throws Exception {
        FrameCoordinator coordinator = coordinator();
        coordinator.activeDeferredPacket = new FullFrameRenderThread.DeferredFramePacket(1L, 0, ignored -> { });
        coordinator.activeDeferredPacket.hold = QueuedFrameHolds.open();
        coordinator.deferredFrameActive = true;

        coordinator.abandonQueuedFrameHolds();

        assertFalse(QueuedFrameHolds.anyOpen());
        assertEquals(null, coordinator.activeDeferredPacket, "the let-go packet is not left as the active one");
        assertFalse(coordinator.deferredFrameActive, "no deferred frame is being recorded after an abandon");
    }

    @Test
    void aStalledTeardownDropsPacketsStillQueuedForTheWorker() throws Exception {
        CountDownLatch executing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FullFrameRenderThread.DeferredFramePacket stuck = new FullFrameRenderThread.DeferredFramePacket(1L, 0,
                ignored -> {
                    executing.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                });
        stuck.hold = QueuedFrameHolds.open();
        this.worker.submit(stuck);
        assertTrue(executing.await(5, TimeUnit.SECONDS));
        FullFrameRenderThread.DeferredFramePacket queued = new FullFrameRenderThread.DeferredFramePacket(2L, -1,
                ignored -> { });
        queued.hold = QueuedFrameHolds.open();
        this.worker.submit(queued);

        Thread abandoning = new Thread(this.worker::closeAbandoningQueued);
        abandoning.start();
        // The worker is stuck inside the first packet, so the abandon gives up its join and sweeps the
        // ring: the queued packet's hold is let go, the executing packet's hold stays the worker's.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (queued.hold != 0L && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertEquals(0L, queued.hold);
        assertTrue(QueuedFrameHolds.anyOpen(), "the packet the worker is executing keeps its hold");

        release.countDown();
        abandoning.join(TimeUnit.SECONDS.toMillis(15));
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (QueuedFrameHolds.anyOpen() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertFalse(QueuedFrameHolds.anyOpen());
    }

    @Test
    void aHoldTransferredAfterCloseAllIsLetGoByTheTransferItself() throws Exception {
        // The transfer shape, not just the direct add: a packet replayed into a still-open
        // frame buffer hands its hold to RecordedFrameHolds from the executor's finally
        // (keepHoldUntilSubmitted), and when the teardown already closed that instance the
        // transfer itself must let the hold go.
        FrameCoordinator coordinator = coordinator();
        coordinator.frameBufferOpen = true;
        coordinator.recordedHolds.closeAll();
        FullFrameRenderThread.DeferredFramePacket packet = new FullFrameRenderThread.DeferredFramePacket(1L, 0,
                coordinator::executeDeferredPacket);
        packet.addOp(new FullFrameRenderThread.Op(-1));
        packet.hold = QueuedFrameHolds.open();

        coordinator.executeDeferredPacket(packet);

        assertEquals(0L, packet.hold);
        assertFalse(QueuedFrameHolds.anyOpen(),
                "a hold transferred into a closed RecordedFrameHolds is let go at once");
    }

    @Test
    void aStalledTeardownDisposesOfTheActivePacketWhole() throws Exception {
        FrameCoordinator coordinator = coordinator();
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        FullFrameRenderThread.DeferredFramePacket packet = new FullFrameRenderThread.DeferredFramePacket(1L, 0,
                ignored -> { });
        FullFrameRenderThread.Op op = new FullFrameRenderThread.Op(FullFrameRenderThread.OP_TEXTURE_PATCH_BATCH_END);
        op.patchTexture = texture;
        packet.addOp(op);
        packet.hold = QueuedFrameHolds.open();
        AtomicBoolean retired = new AtomicBoolean();
        packet.droppedHandler = dropped -> retired.set(true);
        coordinator.activeDeferredPacket = packet;
        coordinator.deferredFrameActive = true;
        texture.noteAsyncPatchBatchQueued();

        coordinator.abandonQueuedFrameHolds();

        assertTrue(retired.get(), "the active packet's groups are retired, not just its hold let go");
        assertFalse(texture.hasPendingAsyncPatchBatch(),
                "the active packet's patch batch count is settled by the abandon");
        assertEquals(0L, packet.hold);
        assertFalse(QueuedFrameHolds.anyOpen());
        assertEquals(null, coordinator.activeDeferredPacket);
        assertFalse(coordinator.deferredFrameActive);
    }

    private FrameCoordinator coordinator() throws ReflectiveOperationException {
        FrameCoordinator coordinator = TestInstances.allocate(FrameCoordinator.class);
        Field thread = FrameCoordinator.class.getDeclaredField("fullFrameRenderThread");
        thread.setAccessible(true);
        thread.set(coordinator, this.worker);
        coordinator.recordedHolds = new RecordedFrameHolds();
        return coordinator;
    }

    private void queueFrame() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        FullFrameRenderThread.DeferredFramePacket packet = new FullFrameRenderThread.DeferredFramePacket(1L, 0,
                ignored -> {
                    started.countDown();
                    try {
                        this.recordFrame.await();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                });
        packet.hold = QueuedFrameHolds.open();
        this.worker.submit(packet);
        assertTrue(started.await(5, TimeUnit.SECONDS));
    }
}
