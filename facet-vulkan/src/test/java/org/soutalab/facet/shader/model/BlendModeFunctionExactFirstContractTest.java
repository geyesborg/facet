package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * The exact camelCase and lower-case underscore blend-factor spellings
 * packs write are checked before {@code valueOf}: they are disjoint from
 * the enum names, so every spelling resolves to the same factor as
 * before, without the {@code valueOf} throw each exact spelling used to
 * pay first. Canonical names, the general normalising path, garbage,
 * padded and Unicode-lookalike spellings, and the null refusal are all
 * unchanged.
 */
class BlendModeFunctionExactFirstContractTest {

    @Test
    void exactPackSpellingsResolve() {
        assertEquals(Optional.of(BlendModeFunction.ZERO),
                BlendModeFunction.fromString("zero"));
        assertEquals(Optional.of(BlendModeFunction.ONE),
                BlendModeFunction.fromString("one"));
        assertEquals(Optional.of(BlendModeFunction.SRC_COLOR),
                BlendModeFunction.fromString("srcColor"));
        assertEquals(Optional.of(BlendModeFunction.SRC_COLOR),
                BlendModeFunction.fromString("src_color"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_COLOR),
                BlendModeFunction.fromString("oneMinusSrcColor"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_COLOR),
                BlendModeFunction.fromString("one_minus_src_color"));
        assertEquals(Optional.of(BlendModeFunction.DST_COLOR),
                BlendModeFunction.fromString("dstColor"));
        assertEquals(Optional.of(BlendModeFunction.DST_COLOR),
                BlendModeFunction.fromString("dst_color"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_COLOR),
                BlendModeFunction.fromString("oneMinusDstColor"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_COLOR),
                BlendModeFunction.fromString("one_minus_dst_color"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("srcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("src_alpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_ALPHA),
                BlendModeFunction.fromString("oneMinusSrcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_ALPHA),
                BlendModeFunction.fromString("one_minus_src_alpha"));
        assertEquals(Optional.of(BlendModeFunction.DST_ALPHA),
                BlendModeFunction.fromString("dstAlpha"));
        assertEquals(Optional.of(BlendModeFunction.DST_ALPHA),
                BlendModeFunction.fromString("dst_alpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                BlendModeFunction.fromString("oneMinusDstAlpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                BlendModeFunction.fromString("one_minus_dst_alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("srcAlphaSaturate"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("src_alpha_saturate"));
    }

    @Test
    void canonicalNamesResolve() {
        for (BlendModeFunction fn : BlendModeFunction.values()) {
            assertEquals(Optional.of(fn), BlendModeFunction.fromString(fn.name()));
        }
    }

    @Test
    void generalPathSpellingsUnchanged() {
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("Src_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA_SATURATE),
                BlendModeFunction.fromString("srcAlpha_saturate"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                BlendModeFunction.fromString("One_Minus_Dst_Alpha"));
    }

    @Test
    void garbagePaddedAndUnicodeSpellingsStillRefuse() {
        assertTrue(BlendModeFunction.fromString("srcalpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("src__alpha").isEmpty());
        assertTrue(BlendModeFunction.fromString(" srcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("srcAlpha ").isEmpty());
        assertTrue(BlendModeFunction.fromString("\u017frcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("sometimes").isEmpty());
        assertTrue(BlendModeFunction.fromString("").isEmpty());
    }

    @Test
    void nullStillThrows() {
        assertThrows(NullPointerException.class,
                () -> BlendModeFunction.fromString(null));
    }
}
