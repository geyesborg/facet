package org.soutalab.celtium.glcompat.ffp;

import org.junit.jupiter.api.Test;

import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The FFP vertex shader's lighting clamp (rewrite-regression audit pre-0.2 item G2).
 *
 * <p>Vanilla accumulates the per-light diffuse and specular terms with no clamp at all - the
 * fixed-function pipeline saturates the result. The pre-rewrite generator emitted that sum raw,
 * so a vertex lit by several lights (or one light over a bright material colour) came out above
 * 1.0 and the fragment stage read the overflow as a brighter-than-white colour. The fix clamps
 * the accumulated colour (and, with separate specular, the specular accumulation) as the value
 * is written to the varying. These tests pin the generated shape: the clamp is part of the
 * {@code v_Color} write itself, so a refactor that moves the accumulation cannot quietly drop it.
 */
class FfpLightingClampContractTest {

    private static final String COLOUR_CLAMP = "v_Color = vec4(clamp(color0, 0.0, 1.0), outAlpha);";
    private static final String SPECULAR_CLAMP = "v_SpecularColor = clamp(specAccum, 0.0, 1.0);";

    @Test
    void aLitShaderClampsTheAccumulatedColour() {
        long packed = bitWhere(VertexKey::lightingEnabled) | bitWhere(key -> key.lightEnabled(0));
        String shader = VertexShaderGenerator.generate(VertexKey.fromPacked(packed));
        assertEquals(1, countOccurrences(shader, COLOUR_CLAMP),
                "the lit path writes v_Color through clamp(color0, 0.0, 1.0) exactly once");
        assertFalse(shader.contains(SPECULAR_CLAMP),
                "without separate specular there is no specular varying to clamp");
    }

    @Test
    void separateSpecularClampsTheSpecularAccumulation() {
        long packed = bitWhere(VertexKey::lightingEnabled) | bitWhere(key -> key.lightEnabled(0))
                | bitWhere(VertexKey::separateSpecular);
        String shader = VertexShaderGenerator.generate(VertexKey.fromPacked(packed));
        assertEquals(1, countOccurrences(shader, COLOUR_CLAMP),
                "the colour clamp stays in force when separate specular is on");
        assertEquals(1, countOccurrences(shader, SPECULAR_CLAMP),
                "the specular accumulation is clamped as it is written to its varying");
    }

    @Test
    void anUnlitShaderHasNoLightingAccumulation() {
        String shader = VertexShaderGenerator.generate(VertexKey.fromPacked(0L));
        assertFalse(shader.contains(COLOUR_CLAMP),
                "the unlit passthrough has no accumulation and must not grow the lit path's clamp");
        assertFalse(shader.contains("color0"),
                "the unlit passthrough never names the lighting accumulator");
    }

    /** Finds the single VertexKey bit that flips the probed flag, without depending on bit positions. */
    private static long bitWhere(Predicate<VertexKey> probe) {
        for (int i = 0; i < 64; i++) {
            if (probe.test(VertexKey.fromPacked(1L << i))) {
                return 1L << i;
            }
        }
        throw new AssertionError("no single VertexKey bit flips the probed flag");
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }
}
