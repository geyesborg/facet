package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * CTM {@code tiles=} path-form separator spelling: only {@code /}
 * counted as a separator, so a Windows-authored
 * {@code tiles=textures\\blocks\\glass.png} (unescaped by the
 * properties grammar to single backslashes) resolved under the
 * properties directory with literal backslashes and never matched
 * in a zip or on a case-sensitive file system, while
 * {@code SkyLayer.resolveSource} and {@code CemModelParser} fold
 * backslash onto {@code /}. The backslash spelling now resolves
 * exactly like the slash spelling; bare names, ranges, special
 * tokens and traversal refusal are unchanged.
 */
class TileRefBackslashPathContractTest {

    private static final String DIR = "assets/minecraft/optifine/ctm/glass";
    private static final String ROOT = "assets/minecraft";

    private static List<TileRef> refs(String... tokens) {
        return TileRef.expand(List.of(tokens), DIR, ROOT);
    }

    private static List<String> paths(String... tokens) {
        return refs(tokens).stream().map(TileRef::path).toList();
    }

    @Test
    void backslashPathResolvesLikeSlashPath() {
        assertEquals(paths("textures/blocks/glass.png"),
                paths("textures\\blocks\\glass.png"));
        assertEquals(List.of(ROOT + "/textures/blocks/glass.png"),
                paths("textures\\blocks\\glass.png"));
        assertEquals(paths("optifine/ctm/glass.PNG"),
                paths("optifine\\ctm\\glass.PNG"));
    }

    @Test
    void bareRangeAndSpecialTokensAreUnchanged() {
        assertEquals(List.of(DIR + "/glass.png"), paths("glass"));
        assertEquals(List.of(DIR + "/8.png", DIR + "/9.png"), paths("8-9"));
        assertEquals(List.of(TileRef.SKIP_REF, TileRef.DEFAULT_REF),
                refs("<skip>", "<default>"));
    }

    @Test
    void backslashTraversalStillSkips() {
        assertEquals(List.of(TileRef.SKIP_REF), refs("..\\glass.png"));
        assertEquals(List.of(TileRef.SKIP_REF),
                refs("textures\\..\\..\\glass.png"));
    }
}
