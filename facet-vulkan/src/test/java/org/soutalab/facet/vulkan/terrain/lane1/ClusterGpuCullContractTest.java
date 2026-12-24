package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Step 4 (Cluster 64-Quad GPU Culling) contract tests:
 * verifies exact integer AABB packing across all 3 axes (including coordinate 16),
 * conservative fallback on out-of-range coordinates, multi-cluster section packing,
 * SPIR-V compilation of all three cull compute shaders, and adaptive 1024-byte alignment
 * in {@link TerrainSectionStore}.
 */
class ClusterGpuCullContractTest {

    private static void writeAxisQuad(MemorySegment seg, int quadIndex,
                                      int minX, int minY, int minZ,
                                      int axis, boolean negFacing,
                                      int extU, int extV) {
        long off = (long) quadIndex * PackedAxisQuad.BYTE_SIZE;
        int w0 = (minX & 63)
                | ((minY & 63) << 6)
                | ((minZ & 63) << 12)
                | ((axis & 3) << 18)
                | (negFacing ? (1 << 20) : 0);
        int w1 = ((extU - 1) & 15) | (((extV - 1) & 15) << 6);
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, w0);
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4L, w1);
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 8L, 0);
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 12L, 0);
    }

    @Test
    void packClusterCoversAllThreeAxesIncludingCoord16() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment seg = arena.allocate(3L * PackedAxisQuad.BYTE_SIZE);
            // axis 0 (X face at x=16): z in [2, 2+4=6], y in [3, 3+5=8]
            writeAxisQuad(seg, 0, 16, 3, 2, 0, false, 4, 5);
            // axis 1 (Y face at y=16): x in [1, 1+15=16], z in [4, 4+12=16]
            writeAxisQuad(seg, 1, 1, 16, 4, 1, false, 15, 12);
            // axis 2 (Z face at z=0): x in [0, 0+2=2], y in [0, 0+1=1]
            writeAxisQuad(seg, 2, 0, 0, 0, 2, true, 2, 1);

            int packed = ClusterBoundsPacker.packCluster(seg, 0, 3);
            assertTrue(ClusterBoundsPacker.isValid(packed));
            assertEquals(0, ClusterBoundsPacker.minX(packed));
            assertEquals(0, ClusterBoundsPacker.minY(packed));
            assertEquals(0, ClusterBoundsPacker.minZ(packed));
            assertEquals(16, ClusterBoundsPacker.maxX(packed));
            assertEquals(16, ClusterBoundsPacker.maxY(packed));
            assertEquals(16, ClusterBoundsPacker.maxZ(packed));
        }
    }

    @Test
    void packClusterFallsBackConservativelyWhenOutOfRange() {
        assertEquals(0, ClusterBoundsPacker.pack(-1, 0, 0, 10, 10, 10));
        assertEquals(0, ClusterBoundsPacker.pack(0, 0, 0, 32, 10, 10));
        assertEquals(0, ClusterBoundsPacker.pack(5, 0, 0, 4, 10, 10));
        assertFalse(ClusterBoundsPacker.isValid(0));
    }

    @Test
    void packSectionSplitsInto64QuadClustersAtBaseOffset() {
        try (Arena arena = Arena.ofConfined()) {
            int totalQuads = 130; // clusters: 64, 64, 2
            MemorySegment quads = arena.allocate((long) totalQuads * PackedAxisQuad.BYTE_SIZE);
            // Cluster 0: x in [0..2], y in [0..2], z=1 (axis 2)
            for (int i = 0; i < 64; i++) {
                writeAxisQuad(quads, i, 0, 0, 1, 2, false, 2, 2);
            }
            // Cluster 1: x in [10..14], y=8, z in [10..15] (axis 1)
            for (int i = 64; i < 128; i++) {
                writeAxisQuad(quads, i, 10, 8, 10, 1, false, 4, 5);
            }
            // Cluster 2: x=16, y in [14..16], z in [13..16] (axis 0)
            for (int i = 128; i < 130; i++) {
                writeAxisQuad(quads, i, 16, 14, 13, 0, false, 3, 2);
            }

            int baseCluster = 7;
            MemorySegment dest = arena.allocate(16L * Integer.BYTES);
            dest.fill((byte) 0);
            int written = ClusterBoundsPacker.packSection(quads, totalQuads, dest, baseCluster, 16);
            assertEquals(3, written);

            int c0 = dest.get(ValueLayout.JAVA_INT_UNALIGNED, (long) baseCluster * Integer.BYTES);
            assertTrue(ClusterBoundsPacker.isValid(c0));
            assertEquals(0, ClusterBoundsPacker.minX(c0));
            assertEquals(2, ClusterBoundsPacker.maxX(c0));
            assertEquals(1, ClusterBoundsPacker.minZ(c0));
            assertEquals(1, ClusterBoundsPacker.maxZ(c0));

            int c1 = dest.get(ValueLayout.JAVA_INT_UNALIGNED, (long) (baseCluster + 1) * Integer.BYTES);
            assertTrue(ClusterBoundsPacker.isValid(c1));
            assertEquals(10, ClusterBoundsPacker.minX(c1));
            assertEquals(14, ClusterBoundsPacker.maxX(c1));
            assertEquals(8, ClusterBoundsPacker.minY(c1));
            assertEquals(8, ClusterBoundsPacker.maxY(c1));
            assertEquals(10, ClusterBoundsPacker.minZ(c1));
            assertEquals(15, ClusterBoundsPacker.maxZ(c1));

            int c2 = dest.get(ValueLayout.JAVA_INT_UNALIGNED, (long) (baseCluster + 2) * Integer.BYTES);
            assertTrue(ClusterBoundsPacker.isValid(c2));
            assertEquals(16, ClusterBoundsPacker.minX(c2));
            assertEquals(16, ClusterBoundsPacker.maxX(c2));
            assertEquals(14, ClusterBoundsPacker.minY(c2));
            assertEquals(16, ClusterBoundsPacker.maxY(c2));
            assertEquals(13, ClusterBoundsPacker.minZ(c2));
            assertEquals(16, ClusterBoundsPacker.maxZ(c2));
        }
    }

    @Test
    void allThreeCullShadersCarryClusterBoundsBindingAndCompileToSpirv() {
        assertTrue(Lane1Shaders.CULL_COMPUTE.contains("binding = 9) readonly buffer ClusterBounds"));
        assertTrue(Lane1Shaders.CULL_COMPUTE_REGIONS.contains("binding = 10) readonly buffer ClusterBounds"));
        assertTrue(Lane1Shaders.CULL_COMPUTE_TWO_STAGE.contains("binding = 11) readonly buffer ClusterBounds"));
        for (String shader : new String[]{
                Lane1Shaders.CULL_COMPUTE,
                Lane1Shaders.CULL_COMPUTE_REGIONS,
                Lane1Shaders.CULL_COMPUTE_TWO_STAGE
        }) {
            assertTrue(shader.contains("frustumCompletelyInside"));
            assertTrue(shader.contains("0x40000000u"));
            byte[] spvBytes = ModShaderCompiler.compileCompute(shader);
            assertTrue(spvBytes.length >= 4);
            int magic = ByteBuffer.wrap(spvBytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0);
            assertEquals(0x07230203, magic, "Compiled SPIR-V magic mismatch");
        }
    }

    @Test
    void storeEnables1024ByteAxisAlignmentOnlyForLargeSlabs() {
        try (Arena arena = Arena.ofConfined()) {
            SlabSpace smallAxis = new HostSlabSpace(64 * 1024);
            SlabSpace largeAxis = new HostSlabSpace(16 * 1024 * 1024);
            SlabSpace dummy = new HostSlabSpace(64 * 1024);

            TerrainSectionStore smallStore = new TerrainSectionStore(smallAxis, dummy, dummy);
            assertEquals(PackedAxisQuad.BYTE_SIZE, smallStore.axisAlignmentBytes());

            TerrainSectionStore largeStore = new TerrainSectionStore(largeAxis, dummy, dummy);
            assertEquals(ClusterBoundsPacker.CLUSTER_ALIGNMENT_BYTES, largeStore.axisAlignmentBytes());
        }
    }

    @Test
    void shadowCullShadersCarryClusterBoundsBindingAndCompileToSpirv() {
        assertTrue(Lane1Shaders.SHADOW_CULL_COMPUTE.contains("binding = 7) readonly buffer ClusterBounds"));
        assertTrue(Lane1Shaders.SHADOW_CULL_COMPUTE_REGIONS.contains("binding = 8) readonly buffer ClusterBounds"));
        for (String shader : new String[]{
                Lane1Shaders.SHADOW_CULL_COMPUTE,
                Lane1Shaders.SHADOW_CULL_COMPUTE_REGIONS
        }) {
            assertTrue(shader.contains("const bool CLUSTER_CULL_ACTIVE = "));
            assertTrue(shader.contains("if (!CLUSTER_CULL_ACTIVE || (shadowInside && sweptInside && silInside))"));
            assertTrue(shader.contains("planesCompletelyInside"));
            assertTrue(shader.contains("silhouetteCompletelyInside"));
            assertTrue(shader.contains("0x40000000u"));
            byte[] spvBytes = ModShaderCompiler.compileCompute(shader);
            assertTrue(spvBytes.length >= 4);
            int magic = ByteBuffer.wrap(spvBytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0);
            assertEquals(0x07230203, magic, "Compiled shadow cull SPIR-V magic mismatch");
        }
    }

    private static void writeAxisQuadWords(int[] words, int quadIndex,
                                           int minX, int minY, int minZ,
                                           int axis, boolean negFacing,
                                           int extU, int extV) {
        int base = quadIndex * 4;
        words[base] = (minX & 63)
                | ((minY & 63) << 6)
                | ((minZ & 63) << 12)
                | ((axis & 3) << 18)
                | (negFacing ? (1 << 20) : 0);
        words[base + 1] = ((extU - 1) & 15) | (((extV - 1) & 15) << 6);
        words[base + 2] = 0;
        words[base + 3] = 0;
    }

    @Test
    void packSectionToArrayFromPerLayerWordsMatchesSegmentAcrossLayerBoundaries() {
        assertNull(ClusterBoundsPacker.packSectionToArray((int[][]) null, null));
        assertNull(ClusterBoundsPacker.packSectionToArray(new int[3][0], new int[]{0, 0, 0}));

        // 70 SOLID + 20 CUTOUT + 45 TRANSLUCENT = 135 quads -> 3 clusters (64, 64, 7)
        // Cluster 1 straddles SOLID (64..69), CUTOUT (70..89), and TRANSLUCENT (90..127).
        int[] counts = new int[]{70, 20, 45};
        int[][] words = new int[][]{
                new int[counts[0] * 4],
                new int[counts[1] * 4],
                new int[counts[2] * 4]
        };
        for (int i = 0; i < counts[0]; i++) {
            writeAxisQuadWords(words[0], i, i < 64 ? 1 : 3, 2, 1, 2, false, 2, 2);
        }
        for (int i = 0; i < counts[1]; i++) {
            writeAxisQuadWords(words[1], i, 10, 7, 11, 1, false, 3, 4);
        }
        for (int i = 0; i < counts[2]; i++) {
            writeAxisQuadWords(words[2], i, i < 38 ? 14 : 16, 12, 13, 0, true, 2, 3);
        }

        int[] fromArrays = ClusterBoundsPacker.packSectionToArray(words, counts);
        assertNotNull(fromArrays);
        assertEquals(3, fromArrays.length);

        try (Arena arena = Arena.ofConfined()) {
            int total = counts[0] + counts[1] + counts[2];
            MemorySegment seg = arena.allocate((long) total * PackedAxisQuad.BYTE_SIZE);
            int cursor = 0;
            for (int layer = 0; layer < 3; layer++) {
                MemorySegment.copy(words[layer], 0, seg, ValueLayout.JAVA_INT,
                        (long) cursor * PackedAxisQuad.BYTE_SIZE, counts[layer] * 4);
                cursor += counts[layer];
            }
            int[] fromSegment = ClusterBoundsPacker.packSectionToArray(seg, total);
            assertArrayEquals(fromSegment, fromArrays);
        }
    }

    @Test
    void uploadRawUsesPrecomputedClusterBoundsWithoutSlabReadback() {
        SlabSpace largeAxis = new HostSlabSpace(16 * 1024 * 1024);
        SlabSpace dummy = new HostSlabSpace(64 * 1024);
        TerrainSectionStore store = new TerrainSectionStore(largeAxis, dummy, dummy);

        AtomicInteger publishReadbackCalls = new AtomicInteger();
        AtomicInteger publishPrecomputedCalls = new AtomicInteger();
        AtomicReference<int[]> publishedBounds = new AtomicReference<>();
        store.setClusterBoundsSink(new TerrainSectionStore.ClusterBoundsSink() {
            @Override
            public void publish(long axisOffsetBytes, MemorySegment axisSegment, int axisQuadCount) {
                publishReadbackCalls.incrementAndGet();
            }

            @Override
            public void publishPrecomputed(long axisOffsetBytes, int[] packedBounds) {
                publishPrecomputedCalls.incrementAndGet();
                publishedBounds.set(packedBounds);
            }
        });

        int[][] axisWords = new int[][]{new int[4 * 4], new int[0], new int[0]};
        int[] axisCounts = new int[]{4, 0, 0};
        for (int i = 0; i < 4; i++) {
            writeAxisQuadWords(axisWords[0], i, 2 + i, 4, 6, 1, false, 1, 1);
        }
        int[] precomputed = ClusterBoundsPacker.packSectionToArray(axisWords, axisCounts);
        assertNotNull(precomputed);

        int[] preparedFaceCounts = new int[12];
        preparedFaceCounts[2] = 4; // axis=1, posFacing => face bucket 2

        SectionGeometryRaw rawWithPrecomputed = new SectionGeometryRaw(
                axisWords, axisCounts,
                new short[][]{new short[0], new short[0], new short[0]}, false,
                null, null,
                new int[]{0, 0, 0},
                new int[][]{new int[0], new int[0], new int[0]},
                new int[][]{new int[0], new int[0], new int[0]},
                new float[][]{new float[0], new float[0], new float[0]},
                new float[][]{new float[0], new float[0], new float[0]}, false,
                new short[][]{new short[0], new short[0], new short[0]},
                new int[][]{new int[0], new int[0], new int[0]},
                new int[][]{new int[0], new int[0], new int[0]}, false,
                new int[][]{new int[0], new int[0], new int[0]},
                new TerrainSectionStore.TranslucentMeta(new float[0], true),
                preparedFaceCounts, 0, precomputed);

        store.uploadRaw(0, 0, 0, rawWithPrecomputed, 1L);
        assertEquals(0, publishReadbackCalls.get(),
                "UMA raw upload with precomputed cluster bounds must not trigger slab readback");
        assertEquals(1, publishPrecomputedCalls.get());
        assertArrayEquals(precomputed, publishedBounds.get());

        // When preparedFaceCounts is absent, render-thread face bucketing permutes axis quads,
        // so the store must fall back to publish() instead of using stale precomputed bounds.
        SectionGeometryRaw rawWithoutFaceBuckets = new SectionGeometryRaw(
                axisWords, axisCounts,
                new short[][]{new short[0], new short[0], new short[0]}, false,
                null, null,
                new int[]{0, 0, 0},
                new int[][]{new int[0], new int[0], new int[0]},
                new int[][]{new int[0], new int[0], new int[0]},
                new float[][]{new float[0], new float[0], new float[0]},
                new float[][]{new float[0], new float[0], new float[0]}, false,
                new short[][]{new short[0], new short[0], new short[0]},
                new int[][]{new int[0], new int[0], new int[0]},
                new int[][]{new int[0], new int[0], new int[0]}, false,
                new int[][]{new int[0], new int[0], new int[0]},
                new TerrainSectionStore.TranslucentMeta(new float[0], true),
                null, 0, precomputed);

        store.uploadRaw(1, 0, 0, rawWithoutFaceBuckets, 2L);
        assertEquals(1, publishReadbackCalls.get());
        assertEquals(1, publishPrecomputedCalls.get());
    }

    @Test
    void clearWorldZeroesClusterBoundsBufferBeforePublishingReplacementStore() throws IOException {
        Path frontendPath = Path.of("src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java");
        String source = Files.readString(frontendPath);
        int clearIdx = source.indexOf("public void clearWorld()");
        assertTrue(clearIdx >= 0, "clearWorld() not found");
        int endIdx = source.indexOf("public boolean uploadSection(", clearIdx);
        assertTrue(endIdx > clearIdx, "clearWorld() end anchor not found");
        String clearBody = source.substring(clearIdx, endIdx);
        int zeroIdx = clearBody.indexOf("clusterBoundsBuffer.mappedSegment(CLUSTER_BOUNDS_BYTES).fill((byte) 0)");
        int swapIdx = clearBody.indexOf("this.store = replacement;");
        assertTrue(zeroIdx >= 0, "clearWorld() must zero clusterBoundsBuffer");
        assertTrue(swapIdx > zeroIdx, "clearWorld() must zero clusterBoundsBuffer before publishing replacement store");
    }
}
