package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@link ModCtmTexture#supportedType} compares the section type in
 * place instead of lower-casing a copy to switch on. The rulings must
 * stay exactly the lower-cased switch's: ASCII case is free, padding
 * is not trimmed, and Unicode lookalikes stay unrecognised.
 */
class ModCtmTextureTypeScanContractTest {

    @Test
    void everyNameIsRecognisedInAnyAsciiCase() {
        assertEquals(ModCtmTexture.Type.PLAIN,
                ModCtmTexture.supportedType(null, 0, Set.of()));
        assertEquals(ModCtmTexture.Type.PLAIN,
                ModCtmTexture.supportedType("NoRmAl", 0, Set.of("light")));
        assertEquals(ModCtmTexture.Type.CTM,
                ModCtmTexture.supportedType("CTM", 1, Set.of("ignore_states")));
        assertEquals(ModCtmTexture.Type.EDGES,
                ModCtmTexture.supportedType("Edges", 2, Set.of()));
        assertEquals(ModCtmTexture.Type.EDGES_FULL,
                ModCtmTexture.supportedType("EDGES_FULL", 1, Set.of()));
        assertEquals(ModCtmTexture.Type.HORIZONTAL,
                ModCtmTexture.supportedType("CTMH", 0, Set.of()));
        assertEquals(ModCtmTexture.Type.HORIZONTAL,
                ModCtmTexture.supportedType("Ctm_Horizontal", 0, Set.of()));
        assertEquals(ModCtmTexture.Type.SIMPLE,
                ModCtmTexture.supportedType("SCTM", 0, Set.of()));
        assertEquals(ModCtmTexture.Type.PILLAR,
                ModCtmTexture.supportedType("CTMV", 1, Set.of()));
        assertEquals(ModCtmTexture.Type.PILLAR,
                ModCtmTexture.supportedType("Pillar", 1, Set.of("light")));
        assertEquals(ModCtmTexture.Type.PATTERN,
                ModCtmTexture.supportedType("PATTERN", 0, Set.of("size")));
        assertEquals(ModCtmTexture.Type.PATTERN,
                ModCtmTexture.supportedType("V", 0, Set.of()));
        assertEquals(ModCtmTexture.Type.RANDOM,
                ModCtmTexture.supportedType("Random", 0, Set.of("width")));
        assertEquals(ModCtmTexture.Type.RANDOM,
                ModCtmTexture.supportedType("R", 0, Set.of()));
        assertEquals(ModCtmTexture.Type.ALTERNATE,
                ModCtmTexture.supportedType("AR", 0, Set.of()));
        assertEquals(ModCtmTexture.Type.ELDRITCH,
                ModCtmTexture.supportedType("Eldritch", 0, Set.of("light")));
    }

    @Test
    void textureAndKeyGatesStillRefuse() {
        assertNull(ModCtmTexture.supportedType("normal", 1, Set.of()));
        assertNull(ModCtmTexture.supportedType(null, 0, Set.of("size")));
        assertNull(ModCtmTexture.supportedType("ctm", 0, Set.of()));
        assertNull(ModCtmTexture.supportedType("ctm", 2, Set.of()));
        assertNull(ModCtmTexture.supportedType("ctm", 1, Set.of("size")));
        assertNull(ModCtmTexture.supportedType("edges", 1, Set.of()));
        assertNull(ModCtmTexture.supportedType("edges_full", 2, Set.of()));
        assertNull(ModCtmTexture.supportedType("ctmh", 1, Set.of()));
        assertNull(ModCtmTexture.supportedType("sctm", 0, Set.of("offset")));
        assertNull(ModCtmTexture.supportedType("pillar", 0, Set.of()));
        assertNull(ModCtmTexture.supportedType("pattern", 1, Set.of()));
        assertNull(ModCtmTexture.supportedType("v", 0, Set.of("x_offset")));
        assertNull(ModCtmTexture.supportedType("random", 0, Set.of("ignore_states")));
        assertNull(ModCtmTexture.supportedType("r", 2, Set.of()));
        assertNull(ModCtmTexture.supportedType("ar", 1, Set.of()));
        assertNull(ModCtmTexture.supportedType("eldritch", 0, Set.of("connect_to")));
    }

    @Test
    void paddingAndLookalikesStayUnrecognised() {
        for (String other : List.of(
                " ctm", "ctm ", "\tpattern", "normal\n",
                // Long s, dotless i, dotted capital I, fullwidth c and
                // fullwidth underscore: none of these lower-cased to a
                // type name under the old switch either.
                "\u017fctm", "p\u0131" + "llar", "eldr\u0130tch", "\uff43tm",
                "edges\uff3ffull", "map", "", "ctmm", "edge")) {
            assertNull(ModCtmTexture.supportedType(other, 1, Set.of()), other);
            assertNull(ModCtmTexture.supportedType(other, 0, Set.of()), other);
            assertNull(ModCtmTexture.supportedType(other, 2, Set.of()), other);
        }
    }
}
