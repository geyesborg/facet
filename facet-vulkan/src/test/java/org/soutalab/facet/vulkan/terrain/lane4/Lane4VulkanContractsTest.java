package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.lod.LodQuad;
import org.soutalab.facet.core.lod.LodTileDesc;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;
import org.soutalab.facet.vulkan.terrain.lane1.SlabSpace;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Lane4VulkanContractsTest {

    private static final class HeapSlabSpace implements SlabSpace {
        private final Arena arena;
        private final MemorySegment segment;

        HeapSlabSpace(long bytes) {
            this.arena = Arena.ofConfined();
            this.segment = arena.allocate(bytes, 16L);
        }

        @Override
        public long capacity() {
            return segment.byteSize();
        }

        @Override
        public MemorySegment segment(long offset, long length) {
            return segment.asSlice(offset, length);
        }

        @Override
        public long bufferHandle() {
            return 1L;
        }

        @Override
        public long bufferBaseOffset() {
            return 0L;
        }

        void close() {
            arena.close();
        }
    }

    @Test
    void tileStoreUploadsUpdatesOverlapMaskAndDefersFrees() {
        HeapSlabSpace space = new HeapSlabSpace(1024L);
        try {
            LodTileStore store = new LodTileStore(space, 16);
            int[] op = {LodQuad.packWord0(0, 0, 64, 1, false, 4, 4),
                    LodQuad.packWord1(100, 120, 80, 63, false, false),
                    LodQuad.packWord2(15, 0, 0xFF, 1, 0)};
            int[] tr = {LodQuad.packWord0(0, 0, 62, 1, false, 4, 4),
                    LodQuad.packWord1(40, 90, 180, 48, true, false),
                    LodQuad.packWord2(15, 0, 0xFF, 3, 0)};

            LodTileGeometryRaw raw = new LodTileGeometryRaw(1, 0, 0, 0, 0, 0, 0x0003, op, 1, tr, 1, 0, 64);
            assertTrue(store.uploadTile(raw, 10L));
            assertEquals(1, store.tileCount());
            assertEquals(24L, store.usedBytes());

            long genBefore = store.generation();
            assertTrue(store.updateNearOverlapMask(1, 0, 0, 0x00FF));
            assertEquals(genBefore + 1L, store.generation());
            assertEquals(24L, store.usedBytes());

            // Remove defers free until timeline 12 completes
            assertTrue(store.removeTile(1, 0, 0, 12L));
            assertEquals(0, store.tileCount());
            store.collectCompleted(11L);
            assertEquals(24L, store.usedBytes());
            store.collectCompleted(12L);
            assertEquals(0L, store.usedBytes());
        } finally {
            space.close();
        }
    }

    @Test
    void cullStageSkipsFullyCoveredL1AndSortsTranslucentBackToFront() {
        LodTileDesc coveredL1 = new LodTileDesc(0, 0, 0,
                LodTileDesc.packLodAndFlags(1, true, 0xFFFF),
                0L, 0L, 10, 5, LodTileDesc.packYBounds(0, 64), 0);
        LodTileDesc nearWater = new LodTileDesc(64, 0, 0,
                LodTileDesc.packLodAndFlags(1, true, 0x0000),
                0L, 120L, 10, 4, LodTileDesc.packYBounds(0, 64), 0);
        LodTileDesc farWater = new LodTileDesc(256, 0, 0,
                LodTileDesc.packLodAndFlags(1, true, 0x0000),
                0L, 240L, 10, 6, LodTileDesc.packYBounds(0, 64), 0);

        LodTileDesc[] descs = {coveredL1, nearWater, farWater};
        LodCullStage.VisibleSet vis = new LodCullStage.VisibleSet();
        LodCullStage.cull(descs, 3, new CameraPose(0, 70, 0, 0, 0), null, vis);

        assertEquals(2, vis.visibleTiles);
        assertEquals(2, vis.translucentCount);
        // Farther tile (slot 2) must come before nearer tile (slot 1)
        assertEquals(2, vis.translucentSlots[0]);
        assertEquals(1, vis.translucentSlots[1]);
    }

    @Test
    void lane4ShadersCompileToValidSpirv() {
        byte[] vert = ModShaderCompiler.compile(Lane4Shaders.LOD_VERTEX, true);
        byte[] fragVanilla = ModShaderCompiler.compile(Lane4Shaders.LOD_FRAGMENT_VANILLA, false);
        byte[] fragPack = ModShaderCompiler.compile(Lane4Shaders.LOD_FRAGMENT_PACK, false);

        assertTrue(vert.length >= 20);
        assertTrue(fragVanilla.length >= 20);
        assertTrue(fragPack.length >= 20);
        // SPIR-V magic number 0x07230203 (little-endian: 03 02 23 07)
        assertEquals(0x03, vert[0] & 0xFF);
        assertEquals(0x02, vert[1] & 0xFF);
        assertEquals(0x03, fragVanilla[0] & 0xFF);
        assertEquals(0x03, fragPack[0] & 0xFF);
    }

    @Test
    void buildFarMvpProducesFiniteProjection() {
        float[] proj = {
                1.0f, 0, 0, 0,
                0, 1.5f, 0, 0,
                0, 0, -1.0005f, -1.0f,
                0, 0, -0.1f, 0
        };
        float[] mv = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                123.0f, 70.0f, -456.0f, 1
        };
        float[] out = new float[16];
        Lane4LodFrontend.buildFarMvp(proj, mv, 12, 64, out);
        for (float v : out) {
            assertFalse(Float.isNaN(v));
            assertFalse(Float.isInfinite(v));
        }
        // Translation from modelView was stripped so m30/m31 are 0
        assertEquals(0.0f, out[12], 1e-6f);
        assertEquals(0.0f, out[13], 1e-6f);
    }

    @Test
    void lane4WriteDescriptorSetsAlwaysSpecifyDescriptorCount() throws Exception {
        Path src = Path.of("src/main/java/org/soutalab/facet/vulkan/terrain/lane4/Lane4LodFrontend.java");
        if (!Files.exists(src)) {
            src = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane4/Lane4LodFrontend.java");
        }
        String text = Files.readString(src);
        Matcher m = Pattern.compile("writes\\.get\\(\\d+\\)[^;]+;").matcher(text);
        int count = 0;
        while (m.find()) {
            count++;
            String stmt = m.group();
            assertTrue(stmt.contains(".descriptorCount(1)"),
                    "VkWriteDescriptorSet must set descriptorCount(1) (VUID-08114): " + stmt);
        }
        assertEquals(4, count, "Expected 4 VkWriteDescriptorSet writes in Lane4LodFrontend");
    }
}
