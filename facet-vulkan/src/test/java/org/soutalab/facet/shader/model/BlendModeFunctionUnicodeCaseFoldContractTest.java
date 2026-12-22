package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Blend factor names are ASCII: a Unicode case-fold camelCase spelling
 * refuses as unknown like any mistyped blend factor, instead of landing
 * as the canonical factor because {@code String.toUpperCase} folded it.
 * ASCII enum, camelCase and lowercase spellings still resolve.
 */
class BlendModeFunctionUnicodeCaseFoldContractTest {

    @Test
    void unicodeCaseFoldSpellingsRefuse() {
        assertTrue(BlendModeFunction.fromString("\u017frcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("\u017frcColor").isEmpty());
        assertTrue(BlendModeFunction.fromString("\u017frcAlphaSaturate").isEmpty());
        assertTrue(BlendModeFunction.fromString("oneMinu\u017fSrcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("oneMinu\u017fDstAlpha").isEmpty());
    }

    @Test
    void asciiSpellingsStillResolve() {
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA), BlendModeFunction.fromString("SRC_ALPHA"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA), BlendModeFunction.fromString("srcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA), BlendModeFunction.fromString("src_alpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_SRC_ALPHA),
                BlendModeFunction.fromString("oneMinusSrcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.DST_COLOR), BlendModeFunction.fromString("dstColor"));
        assertEquals(Optional.of(BlendModeFunction.ONE), BlendModeFunction.fromString("one"));
        assertEquals(Optional.of(BlendModeFunction.ZERO), BlendModeFunction.fromString("ZERO"));
    }

    @Test
    void garbageAndUnicodePadsStillRefuse() {
        assertTrue(BlendModeFunction.fromString("sometimes").isEmpty());
        assertTrue(BlendModeFunction.fromString("").isEmpty());
        assertTrue(BlendModeFunction.fromString("\u2003srcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString(" srcAlpha").isEmpty());
    }
}
