package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * External {@code .jpm} references refuse {@code ..} traversal
 * segments, not every {@code ..} substring: a pack file named
 * {@code hat..jpm} (or a folder like {@code v1..2/hat}) is inside the
 * pack and must resolve, while {@code ../escape} and
 * {@code sub/../../escape} keep refusing.
 */
class CemJpmDotDotFilenameContractTest {

    private static final String JEM = "assets/minecraft/optifine/cem/cow.jem";

    @Test
    void dotDotInsideANameResolves() {
        assertEquals("assets/minecraft/optifine/cem/hat..jpm",
                CemModelParser.resolveJpmPath(JEM, "hat."));
        assertEquals("assets/minecraft/optifine/cem/hat..jpm",
                CemModelParser.resolveJpmPath(JEM, "hat..jpm"));
        assertEquals("assets/minecraft/v1..2/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "v1..2/hat"));
        assertEquals("assets/minecraft/.../hat.jpm",
                CemModelParser.resolveJpmPath(JEM, ".../hat"));
    }

    @Test
    void traversalSegmentsStillRefuse() {
        for (String ref : new String[]{
                "../escape", "..\\escape", "sub/../../escape", "./../escape",
                "~/../escape", "/../escape", ".."}) {
            assertThrows(CemParseException.class,
                    () -> CemModelParser.resolveJpmPath(JEM, ref), ref);
        }
    }

    @Test
    void plainReferencesAreUnchanged() {
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "./hat"));
        assertEquals("assets/minecraft/optifine/shared/hat.jpm",
                CemModelParser.resolveJpmPath(JEM, "~/shared/hat"));
    }
}
