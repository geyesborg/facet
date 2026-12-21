package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code tiles=} indices are plain digits; a plus-signed index or
 * signed zero is garbled and degrades to a skip/dead slot like any
 * other unparseable token, instead of landing as the plain form via
 * {@code Integer.parseInt}. Both expansion sites ({@link TileRange}
 * and {@link TileRef}) agree.
 */
class TilePlusSignedIndexContractTest {

    private static final String DIR = "assets/minecraft/optifine/ctm/glass";
    private static final String ROOT = "assets/minecraft";

    @Test
    void plusSignedSingleDegrades() {
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of("+5")));
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of("-0")));
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of("-00")));
        assertEquals(DIR + "/+5.png",
                TileRef.expand(List.of("+5"), DIR, ROOT).get(0).path());
        assertEquals(DIR + "/-0.png",
                TileRef.expand(List.of("-0"), DIR, ROOT).get(0).path());
    }

    @Test
    void plusSignedRangeEndsDegrade() {
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of("+1-+3")));
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of("0-+3")));
        assertEquals(List.of(TileRange.SKIP), TileRange.expand(List.of("-00-5")));
        assertEquals(1L, TileRange.expandedSlotCount(List.of("+0-+65537")),
                "slot count agrees the garbled range is one skip slot");
        assertEquals(1L, TileRef.expandedSlotCount(List.of("+0-+65537")));
        assertEquals(DIR + "/+1-+3.png",
                TileRef.expand(List.of("+1-+3"), DIR, ROOT).get(0).path());
    }

    @Test
    void plainDescendingNegativeAndNamedFormsUnchanged() {
        assertEquals(List.of(5), TileRange.expand(List.of("5")));
        assertEquals(List.of(0), TileRange.expand(List.of("0")));
        assertEquals(List.of(0, 1, 2, 3), TileRange.expand(List.of("0-3")));
        assertEquals(List.of(3, 2, 1, 0), TileRange.expand(List.of("3-0")));
        assertEquals(List.of(-5), TileRange.expand(List.of("-5")));
        assertEquals(List.of(TileRange.SKIP, 5),
                TileRange.expand(List.of("<skip>", "5")));
        assertEquals(DIR + "/5.png",
                TileRef.expand(List.of("5"), DIR, ROOT).get(0).path());
        assertEquals(DIR + "/glass.png",
                TileRef.expand(List.of("glass"), DIR, ROOT).get(0).path());
        assertEquals(4L, TileRange.expandedSlotCount(List.of("0-3")));
        assertEquals(4L, TileRef.expandedSlotCount(List.of("0-3")));
    }
}
