package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
