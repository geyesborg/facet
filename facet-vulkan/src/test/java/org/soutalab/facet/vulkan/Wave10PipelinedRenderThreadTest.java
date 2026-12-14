package org.soutalab.facet.vulkan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Wave10PipelinedRenderThreadTest {

    @Test
    void executesPacketsInStrictFifoOrderAndHonorsAwaitTicket() {
        List<Long> recordedTickets = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger totalEntries = new AtomicInteger();
        PipelinedRenderThread worker = new PipelinedRenderThread(packet -> {
            recordedTickets.add(packet.ticket);
            totalEntries.addAndGet(packet.entryCount);
        });
        try {
            long lastTicket = 0L;
            for (int i = 0; i < 20; i++) {
                int slot = i % PipelinedRenderThread.FRAME_SLOTS;
                long frameId = 100L + i;
                assertTrue(worker.canAccept(slot, frameId));
                PipelinedRenderThread.RenderBatchPacket p = worker.preparePacket(slot, frameId);
                p.ensureEntryCapacity(8);
                p.entryCount = 8;
                lastTicket = worker.commitPacket(p);
            }
            worker.awaitTicket(lastTicket);
            assertEquals(20, recordedTickets.size());
            assertEquals(160, totalEntries.get());
            for (int i = 0; i < 20; i++) {
                assertEquals(i + 1L, recordedTickets.get(i).longValue());
            }
            assertEquals(20L, worker.offloadedSegmentsCount());
            assertEquals(lastTicket, worker.completedTicketValue());
            String summary = worker.summary();
            assertTrue(summary.contains("offloaded=20"), summary);
            assertTrue(summary.contains("entries=160"), summary);
            assertTrue(summary.contains("fail=0"), summary);
        } finally {
            worker.close();
        }
    }

    @Test
    void enforcesPerSlotSliceCapAndResetsOnNewFrame() {
        PipelinedRenderThread worker = new PipelinedRenderThread(packet -> {});
        try {
            int slot = 0;
            long frameId = 42L;
            for (int i = 0; i < PipelinedRenderThread.MAX_SLICES_PER_SLOT; i++) {
                assertTrue(worker.canAccept(slot, frameId), "slice " + i + " should be accepted");
                PipelinedRenderThread.RenderBatchPacket p = worker.preparePacket(slot, frameId);
                p.entryCount = 4;
                worker.commitPacket(p);
            }
            assertFalse(worker.canAccept(slot, frameId), "should refuse once MAX_SLICES_PER_SLOT is reached");
            worker.drain();
            // Next frame on the same slot resets slice cursor cleanly.
            assertTrue(worker.canAccept(slot, frameId + 1L));
        } finally {
            worker.close();
        }
    }

    @Test
    void packetGrowsEntryTwinAndStateArraysCleanly() {
        PipelinedRenderThread.RenderBatchPacket p = new PipelinedRenderThread.RenderBatchPacket();
        p.ensureEntryCapacity(200);
        p.ensureTwinCapacity(40);
        p.ensureStateCapacity(50);
        assertTrue(p.twinIndices.length >= 200);
        assertTrue(p.textureDescriptors.length >= 200);
        assertTrue(p.twinPipeline.length >= 40);
        assertTrue(p.stateCullMode.length >= 50);
    }
}
