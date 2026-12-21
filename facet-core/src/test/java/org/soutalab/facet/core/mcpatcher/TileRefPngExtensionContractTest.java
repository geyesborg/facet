package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * CTM {@code tiles=} name-form extension spelling: the bare-name form
 * appends {@code .png} unless the token already ends with it, but the
 * check was lowercase-only, so {@code tiles=glass.PNG} (the pack file
 * really named {@code glass.PNG}) resolved to {@code glass.PNG.png}
 * and never matched, while the path form kept the same spelling
 * verbatim. The extension is now recognised case-insensitively and the
 * author's spelling kept; bare and lowercase names are unchanged.
 */
class TileRefPngExtensionContractTest {

    private static final String DIR = "assets/minecraft/optifine/ctm/glass";
    private static final String ROOT = "assets/minecraft";

    private static List<String> paths(String... tokens) {
        return TileRef.expand(List.of(tokens), DIR, ROOT).stream()
                .map(TileRef::path)
                .toList();
    }

    @Test
    void uppercasePngExtensionIsNotDoubled() {
        assertEquals(List.of(DIR + "/glass.PNG"), paths("glass.PNG"));
        assertEquals(List.of(DIR + "/glass.Png"), paths("glass.Png"));
        assertEquals(List.of(DIR + "/glass.pNG"), paths("glass.pNG"));
    }

    @Test
    void bareAndLowercaseNamesAreUnchanged() {
        assertEquals(List.of(DIR + "/glass.png"), paths("glass"));
        assertEquals(List.of(DIR + "/glass.png"), paths("glass.png"));
        // A name merely containing the extension still gets it appended.
        assertEquals(List.of(DIR + "/glass.png.bak.png"), paths("glass.png.bak"));
        // Path form keeps its spelling verbatim, as before.
        assertEquals(List.of(ROOT + "/optifine/ctm/glass.PNG"),
                paths("optifine/ctm/glass.PNG"));
    }
}
