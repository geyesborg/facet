package org.soutalab.facet.core.lod;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LodContractsTest {

    @Test
    void lodQuadIsTwelveBytesAndRoundTripsAllBitfields() {
        assertEquals(12L, LodQuad.BYTE_SIZE);
        assertEquals(12L, LodQuad.LAYOUT.byteSize());

        int ao = LodQuad.packAo4(0, 1, 2, 3);
        LodQuad q = LodQuad.of(
                31, 17, 255, LodQuad.AXIS_Z, true, 32, 64,
                210, 145, 73, 47, true, true,
                15, 11, ao, LodQuad.MATERIAL_WATER, 13);

        assertEquals(31, q.x());
        assertEquals(17, q.z());
        assertEquals(255, q.y());
        assertEquals(LodQuad.AXIS_Z, q.axis());
        assertTrue(q.negFace());
        assertEquals(32, q.extU());
        assertEquals(64, q.extV());
        assertEquals(210, q.colorR());
        assertEquals(145, q.colorG());
        assertEquals(73, q.colorB());
        assertEquals(47, q.alpha6());
        assertTrue(q.isWater());
        assertTrue(q.isEmissive());
        assertEquals(15, q.skyLight());
        assertEquals(11, q.blockLight());
        assertEquals(ao, q.ao4corners());
        assertEquals(0, q.aoCorner(0));
        assertEquals(1, q.aoCorner(1));
        assertEquals(2, q.aoCorner(2));
        assertEquals(3, q.aoCorner(3));
        assertEquals(LodQuad.MATERIAL_WATER, q.materialClass());
        assertEquals(13, q.subChunkMaskBit());

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment seg = arena.allocate(LodQuad.BYTE_SIZE * 2);
            q.writeTo(seg, LodQuad.BYTE_SIZE);
            LodQuad read = LodQuad.readFrom(seg, LodQuad.BYTE_SIZE);
            assertEquals(q, read);
        }
    }

    @Test
    void lodTileDescIs48BytesStd430AlignedAndRoundTrips() {
        assertEquals(48L, LodTileDesc.BYTE_SIZE);
        assertEquals(48L, LodTileDesc.LAYOUT.byteSize());
        assertEquals(0L, LodTileDesc.BYTE_SIZE % 16L);

        int lodFlags = LodTileDesc.packLodAndFlags(2, true, 0xA55A);
        int yBounds = LodTileDesc.packYBounds(12, 198);
        LodTileDesc desc = new LodTileDesc(
                -512, 0, 1024, lodFlags,
                4096L, 8192L, 350, 42, yBounds, 0);

        assertEquals(2, desc.lodLevel());
        assertTrue(desc.active());
        assertEquals(0xA55A, desc.nearOverlapMask16());
        assertEquals(4, desc.voxelSizeBlocks());
        assertEquals(128, desc.tileWidthBlocks());
        assertEquals(12, desc.minY());
        assertEquals(198, desc.maxY());
        assertEquals(392, desc.totalQuadCount());

        LodTileDesc updated = desc.withNearOverlapMask16(0xFFFF);
        assertEquals(0xFFFF, updated.nearOverlapMask16());
        assertEquals(2, updated.lodLevel());
        assertTrue(updated.active());

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment seg = arena.allocate(LodTileDesc.BYTE_SIZE * 2);
            desc.writeTo(seg, LodTileDesc.BYTE_SIZE);
            LodTileDesc read = LodTileDesc.readFrom(seg, LodTileDesc.BYTE_SIZE);
            assertEquals(desc, read);
        }
    }

    @Test
    void budgetLimitsEnforceDesignGateD_L4_6() {
        LodBudgetLimits uma32 = LodBudgetLimits.forDevice(true, 32, 8);
        assertEquals(32L * 1024L * 1024L, uma32.gpuSlabBytes());
        assertEquals(2, uma32.maxUploadsPerFrame());
        assertEquals(256L * 1024L, uma32.maxUploadBytesPerFrame());
        assertTrue(uma32.maxMeshThreads() <= 2);
        assertTrue(uma32.cpuFrustumCullDefault());
        assertEquals(1.0, uma32.gpuTimeBudgetMs());
        assertEquals(0.35, uma32.cpuMainThreadBudgetMs());

        LodBudgetLimits uma64 = LodBudgetLimits.forDevice(true, 64, 8);
        assertEquals(64L * 1024L * 1024L, uma64.gpuSlabBytes());
        assertEquals(1.5, uma64.gpuTimeBudgetMs());

        LodBudgetLimits dgpu = LodBudgetLimits.forDevice(false, 128, 16);
        assertEquals(64L * 1024L * 1024L, dgpu.gpuSlabBytes());
        assertEquals(8, dgpu.maxUploadsPerFrame());
        assertEquals(1024L * 1024L, dgpu.maxUploadBytesPerFrame());
        assertEquals(2, dgpu.maxMeshThreads());

        LodBudgetLimits fallback = LodBudgetLimits.umaConservative();
        assertEquals(24L * 1024L * 1024L, fallback.gpuSlabBytes());
        assertEquals(1, fallback.maxUploadsPerFrame());
        assertEquals(1, fallback.maxMeshThreads());
        assertFalse(fallback.gpuSlabBytes() > uma32.gpuSlabBytes());
    }

    @Test
    void residentTileCapCoversWorstCaseRingResidency() {
        // Ring residency demand, hand-derived from the clipmap geometry (ring filled to
        // the eviction radius, inner-hole exclusion subtracted): the pre-fix tiers
        // (768 at distance 128) and the old hard cap (1024) both fell short of the
        // distance-128 demand of 1033, so a filling ring structurally refused the
        // tiles that complete it.
        assertEquals(121, LodBudgetLimits.ringResidencyDemand(16));
        assertEquals(361, LodBudgetLimits.ringResidencyDemand(32));
        assertEquals(697, LodBudgetLimits.ringResidencyDemand(64));
        assertEquals(1033, LodBudgetLimits.ringResidencyDemand(128));
        assertEquals(1897, LodBudgetLimits.ringResidencyDemand(256));

        for (int dist = 16; dist <= 256; dist += 8) {
            int demand = LodBudgetLimits.ringResidencyDemand(dist);
            assertTrue(LodBudgetLimits.forDevice(true, dist, 8).maxResidentTiles() >= demand,
                    "UMA cap below ring demand at distance " + dist);
            assertTrue(LodBudgetLimits.forDevice(false, dist, 8).maxResidentTiles() >= demand,
                    "dGPU cap below ring demand at distance " + dist);
            assertTrue(demand <= LodBudgetLimits.MAX_TILES_HARD_CAP,
                    "ring demand above the store hard cap at distance " + dist);
        }
    }
}
