package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

/**
 * The position sums a mesh keeps while quads are appended must be the sums over the vertices it wrote, so an ordered
 * group's distance key needs no read of the mapped vertex memory.
 */
class MeshPositionSumContractTest {
    private static final int STRIDE = 28;
    private static final int CAPACITY = 40_000;
    private static final float[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    private static final float[] SCALED = {4, 0, 0, 0, 0, -3, 0, 0, 0, 0, 1, 0, 10, -20, 0.3f, 1};
    private static final float[] ROTATED = {0.6f, 0.8f, 0, 0, -0.8f, 0.6f, 0, 0, 0, 0, 1, 0, 1.7f, 2.9f, -8.1f, 1};

    private ByteBuffer target;
    private ByteBuffer source;
    private VulkanDynamicMesh mesh;

    @BeforeEach
    void setUp() throws Exception {
        this.target = MemoryUtil.memCalloc(CAPACITY * STRIDE);
        this.source = MemoryUtil.memCalloc(CAPACITY * STRIDE);
        for (int i = 0; i < CAPACITY; i++) {
            for (int axis = 0; axis < 3; axis++) {
                this.source.putFloat(i * STRIDE + axis * 4, (float) Math.sin(i * 0.7 + axis) * 31.3f + axis);
            }
        }
        VulkanHostBuffer buffer = TestInstances.allocate(VulkanHostBuffer.class);
        set(buffer, "mapped", MemoryUtil.memAddress(this.target));
        set(buffer, "size", (long) CAPACITY * STRIDE);
        this.mesh = TestInstances.allocate(VulkanDynamicMesh.class);
        set(this.mesh, "vertices", buffer);
        set(this.mesh, "positionSums", new double[3]);
        this.mesh.begin(VulkanDynamicMesh.Layout.positionOnly(STRIDE));
    }

    @AfterEach
    void tearDown() {
        MemoryUtil.memFree(this.target);
        MemoryUtil.memFree(this.source);
    }

    private long at(int vertex) {
        return MemoryUtil.memAddress(this.source) + (long) vertex * STRIDE;
    }

    private double[] readBack() {
        double[] sums = new double[3];
        for (int i = 0; i < this.mesh.vertexCount(); i++) {
            for (int axis = 0; axis < 3; axis++) {
                sums[axis] += this.target.getFloat(i * STRIDE + axis * 4);
            }
        }
        return sums;
    }

    private int readBackKey(float[] modelView) {
        return Lane2ImmediateRecorder.facet$batchDistanceKey(modelView, this.target, this.mesh.vertexCount(), STRIDE, 0);
    }

    @Test
    void everyKindOfQuadAppendAddsUpWhatItWrote() {
        this.mesh.facet$sumPositions(true);
        this.mesh.copyVerticesQuads(at(0), STRIDE, 8);
        this.mesh.copyVerticesTransformedQuads(at(8), STRIDE, 12, IDENTITY);
        this.mesh.copyVerticesTransformedQuads(at(20), STRIDE, 400, SCALED);
        // More than one 256 KiB transform stage.
        this.mesh.copyVerticesTransformedQuads(at(420), STRIDE, 20_000, ROTATED);
        assertEquals(20_420, this.mesh.vertexCount());
        assertArrayEquals(readBack(), this.mesh.facet$positionSums(), 0.0);
    }

    @Test
    void aGroupWithSumsGetsItsKeyWithoutTheWorker() {
        this.mesh.facet$sumPositions(true);
        this.mesh.copyVerticesQuads(at(0), STRIDE, 400);
        Lane2AsyncStream stream = new Lane2AsyncStream(null);
        try {
            ImmediateGroup group = new ImmediateGroup(this.mesh, ROTATED, IDENTITY, 0, 0, 0L, null, 0L);
            int expected = readBackKey(group.modelView);
            stream.offer(group, null);
            assertEquals(expected, group.asyncDistanceKey);
            assertEquals(0L, stream.enqueuedDistance);
        } finally {
            stream.close();
        }
    }

    @Test
    void anAppendThatWasNotSummedLeavesTheKeyToTheVertices() {
        this.mesh.facet$sumPositions(true);
        this.mesh.copyVerticesQuads(at(0), STRIDE, 8);
        assertNotNull(this.mesh.facet$positionSums());
        this.mesh.facet$sumPositions(false);
        this.mesh.copyVerticesQuads(at(8), STRIDE, 8);
        assertNull(this.mesh.facet$positionSums());
        this.mesh.facet$sumPositions(true);
        this.mesh.copyVerticesQuads(at(16), STRIDE, 8);
        assertNull(this.mesh.facet$positionSums(), "a gap in the sums cannot close again");

        this.mesh.begin(VulkanDynamicMesh.Layout.positionOnly(STRIDE));
        this.mesh.facet$sumPositions(true);
        // Vertices already written in place: the source is the mapped target itself.
        this.mesh.copyVerticesQuads(MemoryUtil.memAddress(this.target), STRIDE, 8);
        assertNull(this.mesh.facet$positionSums());
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
