package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * The underscore blend-factor spelling folds ASCII case like the camelCase
 * and lowercase spellings already did: camel-normalizing {@code Src_Alpha}
 * inserted a second underscore before the capital after one
 * ({@code SRC__ALPHA}), so that spelling refused and the whole blend
 * directive dropped while {@code SRC_ALPHA}, {@code src_alpha} and
 * {@code srcAlpha} all named the same factor.
 */
class BlendModeFunctionMixedCaseUnderscoreContractTest {

    @Test
    void mixedCaseUnderscoreSpellingsResolve() {
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("Src_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("SRC_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("src_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_ALPHA),
                BlendModeFunction.fromString("One_Minus_Src_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.DST_COLOR),
                BlendModeFunction.fromString("dst_Color"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("src_Alpha_Saturate"));
    }

    @Test
    void establishedSpellingsStillResolve() {
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("SRC_ALPHA"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("src_alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("srcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("srcAlpha_saturate"));
        assertEquals(Optional.of(BlendModeFunction.ONE),
                BlendModeFunction.fromString("one"));
    }

    @Test
    void garbageAndUnicodeSpellingsStillRefuse() {
        assertTrue(BlendModeFunction.fromString("src__Alpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("_srcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("srcalpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("sometimes").isEmpty());
        assertTrue(BlendModeFunction.fromString("\u017frc_alpha").isEmpty());
        assertTrue(BlendModeFunction.fromString(" srcAlpha").isEmpty());
    }
}
