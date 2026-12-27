package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * A blend-factor spelling that reaches the general normalising path
 * resolves by the camel normalisation first and the plain ASCII
 * upper-case one second, in that order. The second string used to be
 * built up front alongside the first (two builders, two fresh
 * strings and an array) even when the first already resolved, and
 * each normalisation built an identical copy of a spelling it did
 * not change. The ruling pinned here is the pre-change one: camel
 * spellings resolve through the first normalisation, mixed-case
 * underscore spellings through the second, and garbage or Unicode
 * spellings still refuse.
 */
class BlendModeFunctionLazyNormalisationContractTest {

    @Test
    void camelSpellingsResolveThroughFirstNormalisation() {
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("SrcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_ALPHA),
                BlendModeFunction.fromString("OneMinusSrcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("SrcAlphaSaturate"));
        assertEquals(Optional.of(BlendModeFunction.DST_COLOR),
                BlendModeFunction.fromString("DstColor"));
        assertEquals(Optional.of(BlendModeFunction.ONE),
                BlendModeFunction.fromString("One"));
    }

    @Test
    void underscoreSpellingsResolveThroughSecondNormalisation() {
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("Src_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("SRC_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                BlendModeFunction.fromString("One_Minus_Dst_Alpha"));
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
        assertEquals(Optional.of(BlendModeFunction.ZERO),
                BlendModeFunction.fromString("zero"));
    }

    @Test
    void unchangedAndGarbageSpellingsStillRefuse() {
        // Already upper-case with no camel boundary: both
        // normalisations hand the spelling back unchanged, and it
        // is not a canonical name.
        assertTrue(BlendModeFunction.fromString("SRCALPHA").isEmpty());
        assertTrue(BlendModeFunction.fromString("SOMETIMES").isEmpty());
        assertTrue(BlendModeFunction.fromString("srcalpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("src__Alpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("_srcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("").isEmpty());
        assertTrue(BlendModeFunction.fromString("ſrc_alpha").isEmpty());
        assertTrue(BlendModeFunction.fromString(" srcAlpha").isEmpty());
    }
}
