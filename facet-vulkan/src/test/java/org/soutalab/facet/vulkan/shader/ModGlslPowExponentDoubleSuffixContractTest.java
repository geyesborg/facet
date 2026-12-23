package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for double-suffix ({@code lf}/{@code LF}) fractional {@code pow}
 * exponents in {@link ModGlslTranslator}. The numeric literal pattern
 * admits the double suffix, but the two exponent readers stripped only a
 * trailing {@code f}/{@code F} before the decimal read, so
 * {@code pow(x, 0.5lf)} parse-failed and stayed unguarded while the plain
 * and {@code f} spellings route through {@code facet_pow_guard} (the
 * half/quarter fast paths included). Integer-valued, zero and negative
 * double-suffix exponents stay unrewritten, as their plain spellings do.
 */
class ModGlslPowExponentDoubleSuffixContractTest {

    private static String translateFragment(String body) {
        String fragment = """
                #version 120
                uniform float base;
                void main() { gl_FragColor = vec4(%s); }
                """.formatted(body);
        ModGlslTranslator.Result result = ModGlslTranslator.translate(
                "void main() { gl_Position = vec4(0.0); }", fragment);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        return result.fragment();
    }

    @Test
    void guardsDoubleSuffixFractionalExponents() {
        assertTrue(translateFragment("pow(base, 0.5lf)").contains("facet_pow_guard_half(base, 0.5lf)"));
        assertTrue(translateFragment("pow(base, 0.25LF)").contains("facet_pow_guard_quarter(base, 0.25LF)"));
        assertTrue(translateFragment("pow(base, 2.2lf)").contains("facet_pow_guard(base, 2.2lf)"));
        assertTrue(translateFragment("pow(base, vec3(0.5lf))")
                .contains("facet_pow_guard_half(base, vec3(0.5lf))"));
        assertTrue(translateFragment("pow(base, 0.5f)").contains("facet_pow_guard_half(base, 0.5f)"));
        assertTrue(translateFragment("pow(base, 0.5)").contains("facet_pow_guard_half(base, 0.5)"));
    }

    @Test
    void leavesNonFractionalDoubleSuffixExponentsAlone() {
        for (String exponent : new String[] {"2.0lf", "0.0lf", "-0.5lf", "1e3lf"}) {
            String out = translateFragment("pow(base, " + exponent + ")");
            assertFalse(out.contains("facet_pow_guard(base"), exponent + " in " + out);
            assertTrue(out.contains("pow(base, " + exponent + ")"), exponent + " in " + out);
        }
    }
}
