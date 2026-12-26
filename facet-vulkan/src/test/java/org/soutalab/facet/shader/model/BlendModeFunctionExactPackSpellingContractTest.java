package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * The exact camelCase and lower-case underscore blend-factor spellings
 * packs write resolve to the same factors as before, now directly instead
 * of building both normalised strings and running a second
 * {@code valueOf}. Every other spelling keeps the general normalising
 * path: mixed-case underscore forms still resolve through it, and
 * garbage, padded and Unicode-lookalike spellings still refuse.
 */
class BlendModeFunctionExactPackSpellingContractTest {

    @Test
    void exactCamelCaseSpellingsResolve() {
        assertEquals(Optional.of(BlendModeFunction.ZERO),
                BlendModeFunction.fromString("zero"));
        assertEquals(Optional.of(BlendModeFunction.ONE),
                BlendModeFunction.fromString("one"));
        assertEquals(Optional.of(BlendModeFunction.SRC_COLOR),
                BlendModeFunction.fromString("srcColor"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_COLOR),
                BlendModeFunction.fromString("oneMinusSrcColor"));
        assertEquals(Optional.of(BlendModeFunction.DST_COLOR),
                BlendModeFunction.fromString("dstColor"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_COLOR),
                BlendModeFunction.fromString("oneMinusDstColor"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("srcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_ALPHA),
                BlendModeFunction.fromString("oneMinusSrcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.DST_ALPHA),
                BlendModeFunction.fromString("dstAlpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                BlendModeFunction.fromString("oneMinusDstAlpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("srcAlphaSaturate"));
    }

    @Test
    void exactLowerUnderscoreSpellingsResolve() {
        assertEquals(Optional.of(BlendModeFunction.SRC_COLOR),
                BlendModeFunction.fromString("src_color"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_COLOR),
                BlendModeFunction.fromString("one_minus_src_color"));
        assertEquals(Optional.of(BlendModeFunction.DST_COLOR),
                BlendModeFunction.fromString("dst_color"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_COLOR),
                BlendModeFunction.fromString("one_minus_dst_color"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("src_alpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_ALPHA),
                BlendModeFunction.fromString("one_minus_src_alpha"));
        assertEquals(Optional.of(BlendModeFunction.DST_ALPHA),
                BlendModeFunction.fromString("dst_alpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                BlendModeFunction.fromString("one_minus_dst_alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("src_alpha_saturate"));
    }

    @Test
    void canonicalAndGeneralPathSpellingsUnchanged() {
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("SRC_ALPHA"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("Src_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("srcAlpha_saturate"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                BlendModeFunction.fromString("One_Minus_Dst_Alpha"));
    }

    @Test
    void garbageAndUnicodeSpellingsStillRefuse() {
        assertTrue(BlendModeFunction.fromString("srcalpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("src__alpha").isEmpty());
        assertTrue(BlendModeFunction.fromString(" srcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("srcAlpha ").isEmpty());
        assertTrue(BlendModeFunction.fromString("\u017frcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("sometimes").isEmpty());
    }
}
