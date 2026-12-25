package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A pow exponent literal's float suffix is dropped over a pattern compiled
 * once instead of recompiling the same constant regex at both reads (the
 * positive-fractional check and the exact half/quarter check). The ruling
 * is unchanged: suffixed fractional constants still guard, suffixed
 * half/quarter constants still take the fast forms, and suffixed
 * integer-valued, negative or unsigned-suffixed exponents still pass
 * through verbatim.
 */
class ModGlslTranslatorFloatSuffixPatternContractTest {

    private static final String VERTEX = """
            #version 120
            attribute vec2 position;
            varying vec2 uv;
            void main(void) {
                gl_Position = vec4(position, 0.0, 1.0);
                uv = position * 0.5 + 0.5;
            }
            """;

    private static ModGlslTranslator.Result translate(String fragment) {
        System.setProperty("facet.vulkan.fractionalPowGuard", "true");
        try {
            return ModGlslTranslator.translate(VERTEX, fragment);
        } finally {
            System.clearProperty("facet.vulkan.fractionalPowGuard");
        }
    }

    private static String fragment(String body) {
        return "#version 120\n"
                + "varying vec2 uv;\n"
                + "uniform vec3 tint;\n"
                + "void main() {\n" + body + "\n}\n";
    }

    @Test
    void suffixedHalfAndQuarterExponentsStillTakeTheFastForms() {
        ModGlslTranslator.Result result = translate(fragment(
                "    float a = pow(uv.x, 0.5f);\n"
                        + "    float b = pow(uv.x, 0.25LF);\n"
                        + "    float c = pow(uv.x, .5F);\n"
                        + "    vec3 d = pow(tint, vec3(0.25lf));\n"
                        + "    gl_FragColor = vec4(d + vec3(a + b + c), 1.0);"));
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertTrue(result.fragment().contains("facet_pow_guard_half(uv.x, 0.5f)"),
                () -> "0.5f is the half form:\n" + result.fragment());
        assertTrue(result.fragment().contains("facet_pow_guard_quarter(uv.x, 0.25LF)"),
                () -> "0.25LF is the quarter form:\n" + result.fragment());
        assertTrue(result.fragment().contains("facet_pow_guard_half(uv.x, .5F)"),
                () -> ".5F is the half form:\n" + result.fragment());
        assertTrue(result.fragment().contains("facet_pow_guard_quarter(tint, vec3(0.25lf))"),
                () -> "vec3(0.25lf) is the quarter form:\n" + result.fragment());
    }

    @Test
    void suffixedFractionalExponentsStillGuardAndOthersPassThrough() {
        ModGlslTranslator.Result guarded = translate(fragment(
                "    float a = pow(uv.x, 2.5f);\n"
                        + "    gl_FragColor = vec4(vec3(a), 1.0);"));
        assertNull(guarded.failure(), () -> "unexpected failure: " + guarded.failure());
        assertTrue(guarded.fragment().contains("facet_pow_guard(uv.x, 2.5f)"),
                () -> "2.5f guards through the general form:\n" + guarded.fragment());
        assertFalse(guarded.fragment().contains("facet_pow_guard_half(uv.x"),
                () -> "2.5f is not the half form:\n" + guarded.fragment());

        ModGlslTranslator.Result unguarded = translate(fragment(
                "    float a = pow(uv.x, 2.0f);\n"
                        + "    float b = pow(uv.x, 1f);\n"
                        + "    float c = pow(uv.x, -0.5f);\n"
                        + "    float d = pow(uv.x, 0.5u);\n"
                        + "    gl_FragColor = vec4(vec3(a + b + c + d), 1.0);"));
        assertNull(unguarded.failure(), () -> "unexpected failure: " + unguarded.failure());
        assertFalse(unguarded.fragment().contains("facet_pow_guard"),
                () -> "no exponent here is a positive fractional constant:\n"
                        + unguarded.fragment());
        assertTrue(unguarded.fragment().contains("pow(uv.x, 2.0f)"),
                () -> "integer-valued suffixed exponent verbatim:\n" + unguarded.fragment());
        assertTrue(unguarded.fragment().contains("pow(uv.x, -0.5f)"),
                () -> "negative suffixed exponent verbatim:\n" + unguarded.fragment());
    }

    @Test
    void repeatedCallsOverTheSharedPatternAreIdentical() {
        String body = "    float a = pow(uv.x, 0.5f);\n"
                + "    float b = pow(uv.x, 2.5LF);\n"
                + "    gl_FragColor = vec4(vec3(a + b), 1.0);";
        ModGlslTranslator.Result first = translate(fragment(body));
        assertNull(first.failure(), () -> "unexpected failure: " + first.failure());
        for (int i = 0; i < 3; i++) {
            ModGlslTranslator.Result again = translate(fragment(body));
            assertNull(again.failure(), () -> "unexpected failure: " + again.failure());
            assertEquals(first.fragment(), again.fragment());
            assertEquals(first.vertex(), again.vertex());
        }
    }
}
