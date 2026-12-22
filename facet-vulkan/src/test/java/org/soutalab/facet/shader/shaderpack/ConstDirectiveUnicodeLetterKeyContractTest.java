package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.ConstDirectiveParser.ConstDirective;

/**
 * GLSL identifiers write ASCII letters, digits and underscores, but
 * {@code isWord} accepted Unicode letters and digits, so a fullwidth
 * const key minted a directive no shader line can reference. Canonical
 * keys are unchanged.
 */
class ConstDirectiveUnicodeLetterKeyContractTest {

    private static List<String> keys(String source) {
        return ConstDirectiveParser.findDirectives(source).stream().map(ConstDirective::getKey).toList();
    }

    @Test
    void fullwidthKeyMintsNoDirective() {
        assertTrue(keys("const int \uFF33\uFF28\uFF21\uFF24\uFF2F\uFF37 = 1;\n").isEmpty());
        assertTrue(keys("const bool \uFF34\uFF2F\uFF27\uFF27\uFF2C\uFF25 = true;\n").isEmpty());
    }

    @Test
    void mixedUnicodeDigitSuffixMintsNoDirective() {
        assertTrue(keys("const int BLOOM\uFF12 = 1;\n").isEmpty());
        assertTrue(keys("const int \u00C9CLAIR = 1;\n").isEmpty());
    }

    @Test
    void canonicalKeysAreUnchanged() {
        assertEquals(List.of("shadowMapResolution", "_QUALITY2"),
                keys("const int shadowMapResolution = 1024;\nconst int _QUALITY2 = 1;\n"));
        assertEquals(List.of("a"), keys("const int a = 1; // const int b = 2;\n"));
    }
}
