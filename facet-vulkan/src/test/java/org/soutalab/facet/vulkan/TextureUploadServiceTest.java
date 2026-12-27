package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The upload queue's flush policy, without a device: FIFO order is never rearranged, a batch
 * ends at the first request that does not fit, a deferrable head defers (and is counted), and
 * an immediate head reports the timeline value to await instead of deferring. The submitter is
 * a fake that hands out increasing timeline stamps and remembers every batch it was given, so
 * the tests read the service's behaviour off what the device seam would have recorded.
 */
class TextureUploadServiceTest {

    /** Records every batch and stamps them 100, 101, 102, ... in submission order. */
    private static final class FakeSubmitter implements TextureUploadService.BatchSubmitter {
        final List<List<TextureUploadService.ResolvedUpload>> batches =
                new ArrayList<List<TextureUploadService.ResolvedUpload>>();
        private long nextStamp = 100L;

        @Override
        public long submit(List<TextureUploadService.ResolvedUpload> batch) {
            this.batches.add(new ArrayList<TextureUploadService.ResolvedUpload>(batch));
            return this.nextStamp++;
        }

        long lastStamp() {
            return this.nextStamp - 1L;
        }
    }

    /** Records every batch into the frame buffer instead of submitting it: no stamp exists yet. */
    private static final class FrameRidingSubmitter implements TextureUploadService.BatchSubmitter {
        final List<List<TextureUploadService.ResolvedUpload>> batches =
                new ArrayList<List<TextureUploadService.ResolvedUpload>>();

        @Override
        public long submit(List<TextureUploadService.ResolvedUpload> batch) {
            this.batches.add(new ArrayList<TextureUploadService.ResolvedUpload>(batch));
            return FRAME_RIDING;
        }
    }

    @Test
    void aFrameRidingBatchHoldsItsSlicesUntilTheOwnerResolvesThem() {
        TextureUploadService service = new TextureUploadService(4096L, 1L);
        FrameRidingSubmitter submitter = new FrameRidingSubmitter();
        service.enqueue(request(11L, 4096L, TextureUploadService.Urgency.DEFERRABLE));
        TextureUploadService.FlushResult result = service.flush(0L, submitter);
        assertEquals(1, result.batchesSubmitted());
        assertEquals(0, service.pendingRequests(), "a riding batch still leaves the queue");
        assertTrue(service.stagingPool().hasFrameRiding());
        service.enqueue(request(12L, 16L, TextureUploadService.Urgency.DEFERRABLE));
        TextureUploadService.FlushResult held = service.flush(Long.MAX_VALUE / 4L, submitter);
        assertEquals(0, held.batchesSubmitted(),
                "the riding batch's slices are not freed by any completed value while unstamped");
        assertEquals(1, service.pendingRequests());
        service.stagingPool().resolveFrameRiding(0L, 42L);
        TextureUploadService.FlushResult landed = service.flush(42L, submitter);
        assertEquals(1, landed.batchesSubmitted(),
                "once the resolve stamps the slices, the completion currency retires them");
        assertEquals(0, service.pendingRequests());
    }

    private static TextureUploadService.UploadRequest request(long image, long bytes,
            TextureUploadService.Urgency urgency) {
        return new TextureUploadService.UploadRequest(image, 0, 7, false, urgency,
                new TextureUploadService.Region(0, 0, 1, 0, 0, 0, 1, 1, 1), 0x1000L, bytes);
    }

    @Test
    void aFlushSubmitsTheWholeQueueAsOneFifoBatch() {
        TextureUploadService service = new TextureUploadService(4096L, 1L);
        FakeSubmitter submitter = new FakeSubmitter();
        service.enqueue(request(11L, 100L, TextureUploadService.Urgency.DEFERRABLE));
        service.enqueue(request(12L, 200L, TextureUploadService.Urgency.IMMEDIATE));
        service.enqueue(request(13L, 300L, TextureUploadService.Urgency.DEFERRABLE));

        TextureUploadService.FlushResult result = service.flush(0L, submitter);

        assertEquals(1, result.batchesSubmitted());
        assertEquals(3, result.requestsSubmitted());
        assertEquals(600L, result.bytesSubmitted());
        assertEquals(0, result.deferredRequests());
        assertEquals(0L, result.blockedOnValue());
        assertEquals(0, service.pendingRequests());
        assertEquals(1L, service.submits());
        assertEquals(600L, service.uploadedBytes());
        List<TextureUploadService.ResolvedUpload> batch = submitter.batches.get(0);
        assertEquals(11L, batch.get(0).request.image);
        assertEquals(12L, batch.get(1).request.image);
        assertEquals(13L, batch.get(2).request.image);
        assertEquals(0L, batch.get(0).stagingOffset);
        assertEquals(100L, batch.get(1).stagingOffset);
        assertEquals(300L, batch.get(2).stagingOffset);
    }

    @Test
    void aBatchEndsAtTheFirstRequestThatDoesNotFitAndTheRestDefers() {
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        FakeSubmitter submitter = new FakeSubmitter();
        service.enqueue(request(11L, 400L, TextureUploadService.Urgency.DEFERRABLE));
        service.enqueue(request(12L, 400L, TextureUploadService.Urgency.DEFERRABLE));
        service.enqueue(request(13L, 400L, TextureUploadService.Urgency.DEFERRABLE));

        TextureUploadService.FlushResult first = service.flush(0L, submitter);

        assertEquals(1, first.batchesSubmitted());
        assertEquals(2, first.requestsSubmitted(), "two 400-byte slices fit the 1024-byte pool");
        assertEquals(1, first.deferredRequests());
        assertEquals(400L, first.deferredBytes());
        assertEquals(400L, service.deferredBytesTotal());
        assertEquals(1, service.pendingRequests());

        TextureUploadService.FlushResult second = service.flush(submitter.lastStamp(), submitter);

        assertEquals(1, second.batchesSubmitted());
        assertEquals(1, second.requestsSubmitted(), "the deferred upload goes out once its space completes");
        assertEquals(0, service.pendingRequests());
        assertEquals(2L, service.submits());
        assertEquals(1200L, service.uploadedBytes());
    }

    @Test
    void anImmediateHeadReportsTheValueToAwaitInsteadOfDeferring() {
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        FakeSubmitter submitter = new FakeSubmitter();
        service.enqueue(request(11L, 600L, TextureUploadService.Urgency.IMMEDIATE));
        service.flush(0L, submitter);
        long stamp = submitter.lastStamp();

        service.enqueue(request(12L, 600L, TextureUploadService.Urgency.IMMEDIATE));
        TextureUploadService.FlushResult blocked = service.flush(0L, submitter);

        assertEquals(0, blocked.batchesSubmitted());
        assertEquals(0, blocked.deferredRequests(), "an immediate upload is never counted as deferred");
        assertEquals(stamp, blocked.blockedOnValue(),
                "the flush names the completion that frees the oldest staging data");
        assertEquals(0L, service.deferredBytesTotal());
        assertEquals(1, service.pendingRequests());

        TextureUploadService.FlushResult retried = service.flush(stamp, submitter);
        assertEquals(1, retried.requestsSubmitted());
        assertEquals(0L, retried.blockedOnValue());
    }

    @Test
    void aDeferrableHeadNeverReportsBlockedOn() {
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        FakeSubmitter submitter = new FakeSubmitter();
        service.enqueue(request(11L, 600L, TextureUploadService.Urgency.DEFERRABLE));
        service.flush(0L, submitter);

        service.enqueue(request(12L, 600L, TextureUploadService.Urgency.DEFERRABLE));
        TextureUploadService.FlushResult result = service.flush(0L, submitter);

        assertEquals(0L, result.blockedOnValue());
        assertEquals(1, result.deferredRequests());
        assertEquals(600L, result.deferredBytes());
    }

    @Test
    void slicesAreReusedOnceTheirBatchCompletes() {
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        FakeSubmitter submitter = new FakeSubmitter();
        service.enqueue(request(11L, 512L, TextureUploadService.Urgency.IMMEDIATE));
        service.flush(0L, submitter);
        assertEquals(0L, submitter.batches.get(0).get(0).stagingOffset);

        service.enqueue(request(12L, 512L, TextureUploadService.Urgency.IMMEDIATE));
        service.flush(submitter.lastStamp(), submitter);
        assertEquals(0L, submitter.batches.get(1).get(0).stagingOffset,
                "the completed batch's slice is the first one handed out again");
    }

    @Test
    void aDeferredRequestReadsItsSnapshotNotTheCallersBuffer() {
        // U1 (2026-12-09): a request the gate leaves queued must keep the bytes it was
        // enqueued with even after the caller reuses and releases its source buffer -
        // that detachment is what lets the enqueue seat leave it queued for the budget
        // path instead of ungated-draining it in the enqueueing frame.
        long source = org.lwjgl.system.MemoryUtil.nmemAlloc(64L);
        assertTrue(source != 0L);
        try {
            for (int i = 0; i < 64; i++) {
                org.lwjgl.system.MemoryUtil.memPutByte(source + i, (byte) (i + 1));
            }
            TextureUploadService service = new TextureUploadService(4096L, 1L);
            TextureUploadService.UploadRequest request = new TextureUploadService.UploadRequest(
                    11L, 0, 7, false, TextureUploadService.Urgency.DEFERRABLE,
                    new TextureUploadService.Region(0, 0, 1, 0, 0, 0, 1, 1, 1), source, 64L);
            service.enqueue(request);

            TextureUploadService.FlushResult gated = service.flush(0L, new FakeSubmitter(), r -> false);
            assertEquals(0, gated.batchesSubmitted(), "the gate leaves the request queued");
            assertEquals(1, service.pendingRequests());
            assertTrue(service.snapshotQueuedSource(request),
                    "the queued request's bytes are snapshotted");
            assertTrue(request.sourceAddress != source, "the request now reads its own copy");

            // The caller overwrites and releases its buffer, as it may once enqueue returned.
            for (int i = 0; i < 64; i++) {
                org.lwjgl.system.MemoryUtil.memPutByte(source + i, (byte) 0xEE);
            }
            org.lwjgl.system.MemoryUtil.nmemFree(source);
            source = 0L;

            final byte[] seen = new byte[64];
            TextureUploadService.BatchSubmitter capturing = batch -> {
                TextureUploadService.ResolvedUpload resolved = batch.get(0);
                for (int i = 0; i < 64; i++) {
                    seen[i] = org.lwjgl.system.MemoryUtil.memGetByte(resolved.request.sourceAddress + i);
                }
                return 100L;
            };
            TextureUploadService.FlushResult landed = service.flush(0L, capturing);
            assertEquals(1, landed.requestsSubmitted());
            assertEquals(0, service.pendingRequests());
            for (int i = 0; i < 64; i++) {
                assertEquals((byte) (i + 1), seen[i],
                        "the deferred batch carries the enqueued bytes, not the reused buffer's");
            }
            assertTrue(!request.hasOwnedSource(),
                    "submission releases the owned source copy");
        } finally {
            if (source != 0L) {
                org.lwjgl.system.MemoryUtil.nmemFree(source);
            }
        }
    }

    @Test
    void aSubmitFailureReturnsTheBatchesSlicesAndRetainsTheQueue() {
        long source = org.lwjgl.system.MemoryUtil.nmemAlloc(64L);
        assertTrue(source != 0L);
        try {
            for (int i = 0; i < 64; i++) {
                org.lwjgl.system.MemoryUtil.memPutByte(source + i, (byte) (i + 1));
            }
            TextureUploadService service = new TextureUploadService(1024L, 16L);
            TextureUploadService.UploadRequest snapshotted = new TextureUploadService.UploadRequest(
                    12L, 0, 7, false, TextureUploadService.Urgency.DEFERRABLE,
                    new TextureUploadService.Region(0, 0, 1, 0, 0, 0, 1, 1, 1), source, 64L);
            service.enqueue(request(11L, 100L, TextureUploadService.Urgency.DEFERRABLE));
            service.enqueue(snapshotted);
            service.enqueue(request(13L, 300L, TextureUploadService.Urgency.DEFERRABLE));
            assertTrue(service.snapshotQueuedSource(snapshotted));

            TextureUploadService.BatchSubmitter failing = batch -> {
                throw new IllegalStateException("record failed");
            };
            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> service.flush(0L, failing));
            assertEquals("record failed", thrown.getMessage());
            assertEquals(0L, service.stagingPool().usedBytes(),
                    "every slice reserved for the failed batch is free again");
            assertEquals(1024L, service.stagingPool().largestFreeRun(),
                    "the rolled-back reservations coalesce into the whole pool");
            assertFalse(service.stagingPool().hasOutstanding());
            assertEquals(3, service.pendingRequests());
            assertEquals(464L, service.pendingBytes());
            assertEquals(0L, service.submits());
            assertEquals(0L, service.uploadedBytes());
            assertTrue(service.isQueued(snapshotted));
            assertTrue(snapshotted.hasOwnedSource(), "the failed batch retains its source snapshot");
            assertTrue(snapshotted.sourceAddress != source, "the request still reads its own copy");

            FakeSubmitter succeeding = new FakeSubmitter();
            TextureUploadService.FlushResult result = service.flush(0L, succeeding);
            assertEquals(1, result.batchesSubmitted());
            assertEquals(3, result.requestsSubmitted());
            assertEquals(464L, result.bytesSubmitted());
            assertEquals(1, succeeding.batches.size());
            assertEquals(11L, succeeding.batches.get(0).get(0).request.image);
            assertEquals(12L, succeeding.batches.get(0).get(1).request.image);
            assertEquals(13L, succeeding.batches.get(0).get(2).request.image);
            assertEquals(0, service.pendingRequests());
            assertEquals(0L, service.pendingBytes());
            assertFalse(snapshotted.hasOwnedSource(),
                    "the successful submit releases the owned source copy");
            assertEquals(1L, service.submits());
            assertEquals(464L, service.uploadedBytes());
            assertEquals(464L, service.stagingPool().usedBytes());

            service.flush(succeeding.lastStamp(), succeeding);
            assertEquals(0L, service.stagingPool().usedBytes(),
                    "the pool releases the submitted slices once their stamp completes");
            assertEquals(1024L, service.stagingPool().largestFreeRun());
        } finally {
            org.lwjgl.system.MemoryUtil.nmemFree(source);
        }
    }

    @Test
    void aSubmitFailureAfterAnEarlierBatchKeepsThatBatchAndRetriesTheRestOnce() {
        long source = org.lwjgl.system.MemoryUtil.nmemAlloc(200L);
        assertTrue(source != 0L);
        try {
            for (int i = 0; i < 200; i++) {
                org.lwjgl.system.MemoryUtil.memPutByte(source + i, (byte) (i + 1));
            }
            TextureUploadService service = new TextureUploadService(512L, 1L);
            TextureUploadService.UploadRequest first =
                    request(11L, 200L, TextureUploadService.Urgency.DEFERRABLE);
            TextureUploadService.UploadRequest second = new TextureUploadService.UploadRequest(
                    12L, 0, 7, false, TextureUploadService.Urgency.DEFERRABLE,
                    new TextureUploadService.Region(0, 0, 1, 0, 0, 0, 1, 1, 1), source, 200L);
            TextureUploadService.UploadRequest third =
                    request(13L, 100L, TextureUploadService.Urgency.DEFERRABLE);
            service.enqueue(first);
            service.enqueue(second);
            service.enqueue(third);
            assertTrue(service.snapshotQueuedSource(second));

            List<List<TextureUploadService.ResolvedUpload>> attempts =
                    new ArrayList<List<TextureUploadService.ResolvedUpload>>();
            TextureUploadService.BatchSubmitter flaky = batch -> {
                attempts.add(new ArrayList<TextureUploadService.ResolvedUpload>(batch));
                if (attempts.size() == 2) {
                    throw new IllegalStateException("second batch failed");
                }
                return 100L;
            };
            boolean[] refusedOnce = { false };
            TextureUploadService.DeferralGate gate = request -> {
                if (request == second && !refusedOnce[0]) {
                    refusedOnce[0] = true;
                    return false;
                }
                return true;
            };

            assertThrows(IllegalStateException.class, () -> service.flush(0L, flaky, gate));
            assertEquals(2, attempts.size(), "the first batch submitted and the second was attempted");
            assertEquals(1, attempts.get(0).size());
            assertEquals(11L, attempts.get(0).get(0).request.image);
            assertEquals(2, attempts.get(1).size());
            assertEquals(12L, attempts.get(1).get(0).request.image);
            assertEquals(13L, attempts.get(1).get(1).request.image);
            assertEquals(200L, service.stagingPool().usedBytes(),
                    "only the first, accepted batch's slice stays in flight");
            assertEquals(312L, service.stagingPool().largestFreeRun(),
                    "the rolled-back second batch coalesces into one free run");
            assertEquals(100L, service.stagingPool().oldestInFlightValue());
            assertEquals(2, service.pendingRequests());
            assertEquals(300L, service.pendingBytes());
            assertEquals(1L, service.submits());
            assertEquals(200L, service.uploadedBytes());
            assertFalse(service.isQueued(first));
            assertTrue(service.isQueued(second));
            assertTrue(service.isQueued(third));
            assertTrue(second.hasOwnedSource(), "the retried request keeps its snapshot");

            FakeSubmitter retry = new FakeSubmitter();
            TextureUploadService.FlushResult result = service.flush(100L, retry);
            assertEquals(1, result.batchesSubmitted());
            assertEquals(2, result.requestsSubmitted());
            assertEquals(300L, result.bytesSubmitted());
            assertEquals(0, service.pendingRequests());
            assertEquals(0L, service.pendingBytes());
            assertFalse(second.hasOwnedSource(), "the successful retry releases the snapshot");
            List<TextureUploadService.ResolvedUpload> retried = retry.batches.get(0);
            assertEquals(2, retried.size());
            assertEquals(12L, retried.get(0).request.image);
            assertEquals(13L, retried.get(1).request.image);
            assertEquals(0L, retried.get(0).stagingOffset,
                    "the completed first batch's slice is reused by the retry");
            assertEquals(300L, service.stagingPool().usedBytes(),
                    "the retried batch's 300 bytes are the only slices now in flight");

            service.flush(retry.lastStamp(), retry);
            assertEquals(0L, service.stagingPool().usedBytes());
            assertEquals(512L, service.stagingPool().largestFreeRun());
            assertEquals(0, service.pendingRequests());
            assertEquals(2L, service.submits());
            assertEquals(500L, service.uploadedBytes());
        } finally {
            org.lwjgl.system.MemoryUtil.nmemFree(source);
        }
    }

    @Test
    void aPartialFrameRecordingFailureHoldsReferencedSlicesAndLeavesTheLedgerUntouched() throws Exception {
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        UploadBudgetLedger ledger = new UploadBudgetLedger(4096L, 4096L);
        ArrayList<Long> frameSlices = new ArrayList<Long>();
        Set<TextureUploadService.UploadRequest> deferredNoted =
                Collections.newSetFromMap(new IdentityHashMap<TextureUploadService.UploadRequest, Boolean>());
        setField(context, "textureUploadService", service);
        setField(context, "framePreludeTextureSlices", frameSlices);
        setField(context, "uploadBudget", ledger);
        setField(context, "textureDeferredNoted", deferredNoted);
        setField(context, "uploadBudgetFrameKeySupplied", Boolean.TRUE);
        setField(context, "uploadBudgetFrameKey", Long.valueOf(7L));

        TextureUploadService.UploadRequest first =
                request(11L, 100L, TextureUploadService.Urgency.DEFERRABLE);
        TextureUploadService.UploadRequest second =
                request(12L, 100L, TextureUploadService.Urgency.DEFERRABLE);
        TextureUploadService.UploadRequest third =
                request(13L, 100L, TextureUploadService.Urgency.DEFERRABLE);
        service.enqueue(first);
        service.enqueue(second);
        service.enqueue(third);
        assertTrue(ledger.noteDeferred(100L));
        deferredNoted.add(second);

        int[] recordedUploads = { 0 };
        TextureUploadService.BatchSubmitter partialFrame = batch ->
                context.facet$recordTextureBatchIntoFrameWith(null, batch,
                        (commandBuffer, stack, resolved) -> {
                            if (recordedUploads[0]++ == 1) {
                                throw new IllegalStateException("record failed partway through the frame batch");
                            }
                        });

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> service.flush(0L, partialFrame));
        assertEquals("record failed partway through the frame batch", thrown.getMessage());
        assertEquals(0L, ledger.windowBytes(), "a failed frame batch charges nothing to the budget window");
        assertEquals(0L, ledger.totalFlushedBytes());
        assertEquals(100L, ledger.deferredOutstandingBytes(),
                "the deferred note is not settled before the whole batch records");
        assertTrue(deferredNoted.contains(second));
        assertEquals(3, service.pendingRequests(), "every request stays queued for retry");
        assertEquals(0L, service.submits());
        assertEquals(2, frameSlices.size(),
                "only slices whose recording was attempted enter the frame ledger");
        long referencedFirst = frameSlices.get(0).longValue();
        long referencedSecond = frameSlices.get(1).longValue();
        assertEquals(0L, referencedFirst);
        assertEquals(100L, referencedSecond);
        assertEquals(200L, service.stagingPool().usedBytes(),
                "both referenced slices remain held; the unrecorded third slice returned to free");
        assertFalse(service.stagingPool().isReserved(referencedFirst));
        assertFalse(service.stagingPool().isReserved(referencedSecond));
        assertTrue(service.stagingPool().hasFrameRiding());

        TextureUploadService.BatchSubmitter retriedFrame = batch ->
                context.facet$recordTextureBatchIntoFrameWith(null, batch,
                        (commandBuffer, stack, resolved) -> { });
        TextureUploadService.FlushResult result = service.flush(0L, retriedFrame);
        assertEquals(1, result.batchesSubmitted());
        assertEquals(3, result.requestsSubmitted());
        assertEquals(5, frameSlices.size());
        assertEquals(frameSlices.size(), new HashSet<Long>(frameSlices).size(),
                "the frame ledger carries no duplicate offsets");
        for (int i = 2; i < frameSlices.size(); i++) {
            long offset = frameSlices.get(i).longValue();
            assertTrue(offset != referencedFirst && offset != referencedSecond,
                    "a retried upload never reuses a slice still referenced by recorded frame commands");
        }
        assertEquals(500L, service.stagingPool().usedBytes(),
                "all five slices remain held until the frame resolves them");
        assertEquals(300L, ledger.windowBytes(), "the accepted retry charges its bytes once");
        assertEquals(300L, ledger.totalFlushedBytes());
        assertEquals(0L, ledger.deferredOutstandingBytes(), "the retry settles the deferred note once");
        assertTrue(deferredNoted.isEmpty());
        assertEquals(1L, service.submits());
        assertEquals(300L, service.uploadedBytes());

        for (Long offset : frameSlices) {
            service.stagingPool().resolveFrameRiding(offset.longValue(), 9L);
        }
        service.stagingPool().releaseCompleted(9L);
        assertEquals(0L, service.stagingPool().usedBytes(),
                "the frame reclaim resolves and retires every carried slice exactly once");
        assertEquals(0, service.pendingRequests());
    }

    @Test
    void aFailedDrainHoldsItsReferencedSlicesUntilTheDeferredEntryReclaimsThemAndTheRetryWaits() throws Exception {
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        setField(context, "textureUploadService", service);

        // A failed drain is the production catch after the batch's slice attach: it holds
        // every still-RESERVED slice FRAME_RIDING and rethrows, and the service leaves those
        // held slices out of its own RESERVED rollback so the queued entry's reclaim resolves
        // them. Drive the same hold through the production helper before throwing.
        Method hold = VulkanContext.class.getDeclaredMethod("facet$holdTextureBatchSlices", List.class);
        hold.setAccessible(true);
        service.enqueue(request(11L, 1024L, TextureUploadService.Urgency.DEFERRABLE));
        long[] held = new long[1];
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> service.flush(0L, batch -> {
                    held[0] = batch.get(0).stagingOffset;
                    try {
                        hold.invoke(context, batch);
                    } catch (ReflectiveOperationException failure) {
                        throw new AssertionError(failure);
                    }
                    throw new IllegalStateException("drain flush failed after holding its slices");
                }));
        assertEquals("drain flush failed after holding its slices", thrown.getMessage());
        assertEquals(1, service.pendingRequests(), "the failed batch stays queued for a retry");
        assertEquals(0L, service.submits());
        assertEquals(1024L, service.stagingPool().usedBytes());
        assertTrue(service.stagingPool().hasFrameRiding(),
                "the failed drain's referenced slice is held, not returned to FREE");

        Object entry = deferredTextureEntry(service, 42L, held);
        resolveDeferredTextureSlices(context, entry);
        assertFalse(service.stagingPool().hasFrameRiding(),
                "the deferred entry's reclaim resolves the held slice");
        assertEquals(42L, service.stagingPool().oldestInFlightValue(),
                "with the carrying batch's completion identity");
        assertNull(readField(entry, "textureStagingSlices"),
                "the entry clears the slices it resolved");
        assertNull(readField(entry, "textureStagingService"),
                "and the service it owned, so a pooled entry pins nothing");

        assertEquals(0, service.flush(41L, new FakeSubmitter()).batchesSubmitted(),
                "the retry cannot reuse the slice before its resolved stamp completes");
        FakeSubmitter retry = new FakeSubmitter();
        TextureUploadService.FlushResult retried = service.flush(42L, retry);
        assertEquals(1, retried.batchesSubmitted(), "the retry runs once the resolved stamp completes");
        assertEquals(1, retried.requestsSubmitted());
        assertEquals(0, service.pendingRequests());
        assertEquals(0L, retry.batches.get(0).get(0).stagingOffset,
                "the retry reuses the slice once its resolved stamp completes");
        assertEquals(1024L, service.stagingPool().usedBytes());
    }

    @Test
    void aSuccessfulDrainDetachesItsEntrySoAStaleReclaimCannotTouchARecycledSlice() throws Exception {
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        setField(context, "textureUploadService", service);

        service.enqueue(request(11L, 100L, TextureUploadService.Urgency.DEFERRABLE));
        long[] drainSlices = new long[1];
        service.flush(0L, batch -> {
            drainSlices[0] = batch.get(0).stagingOffset;
            return 7L;
        });
        assertEquals(7L, service.stagingPool().oldestInFlightValue(),
                "a successful drain marks its slice in flight with the returned stamp");

        Object entry = deferredTextureEntry(service, 42L, drainSlices);
        ArrayDeque<Object> deferred = new ArrayDeque<Object>();
        deferred.add(entry);
        setField(context, "deferredSubmits", deferred);

        detachDeferredTextureSlices(context, 42L, drainSlices);
        assertNull(readField(entry, "textureStagingSlices"),
                "the successful drain's entry stops owning its slices");
        assertNull(readField(entry, "textureStagingService"),
                "and pins no service after the detach");

        service.flush(7L, new FakeSubmitter());
        assertEquals(0L, service.stagingPool().usedBytes(),
                "the drain's own stamp retires its slice");
        service.enqueue(request(12L, 100L, TextureUploadService.Urgency.DEFERRABLE));
        long[] recycled = new long[1];
        service.flush(0L, batch -> {
            recycled[0] = batch.get(0).stagingOffset;
            return TextureUploadService.BatchSubmitter.FRAME_RIDING;
        });
        assertEquals(drainSlices[0], recycled[0],
                "a later frame-riding batch recycles the freed offset");
        assertTrue(service.stagingPool().hasFrameRiding());

        resolveDeferredTextureSlices(context, entry);
        assertTrue(service.stagingPool().hasFrameRiding(),
                "the stale drain entry cannot resolve the recycled frame-riding slice");
        assertEquals(0L, service.stagingPool().oldestInFlightValue(),
                "and cannot stamp it with the old batch's identity");
        service.stagingPool().releaseCompleted(Long.MAX_VALUE);
        assertEquals(100L, service.stagingPool().usedBytes(),
                "so the recycled slice is not freed while its new batch is still pending");
    }

    @Test
    void detachingRequiresTheMatchingBatchSerialAndSliceArray() throws Exception {
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        setField(context, "textureUploadService", service);
        long[] slices = { 0L };
        Object entry = deferredTextureEntry(service, 42L, slices);
        ArrayDeque<Object> deferred = new ArrayDeque<Object>();
        deferred.add(entry);
        setField(context, "deferredSubmits", deferred);

        detachDeferredTextureSlices(context, 43L, slices);
        assertSame(slices, readField(entry, "textureStagingSlices"),
                "a different batch serial leaves the entry's slices attached");
        detachDeferredTextureSlices(context, 42L, new long[] { 0L });
        assertSame(slices, readField(entry, "textureStagingSlices"),
                "an equal but distinct slice array leaves the entry's slices attached");
        detachDeferredTextureSlices(context, 42L, slices);
        assertNull(readField(entry, "textureStagingSlices"),
                "the matching batch serial and array identity detach the entry");
        assertNull(readField(entry, "textureStagingService"));
    }

    @Test
    void anAttachedEntryLeavesServiceStampedSlicesUntouched() throws Exception {
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        setField(context, "textureUploadService", service);

        service.enqueue(request(11L, 100L, TextureUploadService.Urgency.DEFERRABLE));
        long[] stamped = new long[1];
        service.flush(0L, batch -> {
            stamped[0] = batch.get(0).stagingOffset;
            return 7L;
        });
        assertEquals(7L, service.stagingPool().oldestInFlightValue(),
                "a successful drain marks its slice in flight with the returned stamp");

        Object entry = deferredTextureEntry(service, 3L, stamped);
        resolveDeferredTextureSlices(context, entry);
        assertEquals(7L, service.stagingPool().oldestInFlightValue(),
                "an attached entry does not re-stamp a slice the service already stamped");
        service.stagingPool().releaseCompleted(6L);
        assertEquals(100L, service.stagingPool().usedBytes(),
                "the service's stamp still governs retirement");
        service.stagingPool().releaseCompleted(7L);
        assertEquals(0L, service.stagingPool().usedBytes());
    }

    /**
     * The deferred entry a standalone texture batch's submitter queues with these slices and
     * service, built reflectively because the submitter's own recording is device-bound. The
     * hold, detach and reclaim paths the tests drive on it are the production ones.
     */
    private static Object deferredTextureEntry(TextureUploadService service, long serial,
            long[] slices) throws ReflectiveOperationException {
        VulkanContext.SharedBatch batch = new VulkanContext.SharedBatch();
        setField(batch, "serial", Long.valueOf(serial));
        setField(batch, "pending", Integer.valueOf(1));
        Class<?> entryClass = Class.forName("org.soutalab.facet.vulkan.VulkanContext$DeferredSubmit");
        java.lang.reflect.Constructor<?> constructor = entryClass.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object entry = constructor.newInstance();
        setField(entry, "batch", batch);
        setField(entry, "textureStagingSlices", slices);
        setField(entry, "textureStagingService", service);
        return entry;
    }

    private static void resolveDeferredTextureSlices(VulkanContext context, Object entry) throws Exception {
        Class<?> entryClass = Class.forName("org.soutalab.facet.vulkan.VulkanContext$DeferredSubmit");
        java.lang.reflect.Method resolve = VulkanContext.class.getDeclaredMethod(
                "facet$resolveFrameRidingTextureSlices", entryClass);
        resolve.setAccessible(true);
        resolve.invoke(context, entry);
    }

    private static void detachDeferredTextureSlices(VulkanContext context, long serial, long[] slices)
            throws Exception {
        Method detach = VulkanContext.class.getDeclaredMethod(
                "facet$detachDeferredTextureSlices", long.class, long[].class);
        detach.setAccessible(true);
        detach.invoke(context, Long.valueOf(serial), slices);
    }

    private static Object readField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void cancelDropsOnlyTheNamedImagesRequestsAndKeepsFifoOrder() {
        // q-facet-v040-1086/1089: the destroy seat cancels its own image's queued
        // requests before draining, because a queued request freezes the raw VkImage
        // handle it was enqueued with and the drain's early exits can leave it queued
        // past the handle's retirement. Other images' requests are untouched and keep
        // their FIFO order.
        TextureUploadService service = new TextureUploadService(4096L, 1L);
        FakeSubmitter submitter = new FakeSubmitter();
        service.enqueue(request(11L, 16L, TextureUploadService.Urgency.DEFERRABLE));
        service.enqueue(request(22L, 32L, TextureUploadService.Urgency.DEFERRABLE));
        service.enqueue(request(11L, 64L, TextureUploadService.Urgency.DEFERRABLE));
        service.enqueue(request(33L, 128L, TextureUploadService.Urgency.DEFERRABLE));

        assertEquals(2, service.cancelRequestsFor(11L), "both of image 11's requests drop");
        assertEquals(2, service.pendingRequests());
        assertEquals(160L, service.pendingBytes(), "only the survivors' bytes stay pending");
        assertEquals(2L, service.cancelledRequests());

        TextureUploadService.FlushResult result = service.flush(0L, submitter);
        assertEquals(2, result.requestsSubmitted(), "the cancelled requests are never submitted");
        assertEquals(22L, submitter.batches.get(0).get(0).request.image);
        assertEquals(33L, submitter.batches.get(0).get(1).request.image);
        assertEquals(0, service.pendingRequests());
    }

    @Test
    void cancelReleasesTheDroppedRequestsOwnedSnapshot() {
        long source = org.lwjgl.system.MemoryUtil.nmemAlloc(64L);
        assertTrue(source != 0L);
        try {
            TextureUploadService service = new TextureUploadService(4096L, 1L);
            TextureUploadService.UploadRequest request = new TextureUploadService.UploadRequest(
                    11L, 0, 7, false, TextureUploadService.Urgency.DEFERRABLE,
                    new TextureUploadService.Region(0, 0, 1, 0, 0, 0, 1, 1, 1), source, 64L);
            service.enqueue(request);
            assertTrue(service.snapshotQueuedSource(request));
            assertTrue(request.hasOwnedSource(), "the queued request holds its snapshot");

            assertEquals(1, service.cancelRequestsFor(11L));
            assertFalse(request.hasOwnedSource(),
                    "cancelling frees the dropped request's owned source copy");
            assertEquals(0, service.pendingRequests());
            assertEquals(0L, service.pendingBytes());
        } finally {
            org.lwjgl.system.MemoryUtil.nmemFree(source);
        }
    }

    @Test
    void cancelOfAnAbsentImageChangesNothing() {
        TextureUploadService service = new TextureUploadService(4096L, 1L);
        service.enqueue(request(11L, 16L, TextureUploadService.Urgency.DEFERRABLE));
        assertEquals(0, service.cancelRequestsFor(99L));
        assertEquals(1, service.pendingRequests());
        assertEquals(16L, service.pendingBytes());
        assertEquals(0L, service.cancelledRequests());
    }

    @Test
    void anOversizeUploadIsRefusedAtEnqueue() {
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        assertThrows(IllegalArgumentException.class,
                () -> service.enqueue(request(11L, 1025L, TextureUploadService.Urgency.DEFERRABLE)));
        assertEquals(0, service.pendingRequests());
    }

    @Test
    void anEmptyFlushSubmitsNothing() {
        TextureUploadService service = new TextureUploadService(1024L, 1L);
        FakeSubmitter submitter = new FakeSubmitter();
        TextureUploadService.FlushResult result = service.flush(0L, submitter);
        assertEquals(0, result.batchesSubmitted());
        assertTrue(submitter.batches.isEmpty());
        assertEquals(0L, service.submits());
    }

    @Test
    void requestValidationRejectsNonsense() {
        assertThrows(IllegalArgumentException.class, () -> request(0L, 16L,
                TextureUploadService.Urgency.DEFERRABLE));
        assertThrows(IllegalArgumentException.class, () -> request(11L, 0L,
                TextureUploadService.Urgency.DEFERRABLE));
        assertThrows(IllegalArgumentException.class,
                () -> new TextureUploadService.Region(0, 0, 1, 0, 0, 0, 0, 1, 1));
    }
}
