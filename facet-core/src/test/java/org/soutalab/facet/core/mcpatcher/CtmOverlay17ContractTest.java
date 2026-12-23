package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The plain {@code overlay} method (#2114): the scanner accepts exactly
 * 17 tiles, the method partitions with the overlay variants, and the
 * selector picks the pattern's primary tile from the edge neighbours.
 *
 * <p>The reference renderer stacks several of the 17 tiles on one face;
 * {@link CtmNeighbourhood#tileIndex17} names the first tile of that
 * stack, so the expectations below are the primary tile per pattern,
 * not the whole stack. Corner tiles (0/2/14/16) are never a primary:
 * they only ever ride on top of an edge pattern or fire for a lone
 * diagonal whose base block continues past it, which the connect mask
 * alone cannot decide.</p>
 */
class CtmOverlay17ContractTest {

    private static final int N = CtmNeighbourhood.N;
    private static final int E = CtmNeighbourhood.E;
    private static final int S = CtmNeighbourhood.S;
    private static final int W = CtmNeighbourhood.W;

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put("assets/minecraft/mcpatcher/ctm/" + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static ScannedCtmRule onlyRule(String properties) throws IOException {
        var result = scan(Map.of("rule.properties", properties));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        return result.index().ctmRules().get(0);
    }

    @Test
    void primaryTileForEveryEdgePattern() {
        // Singles: the one connected edge's tile.
        assertEquals(15, CtmNeighbourhood.tileIndex17(N));
        assertEquals(7, CtmNeighbourhood.tileIndex17(E));
        assertEquals(1, CtmNeighbourhood.tileIndex17(S));
        assertEquals(9, CtmNeighbourhood.tileIndex17(W));
        // Adjacent pairs: the pair's corner tile.
        assertEquals(10, CtmNeighbourhood.tileIndex17(N | E));
        assertEquals(3, CtmNeighbourhood.tileIndex17(E | S));
        assertEquals(4, CtmNeighbourhood.tileIndex17(S | W));
        assertEquals(11, CtmNeighbourhood.tileIndex17(W | N));
        // Opposite pairs: the stack is the two single-edge tiles; the
        // primary is the first in emission order (W before E, S before N).
        assertEquals(9, CtmNeighbourhood.tileIndex17(W | E));
        assertEquals(1, CtmNeighbourhood.tileIndex17(S | N));
        // Triples: the tile of the one missing edge's pattern.
        assertEquals(12, CtmNeighbourhood.tileIndex17(N | E | S), "missing W");
        assertEquals(6, CtmNeighbourhood.tileIndex17(N | S | W), "missing E");
        assertEquals(13, CtmNeighbourhood.tileIndex17(N | E | W), "missing S");
        assertEquals(5, CtmNeighbourhood.tileIndex17(E | S | W), "missing N");
        // Fully surrounded, and nothing at all.
        assertEquals(8, CtmNeighbourhood.tileIndex17(N | E | S | W));
        assertEquals(-1, CtmNeighbourhood.tileIndex17(0));
    }

    @Test
    void diagonalsNeverChangeThePrimaryTile() {
        int[] edges = {0, N, E, S, W, N | E, E | S, S | W, W | N, W | E, S | N,
                N | E | S, N | S | W, N | E | W, E | S | W, N | E | S | W};
        int diagonals = CtmNeighbourhood.NE | CtmNeighbourhood.SE
                | CtmNeighbourhood.SW | CtmNeighbourhood.NW;
        for (int edge : edges) {
            assertEquals(CtmNeighbourhood.tileIndex17(edge),
                    CtmNeighbourhood.tileIndex17(edge | diagonals), "edge mask " + edge);
            for (int d = 0; d < 4; d++) {
                int one = 1 << (2 * d + 1);
                assertEquals(CtmNeighbourhood.tileIndex17(edge),
                        CtmNeighbourhood.tileIndex17(edge | one), "edge mask " + edge);
            }
        }
        // A lone diagonal paints no primary tile (see class javadoc).
        assertEquals(-1, CtmNeighbourhood.tileIndex17(CtmNeighbourhood.NE));
        assertEquals(-1, CtmNeighbourhood.tileIndex17(diagonals));
        assertEquals(8, CtmNeighbourhood.tileIndex17(0xFF));
    }

    @Test
    void overlayParsesAsOverlayVariantAndSelectsPrimaryTile() throws IOException {
        ScannedCtmRule rule = onlyRule(
                "method=overlay\ntiles=0-16\nmatchBlocks=stone\n");
        assertEquals(CtmRule.Method.OVERLAY, rule.rule().method());
        assertTrue(rule.rule().method().isOverlayVariant());
        assertTrue(rule.cutoutOverlay(), "an untinted overlay rides the cutout route");
        assertEquals(17, rule.tiles().size());
        assertEquals(8, CtmTileSelector.select(rule, N | E | S | W, 0, 64, 0, 1, 0, 0, 0));
        assertEquals(3, CtmTileSelector.select(rule, E | S, 0, 64, 0, 1, 0, 0, 0));
        assertEquals(CtmTileSelector.NO_TILE,
                CtmTileSelector.select(rule, 0, 0, 64, 0, 1, 0, 0, 0));
        // A tinted overlay is not drawn on the cutout second-quad route,
        // like every other overlay variant.
        ScannedCtmRule tinted = onlyRule(
                "method=overlay\ntiles=0-16\nmatchBlocks=stone\ntintIndex=0\n");
        assertEquals(CtmTileSelector.NO_TILE,
                CtmTileSelector.select(tinted, N | E | S | W, 0, 64, 0, 1, 0, 0, 0));
    }

    @Test
    void wrongTileCountsAreRefusedAtScan() throws IOException {
        for (String tiles : new String[] {"0-15", "0-17", "0"}) {
            var result = scan(Map.of("rule.properties",
                    "method=overlay\ntiles=" + tiles + "\nmatchBlocks=stone\n"));
            assertEquals(0, result.index().ctmRules().size(), tiles);
            assertEquals(1, result.skipped().size(), tiles + " -> " + result.skipped());
        }
    }

    @Test
    void resolverReturnsTheOverlayTileForThePattern() throws IOException {
        ScannedCtmRule rule = onlyRule(
                "method=overlay\ntiles=0-16\nmatchBlocks=stone\n");
        var resolver = new CtmResolver(new McPatcherPackIndex(
                java.util.List.of(rule), java.util.List.of(), java.util.List.of()));
        var query = new CtmResolver.FaceQuery("stone", "minecraft:stone", "up", null,
                64, N | W, 0, 64, 0, 1, 0, 0, 0);
        var resolved = resolver.resolve(query);
        assertTrue(resolved.isPresent());
        assertEquals(11, resolved.get().slot());
        // A <skip> primary tile does not win; the walk falls through.
        ScannedCtmRule skipped = onlyRule(
                "method=overlay\ntiles=0-10 <skip> 12-16\nmatchBlocks=stone\n");
        var skipResolver = new CtmResolver(new McPatcherPackIndex(
                java.util.List.of(skipped), java.util.List.of(), java.util.List.of()));
        assertTrue(skipResolver.resolve(query).isEmpty());
    }
}
