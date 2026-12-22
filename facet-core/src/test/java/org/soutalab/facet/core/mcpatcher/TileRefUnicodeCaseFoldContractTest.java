package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unicode case-fold {@code tiles=} special tokens: the markers are fixed
 * ASCII words recognised in any ASCII case, so a long-s, dotless-i or
 * Kelvin-sign spelling of {@code skip} is a named tile resolving to its
 * {@code .png} path, not a SKIP slot. ASCII spellings in any case keep
 * their slots.
 */
class TileRefUnicodeCaseFoldContractTest {

    private static final String DIR = "assets/minecraft/optifine/ctm/glass";
    private static final String ROOT = "assets/minecraft";

    @Test
    void unicodeFoldSkipSpellingsAreNamedTiles() {
        List<TileRef> refs = TileRef.expand(
                List.of("\u017fkip", "sk\u0131p", "s\u212aip", "<\u017fkip>"), DIR, ROOT);
        assertEquals(TileRef.Kind.SPRITE, refs.get(0).kind());
        assertEquals(DIR + "/\u017fkip.png", refs.get(0).path());
        assertEquals(DIR + "/sk\u0131p.png", refs.get(1).path());
        assertEquals(DIR + "/s\u212aip.png", refs.get(2).path());
        assertEquals(DIR + "/<\u017fkip>.png", refs.get(3).path());
    }

    @Test
    void asciiSpecialTokensInAnyCaseKeepTheirSlots() {
        List<TileRef> refs = TileRef.expand(
                List.of("<SKIP>", "Skip", "<NULL>", "null", "<Default>", "DEFAULT", "0"),
                DIR, ROOT);
        assertEquals(TileRef.Kind.SKIP, refs.get(0).kind());
        assertEquals(TileRef.Kind.SKIP, refs.get(1).kind());
        assertEquals(TileRef.Kind.SKIP, refs.get(2).kind());
        assertEquals(TileRef.Kind.SKIP, refs.get(3).kind());
        assertEquals(TileRef.Kind.DEFAULT, refs.get(4).kind());
        assertEquals(TileRef.Kind.DEFAULT, refs.get(5).kind());
        assertEquals(DIR + "/0.png", refs.get(6).path());
    }

    @Test
    void namedTilesUnchanged() {
        List<TileRef> refs = TileRef.expand(
                List.of("glass", "SKIPPY", "default2"), DIR, ROOT);
        assertEquals(DIR + "/glass.png", refs.get(0).path());
        assertEquals(DIR + "/SKIPPY.png", refs.get(1).path());
        assertEquals(DIR + "/default2.png", refs.get(2).path());
    }
}
