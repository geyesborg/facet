package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code tiles=}/{@code weights=} tokens trim ASCII whitespace only.
 * {@code String.trim} also strips every control at or below space,
 * so a control-padded token landed as the canonical form even
 * though properties whitespace is ASCII; it now degrades like any
 * other unparseable token. Both expansion sites ({@link TileRange}
 * and {@link TileRef}) agree.
 */
class TileControlPaddedTokenContractTest {

    private static final String DIR = "assets/minecraft/optifine/ctm/glass";
    private static final String ROOT = "assets/minecraft";
    private static final String FS = "\u001C";
    private static final String GS = "\u001D";

    @Test
    void controlPaddedSingleAndSpecialDegrade() {
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of(FS + "5")));
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of("5" + GS)));
        // A padded special token is no longer the slot marker; in
        // TileRef it stays a named tile instead of a skip slot.
        assertEquals(TileRef.Kind.SPRITE,
                TileRef.expand(List.of(FS + "<skip>"), DIR, ROOT).get(0).kind());
        assertEquals(TileRef.Kind.SKIP,
                TileRef.expand(List.of("<skip>"), DIR, ROOT).get(0).kind());
    }

    @Test
    void controlPaddedRangeEndsAndWeightsDegrade() {
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of("0-" + GS + "3")));
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of(FS + "0-3")));
        assertEquals(1L, TileRange.expandedSlotCount(List.of(FS + "0-65537")),
                "slot count agrees the garbled range is one skip slot");
        assertEquals(1L, TileRef.expandedSlotCount(List.of(FS + "0-65537")));
        assertArrayEquals(new int[] {1, 1}, TileRange.weights(List.of(FS + "5", "1"), 2));
    }

    @Test
    void asciiPaddedAndCanonicalFormsUnchanged() {
        assertEquals(List.of(5), TileRange.expand(List.of(" 5 ")));
        assertEquals(List.of(5), TileRange.expand(List.of("\t5\t")));
        assertEquals(List.of(0, 1, 2, 3), TileRange.expand(List.of("0-3")));
        assertEquals(List.of(TileRange.SKIP, 5),
                TileRange.expand(List.of("<skip>", "5")));
        assertEquals(DIR + "/5.png",
                TileRef.expand(List.of(" 5 "), DIR, ROOT).get(0).path());
        assertEquals(DIR + "/glass.png",
                TileRef.expand(List.of("glass"), DIR, ROOT).get(0).path());
        assertArrayEquals(new int[] {5, 1}, TileRange.weights(List.of(" 5 ", "1"), 2));
        assertEquals(4L, TileRange.expandedSlotCount(List.of("0-3")));
        assertEquals(4L, TileRef.expandedSlotCount(List.of("0-3")));
    }
}
