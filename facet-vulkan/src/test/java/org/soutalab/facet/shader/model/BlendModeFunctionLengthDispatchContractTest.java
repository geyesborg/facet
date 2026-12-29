package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Contract for the length-bucket dispatch that resolves the exact pack
 * spellings and canonical enum names in
 * {@link BlendModeFunction#fromString(String, int, int)}: every one of
 * the 31 spellings (camelCase, lower-case underscore, canonical)
 * resolves to the same factor the two bounds chains ruled, in place at
 * bounds as well as whole-string; near-miss spellings that share a
 * length bucket and first character but differ at the distinguishing
 * character or later still refuse or normalise exactly as before, and
 * Unicode lookalikes still refuse. Behaviour is unchanged, so this
 * census pins the dispatch against the chains' ruling.
 */
class BlendModeFunctionLengthDispatchContractTest {

    private static final Object[][] SPELLINGS = {
            {"zero", BlendModeFunction.ZERO},
            {"one", BlendModeFunction.ONE},
            {"srcColor", BlendModeFunction.SRC_COLOR},
            {"src_color", BlendModeFunction.SRC_COLOR},
            {"oneMinusSrcColor", BlendModeFunction.ONE_MINUS_SRC_COLOR},
            {"one_minus_src_color", BlendModeFunction.ONE_MINUS_SRC_COLOR},
            {"dstColor", BlendModeFunction.DST_COLOR},
            {"dst_color", BlendModeFunction.DST_COLOR},
            {"oneMinusDstColor", BlendModeFunction.ONE_MINUS_DST_COLOR},
            {"one_minus_dst_color", BlendModeFunction.ONE_MINUS_DST_COLOR},
            {"srcAlpha", BlendModeFunction.SRC_ALPHA},
            {"src_alpha", BlendModeFunction.SRC_ALPHA},
            {"oneMinusSrcAlpha", BlendModeFunction.ONE_MINUS_SRC_ALPHA},
            {"one_minus_src_alpha", BlendModeFunction.ONE_MINUS_SRC_ALPHA},
            {"dstAlpha", BlendModeFunction.DST_ALPHA},
            {"dst_alpha", BlendModeFunction.DST_ALPHA},
            {"oneMinusDstAlpha", BlendModeFunction.ONE_MINUS_DST_ALPHA},
            {"one_minus_dst_alpha", BlendModeFunction.ONE_MINUS_DST_ALPHA},
            {"srcAlphaSaturate", BlendModeFunction.SRC_ALPHA_SATURATE},
            {"src_alpha_saturate", BlendModeFunction.SRC_ALPHA_SATURATE},
            {"ZERO", BlendModeFunction.ZERO},
            {"ONE", BlendModeFunction.ONE},
            {"SRC_COLOR", BlendModeFunction.SRC_COLOR},
            {"ONE_MINUS_SRC_COLOR", BlendModeFunction.ONE_MINUS_SRC_COLOR},
            {"DST_COLOR", BlendModeFunction.DST_COLOR},
            {"ONE_MINUS_DST_COLOR", BlendModeFunction.ONE_MINUS_DST_COLOR},
            {"SRC_ALPHA", BlendModeFunction.SRC_ALPHA},
            {"ONE_MINUS_SRC_ALPHA", BlendModeFunction.ONE_MINUS_SRC_ALPHA},
            {"DST_ALPHA", BlendModeFunction.DST_ALPHA},
            {"ONE_MINUS_DST_ALPHA", BlendModeFunction.ONE_MINUS_DST_ALPHA},
            {"SRC_ALPHA_SATURATE", BlendModeFunction.SRC_ALPHA_SATURATE},
    };

    @Test
    void everySpellingResolvesWholeAndAtBounds() {
        assertEquals(31, SPELLINGS.length);
        for (Object[] row : SPELLINGS) {
            String spelling = (String) row[0];
            BlendModeFunction factor = (BlendModeFunction) row[1];
            assertEquals(Optional.of(factor), BlendModeFunction.fromString(spelling), spelling);
            String line = "blend." + spelling + ",one";
            assertEquals(Optional.of(factor),
                    BlendModeFunction.fromString(line, 6, 6 + spelling.length()), spelling);
        }
    }

    @Test
    void nearMissSpellingsKeepTheirRuling() {
        // Same bucket and first character, wrong distinguishing char or tail.
        assertTrue(BlendModeFunction.fromString("srcAlphx").isEmpty());
        assertTrue(BlendModeFunction.fromString("srcColox").isEmpty());
        assertTrue(BlendModeFunction.fromString("dst_alphx").isEmpty());
        assertTrue(BlendModeFunction.fromString("SRC_ALPHX").isEmpty());
        assertTrue(BlendModeFunction.fromString("oneMinusSrcAlphx").isEmpty());
        assertTrue(BlendModeFunction.fromString("one_minus_dst_alphx").isEmpty());
        assertTrue(BlendModeFunction.fromString("ONE_MINUS_DST_ALPHX").isEmpty());
        assertTrue(BlendModeFunction.fromString("srcAlphaSaturatx").isEmpty());
        assertTrue(BlendModeFunction.fromString("src_alpha_saturatx").isEmpty());
        assertTrue(BlendModeFunction.fromString("onex").isEmpty());
        assertTrue(BlendModeFunction.fromString("zeroo").isEmpty());
        assertTrue(BlendModeFunction.fromString("garbageFactor").isEmpty());
        assertTrue(BlendModeFunction.fromString("").isEmpty());
        // General normalising path unchanged.
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("SrcAlpha"));
        assertEquals(Optional.of(BlendModeFunction.SRC_ALPHA),
                BlendModeFunction.fromString("Src_Alpha"));
        assertEquals(Optional.of(BlendModeFunction.ONE_MINUS_DST_ALPHA),
                BlendModeFunction.fromString("One_Minus_Dst_Alpha"));
        // Unicode lookalikes still refuse (ASCII-only rulings).
        assertTrue(BlendModeFunction.fromString("ſrcAlpha").isEmpty());
        assertTrue(BlendModeFunction.fromString("SRC_ALPHK").isEmpty());
    }
}
