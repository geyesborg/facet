package org.soutalab.facet.vulkan;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The render thread's wait on the Lane 2 async worker ends when the worker finishes, not at a timer tick.
 *
 * <p>The wait used to poll with a 50 us park. Windows rounds that up to its timer period, so a drain the worker
 * had satisfied within microseconds still held the render thread for 0.5 to 2 ms, several times a frame. The
 * contract is therefore on the wake: the parks a drain needs are bounded by its backstop, and a poll is not.
 */
class Lane2AsyncDrainWakeContractTest {
    private static final int STRIDE = 24;
    private static final int VERTICES = 1 << 18;
    private static final int GROUPS = 64;
    private static final int ROUNDS = 8;
    private static final float[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

    @Test
    void theWorkerWakesTheDrainInsteadOfTheDrainPolling() throws Exception {
        ByteBuffer vertices = MemoryUtil.memCalloc(VERTICES * STRIDE);
        Lane2AsyncStream stream = new Lane2AsyncStream(null);
        try {
            VulkanDynamicMesh mesh = quadMesh(vertices);
            long allowed = 0L;
            for (int round = 0; round < ROUNDS; round++) {
                ImmediateGroup[] groups = new ImmediateGroup[GROUPS];
                for (int i = 0; i < GROUPS; i++) {
                    groups[i] = new ImmediateGroup(mesh, IDENTITY, IDENTITY, 0, 0, 0L, null, 0L);
                    stream.offer(groups[i], null);
                }
                long start = System.nanoTime();
                stream.drain();
                long waited = System.nanoTime() - start;
                // One park to be woken from, one for a spurious return, and the backstop's own ticks.
                allowed += 2L + waited / Lane2AsyncStream.DRAIN_BACKSTOP_NANOS;
                for (ImmediateGroup group : groups) {
                    assertNotEquals(Lane2AsyncStream.UNCOMPUTED_DISTANCE, group.asyncDistanceKey,
                            "drain() returned before the worker finished a queued group.");
                }
            }
            assertEquals((long) ROUNDS * GROUPS, stream.enqueuedDistance, "every group must reach the worker.");
            assertTrue(stream.drainParks > 0L, "the backlog must outlast the spins, or nothing was measured.");
            assertTrue(stream.drainParks <= allowed,
                    "drain() parked " + stream.drainParks + " times, over the " + allowed
                            + " a woken wait needs: it is polling a timer.");
        } finally {
            stream.close();
            MemoryUtil.memFree(vertices);
        }
    }

    /** A mesh over host memory: the worker reads only its address, count and layout, so no device is needed. */
    private static VulkanDynamicMesh quadMesh(ByteBuffer vertices) throws Exception {
        VulkanHostBuffer buffer = TestInstances.allocate(VulkanHostBuffer.class);
        set(buffer, "mapped", MemoryUtil.memAddress(vertices));
        VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
        set(mesh, "vertices", buffer);
        set(mesh, "layout", VulkanDynamicMesh.Layout.positionOnly(STRIDE));
        set(mesh, "vertexCount", VERTICES);
        set(mesh, "sharedQuadIndexing", true);
        return mesh;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
