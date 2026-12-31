package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The staged transform in {@code VulkanDynamicMesh.facet$copyTransformedVertices} (issue #1561):
 * positions are rewritten in cached scratch and bulk-copied into the mapped target, so the bytes
 * must match the direct per-vertex form exactly - across a staging-chunk boundary, for the
 * axis-aligned and full-matrix shapes, and when source and target alias. Tail attributes ride
 * the bulk copy unchanged.
 */
class TransformedVertexCopyTest {

    private static final int STRIDE = 24;

    private static ByteBuffer vertices(int count) {
        ByteBuffer buffer = MemoryUtil.memAlloc(count * STRIDE);
        for (int i = 0; i < count; i++) {
            long vertex = MemoryUtil.memAddress(buffer) + (long) i * STRIDE;
            MemoryUtil.memPutFloat(vertex, i * 0.5f - 3.0f);
            MemoryUtil.memPutFloat(vertex + 4, 100.0f - i);
            MemoryUtil.memPutFloat(vertex + 8, -2000.0f + i * 0.25f);
            for (int tail = 12; tail < STRIDE; tail++) {
                MemoryUtil.memPutByte(vertex + tail, (byte) (i + tail));
            }
        }
        return buffer;
    }

    private static void assertVertex(long base, int i, float x, float y, float z) {
        long vertex = base + (long) i * STRIDE;
        assertEquals(x, MemoryUtil.memGetFloat(vertex), "x of vertex " + i);
        assertEquals(y, MemoryUtil.memGetFloat(vertex + 4), "y of vertex " + i);
        assertEquals(z, MemoryUtil.memGetFloat(vertex + 8), "z of vertex " + i);
        for (int tail = 12; tail < STRIDE; tail++) {
            assertEquals((byte) (i + tail), MemoryUtil.memGetByte(vertex + tail),
                    "tail byte " + tail + " of vertex " + i);
        }
    }

    @Test
    void axisAlignedAcrossStageChunks() {
        // More vertices than one 256 KiB stage holds at this stride, so the chunk loop turns over.
        int count = 12000;
        ByteBuffer source = vertices(count);
        ByteBuffer target = MemoryUtil.memAlloc(count * STRIDE);
        try {
            float[] modelView = new float[16];
            modelView[0] = 4.0f;
            modelView[5] = 4.0f;
            modelView[10] = 1.0f;
            modelView[15] = 1.0f;
            modelView[12] = 10.0f;
            modelView[13] = -20.0f;
            VulkanDynamicMesh.facet$copyTransformedVertices(MemoryUtil.memAddress(source),
                    MemoryUtil.memAddress(target), STRIDE, count, modelView);
            for (int i : new int[] {0, 1, 10921, 10922, count - 1}) {
                assertVertex(MemoryUtil.memAddress(target), i,
                        4.0f * (i * 0.5f - 3.0f) + 10.0f,
                        4.0f * (100.0f - i) - 20.0f,
                        -2000.0f + i * 0.25f);
            }
        } finally {
            MemoryUtil.memFree(source);
            MemoryUtil.memFree(target);
        }
    }

    @Test
    void fullMatrixAndAliasedSource() {
        int count = 64;
        ByteBuffer buffer = vertices(count);
        try {
            float[] modelView = new float[16];
            modelView[0] = 0.0f;
            modelView[1] = 1.0f;
            modelView[4] = -1.0f;
            modelView[5] = 0.0f;
            modelView[10] = 2.0f;
            modelView[15] = 1.0f;
            modelView[12] = 1.5f;
            modelView[13] = 2.5f;
            modelView[14] = -0.5f;
            long address = MemoryUtil.memAddress(buffer);
            VulkanDynamicMesh.facet$copyTransformedVertices(address, address, STRIDE, count, modelView);
            for (int i : new int[] {0, 1, count - 1}) {
                float x = i * 0.5f - 3.0f;
                float y = 100.0f - i;
                float z = -2000.0f + i * 0.25f;
                assertVertex(address, i, -y + 1.5f, x + 2.5f, 2.0f * z - 0.5f);
            }
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    @Test
    void identityCopiesVerbatim() {
        int count = 32;
        ByteBuffer source = vertices(count);
        ByteBuffer target = MemoryUtil.memAlloc(count * STRIDE);
        try {
            float[] modelView = new float[16];
            modelView[0] = modelView[5] = modelView[10] = modelView[15] = 1.0f;
            VulkanDynamicMesh.facet$copyTransformedVertices(MemoryUtil.memAddress(source),
                    MemoryUtil.memAddress(target), STRIDE, count, modelView);
            for (int i : new int[] {0, count - 1}) {
                assertVertex(MemoryUtil.memAddress(target), i,
                        i * 0.5f - 3.0f, 100.0f - i, -2000.0f + i * 0.25f);
            }
        } finally {
            MemoryUtil.memFree(source);
            MemoryUtil.memFree(target);
        }
    }

    private static float[] axisMatrix(float sx, float sy, float sz, float tx, float ty, float tz) {
        float[] modelView = new float[16];
        modelView[0] = sx;
        modelView[5] = sy;
        modelView[10] = sz;
        modelView[15] = 1.0f;
        modelView[12] = tx;
        modelView[13] = ty;
        modelView[14] = tz;
        return modelView;
    }

    @Test
    void directTierEligibility() {
        long bytes = 64L * 24;
        assertTrue(VulkanDynamicMesh.facet$directTransformEligible(0x10000L, 0x20000L, 24, 64, bytes));
        assertTrue(VulkanDynamicMesh.facet$directTransformEligible(0x10000L, 0x10000L, 12, 4, 48L));
        assertFalse(VulkanDynamicMesh.facet$directTransformEligible(0x10000L, 0x20000L, 24, 65, 65L * 24));
        assertFalse(VulkanDynamicMesh.facet$directTransformEligible(0x10000L, 0x20000L, 16, 4, 64L));
        // Shifted partial overlap keeps the staged form.
        assertFalse(VulkanDynamicMesh.facet$directTransformEligible(0x10000L, 0x10000L + 24, 24, 4, 96L));
    }

    @Test
    void directSmallBatchBitExactAllStridesAndSums() {
        for (int stride : new int[] {12, 20, 24, 28}) {
            int count = 4;
            ByteBuffer source = MemoryUtil.memAlloc(count * stride);
            ByteBuffer target = MemoryUtil.memAlloc(count * stride);
            try {
                for (int i = 0; i < count; i++) {
                    long vertex = MemoryUtil.memAddress(source) + (long) i * stride;
                    MemoryUtil.memPutFloat(vertex, i - 1.5f);
                    MemoryUtil.memPutFloat(vertex + 4, 10.0f + i);
                    // z is left alone by the matrix: -0.0 and a NaN payload must survive as bits.
                    MemoryUtil.memPutInt(vertex + 8, i == 0 ? 0x80000000 : 0x7fc00001 + i);
                    for (int tail = 12; tail < stride; tail++) {
                        MemoryUtil.memPutByte(vertex + tail, (byte) (i * 7 + tail));
                    }
                }
                double[] sums = new double[3];
                // GUI shape: scale+translate x/y, z untouched.
                VulkanDynamicMesh.facet$copyTransformedVertices(MemoryUtil.memAddress(source),
                        MemoryUtil.memAddress(target), stride, count,
                        axisMatrix(2.0f, 0.5f, 1.0f, 3.0f, -4.0f, 0.0f), sums);
                double sumX = 0.0;
                double sumY = 0.0;
                for (int i = 0; i < count; i++) {
                    long vertex = MemoryUtil.memAddress(target) + (long) i * stride;
                    float expectedX = 2.0f * (i - 1.5f) + 3.0f;
                    float expectedY = 0.5f * (10.0f + i) - 4.0f;
                    assertEquals(Float.floatToRawIntBits(expectedX), MemoryUtil.memGetInt(vertex));
                    assertEquals(Float.floatToRawIntBits(expectedY), MemoryUtil.memGetInt(vertex + 4));
                    assertEquals(i == 0 ? 0x80000000 : 0x7fc00001 + i, MemoryUtil.memGetInt(vertex + 8));
                    for (int tail = 12; tail < stride; tail++) {
                        assertEquals((byte) (i * 7 + tail), MemoryUtil.memGetByte(vertex + tail));
                    }
                    sumX += expectedX;
                    sumY += expectedY;
                }
                assertEquals(sumX, sums[0]);
                assertEquals(sumY, sums[1]);
                assertTrue(Double.isNaN(sums[2]));
            } finally {
                MemoryUtil.memFree(source);
                MemoryUtil.memFree(target);
            }
        }
    }

    @Test
    void directSmallFullMatrixAliasedAndShiftedOverlapStaged() {
        int count = 4;
        ByteBuffer buffer = vertices(count + 1);
        try {
            float[] modelView = new float[16];
            modelView[0] = 0.0f;
            modelView[1] = 1.0f;
            modelView[4] = -1.0f;
            modelView[5] = 0.0f;
            modelView[10] = 2.0f;
            modelView[15] = 1.0f;
            modelView[12] = 1.5f;
            modelView[13] = 2.5f;
            modelView[14] = -0.5f;
            long address = MemoryUtil.memAddress(buffer);
            // Exact alias rides the direct tier.
            VulkanDynamicMesh.facet$copyTransformedVertices(address, address, STRIDE, count, modelView);
            for (int i = 0; i < count; i++) {
                float x = i * 0.5f - 3.0f;
                float y = 100.0f - i;
                float z = -2000.0f + i * 0.25f;
                assertVertex(address, i, -y + 1.5f, x + 2.5f, 2.0f * z - 0.5f);
            }
        } finally {
            MemoryUtil.memFree(buffer);
        }

        // Shifted overlap is refused by the direct tier and staged from the original bytes.
        ByteBuffer shifted = vertices(count + 1);
        try {
            long address = MemoryUtil.memAddress(shifted);
            VulkanDynamicMesh.facet$copyTransformedVertices(address, address + STRIDE, STRIDE, count,
                    axisMatrix(2.0f, 2.0f, 2.0f, 1.0f, 1.0f, 1.0f));
            for (int i = 0; i < count; i++) {
                long vertex = address + (long) (i + 1) * STRIDE;
                assertEquals(2.0f * (i * 0.5f - 3.0f) + 1.0f, MemoryUtil.memGetFloat(vertex));
                assertEquals(2.0f * (100.0f - i) + 1.0f, MemoryUtil.memGetFloat(vertex + 4));
            }
        } finally {
            MemoryUtil.memFree(shifted);
        }
    }
}
