package org.soutalab.facet.glcompat.streaming;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.gtnh.client.renderer.cel.util.ModelQuadUtil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next66 scratch contract for {@link TessellatorStreamingDrawer#fillMissingAttributes}
 * (fresh census on main c4f52c20 after next65 took the DirectGlProgramStore scalar uniform
 * scratches, PR #2072). The fill table for the attributes a tessellator batch did not supply
 * was rebuilt per call as an {@code int[5][]} plus one {@code int[2]} per owed attribute (up to
 * six allocations); it is now one flat {@code int[MAX_FILL_PAIRS * 2]} scratch whose pairs the
 * production {@code packFillPairs} packs and {@code applyFillPairs} writes.
 * <p>
 * The table is method-local, consumed synchronously by the fill loop and never retained or
 * handed out, so the packing shape is equivalence-only. The execution tests drive the
 * production pack/apply pair. One assertion set is a source pin, and says so per AGENTS.md:
 * that {@code fillMissingAttributes} itself routes through the flat scratch is a wiring shape
 * no device-free execution can observe (the entry point reads live GL state), so the shape
 * itself is the contract there.
 */
class FillPairScratchContractTest {

    private static final String DRAWER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/streaming/TessellatorStreamingDrawer.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        return direct;
    }

    @Test
    void packFillPairsPacksEveryOwedAttributeInApplicationOrder() {
        int[] flat = new int[TessellatorStreamingDrawer.MAX_FILL_PAIRS * 2];
        Arrays.fill(flat, -1);
        int count = TessellatorStreamingDrawer.packFillPairs(flat,
                false, 101, 102, false, 103, true, 104, false, 105);
        assertEquals(5, count);
        assertArrayEquals(new int[] {
                ModelQuadUtil.TEX_X_INDEX, 101,
                ModelQuadUtil.TEX_Y_INDEX, 102,
                ModelQuadUtil.COLOR_INDEX, 103,
                ModelQuadUtil.NORMAL_INDEX, 104,
                ModelQuadUtil.LIGHT_INDEX, 105}, flat);
    }

    @Test
    void packFillPairsSkipsSuppliedAttributesAndTheFaceNormalCase() {
        int[] flat = new int[TessellatorStreamingDrawer.MAX_FILL_PAIRS * 2];
        Arrays.fill(flat, -1);
        // Texture and colour supplied; normals come from the face-normal handler instead of
        // the constant fill; only the light pair is owed.
        int count = TessellatorStreamingDrawer.packFillPairs(flat,
                true, 101, 102, true, 103, false, 104, false, 105);
        assertEquals(1, count);
        assertEquals(ModelQuadUtil.LIGHT_INDEX, flat[0]);
        assertEquals(105, flat[1]);
        assertEquals(-1, flat[2], "no pair past the returned count may be written");
    }

    @Test
    void packFillPairsPacksNothingWhenEveryAttributeWasSupplied() {
        int[] flat = new int[TessellatorStreamingDrawer.MAX_FILL_PAIRS * 2];
        int count = TessellatorStreamingDrawer.packFillPairs(flat,
                true, 0, 0, true, 0, false, 0, true, 0);
        assertEquals(0, count);
    }

    @Test
    void applyFillPairsWritesEachDefaultIntoEveryVertexAndNothingElse() {
        int vertexCount = 3;
        int[] raw = new int[vertexCount * ModelQuadUtil.VERTEX_SIZE];
        Arrays.fill(raw, -7);
        int[] flat = new int[TessellatorStreamingDrawer.MAX_FILL_PAIRS * 2];
        int count = TessellatorStreamingDrawer.packFillPairs(flat,
                false, 11, 12, false, 13, true, 14, false, 15);
        TessellatorStreamingDrawer.applyFillPairs(raw, vertexCount, flat, count);
        int[] expected = new int[raw.length];
        Arrays.fill(expected, -7);
        for (int v = 0; v < vertexCount; v++) {
            int base = v * ModelQuadUtil.VERTEX_SIZE;
            expected[base | ModelQuadUtil.TEX_X_INDEX] = 11;
            expected[base | ModelQuadUtil.TEX_Y_INDEX] = 12;
            expected[base | ModelQuadUtil.COLOR_INDEX] = 13;
            expected[base | ModelQuadUtil.NORMAL_INDEX] = 14;
            expected[base | ModelQuadUtil.LIGHT_INDEX] = 15;
        }
        assertArrayEquals(expected, raw);
    }

    @Test
    void applyFillPairsWithNoPairsLeavesTheBufferUntouched() {
        int[] raw = new int[2 * ModelQuadUtil.VERTEX_SIZE];
        Arrays.fill(raw, -7);
        int[] before = raw.clone();
        TessellatorStreamingDrawer.applyFillPairs(raw, 2,
                new int[TessellatorStreamingDrawer.MAX_FILL_PAIRS * 2], 0);
        assertArrayEquals(before, raw);
    }

    @Test
    void fillMissingAttributesRoutesThroughTheFlatScratch() throws IOException {
        String drawer = read(DRAWER);
        assertFalse(drawer.contains("new int[5][]"),
                "the per-call array of pair arrays must stay gone");
        assertFalse(drawer.contains("new int[] {ModelQuadUtil"),
                "no per-pair array literal may come back in the fill table");
        assertTrue(drawer.contains("packFillPairs(fills, tess.hasTexture()"),
                "fillMissingAttributes must pack through the production helper");
        assertTrue(drawer.contains("applyFillPairs(rawBuffer, vertexCount, fills, fillCount)"),
                "fillMissingAttributes must apply through the production helper");
    }
}
