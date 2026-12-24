package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A scanned rule files frozen snapshots of its tables. The scanner
 * hands in the mutable lists {@code TileRef.expand} and
 * {@code TileRange.expand} built, and {@code ModCtmTexture.rule}
 * hands in a {@code subList} view of the caller's stitched tiles,
 * but the canonical constructor retained all three tables exactly
 * as handed in, so a producer keeping a list it passed in - or a
 * holder writing through an accessor - could move an installed
 * rule's tiles, inferred match blocks or metadata after the fact.
 * Contents and order are unchanged, and a {@code null} table stays
 * {@code null}.
 */
class ScannedCtmRuleFrozenTablesContractTest {

    private static CtmRule grammar() {
        return new CtmRule(CtmRule.Method.FIXED, List.of(0), CtmRule.Connect.NONE,
                List.of(), List.of(), List.of(), List.of(), List.of(),
                Integer.MIN_VALUE, Integer.MAX_VALUE, new int[] {1},
                "ctm/rule.properties", true, 1, false, 0, List.of(), 0);
    }

    @Test
    void producerWritesAfterConstructionDoNotMoveTheRule() {
        List<TileRef> tiles = new ArrayList<>(List.of(TileRef.sprite("ctm/glass_a")));
        List<String> inferred = new ArrayList<>(List.of("minecraft:glass"));
        List<Integer> metadata = new ArrayList<>(List.of(0, 1));
        ScannedCtmRule rule = new ScannedCtmRule(grammar(), tiles, 1, 1, inferred,
                "assets/minecraft/mcpatcher/ctm/block_glass.properties", metadata,
                false, false);

        tiles.set(0, TileRef.sprite("ctm/moved"));
        tiles.add(TileRef.sprite("ctm/extra"));
        inferred.set(0, "minecraft:dirt");
        metadata.clear();

        assertEquals(List.of(TileRef.sprite("ctm/glass_a")), rule.tiles());
        assertEquals(List.of("minecraft:glass"), rule.inferredMatchBlocks());
        assertEquals(List.of("minecraft:glass"), rule.effectiveMatchBlocks());
        assertTrue(rule.matchesBlock("minecraft:glass"));
        assertEquals(List.of(0, 1), rule.metadata());
    }

    @Test
    void aSubListViewIsFiledAsItsOwnSnapshot() {
        // The ModCtmTexture.rule shape: an edges rule files the first
        // 47 of 48 stitched tiles as a live view of the caller's list.
        List<TileRef> stitched = new ArrayList<>();
        for (int i = 0; i < 48; i++) {
            stitched.add(TileRef.sprite("ctm/tile_" + i));
        }
        ScannedCtmRule rule = new ScannedCtmRule(grammar(), stitched.subList(0, 47),
                0, 0, List.of(), "ctm-mod:glass.png.mcmeta");

        stitched.set(0, TileRef.sprite("ctm/moved"));
        stitched.remove(47);

        assertEquals(47, rule.tiles().size());
        assertEquals(TileRef.sprite("ctm/tile_0"), rule.tiles().get(0));
        assertEquals(TileRef.sprite("ctm/tile_46"), rule.tiles().get(46));
    }

    @Test
    void accessorTablesRefuseWritesAndWithTilesRefilesFrozen() {
        ScannedCtmRule rule = new ScannedCtmRule(grammar(),
                new ArrayList<>(List.of(TileRef.sprite("ctm/glass_a"))), 1, 1,
                new ArrayList<>(List.of("minecraft:glass")),
                "assets/minecraft/mcpatcher/ctm/block_glass.properties",
                new ArrayList<>(List.of(0)), false, false);

        assertThrows(UnsupportedOperationException.class,
                () -> rule.tiles().add(TileRef.SKIP_REF));
        assertThrows(UnsupportedOperationException.class,
                () -> rule.inferredMatchBlocks().add("minecraft:dirt"));
        assertThrows(UnsupportedOperationException.class,
                () -> rule.metadata().add(2));

        List<TileRef> replacement =
                new ArrayList<>(List.of(TileRef.sprite("ctm/glass_b")));
        ScannedCtmRule refilled = rule.withTiles(replacement);
        replacement.set(0, TileRef.sprite("ctm/moved"));

        assertEquals(List.of(TileRef.sprite("ctm/glass_b")), refilled.tiles());
        assertEquals(List.of(TileRef.sprite("ctm/glass_a")), rule.tiles());
        assertEquals(rule.inferredMatchBlocks(), refilled.inferredMatchBlocks());
        assertEquals(rule.metadata(), refilled.metadata());
    }

    @Test
    void nullTablesStayNull() {
        ScannedCtmRule rule = new ScannedCtmRule(grammar(), null, 1, 1, null,
                "assets/minecraft/mcpatcher/ctm/rule.properties", null, false, false);

        assertNull(rule.tiles());
        assertNull(rule.inferredMatchBlocks());
        assertNull(rule.metadata());
    }
}
