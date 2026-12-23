package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * CTM {@code tiles=} prefixed path spellings: every other McPatcher
 * texture reference honours {@code ./} beside the {@code .properties}
 * file, {@code ~/} under the {@code optifine}/{@code mcpatcher} root
 * and a leading {@code /} under the namespace root
 * ({@link SkyLayer#resolveSource}, {@code CitArmorTextures}), but
 * {@link TileRef} only knew the plain slash form. So
 * {@code tiles=./glass.png} resolved to
 * {@code assets/minecraft/./glass.png}, {@code ~/ctm/glass.png} kept a
 * literal {@code ~} segment and {@code /textures/blocks/glass.png}
 * doubled the slash - paths no pack file has, so those slots never
 * matched. The prefixed spellings now resolve like their plain
 * equivalents; bare names, ranges, special tokens, the plain slash
 * form and traversal refusal are unchanged.
 */
class TileRefPrefixedPathContractTest {

    private static final String DIR = "assets/minecraft/optifine/ctm/glass";
    private static final String ROOT = "assets/minecraft";

    private static List<TileRef> refs(String... tokens) {
        return TileRef.expand(List.of(tokens), DIR, ROOT);
    }

    private static List<String> paths(String... tokens) {
        return refs(tokens).stream().map(TileRef::path).toList();
    }

    @Test
    void dotSlashResolvesBesideThePropertiesFile() {
        assertEquals(List.of(DIR + "/glass.png"), paths("./glass.png"));
        assertEquals(paths("glass.png"), paths("./glass.png"));
        assertEquals(List.of(DIR + "/sub/glass.png"), paths("./sub/glass.png"));
        assertEquals(List.of(DIR + "/glass.png"), paths("././glass.png"));
        // Backslash spelling folds onto '/' before resolution.
        assertEquals(List.of(DIR + "/glass.png"), paths(".\\glass.png"));
    }

    @Test
    void leadingSlashResolvesUnderTheNamespaceRoot() {
        assertEquals(List.of(ROOT + "/textures/blocks/glass.png"),
                paths("/textures/blocks/glass.png"));
        assertEquals(paths("textures/blocks/glass.png"),
                paths("/textures/blocks/glass.png"));
        assertEquals(List.of(ROOT + "/textures/blocks/glass.png"),
                paths("//textures/blocks/glass.png"));
        assertEquals(List.of(ROOT + "/textures/blocks/glass.png"),
                paths("\\textures\\blocks\\glass.png"));
    }

    @Test
    void tildeSlashResolvesUnderTheOptifineRoot() {
        assertEquals(List.of(ROOT + "/optifine/ctm/glass.png"),
                paths("~/ctm/glass.png"));
        assertEquals(List.of(ROOT + "/optifine/ctm/glass.png"),
                paths("~\\ctm\\glass.png"));
        // The pack's root spelling is kept, mcpatcher root included.
        assertEquals(List.of("assets/minecraft/MCPATCHER/ctm/glass.png"),
                TileRef.expand(List.of("~/ctm/glass.png"),
                                "assets/minecraft/MCPATCHER/ctm/glass", ROOT)
                        .stream().map(TileRef::path).toList());
    }

    @Test
    void plainFormsAndTraversalAreUnchanged() {
        assertEquals(List.of(DIR + "/glass.png"), paths("glass"));
        assertEquals(List.of(DIR + "/glass.PNG"), paths("glass.PNG"));
        assertEquals(List.of(ROOT + "/optifine/ctm/glass.PNG"),
                paths("optifine/ctm/glass.PNG"));
        assertEquals(List.of(DIR + "/8.png", DIR + "/9.png"), paths("8-9"));
        assertEquals(List.of(TileRef.SKIP_REF, TileRef.DEFAULT_REF),
                refs("<skip>", "<default>"));
        // A .. segment still skips the slot, prefixed or not.
        assertEquals(List.of(TileRef.SKIP_REF), refs("./../glass.png"));
        assertEquals(List.of(TileRef.SKIP_REF), refs("~/../glass.png"));
        assertEquals(List.of(TileRef.SKIP_REF), refs("/../glass.png"));
        assertEquals(List.of(TileRef.SKIP_REF), refs("../glass.png"));
    }
}
