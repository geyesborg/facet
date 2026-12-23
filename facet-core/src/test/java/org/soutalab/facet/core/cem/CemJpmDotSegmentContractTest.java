package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * A {@code .} segment in an external {@code .jpm} reference is a no-op
 * wherever it sits, not only as the single leading {@code ./}:
 * {@code ././hat}, {@code folder/./hat}, {@code ~/shared/./hat} and
 * {@code /./hat} kept the segment verbatim, resolved to a dead path and
 * rejected the whole {@code .jem} as a missing external model. A final
 * {@code .} stays part of the file name spelling, and {@code ..}
 * traversal segments still refuse.
 */
class CemJpmDotSegmentContractTest {

    private static final String JEM = "assets/minecraft/optifine/cem/cow.jem";

    @Test
    void dotSegmentsResolveLikeThePlainSpelling() {
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "././hat"));
        assertEquals("assets/minecraft/optifine/cem/folder/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "./folder/./hat"));
        assertEquals("assets/minecraft/folder/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "folder/./hat"));
        assertEquals("assets/minecraft/folder/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "folder/././hat"));
        assertEquals("assets/minecraft/optifine/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "~/./hat"));
        assertEquals("assets/minecraft/optifine/shared/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "~/shared/./hat"));
        assertEquals("assets/minecraft/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "/./hat"));
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, ".\\.\\hat"));
    }

    @Test
    void plainAndFinalDotSpellingsAreUnchanged() {
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "hat"));
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "./hat"));
        assertEquals("assets/minecraft/optifine/shared/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "~/shared/hat"));
        assertEquals("assets/minecraft/folder/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "folder/hat"));
        assertEquals("assets/minecraft/optifine/cem/hat.JPM",
                CemModelParser.resolveJpmPath(JEM, "hat.JPM"));
        assertEquals("assets/minecraft/optifine/cem/..jpm",
                CemModelParser.resolveJpmPath(JEM, "."));
        assertEquals("assets/minecraft/folder/..jpm",
                CemModelParser.resolveJpmPath(JEM, "folder/."));
    }

    @Test
    void traversalSegmentsStillRefuse() {
        for (String ref : new String[]{
                "../escape", "./../escape", "~/../escape", "folder/./../escape"}) {
            assertThrows(CemParseException.class,
                    () -> CemModelParser.resolveJpmPath(JEM, ref), ref);
        }
    }
}
