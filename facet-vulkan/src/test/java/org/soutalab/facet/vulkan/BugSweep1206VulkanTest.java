package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;
import org.soutalab.facet.glcompat.shader.ShaderCacheIO;
import org.soutalab.facet.vulkan.hal.TransientAttachmentSlab;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;
import org.soutalab.facet.vulkan.terrain.lane1.HostSlabSpace;
import org.soutalab.facet.vulkan.terrain.lane1.Lane1Shaders;
import org.soutalab.facet.vulkan.terrain.lane1.LightGridBuilder;
import org.soutalab.facet.vulkan.terrain.lane1.SectionGeometry;
import org.soutalab.facet.vulkan.terrain.lane1.TerrainSectionStore;
import org.soutalab.facet.vulkan.terrain.lane4.Lane4Shaders;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugSweep1206VulkanTest {

    private static SectionGeometry oneAxisQuadSection() {
        PackedAxisQuad quad = PackedAxisQuad.of(0, 0, 0, 1, false, 1, 1, 3, 0, 0, 15, 15, 255, 0, 0, 0, 0);
        return new SectionGeometry(
                List.of(quad), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                new short[]{42});
    }

    @Test
    void terrainSectionStoreRemoveMissingDoesNotBumpGenerationOrTriggerChangeRing() {
        TerrainSectionStore store = new TerrainSectionStore(
                new HostSlabSpace(4096), new HostSlabSpace(4096), new HostSlabSpace(4096));
        long g0 = store.generation();
        assertFalse(store.remove(10, 2, 10, 1L));
        assertEquals(g0, store.generation(),
                "Removing a non-resident section must not bump generation");
        assertFalse(store.hasChangeWithin(g0, 160.0, 32.0, 160.0, 64.0),
                "Removing a non-resident section must not record a phantom mutation");
    }

    @Test
    void terrainSectionStoreSetRequirementsInvalidatesCachedDescriptors() {
        TerrainSectionStore store = new TerrainSectionStore(
                new HostSlabSpace(4096), new HostSlabSpace(4096), new HostSlabSpace(4096));
        store.upload(0, 0, 0, oneAxisQuadSection(), 1L);

        List<SectionDesc> before = store.descriptors();
        assertEquals(1, before.size());
        assertFalse(before.get(0).hasAuxiliaryColumn());

        store.setRequirements(new TerrainVertexRequirements(true, false, false, false, false), 2L);

        List<SectionDesc> after = store.descriptors();
        assertEquals(1, after.size());
        assertTrue(after.get(0).hasAuxiliaryColumn(),
                "descriptors() must reflect updated mcEntityBase after setRequirements()");
    }

    @Test
    void terrainSectionStoreRefusedAuxCountsLightOffsetExhaustion() {
        // 4 bytes aux space: too small for 8-byte corner light column of 1 quad
        TerrainSectionStore store = new TerrainSectionStore(
                new HostSlabSpace(4096), new HostSlabSpace(4096), new HostSlabSpace(4));
        assertThrows(IllegalStateException.class,
                () -> store.upload(0, 0, 0, oneAxisQuadSection(), 1L));
        assertEquals(1L, store.refusedAux(),
                "Light-column allocation failure in auxRegion must increment refusedAux");
    }

    @Test
    void lightGridBuilderFiltersNonPositiveAndNonFiniteLights() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(LightGridBuilder.UBO_BYTES, 16);
            MemorySegment masks = arena.allocate(LightGridBuilder.CLUSTER_MASK_BYTES, 16);
            List<LightGridBuilder.PointLight> lights = List.of(
                    new LightGridBuilder.PointLight(0.0, 0.0, 0.0, 0.0f, 1f, 1f, 1f, 1f),
                    new LightGridBuilder.PointLight(0.0, 0.0, 0.0, -5.0f, 1f, 1f, 1f, 1f),
                    new LightGridBuilder.PointLight(0.0, 0.0, 0.0, Float.NaN, 1f, 1f, 1f, 1f),
                    new LightGridBuilder.PointLight(0.0, 0.0, 0.0, 8.0f, 1f, 1f, 1f, 0.0f),
                    new LightGridBuilder.PointLight(0.0, 0.0, 0.0, 8.0f, 1f, 1f, 1f, 1.0f));
            LightGridBuilder.Result result = LightGridBuilder.build(lights, 0.0, 0.0, 0.0, ubo, masks);
            assertEquals(1, result.lightCount(), "Only the single valid positive-radius/intensity light should be placed");
        }
    }

    @Test
    void shadersCompileWithNewGuardsAndFogModes() {
        assertTrue(Lane1Shaders.AXIS_VERTEX.contains("if (light.radius <= 0.0) continue;"));
        assertTrue(ModShaderCompiler.compile(Lane1Shaders.AXIS_VERTEX, true).length > 0);
        assertTrue(ModShaderCompiler.compile(Lane1Shaders.GENERAL_VERTEX, true).length > 0);

        assertTrue(Lane4Shaders.LOD_FRAGMENT_PACK.contains("fogMode == 2"));
        assertTrue(Lane4Shaders.LOD_FRAGMENT_PACK.contains("fogMode == 3"));
        assertTrue(ModShaderCompiler.compile(Lane4Shaders.LOD_FRAGMENT_PACK, false).length > 0);
    }

    @Test
    void transientAttachmentSlabReleaseIgnoresNullAndUnknownAllocations() {
        AtomicLong nextHandle = new AtomicLong(100L);
        TransientAttachmentSlab slab = new TransientAttachmentSlab(new TransientAttachmentSlab.Backing() {
            @Override
            public long allocate(long bytes) {
                return nextHandle.getAndIncrement();
            }

            @Override
            public void free(long handle) {
            }
        });
        TransientAttachmentSlab.Allocation alloc = slab.acquire(1024L, 256L);
        assertEquals(1, slab.liveAllocations());
        slab.release(null);
        slab.release(new TransientAttachmentSlab.Allocation(0L, 1024L, 999999L));
        assertEquals(1, slab.liveAllocations(),
                "Releasing null or an unknown allocation must not decrement liveAllocations");
        slab.release(alloc);
        assertEquals(0, slab.liveAllocations());
        slab.close();
        slab.release(alloc);
        assertEquals(0, slab.liveAllocations(),
                "Releasing after close() must not drive liveAllocations negative");
    }

    @Test
    void shaderCacheIoReadStrAndReadIntsValidateBoundsAndSupportDirectBuffers() {
        byte[] utf8 = "facet-shader".getBytes(StandardCharsets.UTF_8);
        ByteBuffer direct = ByteBuffer.allocateDirect(4 + utf8.length);
        direct.putInt(utf8.length).put(utf8).flip();
        assertEquals("facet-shader", ShaderCacheIO.readStr(direct));

        ByteBuffer badNegStr = ByteBuffer.allocate(8);
        badNegStr.putInt(-5).flip();
        assertThrows(BufferUnderflowException.class, () -> ShaderCacheIO.readStr(badNegStr));

        ByteBuffer badLongStr = ByteBuffer.allocate(8);
        badLongStr.putInt(100).flip();
        assertThrows(BufferUnderflowException.class, () -> ShaderCacheIO.readStr(badLongStr));

        // 8 bytes remaining after count -> max 2 ints, so count=3 must throw BufferUnderflowException
        ByteBuffer badInts = ByteBuffer.allocate(12);
        badInts.putInt(3).putInt(1).putInt(2).flip();
        assertThrows(BufferUnderflowException.class, () -> ShaderCacheIO.readInts(badInts));

        ByteBuffer okInts = ByteBuffer.allocate(12);
        okInts.putInt(2).putInt(10).putInt(20).flip();
        assertArrayEquals(new int[]{10, 20}, ShaderCacheIO.readInts(okInts));
    }

    @Test
    void framePassTimingsTracksWorldSectionWithNonInternedString() {
        String nonInternedSun = new String("skySun");
        assertEquals(Lane2CaptureLedger.SkySubStage.NONE, FramePassTimings.skySubStage());
        FramePassTimings.begin(nonInternedSun);
        try {
            assertEquals(Lane2CaptureLedger.SkySubStage.SUN, FramePassTimings.skySubStage(),
                    "World section depth tracking must use String value equality, not ==");
        } finally {
            FramePassTimings.end(new String("skySun"));
        }
        assertEquals(Lane2CaptureLedger.SkySubStage.NONE, FramePassTimings.skySubStage());
    }
}
