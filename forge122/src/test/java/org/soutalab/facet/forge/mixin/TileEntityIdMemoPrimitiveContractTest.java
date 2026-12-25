package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 105 under #1822: the TESR dispatcher's per-(block, metadata)
 * block-entity id memo is probed for every tile entity rendered while a
 * pack's block settings are installed. Its inner table was a boxed
 * {@code HashMap<Integer, Integer>}, so every probe paid a hash-node lookup
 * and an {@code Integer} unbox; it is now a fastutil
 * {@code Int2IntOpenHashMap}. The mixin seat only fires inside the game, so
 * the wiring half is pinned at the source seam (the same structural-pin
 * allowance {@link EntityIdBracketWiringTest} states) and the table
 * semantics the hit path relies on - absent answers 0, a cached 0 is
 * separable from absent only through {@code containsKey}, and -1 (the
 * unmapped resolution) answers in one probe - are executed directly.
 */
class TileEntityIdMemoPrimitiveContractTest {

    private static final String TESR_MIXIN =
            "forge122/src/main/java/org/soutalab/facet/forge/mixin/features/render/tileentity/"
                    + "TileEntityRenderDispatcherMixin.java";

    private static String source() throws Exception {
        for (String candidate : new String[] {TESR_MIXIN, "../" + TESR_MIXIN}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return Files.readString(path).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("cannot locate " + TESR_MIXIN + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    void theMemoInnerTableIsPrimitiveAndAnswersCachedZeroExactly() throws Exception {
        String mixin = source();
        assertTrue(mixin.contains(
                        "java.util.Map<net.minecraft.block.Block,\n"
                                + "            it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap>"),
                "the memo's inner table is not the primitive Int2IntOpenHashMap");
        assertFalse(mixin.contains("java.util.Map<Integer, Integer>"),
                "a boxed inner memo table is still declared");
        assertFalse(mixin.contains("computeIfAbsent(block"),
                "the memo store still allocates a capturing computeIfAbsent lambda on a miss");
        assertTrue(mixin.contains("if (memo != 0 || byMeta.containsKey(meta))"),
                "a cached 0 resolution is not separated from an absent entry");
        assertTrue(mixin.contains("facet$idMemoByBlockMeta.clear()"),
                "a settings-instance change no longer drops the memo");
    }

    @Test
    void thePrimitiveTableKeepsAbsentZeroAndUnmappedDistinct() {
        it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap byMeta =
                new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
        // Absent: the hit path's 0 answer must fall through to resolution.
        assertEquals(0, byMeta.get(3));
        assertFalse(byMeta.containsKey(3));
        // A resolved id of 0 is a hit, not an absence.
        byMeta.put(3, 0);
        assertEquals(0, byMeta.get(3));
        assertTrue(byMeta.containsKey(3));
        // The unmapped resolution -1 and ordinary ids answer in one probe,
        // and re-putting a metadata replaces its resolution.
        byMeta.put(4, -1);
        byMeta.put(5, 12345);
        assertEquals(-1, byMeta.get(4));
        assertEquals(12345, byMeta.get(5));
        byMeta.put(5, -1);
        assertEquals(-1, byMeta.get(5));
        // Metadata outside the vanilla 0-15 range keys exactly too.
        byMeta.put(-1, 7);
        byMeta.put(100000, 8);
        assertEquals(7, byMeta.get(-1));
        assertEquals(8, byMeta.get(100000));
    }
}
