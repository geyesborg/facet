package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link CtmRule} is documented as an immutable record, but it filed
 * the caller's tables as handed in: a producer keeping a list (or the
 * weights array) could move an installed rule's tiles, match targets
 * or random-pick weights afterwards, and a holder could rewrite them
 * through an accessor — {@code withMatchBlocks} even shared the one
 * weights array between two rules. The tables are now frozen
 * snapshots and {@code weights()} hands out a copy; contents and
 * order are unchanged, and a {@code null} table (an unparseable
 * {@code heights=}) stays {@code null}.
 */
class CtmRuleFrozenTablesContractTest {

    private static CtmRule rule(List<Integer> tiles, List<String> connectValues,
            List<String> matchTiles, List<String> matchBlocks, List<String> faces,
            List<String> biomes, int[] weights, List<CtmRule.HeightRange> heights) {
        return new CtmRule(CtmRule.Method.RANDOM, tiles, CtmRule.Connect.BLOCK,
                connectValues, matchTiles, matchBlocks, faces, biomes,
                Integer.MIN_VALUE, Integer.MAX_VALUE, weights, "test",
                false, 1, false, 0, heights, 0);
    }

    @Test
    void producerWritesAfterConstructionDoNotMoveTheRule() {
        var tiles = new ArrayList<>(List.of(0, 1));
        var connectValues = new ArrayList<>(List.of("stone"));
        var matchTiles = new ArrayList<>(List.of("grass_top"));
        var matchBlocks = new ArrayList<>(List.of("minecraft:stone"));
        var faces = new ArrayList<>(List.of("top"));
        var biomes = new ArrayList<>(List.of("plains"));
        var heights = new ArrayList<>(List.of(new CtmRule.HeightRange(0, 16)));
        int[] weights = {3, 1};
        CtmRule rule = rule(tiles, connectValues, matchTiles, matchBlocks, faces,
                biomes, weights, heights);

        tiles.set(0, 9);
        connectValues.clear();
        matchTiles.add("dirt");
        matchBlocks.set(0, "minecraft:dirt");
        faces.clear();
        biomes.add("desert");
        heights.clear();
        weights[0] = 0;

        assertEquals(List.of(0, 1), rule.tiles());
        assertEquals(List.of("stone"), rule.connectValues());
        assertEquals(List.of("grass_top"), rule.matchTiles());
        assertEquals(List.of("minecraft:stone"), rule.matchBlocks());
        assertEquals(List.of("top"), rule.faces());
        assertEquals(List.of("plains"), rule.biomes());
        assertEquals(List.of(new CtmRule.HeightRange(0, 16)), rule.heights());
        assertArrayEquals(new int[] {3, 1}, rule.weights());
    }

    @Test
    void handedOutTablesRefuseWritesAndWeightsIsACopy() {
        CtmRule rule = rule(new ArrayList<>(List.of(0, 1)), new ArrayList<>(List.of("stone")),
                new ArrayList<>(List.of("grass_top")), new ArrayList<>(List.of("minecraft:stone")),
                new ArrayList<>(List.of("top")), new ArrayList<>(List.of("plains")),
                new int[] {3, 1}, new ArrayList<>(List.of(new CtmRule.HeightRange(0, 16))));

        assertThrows(UnsupportedOperationException.class, () -> rule.tiles().add(2));
        assertThrows(UnsupportedOperationException.class, () -> rule.connectValues().clear());
        assertThrows(UnsupportedOperationException.class, () -> rule.matchTiles().remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> rule.matchBlocks().set(0, "minecraft:dirt"));
        assertThrows(UnsupportedOperationException.class, () -> rule.faces().clear());
        assertThrows(UnsupportedOperationException.class, () -> rule.biomes().add("desert"));
        assertThrows(UnsupportedOperationException.class, () -> rule.heights().clear());

        int[] handedOut = rule.weights();
        handedOut[0] = 0;
        assertArrayEquals(new int[] {3, 1}, rule.weights(),
                "writing the handed-out weights must not reweight the rule");
        CtmRule rewritten = rule.withMatchBlocks(List.of("minecraft:dirt"));
        rewritten.weights()[1] = 99;
        assertArrayEquals(new int[] {3, 1}, rule.weights(),
                "a withMatchBlocks copy must not share the weights array");
        assertEquals(List.of("minecraft:dirt"), rewritten.matchBlocks());
    }

    @Test
    void nullHeightsStaysNullAndParsedContentsAreUnchanged() {
        CtmRule noHeights = rule(List.of(0), List.of(), List.of(), List.of("minecraft:stone"),
                List.of(), List.of(), new int[] {1}, null);
        assertNull(noHeights.heights());
        assertFalse(noHeights.heightMatches(64),
                "an unparseable heights= still matches nothing");

        CtmRule parsed = CtmRule.parse(McPatcherProperties.parse(
                "method=random\ntiles=0-2\nweights=3 1 2\nmatchBlocks=stone dirt\n"
                        + "faces=top bottom\nbiomes=plains\nheights=0-16\n"), "test");
        assertEquals(List.of(0, 1, 2), parsed.tiles());
        assertArrayEquals(new int[] {3, 1, 2}, parsed.weights());
        assertEquals(List.of("stone", "dirt"), parsed.matchBlocks());
        assertEquals(List.of("top", "bottom"), parsed.faces());
        assertEquals(List.of("plains"), parsed.biomes());
        assertEquals(List.of(new CtmRule.HeightRange(0, 16)), parsed.heights());
    }
}
