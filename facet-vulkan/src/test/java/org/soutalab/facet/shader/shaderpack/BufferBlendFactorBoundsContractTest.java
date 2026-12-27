package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.BlendModeFunction;
import org.soutalab.facet.shader.model.GlBlendState;

/**
 * The four per-buffer blend factors are matched from their bounds in
 * the directive value instead of being copied out with substring for
 * the lookup. Every spelling class the whole-string lookup ruled on
 * lands the same from bounds: exact camelCase and lower-case
 * underscore, canonical enum names, mixed-case forms through the
 * general normalising path, and garbage, padded and
 * Unicode-lookalike spellings refusing. Surrounding characters in
 * the value never leak into the match.
 */
class BufferBlendFactorBoundsContractTest {

    private static Optional<BlendModeFunction> bounded(String spelling) {
        String value = "xx " + spelling + " yy";
        return BlendModeFunction.fromString(value, 3, 3 + spelling.length());
    }

    @Test
    void exactAndCanonicalSpellingsResolveFromBounds() {
        assertEquals(Optional.of(BlendModeFunction.ZERO), bounded("zero"));
        assertEquals(Optional.of(BlendModeFunction.ONE), bounded("ONE"));
        assertEquals(Optional.of(BlendModeFunction.SRC_COLOR), bounded("srcColor"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_COLOR),
                bounded("one_minus_src_color"));
        assertEquals(Optional.of(BlendModeFunction.DST_COLOR), bounded("DST_COLOR"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_COLOR),
                bounded("oneMinusDstColor"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA), bounded("src_alpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_ALPHA),
                bounded("ONE_MINUS_SRC_ALPHA"));
        assertEquals(Optional.of(BlendModeFunction.DST_ALPHA), bounded("dstAlpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                bounded("one_minus_dst_alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                bounded("srcAlphaSaturate"));
    }

    @Test
    void generalNormalisingPathUnchangedFromBounds() {
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA), bounded("Src_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                bounded("srcAlpha_saturate"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                bounded("One_Minus_Dst_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.ZERO), bounded("Zero"));
    }

    @Test
    void garbageAndUnicodeSpellingsStillRefuseFromBounds() {
        assertTrue(bounded("srcalpha").isEmpty());
        assertTrue(bounded("src__alpha").isEmpty());
        assertTrue(bounded("sometimes").isEmpty());
        assertTrue(bounded("\u017frcAlpha").isEmpty());
        assertTrue(bounded("").isEmpty());
    }

    @Test
    void directiveFactorsLandAsBefore() {
        BufferBlendDirective canonical = BufferBlendDirective.parse(
                "blend.composite.colortex0", "SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE");
        assertNotNull(canonical);
        GlBlendState expected = canonical.information().getBlendMode();
        for (String value : new String[] {
                "srcAlpha oneMinusSrcAlpha zero one",
                "src_alpha one_minus_src_alpha ZERO ONE",
                "Src_Alpha One_Minus_Src_Alpha Zero One",
                " SRC_ALPHA\tONE_MINUS_SRC_ALPHA  ZERO ONE "}) {
            BufferBlendDirective directive =
                    BufferBlendDirective.parse("blend.composite.colortex0", value);
            assertNotNull(directive, value);
            assertEquals(expected, directive.information().getBlendMode(), value);
        }
        assertNull(BufferBlendDirective.parse(
                "blend.composite.colortex0", "SRC_ALPHA NOPE ZERO ONE"));
    }
}
