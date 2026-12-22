package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A Unicode-whitespace pad is not a GLSL token separator, so it does not
 * seat {@code sampler}/{@code shared} in keyword position: the reserved
 * word is renamed like any name-position occurrence instead of the
 * {@code renameReserved} guards skipping the pad with
 * {@code Character.isWhitespace} and keeping it. ASCII pads still guard.
 */
class ReservedKeywordGuardUnicodePadContractTest {

    @Test
    void unicodePadDoesNotSeatTheSamplerType() {
        assertEquals("uniform\u2003facet_r_sampler s;",
            ModGlslTranslator.renameReserved("uniform\u2003sampler s;", true));
        assertEquals("uniform\u3000facet_r_sampler s;",
            ModGlslTranslator.renameReserved("uniform\u3000sampler s;", true));
        assertEquals("uniform\u001cfacet_r_sampler s;",
            ModGlslTranslator.renameReserved("uniform\u001csampler s;", true));
    }

    @Test
    void unicodePadDoesNotSeatTheSharedQualifier() {
        assertEquals("facet_r_shared\u2003float tile;",
            ModGlslTranslator.renameReserved("shared\u2003float tile;", true));
        assertEquals(";\u2003facet_r_shared float tile;",
            ModGlslTranslator.renameReserved(";\u2003shared float tile;", true));
    }

    @Test
    void asciiPadsAndNamePositionsAreUnchanged() {
        assertEquals("uniform sampler s;",
            ModGlslTranslator.renameReserved("uniform sampler s;", true));
        assertEquals("uniform highp sampler s;",
            ModGlslTranslator.renameReserved("uniform highp sampler s;", true));
        assertEquals("shared float tile;",
            ModGlslTranslator.renameReserved("shared float tile;", true));
        assertEquals("uniform sampler2D facet_r_sampler;",
            ModGlslTranslator.renameReserved("uniform sampler2D sampler;", true));
    }
}
