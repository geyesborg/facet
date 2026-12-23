package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.fractionalPowGuard} opt-out stays enabled, instead
 * of disabling the guard because {@code equalsIgnoreCase} folded U+017F
 * to {@code s}. Drives the production {@code ModGlslTranslator.translate}
 * path on the fractional-pow call the guard exists for.
 */
class FractionalPowGuardSwitchUnicodeFoldContractTest {

    private static final String VERTEX = """
            #version 120
            attribute vec2 position;
            varying vec2 uv;
            void main(void) {
                gl_Position = vec4(position, 0.0, 1.0);
                uv = position * 0.5 + 0.5;
            }
            """;

    private static final String FRAGMENT = """
            #version 120
            varying vec2 uv;
            uniform sampler2D tex;
            uniform float falloff;
            void main() {
                vec3 vl = texture2D(tex, uv).rgb * falloff;
                vl = pow(vl / 32.0, vec3(0.25));
                gl_FragColor = vec4(vl, 1.0);
            }
            """;

    private static boolean guardApplied(String switchValue) {
        if (switchValue == null) {
            System.clearProperty("facet.vulkan.fractionalPowGuard");
        } else {
            System.setProperty("facet.vulkan.fractionalPowGuard", switchValue);
        }
        try {
            ModGlslTranslator.Result result = ModGlslTranslator.translate(VERTEX, FRAGMENT);
            assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
            return result.fragment().contains("facet_pow_guard_quarter(vl / 32.0, vec3(0.25))");
        } finally {
            System.clearProperty("facet.vulkan.fractionalPowGuard");
        }
    }

    @Test
    void longSSpellingStaysEnabled() {
        assertTrue(guardApplied("fal\u017fe"));
        assertTrue(guardApplied("FAL\u017fE"));
    }

    @Test
    void asciiAnyCaseFalseStillOptsOut() {
        assertFalse(guardApplied("false"));
        assertFalse(guardApplied("FALSE"));
        assertFalse(guardApplied("False"));
    }

    @Test
    void unsetAndOtherValuesStayEnabled() {
        assertTrue(guardApplied(null));
        assertTrue(guardApplied("true"));
        assertTrue(guardApplied("anything"));
    }
}
