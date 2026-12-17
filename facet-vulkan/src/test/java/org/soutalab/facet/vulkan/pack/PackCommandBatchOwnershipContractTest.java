package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.soutalab.facet.vulkan.TestInstances;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 ownership transfer in {@link PackCommandBatch.Builder#build()}:
 * the built batch keeps the builder's entries in order without a defensive copy, the batch
 * stays immutable from outside, the builder is spent after build (so the transferred list
 * can never be mutated through it), and the public constructor keeps its defensive copy.
 * Executes the production code path with dummy command buffers; no device is used.
 */
class PackCommandBatchOwnershipContractTest {

    private static VkCommandBuffer dummy(long handle) throws Exception {
        VkDevice device = TestInstances.allocate(VkDevice.class);
        return new VkCommandBuffer(handle, device);
    }

    @Test
    void buildTransfersEntriesInOrderAndBatchStaysImmutable() throws Exception {
        VkCommandBuffer first = dummy(11L);
        VkCommandBuffer cached = dummy(22L);
        VkCommandBuffer last = dummy(33L);

        PackCommandBatch.Builder builder = new PackCommandBatch.Builder(7L, 2);
        builder.appendSplicedPair(first, cached);
        builder.appendEndedSegment(last);
        PackCommandBatch batch = builder.build();

        assertEquals(7L, batch.frameId());
        assertEquals(2, batch.frameSlot());
        assertEquals(1, batch.spliceCount());
        assertEquals(List.of(first, cached, last), batch.primaryBuffers());
        assertThrows(UnsupportedOperationException.class,
                () -> batch.primaryBuffers().add(dummy(44L)));
    }

    @Test
    void builderIsSpentAfterBuildSoTransferredListCannotBeMutated() throws Exception {
        PackCommandBatch.Builder builder = new PackCommandBatch.Builder(8L, 0);
        builder.appendEndedSegment(dummy(55L));
        PackCommandBatch batch = builder.build();

        assertThrows(IllegalStateException.class, () -> builder.appendEndedSegment(dummy(66L)));
        assertThrows(IllegalStateException.class, () -> builder.appendSplicedPair(dummy(77L), dummy(88L)));
        assertThrows(IllegalStateException.class, builder::build);
        assertEquals(1, batch.primaryBuffers().size());
        assertEquals(55L, batch.primaryBuffers().get(0).address());
    }

    @Test
    void publicConstructorStillDefensivelyCopiesCallerList() throws Exception {
        List<VkCommandBuffer> caller = new ArrayList<>();
        caller.add(dummy(99L));
        PackCommandBatch batch = new PackCommandBatch(9L, 1, caller, 0);

        caller.add(dummy(111L));
        caller.clear();

        assertEquals(1, batch.primaryBuffers().size());
        assertEquals(99L, batch.primaryBuffers().get(0).address());
        assertTrue(batch.primaryBuffers().get(0).address() != 0L);
    }
}
