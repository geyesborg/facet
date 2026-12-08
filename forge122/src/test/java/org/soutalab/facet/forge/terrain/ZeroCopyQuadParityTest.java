package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.vulkan.terrain.lane1.StagedSectionUpload;
import org.soutalab.facet.vulkan.terrain.lane1.StagingChunk;
import org.soutalab.facet.vulkan.terrain.lane1.StagingChunkPool;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Byte parity between the legacy upload payload and the zero-copy staged payload
 * (final-form Step 5): after the worker preparations (face buckets, translucent
 * reduction), the runs {@link ZeroCopyStaging} writes into a staging chunk must be
 * byte-identical to the arrays the legacy path hands the store - axis words per
 * layer, general words per layer, the six corner-light runs in the store's order,
 * and the auxiliary / mid-texcoord / mid-block columns - because the store records
 * the same copies into the same slab ranges from them. The descriptor's retained
 * columns, face counts and translucent metadata must likewise be the very values
 * the legacy path would have carried.
 */
class ZeroCopyQuadParityTest {

    private static final long CHUNK_BYTES = 256L * 1024L;

    private static PackedAxisQuad axisQuad(int seed, int axis, boolean negative) {
        return PackedAxisQuad.of(seed % 16, (seed * 3) % 16, (seed * 7) % 16, axis, negative,
                16, 16, 100 + seed, seed % 8, seed % 4, 15, seed % 16, 200,
                255, 255, 255, 0);
    }

    private static MeshBuffers buildBuffers() {
        MeshBuffers buffers = new MeshBuffers();
        buffers.reset(true, true, true);
        int seed = 1;
        // SOLID: 3 axis + 2 general; CUTOUT: 2 axis + 1 general;
        // TRANSLUCENT: 2 axis + 1 general. Quad total 11 (odd) so the auxiliary
        // column's padded length exceeds its byte length by 2.
        for (int i = 0; i < 3; i++) {
            buffers.addAxisQuad(0, axisQuad(seed, i % 3, i % 2 == 0), (short) (1000 + seed),
                    0x11110000 + seed, 0x22220000 + seed, 0.25f * seed, 0.5f,
                    new int[]{seed, seed + 1, seed + 2, seed + 3});
            seed++;
        }
        for (int i = 0; i < 2; i++) {
            buffers.addAxisQuad(1, axisQuad(seed, (i + 1) % 3, i % 2 == 1), (short) (1000 + seed),
                    0x33330000 + seed, 0x44440000 + seed, 0.125f * seed, 0.75f,
                    new int[]{seed, seed + 1, seed + 2, seed + 3});
            seed++;
        }
        for (int i = 0; i < 2; i++) {
            buffers.addAxisQuad(2, axisQuad(seed, i % 3, i % 2 == 0), (short) (1000 + seed),
                    0x55550000 + seed, 0x66660000 + seed, 0.375f * seed, 0.25f,
                    new int[]{seed, seed + 1, seed + 2, seed + 3});
            seed++;
        }
        float[] positions = new float[12];
        for (int layer = 0; layer < 3; layer++) {
            int quads = layer == 0 ? 2 : 1;
            for (int i = 0; i < quads; i++) {
                for (int p = 0; p < 12; p++) {
                    positions[p] = (seed * 10 + p) * 0.5f;
                }
                buffers.addGeneralQuad(layer, positions, 300 + seed, 0x77770000 + seed,
                        0x01020304, 5, new int[]{seed, seed + 1, seed + 2, seed + 3},
                        180, 255, 0x13570000 + seed, 0x24680000 + seed,
                        0.5f, 0.5f * seed, (short) (2000 + seed),
                        new int[]{seed + 40, seed + 41, seed + 42, seed + 43});
                seed++;
            }
        }
        buffers.prepareFaceBuckets();
        buffers.prepareTranslucentMeta();
        return buffers;
    }

    private static void assertIntRun(MemorySegment segment, long localOffset, int[] expected,
                                     int expectedInts, String what) {
        for (int i = 0; i < expectedInts; i++) {
            assertEquals(expected[i], segment.get(ValueLayout.JAVA_INT, localOffset + (long) i * 4L),
                    what + " word " + i);
        }
    }

    @Test
    void stagedRunsAreByteIdenticalToTheLegacyArrays() {
        MeshBuffers buffers = buildBuffers();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment mapped = arena.allocate(CHUNK_BYTES * 2L, 8L);
            StagingChunkPool pool = StagingChunkPool.overMemory(0xABCDL, mapped, CHUNK_BYTES, 2,
                    () -> {
                    });
            // Hold chunk 0 so staging lands in chunk 1: the descriptor's run
            // offsets must be absolute buffer offsets, not chunk-local ones.
            StagingChunk held = pool.acquire();
            assertNotNull(held);
            assertTrue(ZeroCopyStaging.tryStage(buffers, pool), "the build must stage");
            StagedSectionUpload staged = buffers.stagedUpload();
            assertNotNull(staged);
            assertEquals(1, staged.chunk().index());
            long base = staged.chunk().offset();
            assertEquals(CHUNK_BYTES, base);
            MemorySegment segment = staged.chunk().segment();

            for (int layer = 0; layer < 3; layer++) {
                assertIntRun(segment, staged.axisRunOffset(layer) - base, buffers.axisWords(layer),
                        buffers.axisCount(layer) * 4, "axis layer " + layer);
                assertIntRun(segment, staged.generalRunOffset(layer) - base,
                        buffers.generalWords(layer),
                        buffers.generalCount(layer) * GeneralQuad.WORD_COUNT,
                        "general layer " + layer);
                assertIntRun(segment, staged.lightRunOffset(layer) - base,
                        buffers.axisLightArray(layer), buffers.axisCount(layer) * 2,
                        "axis light layer " + layer);
                assertIntRun(segment, staged.lightRunOffset(3 + layer) - base,
                        buffers.generalLightArray(layer), buffers.generalCount(layer) * 2,
                        "general light layer " + layer);
            }

            short[] aux = buffers.auxColumn();
            assertEquals(11, aux.length);
            for (int i = 0; i < aux.length; i++) {
                assertEquals(aux[i], segment.get(ValueLayout.JAVA_SHORT,
                        staged.auxRunOffset() - base + (long) i * 2L), "aux short " + i);
            }
            assertEquals(24L, staged.auxRunPaddedLength(),
                    "11 shorts = 22 bytes, padded to 24 for the copy");
            assertEquals((byte) 0, segment.get(ValueLayout.JAVA_BYTE,
                    staged.auxRunOffset() - base + 22L), "aux pad byte 0 is zeroed");
            assertEquals((byte) 0, segment.get(ValueLayout.JAVA_BYTE,
                    staged.auxRunOffset() - base + 23L), "aux pad byte 1 is zeroed");

            float[] mid = buffers.midTexCoordColumn();
            for (int i = 0; i < mid.length; i++) {
                assertEquals(mid[i], segment.get(ValueLayout.JAVA_FLOAT,
                        staged.midRunOffset() - base + (long) i * 4L), "mid float " + i);
            }
            int[] midBlock = buffers.midBlockColumn();
            assertIntRun(segment, staged.midBlockRunOffset() - base, midBlock, midBlock.length,
                    "mid-block");

            assertArrayEquals(aux, staged.mcEntityIds(), "retained aux column");
            assertArrayEquals(mid, staged.midTexCoords(), "retained mid column");
            assertArrayEquals(midBlock, staged.midBlock(), "retained mid-block column");
            assertArrayEquals(buffers.preparedFaceCounts(), staged.faceCounts(),
                    "worker-prepared face counts");
            assertEquals(buffers.translucentMeta(), staged.translucentMeta(),
                    "worker-reduced translucent metadata");
            assertEquals(buffers.sectionFlags(), staged.sectionFlags());
            for (int layer = 0; layer < 3; layer++) {
                assertEquals(buffers.axisCount(layer), staged.axisCounts()[layer]);
                assertEquals(buffers.generalCount(layer), staged.generalCounts()[layer]);
            }

            // The census readback slice starts at the first axis word of layer 0.
            MemorySegment readback = staged.axisReadbackSegment();
            assertNotNull(readback);
            PackedAxisQuad first = PackedAxisQuad.readFrom(readback, 0L);
            assertEquals(buffers.axisWords(0)[0], first.word0());
            assertEquals(buffers.axisWords(0)[3], first.word3());

            staged.discard();
            pool.releaseUnused(held);
            assertEquals(0, pool.inUseCount(), "discard returns the chunk (UO-2)");
        }
    }

    @Test
    void poolExhaustionLeavesTheBuildUnstaged() {
        MeshBuffers buffers = buildBuffers();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment mapped = arena.allocate(CHUNK_BYTES, 8L);
            StagingChunkPool pool = StagingChunkPool.overMemory(0x1L, mapped, CHUNK_BYTES, 1,
                    () -> {
                    });
            StagingChunk held = pool.acquire();
            assertNotNull(held);
            assertEquals(false, ZeroCopyStaging.tryStage(buffers, pool),
                    "an exhausted pool declines and the build keeps the legacy path");
            assertEquals(null, buffers.stagedUpload());
            pool.releaseUnused(held);
        }
    }

    @Test
    void oversizedPayloadLeavesTheBuildUnstagedAndTheChunkFree() {
        MeshBuffers buffers = buildBuffers();
        try (Arena arena = Arena.ofConfined()) {
            // One tiny chunk (256 B against a ~800 B payload): the payload cannot
            // fit, so staging declines and the chunk goes straight back (no leak,
            // no partial write contract).
            MemorySegment mapped = arena.allocate(256L, 8L);
            StagingChunkPool pool = StagingChunkPool.overMemory(0x2L, mapped, 256L, 1,
                    () -> {
                    });
            assertEquals(false, ZeroCopyStaging.tryStage(buffers, pool));
            assertEquals(null, buffers.stagedUpload());
            assertEquals(0, pool.inUseCount(), "the oversized chunk returns at once");
        }
    }
}
