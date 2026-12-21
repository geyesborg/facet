package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Uppercase {@code tiles=} special tokens: {@code <SKIP>}/{@code <NULL>}/
 * {@code <DEFAULT>} (and the bare spellings) are the same slot markers as
 * their lowercase forms, not named tiles resolving to dead
 * {@code <SKIP>.png} paths. Named tiles that merely start with a marker
 * word stay named tiles.
 */
class TileRefUppercaseSpecialTokenContractTest {

    private static final String DIR = "assets/minecraft/optifine/ctm/glass";
    private static final String ROOT = "assets/minecraft";

    @Test
    void uppercaseBracketedTokensKeepTheirSlots() {
        List<TileRef> refs = TileRef.expand(
                List.of("<SKIP>", "0", "<NULL>", "<DEFAULT>"), DIR, ROOT);
        assertEquals(TileRef.Kind.SKIP, refs.get(0).kind());
        assertEquals(DIR + "/0.png", refs.get(1).path());
        assertEquals(TileRef.Kind.SKIP, refs.get(2).kind());
        assertEquals(TileRef.Kind.DEFAULT, refs.get(3).kind());
    }

    @Test
    void mixedCaseBareTokensKeepTheirSlots() {
        List<TileRef> refs = TileRef.expand(
                List.of("Skip", "NULL", "Default"), DIR, ROOT);
        assertEquals(TileRef.Kind.SKIP, refs.get(0).kind());
        assertEquals(TileRef.Kind.SKIP, refs.get(1).kind());
        assertEquals(TileRef.Kind.DEFAULT, refs.get(2).kind());
        // TileRange shares the grammar: uppercase markers are SKIP slots.
        assertEquals(List.of(TileRange.SKIP, 3, TileRange.SKIP),
                TileRange.expand(List.of("<SKIP>", "3", "Null")));
    }

    @Test
    void lowercaseControlsAndNamedTilesUnchanged() {
        List<TileRef> refs = TileRef.expand(
                List.of("<skip>", "glass", "SKIPPY", "default2"), DIR, ROOT);
        assertEquals(TileRef.Kind.SKIP, refs.get(0).kind());
        assertEquals(DIR + "/glass.png", refs.get(1).path());
        assertEquals(DIR + "/SKIPPY.png", refs.get(2).path());
        assertEquals(DIR + "/default2.png", refs.get(3).path());
    }
}
