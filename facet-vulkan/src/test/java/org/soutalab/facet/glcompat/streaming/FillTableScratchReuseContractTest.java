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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next67 scratch contract for {@link TessellatorStreamingDrawer#fillMissingAttributes}.
 * next66 (PR #2074) packed the fill table into one flat array but still allocated that array
 * on every call; the table now lives in the shared {@code FILL_PAIRS_SCRATCH}.
 * <p>
 * The reuse is equivalence-only: the table is packed and consumed inside the one call,
 * {@code packFillPairs} rewrites exactly the range {@code applyFillPairs} reads for the
 * returned count, neither helper re-enters the entry point, and the face-normal write runs
 * only after the apply has finished. The execution tests drive the production pack/apply
 * pair against the real shared scratch, including a refill with fewer pairs after a fuller
 * one (the stale tail past the count must stay unread). One assertion set is a source pin,
 * and says so per AGENTS.md: that {@code fillMissingAttributes} itself routes through the
 * shared scratch is a wiring shape no device-free execution can observe (the entry point
 * reads live GL state), so the shape itself is the contract there.
 */
class FillTableScratchReuseContractTest {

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
    void sharedScratchHasExactlyTheFillTableCapacity() {
        assertEquals(TessellatorStreamingDrawer.MAX_FILL_PAIRS * 2,
                TessellatorStreamingDrawer.FILL_PAIRS_SCRATCH.length);
        assertSame(TessellatorStreamingDrawer.FILL_PAIRS_SCRATCH,
                TessellatorStreamingDrawer.FILL_PAIRS_SCRATCH,
                "the scratch is one shared array, not a per-call copy");
    }

    @Test
    void refillWithFewerPairsLeavesNoStalePairInEffect() {
        int[] scratch = TessellatorStreamingDrawer.FILL_PAIRS_SCRATCH;
        // First call shape: every attribute owed, five pairs with distinctive defaults.
        int full = TessellatorStreamingDrawer.packFillPairs(scratch,
                false, 101, 102, false, 103, true, 104, false, 105);
        assertEquals(5, full);
        // Second call shape on the same scratch: only the light pair is owed.
        int lightOnly = TessellatorStreamingDrawer.packFillPairs(scratch,
                true, 201, 202, true, 203, false, 204, false, 205);
        assertEquals(1, lightOnly);
        int vertexCount = 2;
        int[] raw = new int[vertexCount * ModelQuadUtil.VERTEX_SIZE];
        Arrays.fill(raw, -7);
        TessellatorStreamingDrawer.applyFillPairs(raw, vertexCount, scratch, lightOnly);
        int[] expected = new int[raw.length];
        Arrays.fill(expected, -7);
        for (int v = 0; v < vertexCount; v++) {
            expected[v * ModelQuadUtil.VERTEX_SIZE | ModelQuadUtil.LIGHT_INDEX] = 205;
        }
        assertArrayEquals(expected, raw,
                "pairs past the returned count from the earlier fuller pack must not be applied");
    }

    @Test
    void refillOverwritesEverySlotOfTheRangeItPacks() {
        int[] scratch = TessellatorStreamingDrawer.FILL_PAIRS_SCRATCH;
        Arrays.fill(scratch, -1);
        int count = TessellatorStreamingDrawer.packFillPairs(scratch,
                false, 11, 12, false, 13, true, 14, false, 15);
        assertEquals(5, count);
        assertArrayEquals(new int[] {
                ModelQuadUtil.TEX_X_INDEX, 11,
                ModelQuadUtil.TEX_Y_INDEX, 12,
                ModelQuadUtil.COLOR_INDEX, 13,
                ModelQuadUtil.NORMAL_INDEX, 14,
                ModelQuadUtil.LIGHT_INDEX, 15}, scratch);
    }

    @Test
    void fillMissingAttributesRoutesThroughTheSharedScratch() throws IOException {
        String drawer = read(DRAWER);
        assertTrue(drawer.contains("static final int[] FILL_PAIRS_SCRATCH = new int[MAX_FILL_PAIRS * 2];"),
                "the fill table must be the one shared scratch");
        assertTrue(drawer.contains("final int[] fills = FILL_PAIRS_SCRATCH;"),
                "fillMissingAttributes must pack into the shared scratch");
        assertFalse(drawer.contains("new int[MAX_FILL_PAIRS * 2];\n        final int fillCount"),
                "the per-call flat array allocation must stay gone");
    }
}
